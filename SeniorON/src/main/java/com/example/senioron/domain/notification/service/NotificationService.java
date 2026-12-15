package com.example.senioron.domain.notification.service;

import com.example.senioron.domain.device.entity.Device;
import com.example.senioron.domain.device.entity.DeviceStatus;
import com.example.senioron.domain.device.repository.DeviceRepository;
import com.example.senioron.domain.event.entity.Event;
import com.example.senioron.domain.event.entity.EventType;
import com.example.senioron.domain.event.entity.OutingReturnMessage;
import com.example.senioron.domain.event.util.FcmSender;
import com.example.senioron.domain.family.entity.Family;
import com.example.senioron.domain.family.entity.FamilyMember;
import com.example.senioron.domain.family.repository.FamilyMemberRepository;
import com.example.senioron.domain.notification.dto.NotificationDispatchResult;
import com.example.senioron.domain.notification.dto.NotificationPreparationResult;
import com.example.senioron.domain.notification.dto.NotificationDispatchTarget;
import com.example.senioron.domain.notification.dto.response.NotificationHomeListResponse;
import com.example.senioron.domain.notification.dto.response.NotificationHomeResponse;
import com.example.senioron.domain.notification.dto.response.NotificationListResponse;
import com.example.senioron.domain.notification.dto.response.NotificationSettingResponse;
import com.example.senioron.domain.notification.dto.response.ParentDeviceStatusResponse;
import com.example.senioron.domain.notification.entity.Notification;
import com.example.senioron.domain.notification.entity.NotificationSetting;
import com.example.senioron.domain.notification.entity.NotificationSettingType;
import com.example.senioron.domain.notification.entity.NotificationType;
import com.example.senioron.domain.notification.repository.NotificationRepository;
import com.example.senioron.domain.notification.repository.NotificationSettingRepository;
import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.senior.repository.SeniorRepository;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.domain.user.repository.UserRepository;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationService {

    // SOS는 미발송 자체가 사고이므로 별도로 관리
    private static final String SOS_DISPATCH_METRIC = "sos_dispatch_total";
    private static final String TAG_RESULT = "result";
    private static final int SOS_DISPATCH_POOL_SIZE = 8;
    private static final int GENERAL_DISPATCH_POOL_SIZE = 8;
    private static final List<NotificationType> HOME_NOTIFICATION_TYPES = List.of(
            NotificationType.SOS, NotificationType.INACTIVITY, NotificationType.RISK_LINK, NotificationType.OUTING_RETURN
    );

    private final NotificationRepository notificationRepository;
    private final NotificationSettingRepository notificationSettingRepository;
    private final UserRepository userRepository;
    private final SeniorRepository seniorRepository;
    private final FamilyMemberRepository familyMemberRepository;
    private final DeviceRepository deviceRepository;
    private final FcmSender fcmSender;
    private final MeterRegistry meterRegistry;
    private final NotificationHomeWebSocketService notificationHomeWebSocketService;
    // SOS는 일반 알림 발송 적체(backlog)에 영향받지 않도록 별도 풀에서 처리한다.
    private final ThreadPoolExecutor sosDispatchExecutor = new ThreadPoolExecutor(
            SOS_DISPATCH_POOL_SIZE, SOS_DISPATCH_POOL_SIZE, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(100), new ThreadPoolExecutor.AbortPolicy());
    private final ScheduledThreadPoolExecutor sosExpiryExecutor = createExpiryExecutor();
    @Value("${notification.sos.max-queue-wait-ms:30000}")
    private long sosMaxQueueWaitMillis = 30000;
    private final ExecutorService generalDispatchExecutor = Executors.newFixedThreadPool(GENERAL_DISPATCH_POOL_SIZE);

    private static ScheduledThreadPoolExecutor createExpiryExecutor() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
        executor.setRemoveOnCancelPolicy(true);
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return executor;
    }

    @PreDestroy
    void shutdownDispatchExecutors() {
        shutdownExecutor(sosDispatchExecutor);
        shutdownExecutor(sosExpiryExecutor);
        shutdownExecutor(generalDispatchExecutor);
    }

    private void shutdownExecutor(ExecutorService executor) {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                cancelQueuedSosTasks(executor.shutdownNow());
            }
        } catch (InterruptedException e) {
            cancelQueuedSosTasks(executor.shutdownNow());
            Thread.currentThread().interrupt();
        }
    }

    private void cancelQueuedSosTasks(List<Runnable> tasks) {
        for (Runnable task : tasks) {
            if (task instanceof SosDeviceTask sosTask) sosTask.stopWaiting("cancelled");
        }
    }

    /**
     * 일반 알림. 알림을 저장하고 커밋 이후 비동기로 발송한다.
     * 발송 실패는 API 응답에 로그로만 남김.
     */
    @Transactional
    public NotificationPreparationResult createFormEvent(Event event) {
        NotificationPreparationResult result = prepareNotifications(event);
        List<NotificationDispatchTarget> targets = result.targets();
        if (result.notificationStatus() == NotificationPreparationResult.Status.NOT_DISPATCHED) return result;

        // 커밋 성공 이후에만 FCM 발송이 실행되도록 등록
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        dispatch(targets);
                    }
                }
        );
        return result;
    }

    /**
     * SOS 전용. 알림 저장까지만 하고 발송 대상을 돌려준다.
     * 호출부는 커밋 이후 {@link #dispatchSosAsync}로 비동기 발송을 시작한다.
     */
    @Transactional
    public List<NotificationDispatchTarget> prepareSosNotifications(Event event) {
        return prepareNotifications(event).targets();
    }

    @Transactional
    public NotificationPreparationResult prepareSosNotificationResult(Event event) {
        return prepareNotifications(event);
    }

    /**
     * SOS 알림 발송을 시작하고 즉시 반환한다. 수신자별 결과는 비동기로 집계해
     * 로그와 {@code sos_dispatch_total} 메트릭에 기록한다.
     */
    public void dispatchSosAsync(List<NotificationDispatchTarget> targets) {
        if (targets.isEmpty()) {
            // 가족이나 자녀가 등록되지 않아 SOS를 알릴 대상 자체가 없는 경우.
            countSosDispatch("no_receiver");
            log.error("SOS 수신 대상이 없어 알림을 발송하지 못했습니다.");
            return;
        }

        List<CompletableFuture<Boolean>> futures = dispatchSosInParallel(targets);
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .whenComplete((ignored, failure) -> recordSosDispatchResult(targets.size(), futures, failure));
    }

    private void recordSosDispatchResult(
            int receiverCount,
            List<CompletableFuture<Boolean>> futures,
            Throwable failure
    ) {
        if (failure != null) {
            countSosDispatch("undelivered");
            log.error("SOS 알림 비동기 결과 집계 중 예외가 발생했습니다. receiverCount={}", receiverCount, failure);
            return;
        }

        int notifiedCount = (int) futures.stream()
                .filter(future -> Boolean.TRUE.equals(future.getNow(false)))
                .count();
        NotificationDispatchResult result = new NotificationDispatchResult(receiverCount, notifiedCount);

        if (result.notifiedCount() == 0) {
            countSosDispatch("undelivered");
            log.error("SOS 알림을 아무에게도 발송하지 못했습니다. receiverCount={}", result.receiverCount());
        } else if (!result.isFullyDelivered()) {
            countSosDispatch("partial");
            log.warn("SOS 알림 일부만 발송되었습니다. notified={}/{}",
                    result.notifiedCount(), result.receiverCount());
        } else {
            countSosDispatch("delivered");
        }

    }

    /**
     * 알림을 저장하고, 커밋 이후 발송에 필요한 정보를 추출한다.
     */
    private NotificationPreparationResult prepareNotifications(Event event) {
        User sender = event.getTriggeredUser();
        Senior senior = event.getSenior();
        if (senior == null) {
            log.warn("이벤트에 연결된 시니어가 없어 알림을 발송하지 않습니다. eventType={}, senderId={}",
                    event.getEventType(), sender.getUsersId());
            return notDispatched(event, "SENIOR_NOT_LINKED");
        }
        if (senior.getFamily() == null) {
            log.warn("시니어에 연결된 가족이 없어 알림을 발송하지 않습니다. eventType={}, seniorId={}, senderId={}",
                    event.getEventType(), senior.getSeniorId(), sender.getUsersId());
            return notDispatched(event, "FAMILY_NOT_LINKED");
        }

        List<FamilyMember> receiverMembers = familyMemberRepository
                .findAllBySeniorIdAndUserRole(senior.getSeniorId(), Role.CHILD)
                .stream()
                .collect(Collectors.collectingAndThen(
                        Collectors.toMap(
                                member -> member.getUser().getUsersId(),
                                member -> member,
                                (first, ignored) -> first,
                                java.util.LinkedHashMap::new
                        ),
                        membersByUserId -> List.copyOf(membersByUserId.values())
                ));
        if (receiverMembers.isEmpty()) {
            log.warn("수신 가능한 자녀가 없어 알림 대상이 없습니다. eventType={}, senderId={}",
                    event.getEventType(), sender.getUsersId());
            return notDispatched(event, "NO_CHILD_RECEIVER");
        }

        NotificationType type = resolveType(event.getEventType());

        if (type == NotificationType.OUTING_RETURN && !hasRegisteredHomeLocation(senior)) {
            return notDispatched(event, "HOME_LOCATION_NOT_REGISTERED");
        }

        List<User> receivers = findEnabledReceivers(receiverMembers, type);
        if (receivers.isEmpty()) {
            return notDispatched(event, "SETTING_DISABLED");
        }

        String title = resolveTitle(event.getEventType());
        String body = resolveBody(event);
        List<Notification> notifications = receivers.stream()
                .map(receiver -> Notification.builder()
                        .event(event)
                        .sendUser(sender)
                        .receiverUser(receiver)
                        .notificationType(type)
                        .title(title)
                        .body(body)
                        .linkUrl(event.getLinkUrl())
                        .isRead(false)
                        .build())
                .toList();
        notificationRepository.saveAll(notifications); // 레포 저장
        notificationHomeWebSocketService.notifyCreated(notifications);

        //수신자들의 기기 토큰을 미리 한 번에 조회
        Map<Long, List<String>> deviceTokensByUserId = deviceRepository.findAllByUserIn(receivers).stream()
                .filter(device -> device.getDeviceToken() != null && !device.getDeviceToken().isBlank())
                .collect(Collectors.groupingBy(
                        device -> device.getUser().getUsersId(),
                        Collectors.mapping(Device::getDeviceToken, Collectors.toList())
                ));

        List<NotificationDispatchTarget> targets = notifications.stream()
                .map(notification -> {
                    Long receiverId = notification.getReceiverUser().getUsersId();
                    return new NotificationDispatchTarget(
                            receiverId,
                            notification.getTitle(),
                            notification.getBody(),
                            event.getEventId(),
                            senior.getSeniorId(),
                            deviceTokensByUserId.getOrDefault(receiverId, List.of())
                    );
                })
                .toList();
        for (NotificationDispatchTarget target : targets) {
            if (target.deviceTokens().isEmpty()) {
                log.warn("알림 발송 건너뜀. reason=NO_DEVICE_TOKEN, eventId={}, seniorId={}, receiverId={}",
                        target.eventId(), target.seniorId(), target.receiverId());
                meterRegistry.counter("notification_dispatch_skipped_total", TAG_RESULT, "NO_DEVICE_TOKEN").increment();
            }
        }
        return NotificationPreparationResult.prepared(targets);
    }

    private NotificationPreparationResult notDispatched(Event event, String reason) {
        log.warn("알림 발송 건너뜀. reason={}, eventId={}, seniorId={}, senderId={}", reason,
                event.getEventId(), event.getSenior() == null ? null : event.getSenior().getSeniorId(),
                event.getTriggeredUser().getUsersId());
        meterRegistry.counter("notification_dispatch_skipped_total", TAG_RESULT, reason).increment();
        return NotificationPreparationResult.notDispatched(reason);
    }

    /**
     * 수신자별로 등록된 모든 기기에 발송한다. afterCommit 콜백에서 호출되므로 요청 스레드를
     * 블로킹하지 않도록 각 발송을 generalDispatchExecutor에 위임하고 결과를 기다리지 않는다.
     */
    private void dispatch(List<NotificationDispatchTarget> targets) {
        for (NotificationDispatchTarget target : targets) {
            generalDispatchExecutor.execute(() -> sendToAnyDevice(target));
        }
    }

    // 기기별 발송은 전용 풀에 위임하고, 호출자는 결과를 기다리지 않는다.
    private List<CompletableFuture<Boolean>> dispatchSosInParallel(List<NotificationDispatchTarget> targets) {
        return targets.stream()
                .map(this::dispatchSosToDevices)
                .toList();
    }

    private CompletableFuture<Boolean> dispatchSosToDevices(NotificationDispatchTarget target) {
        if (target.deviceTokens().isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }

        CompletableFuture<Boolean> receiverResult = new CompletableFuture<>();
        AtomicInteger remainingDevices = new AtomicInteger(target.deviceTokens().size());
        for (String deviceToken : target.deviceTokens()) {
            SosDeviceTask task = new SosDeviceTask(target, deviceToken);
            task.result.whenComplete((sent, failure) -> {
                if (Boolean.TRUE.equals(sent)) receiverResult.complete(true);
                if (remainingDevices.decrementAndGet() == 0) receiverResult.complete(false);
            });
            try {
                sosDispatchExecutor.execute(task);
                task.armExpiry();
            } catch (RejectedExecutionException e) {
                task.stopWaiting("rejected");
            }
        }
        return receiverResult;
    }

    /** 대기 만료와 실행 시작 중 하나만 선점한다. 실행 중인 FCM 호출은 실제 결과를 집계한다. */
    private final class SosDeviceTask implements Runnable {
        private final NotificationDispatchTarget target;
        private final String token;
        private final long deadline = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(Math.max(0, sosMaxQueueWaitMillis));
        private final AtomicBoolean claimed = new AtomicBoolean();
        private final CompletableFuture<Boolean> result = new CompletableFuture<>();
        private volatile ScheduledFuture<?> expiry;

        private SosDeviceTask(NotificationDispatchTarget target, String token) {
            this.target = target;
            this.token = token;
        }

        private void armExpiry() {
            if (claimed.get()) return;
            expiry = sosExpiryExecutor.schedule(() -> stopWaiting("expired"),
                    Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            // 실행 시작이 타이머 등록보다 빨랐던 경우에도 타이머를 제거한다.
            if (claimed.get()) expiry.cancel(false);
        }

        @Override
        public void run() {
            if (System.nanoTime() - deadline >= 0) {
                stopWaiting("expired");
                return;
            }
            if (!claimed.compareAndSet(false, true)) return;
            cancelExpiry();
            result.complete(sendToDevice(target, token, true));
        }

        private void stopWaiting(String reason) {
            if (!claimed.compareAndSet(false, true)) return;
            sosDispatchExecutor.remove(this);
            cancelExpiry();
            meterRegistry.counter("sos_device_dispatch_total", TAG_RESULT, reason).increment();
            log.error("SOS 발송 대기 작업 종료. result={}, eventId={}, receiverId={}",
                    reason, target.eventId(), target.receiverId());
            result.complete(false);
        }

        private void cancelExpiry() {
            ScheduledFuture<?> timer = expiry;
            if (timer != null) timer.cancel(false);
        }
    }

    private boolean sendToAnyDevice(NotificationDispatchTarget target) {
        boolean delivered = false;
        for (String deviceToken : target.deviceTokens()) {
            boolean sent = sendToDevice(target, deviceToken);
            delivered = delivered || sent;
        }
        return delivered;
    }

    private boolean sendToDevice(NotificationDispatchTarget target, String deviceToken) {
        return sendToDevice(target, deviceToken, false);
    }

    private boolean sendToDevice(NotificationDispatchTarget target, String deviceToken, boolean highPriority) {
        try {
            log.debug("FCM 발송 요청. eventId={}, seniorId={}, receiverId={}",
                    target.eventId(), target.seniorId(), target.receiverId());
            boolean sent;
            if (target.seniorId() != null) {
                sent = highPriority
                        ? fcmSender.sendHighPriority(deviceToken, target.title(), target.body(), target.eventId(), target.seniorId())
                        : fcmSender.send(deviceToken, target.title(), target.body(), target.eventId(), target.seniorId());
            } else if (highPriority) {
                sent = fcmSender.sendHighPriority(deviceToken, target.title(), target.body(), target.eventId());
            } else {
                sent = fcmSender.send(deviceToken, target.title(), target.body(), target.eventId());
            }
            if (!sent) {
                log.warn("FCM 미발송. eventId={}, seniorId={}, receiverId={}",
                        target.eventId(), target.seniorId(), target.receiverId());
            }
            return sent;
        } catch (Exception e) {
            log.warn("FCM 발송 처리 중 예외. eventId={}, seniorId={}, receiverId={}",
                    target.eventId(), target.seniorId(), target.receiverId(), e);
            return false;
        }
    }

    private void countSosDispatch(String result) {
        meterRegistry.counter(SOS_DISPATCH_METRIC, TAG_RESULT, result).increment();
    }

    private List<User> findEnabledReceivers(List<FamilyMember> members, NotificationType type) {
        if (type == NotificationType.SOS) {
            return members.stream().map(FamilyMember::getUser).toList();
        }
        Map<Long, NotificationSetting> settingsByMemberId = notificationSettingRepository
                .findAllById(members.stream().map(FamilyMember::getId).toList())
                .stream()
                .collect(Collectors.toMap(NotificationSetting::getFamilyMemberId, setting -> setting));
        return members.stream()
                .filter(member -> isEnabled(settingsByMemberId.get(member.getId()), type))
                .map(FamilyMember::getUser)
                .toList();
    }

    private boolean isEnabled(NotificationSetting setting, NotificationType type) {
        if (setting == null) {
            return true;
        }
        return switch (type) {
            case SOS -> true;
            case INACTIVITY -> setting.getInactivityEnabled();
            case RISK_LINK -> setting.getRiskLinkEnabled();
            case OUTING_RETURN -> setting.getOutingReturnEnabled();
            default -> throw new BusinessException(ErrorCode.FORBIDDEN);
        };
    }

    private NotificationType resolveType(EventType eventType) {
        return switch (eventType) {
            case SOS -> NotificationType.SOS;
            case INACTIVITY -> NotificationType.INACTIVITY;
            case RISK_LINK -> NotificationType.RISK_LINK;
            case OUTING_RETURN -> NotificationType.OUTING_RETURN;
        };
    }

    private String resolveTitle(EventType eventType) {
        return switch (eventType) {
            case SOS -> "SOS 알림";
            case INACTIVITY -> "무활동 감지 알림";
            case RISK_LINK -> "위험사이트 접속 알림";
            case OUTING_RETURN -> "외출·귀가 알림";
        };
    }

    private String resolveBody(Event event) {
        return switch (event.getEventType()) {
            case SOS -> "도움이 필요해요";
            case INACTIVITY -> resolveInactivityMessage(event.getLastSeenAt(), event.getCreatedAt());
            case RISK_LINK -> "위험링크 감지됨";
            case OUTING_RETURN -> OutingReturnMessage.resolve(
                    event.getPhase(), event.getDetectionType());
        };
    }

    // "4시간 미사용 감지됨" — 마지막 활동 시각부터 감지 시각까지 경과 시간
    private String resolveInactivityMessage(LocalDateTime lastSeenAt, LocalDateTime detectedAt) {
        if (lastSeenAt == null || detectedAt == null) {
            return "무활동 감지됨";
        }
        long hours = Duration.between(lastSeenAt, detectedAt).toHours();
        return hours + "시간 미사용 감지됨";
    }

    // 백필 대응 메소드 (기존 세팅 없을 경우 즉시 생성)
    private NotificationSetting createDefaultSettingInternal(FamilyMember familyMember){
        try{
            NotificationSetting setting = NotificationSetting.builder()
                    .familyMember(familyMember)
                    .build();
            // save()는 INSERT를 즉시 실행하지 않고 다음 쿼리의 자동 flush 시점까지 미룰 수 있다.
            // 그러면 DB 제약조건 위반(예: 스키마 드리프트로 남은 컬럼의 NOT NULL)이 이 메서드 밖,
            // 즉 이 catch가 못 잡는 시점에 터진다. saveAndFlush로 즉시 실행시켜 여기서 확실히 잡는다.
            return notificationSettingRepository.saveAndFlush(setting);
        } catch(DataIntegrityViolationException e){
            return notificationSettingRepository.findById(familyMember.getId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOTIFICATION_NOT_FOUND));
        }
    }
    //알람 탭 홈화면 조회
    @Transactional
    public NotificationHomeListResponse getHomeSettings(Long userId, Long seniorId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        Senior senior = findSenior(seniorId);
        FamilyMember member = resolveManagedFamilyMember(user, senior);
        NotificationSetting setting = notificationSettingRepository.findById(member.getId())
                .orElseGet(() -> createDefaultSettingInternal(member));

        // 타입별로 따로 조회하지 않고 한 번에 가져와서 자바에서 타입별 최신 1건만 뽑는다.
        // ORDER BY createdAt DESC라 각 타입에서 먼저 만나는 게 최신이다.
        LocalDateTime threshold = LocalDateTime.now().minusDays(2);
        Map<NotificationType, Notification> latestByType = notificationRepository
                .findLatestUnreadByTypes(userId, seniorId, HOME_NOTIFICATION_TYPES, threshold)
                .stream()
                .collect(Collectors.toMap(
                        Notification::getNotificationType,
                        notification -> notification,
                        (first, second) -> first
                ));

        List<NotificationHomeResponse> items = List.of(
                NotificationHomeResponse.of(NotificationType.SOS, true, latestByType.get(NotificationType.SOS)), // SOS 알림은 필수 알림이라 항상 on으로 표시
                NotificationHomeResponse.of(NotificationType.INACTIVITY, setting.getInactivityEnabled(), latestByType.get(NotificationType.INACTIVITY)),
                NotificationHomeResponse.of(NotificationType.RISK_LINK, setting.getRiskLinkEnabled(), latestByType.get(NotificationType.RISK_LINK)),
                NotificationHomeResponse.of(NotificationType.OUTING_RETURN,
                        setting.getOutingReturnEnabled() && hasRegisteredHomeLocation(senior),
                        latestByType.get(NotificationType.OUTING_RETURN))
        );
        return NotificationHomeListResponse.of(items);
    }


    // 알람 토글 설정
    @Transactional
    public NotificationSettingResponse updateSetting(
            Long userId,
            Long seniorId,
            NotificationSettingType type,
            Boolean enabled
    ){
        if(enabled == null){
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        Senior senior = findSenior(seniorId);
        FamilyMember member = resolveManagedFamilyMember(user, senior);
        if (type == NotificationSettingType.OUTING_RETURN && Boolean.TRUE.equals(enabled)) {
            validateLocationInfoConsent(senior);
            if (!hasRegisteredHomeLocation(senior)) {
                throw new BusinessException(ErrorCode.SENIOR_HOME_LOCATION_NOT_FOUND);
            }
        }
        NotificationSetting setting = notificationSettingRepository.findById(member.getId())
                .orElseGet(() -> createDefaultSettingInternal(member));

        switch (type) {
            case INACTIVITY -> setting.updateInactivityEnabled(enabled);
            case RISK_LINK -> setting.updateRiskLinkEnabled(enabled);
            case OUTING_RETURN -> setting.updateOutingReturnEnabled(enabled);
        }

        return NotificationSettingResponse.from(type, enabled);
    }

    private boolean hasRegisteredHomeLocation(Senior senior) {
        return senior.getLatitude() != null && senior.getLongitude() != null;
    }

    private void validateLocationInfoConsent(Senior senior) {
        User parentUser = senior.getParentUser();
        if (parentUser == null) {
            return;
        }

        if (parentUser.getUsersId() != null) {
            parentUser = userRepository.findById(parentUser.getUsersId()).orElse(parentUser);
        }

        if (Boolean.FALSE.equals(parentUser.getLocationInfoAgreed())) {
            throw new BusinessException(ErrorCode.LOCATION_INFO_CONSENT_REQUIRED);
        }
    }

    // 자녀가 부모님 기기의 온/오프라인 상태만 조회. 기기 중 하나라도 온라인이면 온라인으로 본다.
    @Transactional(readOnly = true)
    public ParentDeviceStatusResponse getParentDeviceStatus(Long childUserId, Long seniorId) {
        User child = userRepository.findById(childUserId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        Senior senior = resolveManagedSenior(child, seniorId);
        User parent = senior.getParentUser();
        boolean online = parent != null
                && isAnyDeviceOnline(findParentDeviceStatuses(List.of(parent)));

        return ParentDeviceStatusResponse.builder()
                .online(online)
                .build();
    }

    private FamilyMember resolveManagedFamilyMember(User user, Senior senior) {
        if (senior.getFamily() == null) {
            throw new BusinessException(ErrorCode.SENIOR_MANAGEMENT_ACCESS_DENIED);
        }
        return familyMemberRepository.findByUserAndFamily(user, senior.getFamily())
                .orElseThrow(() -> new BusinessException(ErrorCode.SENIOR_MANAGEMENT_ACCESS_DENIED));
    }

    private Senior findSenior(Long seniorId) {
        return seniorRepository.findById(seniorId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SENIOR_NOT_FOUND));
    }

    private Senior resolveManagedSenior(User user, Long seniorId) {
        Senior senior = findSenior(seniorId);

        if (senior.getFamily() == null || !isMemberOfFamily(user, senior.getFamily())) {
            throw new BusinessException(ErrorCode.SENIOR_MANAGEMENT_ACCESS_DENIED);
        }

        return senior;
    }

    private boolean isMemberOfFamily(User user, Family family) {
        return familyMemberRepository.existsByUserAndFamily(user, family);
    }

    private List<DeviceStatus> findParentDeviceStatuses(List<User> parents) {
        if (parents == null || parents.isEmpty()) {
            return List.of();
        }
        return deviceRepository.findAllByUserIn(parents).stream()
                .map(Device::getConnectionStatus)
                .toList();
    }

    private boolean isAnyDeviceOnline(List<DeviceStatus> statuses) {
        return statuses.stream().anyMatch(status -> status == DeviceStatus.ONLINE);
    }

    @Transactional(readOnly = true)
    public NotificationListResponse getNotificationList(
            Long userId, Long seniorId, NotificationType type, Long cursor, int size) {
        if (size < 1 || size > 50) {throw new BusinessException(ErrorCode.NOTIFICATION_SIZE_OUT_OF_RANGE);}
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        resolveManagedSenior(user, seniorId);
        LocalDateTime thirtyDaysLimit = LocalDateTime.now().minusDays(30);
        List<Notification> notifications = notificationRepository
                .findByTypeWithCursor(
                        userId, seniorId, type, thirtyDaysLimit, cursor, PageRequest.of(0, size + 1));
        boolean hasNext = notifications.size() > size;
        List<Notification> pageItems = hasNext ? notifications.subList(0, size) : notifications;
        Long nextCursor = hasNext ? pageItems.get(pageItems.size() - 1).getNotificationId() : null;
        // 첫 페이지에서만 전체 개수를 센다. 다음 페이지("더보기")마다 다시 세는 건 낭비라,
        // 프론트가 첫 응답에서 받은 값을 그대로 들고 있는다는 전제로 이후 페이지는 null을 내려준다.
        Long totalCount = cursor == null
                ? notificationRepository.countByTypeWithin30Days(userId, seniorId, type, thirtyDaysLimit)
                : null;

        List<NotificationListResponse.NotificationItem> items = pageItems.stream()
                .map(n -> NotificationListResponse.NotificationItem.builder()
                        .notificationId(n.getNotificationId())
                        .eventId(n.getEvent().getEventId())
                        .title(n.getTitle())
                        .summary(n.getBody())
                        .occurredAt(n.getCreatedAt())
                        .isRead(n.getIsRead())
                        .build())
                .toList();

        return NotificationListResponse.builder()
                .totalCount(totalCount)
                .items(items)
                .nextCursor(nextCursor)
                .build();

    }

    // 알림 읽음 처리
    @Transactional
    public void markAsRead(Long userId, Long notificationId) {
        Notification notification = findOwnedNotification(userId, notificationId);

        if (Boolean.TRUE.equals(notification.getIsRead())) {
            return;
        }
        notification.markAsRead();
    }

    // 알림 삭제
    @Transactional
    public void deleteNotification(Long userId, Long notificationId) {
        Notification notification = findOwnedNotification(userId, notificationId);
        notificationRepository.delete(notification);
    }

    // 본인이 받은 알림인지 검증 후 반환 (아니면 404/403)
    private Notification findOwnedNotification(Long userId, Long notificationId) {
        Notification notification = notificationRepository.findById(notificationId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOTIFICATION_NOT_FOUND));

        if (!notification.getReceiverUser().getUsersId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOTIFICATION_ACCESS_DENIED);
        }
        return notification;
    }

    // 생성된지 30일 지난 알림 일괄 삭제
    @Transactional
    public void deleteOldNotifications() {
        LocalDateTime threshold = LocalDateTime.now().minusDays(30);
        int deletedCount = notificationRepository.deleteAllByCreatedAtBefore(threshold);
        log.info("[알림 정리 배치] 30일 경과 알림 {}건 삭제", deletedCount);
    }
}
