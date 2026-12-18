package com.example.senioron.domain.medication.service;

import com.example.senioron.domain.home.service.HomeWebSocketService;
import com.example.senioron.domain.medication.dto.response.MedicationCheckResponse;
import com.example.senioron.domain.medication.dto.response.MedicationMonthlyScheduleResponse;
import com.example.senioron.domain.medication.dto.response.MedicationScheduleResponse;
import com.example.senioron.domain.medication.dto.response.MedicationScheduleStatus;
import com.example.senioron.domain.medication.entity.Medication;
import com.example.senioron.domain.medication.entity.MedicationLog;
import com.example.senioron.domain.medication.entity.MedicationRepeatType;
import com.example.senioron.domain.medication.event.MedicationCheckedEvent;
import com.example.senioron.domain.medication.repository.MedicationLogRepository;
import com.example.senioron.domain.medication.repository.MedicationRepository;
import com.example.senioron.domain.medication.support.MedicationFamilyAuthorization;
import com.example.senioron.domain.medication.support.MedicationWeekdayUtils;
import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.senior.support.SeniorHealthInfoConsentValidator;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import jakarta.persistence.EntityManager;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MedicationLogService {

    private static final ZoneId KOREA_ZONE_ID =
            ZoneId.of("Asia/Seoul");

    private static final long MISSED_STATUS_DELAY_MINUTES =
            1L;

    private static final long MEDICATION_CHECK_WINDOW_MINUTES =
            120L;

    private static final int ROLLING_WINDOW_DAYS =
            30;

    private final MedicationLogRepository medicationLogRepository;
    private final MedicationRepository medicationRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final MedicationFamilyAuthorization medicationFamilyAuthorization;
    private final SeniorHealthInfoConsentValidator seniorHealthInfoConsentValidator;
    private final HomeWebSocketService homeWebSocketService;
    private final MedicationWebSocketService medicationWebSocketService;
    private final EntityManager entityManager;

    public List<MedicationScheduleResponse> getOwnDailyMedicationSchedules(
            Long requesterUserId,
            LocalDate date
    ) {
        User parentUser =
                medicationFamilyAuthorization
                        .getUserOrThrow(
                                requesterUserId
                        );

        if (parentUser.getRole() != Role.PARENT) {
            throw new BusinessException(
                    ErrorCode.FORBIDDEN
            );
        }

        seniorHealthInfoConsentValidator.validate(parentUser);

        return getDailyMedicationSchedules(
                parentUser,
                date
        );
    }

    public List<MedicationScheduleResponse> getParentDailyMedicationSchedules(
            Long requesterUserId,
            Long seniorId,
            LocalDate date
    ) {
        User requester =
                medicationFamilyAuthorization
                        .getUserOrThrow(
                                requesterUserId
                        );

        medicationFamilyAuthorization
                .validateChild(
                        requester
                );

        User parentUser =
                getSameFamilyParentBySeniorIdOrThrow(
                        requester,
                        seniorId
                );

        seniorHealthInfoConsentValidator.validate(parentUser);

        return getDailyMedicationSchedules(
                parentUser,
                date
        );
    }

    @Transactional
    public MedicationMonthlyScheduleResponse getParentMonthlyMedicationSchedules(
            Long requesterUserId,
            Long seniorId,
            Integer year,
            Integer month
    ) {
        User requester =
                medicationFamilyAuthorization
                        .getUserOrThrow(
                                requesterUserId
                        );

        medicationFamilyAuthorization
                .validateChild(
                        requester
                );

        User parentUser =
                getSameFamilyParentBySeniorIdOrThrow(
                        requester,
                        seniorId
                );

        // 월간 조회 중 누락된 복약 로그를 생성하므로, 건강정보 쓰기 락이 필요하다.
        parentUser = seniorHealthInfoConsentValidator.lockAndValidateForWrite(
                parentUser.getUsersId()
        );

        return getMonthlyMedicationSchedules(
                parentUser,
                year,
                month
        );
    }

    private User getSameFamilyParentBySeniorIdOrThrow(
            User requester,
            Long seniorId
    ) {
        Senior senior =
                entityManager.createQuery(
                                """
                                SELECT senior
                                FROM Senior senior
                                JOIN FETCH senior.family
                                LEFT JOIN FETCH senior.parentUser
                                WHERE senior.seniorId = :seniorId
                                """,
                                Senior.class
                        )
                        .setParameter(
                                "seniorId",
                                seniorId
                        )
                        .getResultStream()
                        .findFirst()
                        .orElseThrow(() ->
                                new BusinessException(
                                        ErrorCode.FAMILY_MEMBER_NOT_FOUND
                                )
                        );

        Long familyId =
                senior.getFamily()
                        .getFamilyId();

        Long sameFamilyCount =
                entityManager.createQuery(
                                """
                                SELECT COUNT(familyMember)
                                FROM FamilyMember familyMember
                                WHERE familyMember.user.usersId = :requesterUserId
                                AND familyMember.family.familyId = :familyId
                                """,
                                Long.class
                        )
                        .setParameter(
                                "requesterUserId",
                                requester.getUsersId()
                        )
                        .setParameter(
                                "familyId",
                                familyId
                        )
                        .getSingleResult();

        if (sameFamilyCount == 0) {
            throw new BusinessException(
                    ErrorCode.FAMILY_MEMBER_NOT_FOUND
            );
        }

        User parentUser =
                senior.getParentUser();

        if (parentUser == null
                || parentUser.getRole() != Role.PARENT) {
            throw new BusinessException(
                    ErrorCode.FAMILY_MEMBER_NOT_FOUND
            );
        }

        return parentUser;
    }

    private List<MedicationScheduleResponse> getDailyMedicationSchedules(
            User parentUser,
            LocalDate date
    ) {
        List<MedicationLog> schedules =
                medicationLogRepository
                        .findByUserUsersIdAndPlannedDateOrderByPlannedTimeAsc(
                                parentUser.getUsersId(),
                                date
                        );

        List<MedicationLog> uniqueSchedules =
                deduplicateMedicationLogs(
                        schedules
                );

        LocalDateTime now =
                LocalDateTime.now(
                        KOREA_ZONE_ID
                );

        return uniqueSchedules.stream()
                .map(medicationLog ->
                        MedicationScheduleResponse.builder()
                                .medicationLogId(
                                        medicationLog.getMedicationLogId()
                                )
                                .medicineName(
                                        medicationLog.getMedication()
                                                .getMedicineName()
                                )
                                .ingredientName(
                                        medicationLog.getMedication()
                                                .getIngredientName()
                                )
                                .plannedDate(
                                        medicationLog.getPlannedDate()
                                )
                                .plannedTime(
                                        medicationLog.getPlannedTime()
                                )
                                .takenTime(
                                        medicationLog.getTakenAt() != null
                                                ? medicationLog.getTakenAt()
                                                .toLocalTime()
                                                : null
                                )
                                .isTaken(
                                        medicationLog.getIsTaken()
                                )
                                .status(
                                        determineMedicationStatus(
                                                medicationLog,
                                                now
                                        )
                                )
                                .build()
                )
                .toList();
    }

    private MedicationMonthlyScheduleResponse getMonthlyMedicationSchedules(
            User parentUser,
            Integer year,
            Integer month
    ) {
        YearMonth yearMonth =
                createYearMonthOrThrow(
                        year,
                        month
                );

        LocalDate monthStartDate =
                yearMonth.atDay(1);

        LocalDate monthEndExclusiveDate =
                yearMonth.plusMonths(1)
                        .atDay(1);

        LocalDateTime monthStart =
                monthStartDate.atStartOfDay();

        LocalDateTime monthEndExclusive =
                monthEndExclusiveDate.atStartOfDay();

        List<Medication> medications =
                medicationRepository
                        .findEffectiveMedicationsForMonth(
                                parentUser,
                                monthStart,
                                monthEndExclusive,
                                monthStartDate,
                                monthEndExclusiveDate
                        );

        List<Medication> schedulableMedications =
                medications.stream()
                        .filter(
                                this::hasScheduleAnchorOrWarn
                        )
                        .toList();

        List<LocalDate> scheduledDates =
                monthStartDate
                        .datesUntil(
                                monthEndExclusiveDate
                        )
                        .filter(date ->
                                schedulableMedications.stream()
                                        .anyMatch(medication ->
                                                isScheduledForDate(
                                                        medication,
                                                        date
                                                )
                                        )
                        )
                        .toList();

        createMissingMedicationLogsForRange(
                parentUser,
                schedulableMedications,
                monthStartDate,
                monthEndExclusiveDate
        );

        return new MedicationMonthlyScheduleResponse(
                yearMonth.getYear(),
                yearMonth.getMonthValue(),
                scheduledDates
        );
    }

    private YearMonth createYearMonthOrThrow(
            Integer year,
            Integer month
    ) {
        if (year == null
                || month == null
                || year < 1
                || month < 1
                || month > 12) {
            throw new BusinessException(
                    ErrorCode.BAD_REQUEST
            );
        }

        try {
            return YearMonth.of(
                    year,
                    month
            );
        } catch (DateTimeException exception) {
            throw new BusinessException(
                    ErrorCode.BAD_REQUEST
            );
        }
    }

    @Transactional
    public MedicationCheckResponse checkNearestMedication(
            Long requesterUserId
    ) {
        User parentUser =
                medicationFamilyAuthorization
                        .getUserOrThrow(
                                requesterUserId
                        );

        if (parentUser.getRole() != Role.PARENT) {
            throw new BusinessException(
                    ErrorCode.FORBIDDEN
            );
        }

        parentUser = seniorHealthInfoConsentValidator.lockAndValidateForWrite(
                parentUser.getUsersId()
        );

        LocalDateTime now =
                LocalDateTime.now(
                        KOREA_ZONE_ID
                );

        LocalDate today =
                now.toLocalDate();

        List<MedicationLog> medicationLogs =
                medicationLogRepository
                        .findByUserUsersIdAndPlannedDateOrderByPlannedTimeAsc(
                                parentUser.getUsersId(),
                                today
                        );

        if (medicationLogs.isEmpty()) {
            createMissingMedicationLogs(
                    parentUser,
                    today
            );

            medicationLogs =
                    medicationLogRepository
                            .findByUserUsersIdAndPlannedDateOrderByPlannedTimeAsc(
                                    parentUser.getUsersId(),
                                    today
                            );
        }

        MedicationLog nearestMedicationLog =
                findNearestUntakenMedicationLog(
                        medicationLogs,
                        now
                )
                        .orElseThrow(() ->
                                new BusinessException(
                                        ErrorCode.MEDICATION_NOT_FOUND
                                )
                        );

        return markMedicationAsTaken(
                nearestMedicationLog,
                now
        );
    }

    @Transactional
    public MedicationCheckResponse checkMedication(
            Long medicationLogId,
            Long requesterUserId
    ) {
        User parentUser =
                medicationFamilyAuthorization
                        .getUserOrThrow(
                                requesterUserId
                        );

        if (parentUser.getRole() != Role.PARENT) {
            throw new BusinessException(
                    ErrorCode.FORBIDDEN
            );
        }

        parentUser = seniorHealthInfoConsentValidator.lockAndValidateForWrite(
                parentUser.getUsersId()
        );

        MedicationLog medicationLog =
                medicationLogRepository
                        .findDetailedById(
                                medicationLogId
                        )
                        .orElseThrow(() ->
                                new BusinessException(
                                        ErrorCode.MEDICATION_NOT_FOUND
                                )
                        );

        if (!Objects.equals(
                medicationLog.getUser()
                        .getUsersId(),
                parentUser.getUsersId()
        )) {
            throw new BusinessException(
                    ErrorCode.MEDICATION_NOT_FOUND
            );
        }

        LocalDateTime now =
                LocalDateTime.now(
                        KOREA_ZONE_ID
                );

        if (medicationLog
                .getPlannedDate()
                .isAfter(
                        now.toLocalDate()
                )) {
            throw new BusinessException(
                    ErrorCode.BAD_REQUEST
            );
        }

        if (!Boolean.TRUE.equals(
                medicationLog.getIsTaken()
        )) {
            validateMedicationCheckWindow(
                    medicationLog,
                    now
            );
        }

        return markMedicationAsTaken(
                medicationLog,
                now
        );
    }

    private Optional<MedicationLog> findNearestUntakenMedicationLog(
            List<MedicationLog> medicationLogs,
            LocalDateTime now
    ) {
        return deduplicateMedicationLogs(
                medicationLogs
        )
                .stream()
                .filter(medicationLog ->
                        !Boolean.TRUE.equals(
                                medicationLog.getIsTaken()
                        )
                )
                .filter(medicationLog -> {
                    LocalDateTime plannedAt =
                            LocalDateTime.of(
                                    medicationLog.getPlannedDate(),
                                    medicationLog.getPlannedTime()
                            );

                    return !plannedAt.isAfter(
                            now
                    );
                })
                .filter(medicationLog -> {
                    LocalDateTime checkDeadline =
                            LocalDateTime.of(
                                            medicationLog.getPlannedDate(),
                                            medicationLog.getPlannedTime()
                                    )
                                    .plusMinutes(
                                            MEDICATION_CHECK_WINDOW_MINUTES
                                    );

                    return !now.isAfter(
                            checkDeadline
                    );
                })
                .max(
                        Comparator
                                .comparing(
                                        MedicationLog::getPlannedTime
                                )
                                .thenComparing(
                                        MedicationLog::getMedicationLogId
                                )
                );
    }

    private void validateMedicationCheckWindow(
            MedicationLog medicationLog,
            LocalDateTime now
    ) {
        LocalDateTime plannedAt =
                LocalDateTime.of(
                        medicationLog.getPlannedDate(),
                        medicationLog.getPlannedTime()
                );

        LocalDateTime checkDeadline =
                plannedAt.plusMinutes(
                        MEDICATION_CHECK_WINDOW_MINUTES
                );

        if (now.isAfter(
                checkDeadline
        )) {
            throw new BusinessException(
                    ErrorCode.BAD_REQUEST
            );
        }
    }

    private MedicationCheckResponse markMedicationAsTaken(
            MedicationLog medicationLog,
            LocalDateTime takenAt
    ) {
        if (Boolean.TRUE.equals(
                medicationLog.getIsTaken()
        )) {
            return MedicationCheckResponse.from(
                    medicationLog
            );
        }

        Long userId =
                medicationLog.getUser()
                        .getUsersId();

        String userName =
                medicationLog.getUser()
                        .getName();

        Long medicationLogId =
                medicationLog.getMedicationLogId();

        String medicineName =
                medicationLog.getMedication()
                        .getMedicineName();

        int updatedRows =
                medicationLogRepository
                        .markAsTakenIfUntaken(
                                medicationLogId,
                                takenAt
                        );

        if (updatedRows > 0) {
            eventPublisher.publishEvent(
                    new MedicationCheckedEvent(
                            userId,
                            userName,
                            medicationLogId,
                            medicineName
                    )
            );

            homeWebSocketService
                    .notifyMedicationUpdated(
                            userId
                    );

            Long seniorId =
                    findSeniorIdByParentUserId(
                            userId
                    );

            if (seniorId != null) {
                medicationWebSocketService
                        .notifyMedicationUpdated(
                                seniorId
                        );
            } else {
                log.warn(
                        "복용 완료 WebSocket 대상 Senior를 찾을 수 없습니다. parentUserId: {}, medicationLogId: {}",
                        userId,
                        medicationLogId
                );
            }
        }

        MedicationLog updatedMedicationLog =
                medicationLogRepository
                        .findDetailedById(
                                medicationLogId
                        )
                        .orElseThrow(() ->
                                new BusinessException(
                                        ErrorCode.MEDICATION_NOT_FOUND
                                )
                        );

        return MedicationCheckResponse.from(
                updatedMedicationLog
        );
    }

    @Transactional
    public void createMedicationLogsForNextThirtyDays(
            Long parentUserId
    ) {
        User parentUser =
                medicationFamilyAuthorization
                        .getUserOrThrow(
                                parentUserId
                        );

        if (parentUser.getRole() != Role.PARENT) {
            throw new BusinessException(
                    ErrorCode.FORBIDDEN
            );
        }

        parentUser = seniorHealthInfoConsentValidator.lockAndValidateForWrite(
                parentUser.getUsersId()
        );

        LocalDate startDate =
                LocalDate.now(
                        KOREA_ZONE_ID
                );

        LocalDate endExclusiveDate =
                startDate.plusDays(
                        ROLLING_WINDOW_DAYS
                );

        createMedicationLogsForRange(
                parentUser,
                startDate,
                endExclusiveDate
        );

        log.info(
                "복약 로그 rolling window 생성 완료. parentUserId: {}, startDate: {}, endExclusiveDate: {}",
                parentUserId,
                startDate,
                endExclusiveDate
        );
    }

    @Transactional
    public void createMedicationLogsForNextThirtyDaysForAllMedicationOwners() {
        LocalDate startDate =
                LocalDate.now(
                        KOREA_ZONE_ID
                );

        LocalDate endExclusiveDate =
                startDate.plusDays(
                        ROLLING_WINDOW_DAYS
                );

        createMedicationLogsForAllMedicationOwnersInRange(
                startDate,
                endExclusiveDate
        );

        log.info(
                "전체 복약 로그 rolling window 생성 완료. startDate: {}, endExclusiveDate: {}",
                startDate,
                endExclusiveDate
        );
    }

    @Transactional
    public void createTodayMedicationLogsForParent(
            Long parentUserId
    ) {
        User parentUser =
                medicationFamilyAuthorization
                        .getUserOrThrow(
                                parentUserId
                        );

        if (parentUser.getRole() != Role.PARENT) {
            throw new BusinessException(
                    ErrorCode.FORBIDDEN
            );
        }

        parentUser = seniorHealthInfoConsentValidator.lockAndValidateForWrite(
                parentUser.getUsersId()
        );

        LocalDate today =
                LocalDate.now(
                        KOREA_ZONE_ID
                );

        createMedicationLogsForRange(
                parentUser,
                today,
                today.plusDays(1)
        );
    }

    @Transactional
    public void createTodayMedicationLogsForAllMedicationOwners() {
        LocalDate today =
                LocalDate.now(
                        KOREA_ZONE_ID
                );

        createMedicationLogsForAllMedicationOwnersInRange(
                today,
                today.plusDays(1)
        );

        log.info(
                "당일 복약 로그 자동 생성 완료. date: {}",
                today
        );
    }

    private void createMedicationLogsForAllMedicationOwnersInRange(
            LocalDate startDate,
            LocalDate endExclusiveDate
    ) {
        startDate
                .datesUntil(
                        endExclusiveDate
                )
                .forEach(
                        this::createMedicationLogsForAllMedicationOwnersOnDate
                );
    }

    private void createMedicationLogsForAllMedicationOwnersOnDate(
            LocalDate date
    ) {
        LocalDateTime dayStart =
                date.atStartOfDay();

        LocalDateTime dayEndExclusive =
                date.plusDays(1)
                        .atStartOfDay();

        List<Medication> medications =
                medicationRepository
                        .findAllEffectiveMedicationsForDate(
                                dayStart,
                                dayEndExclusive,
                                date
                        );

        Map<Long, List<Medication>> medicationsByParentId =
                medications.stream()
                        .filter(medication ->
                                medication.getUser() != null
                        )
                        .filter(medication ->
                                medication.getUser()
                                        .getRole()
                                        == Role.PARENT
                        )
                        .collect(
                                Collectors.groupingBy(
                                        medication ->
                                                medication.getUser()
                                                        .getUsersId(),
                                        LinkedHashMap::new,
                                        Collectors.toList()
                                )
                        );

        for (List<Medication> parentMedications :
                medicationsByParentId.values()) {

            if (parentMedications.isEmpty()) {
                continue;
            }

            User parentUser =
                    parentMedications.get(0)
                            .getUser();

            Optional<User> lockedParentUser = seniorHealthInfoConsentValidator
                    .findHealthInfoConsentingUserForWrite(parentUser.getUsersId());
            if (lockedParentUser.isEmpty()) {
                log.info(
                        "건강정보 동의가 없어 복약 로그 생성을 건너뜁니다. parentUserId={}",
                        parentUser.getUsersId()
                );
                continue;
            }

            List<Medication> schedulableMedications =
                    parentMedications.stream()
                            .filter(
                                    this::hasScheduleAnchorOrWarn
                            )
                            .toList();

            createMissingMedicationLogsForRange(
                    lockedParentUser.get(),
                    schedulableMedications,
                    date,
                    date.plusDays(1)
            );
        }
    }

    private void createMedicationLogsForRange(
            User parentUser,
            LocalDate startDate,
            LocalDate endExclusiveDate
    ) {
        if (!startDate.isBefore(
                endExclusiveDate
        )) {
            return;
        }

        LocalDateTime rangeStart =
                startDate.atStartOfDay();

        LocalDateTime rangeEndExclusive =
                endExclusiveDate.atStartOfDay();

        List<Medication> medications =
                medicationRepository
                        .findEffectiveMedicationsForRange(
                                parentUser,
                                rangeStart,
                                rangeEndExclusive,
                                startDate,
                                endExclusiveDate
                        );

        List<Medication> schedulableMedications =
                medications.stream()
                        .filter(
                                this::hasScheduleAnchorOrWarn
                        )
                        .toList();

        createMissingMedicationLogsForRange(
                parentUser,
                schedulableMedications,
                startDate,
                endExclusiveDate
        );
    }

    private void createMissingMedicationLogsForRange(
            User parentUser,
            List<Medication> schedulableMedications,
            LocalDate startDate,
            LocalDate endExclusiveDate
    ) {
        if (!startDate.isBefore(
                endExclusiveDate
        )) {
            return;
        }

        if (schedulableMedications.isEmpty()) {
            return;
        }

        List<MedicationLog> existingMedicationLogs =
                medicationLogRepository
                        .findByUserIdAndPlannedDateRange(
                                parentUser.getUsersId(),
                                startDate,
                                endExclusiveDate
                        );

        Set<String> loggedScheduleKeys =
                existingMedicationLogs.stream()
                        .map(medicationLog ->
                                createScheduleKey(
                                        medicationLog.getMedication(),
                                        medicationLog.getPlannedDate()
                                )
                        )
                        .collect(
                                Collectors.toCollection(
                                        HashSet::new
                                )
                        );

        List<MedicationLog> newMedicationLogs =
                startDate
                        .datesUntil(
                                endExclusiveDate
                        )
                        .flatMap(date ->
                                schedulableMedications.stream()
                                        .filter(medication ->
                                                isScheduledForDate(
                                                        medication,
                                                        date
                                                )
                                        )
                                        .filter(medication ->
                                                loggedScheduleKeys.add(
                                                        createScheduleKey(
                                                                medication,
                                                                date
                                                        )
                                                )
                                        )
                                        .map(medication ->
                                                MedicationLog.builder()
                                                        .user(
                                                                parentUser
                                                        )
                                                        .medication(
                                                                medication
                                                        )
                                                        .plannedDate(
                                                                date
                                                        )
                                                        .plannedTime(
                                                                medication
                                                                        .getMedicineTime()
                                                        )
                                                        .isTaken(
                                                                false
                                                        )
                                                        .build()
                                        )
                        )
                        .toList();

        if (!newMedicationLogs.isEmpty()) {
            medicationLogRepository.saveAll(
                    newMedicationLogs
            );

            log.info(
                    "복약 로그 범위 생성 완료. parentUserId: {}, startDate: {}, endExclusiveDate: {}, count: {}",
                    parentUser.getUsersId(),
                    startDate,
                    endExclusiveDate,
                    newMedicationLogs.size()
            );
        }
    }

    private void createMissingMedicationLogs(
            User parentUser,
            LocalDate date
    ) {
        createMedicationLogsForRange(
                parentUser,
                date,
                date.plusDays(1)
        );
    }

    private boolean hasScheduleAnchorOrWarn(
            Medication medication
    ) {
        if (medication.getScheduleStartDate() != null
                || medication.getEffectiveFrom() != null) {
            return true;
        }

        Long userId =
                medication.getUser() == null
                        ? null
                        : medication.getUser()
                        .getUsersId();

        log.warn(
                "복약 스케줄 기준일 누락으로 로그 생성을 건너뜁니다. medicationId: {}, medicationGroupId: {}, userId: {}",
                medication.getMedication_id(),
                medication.getMedicationGroupId(),
                userId
        );

        return false;
    }

    private List<MedicationLog> deduplicateMedicationLogs(
            List<MedicationLog> medicationLogs
    ) {
        Map<String, MedicationLog> uniqueMedicationLogs =
                new LinkedHashMap<>();

        for (MedicationLog medicationLog :
                medicationLogs) {

            String scheduleKey =
                    createScheduleKey(
                            medicationLog.getMedication(),
                            medicationLog.getPlannedDate()
                    );

            uniqueMedicationLogs.merge(
                    scheduleKey,
                    medicationLog,
                    this::selectPreferredMedicationLog
            );
        }

        return uniqueMedicationLogs.values()
                .stream()
                .sorted(
                        Comparator
                                .comparing(
                                        MedicationLog::getPlannedTime
                                )
                                .thenComparing(
                                        MedicationLog::getMedicationLogId
                                )
                )
                .toList();
    }

    private MedicationLog selectPreferredMedicationLog(
            MedicationLog existingMedicationLog,
            MedicationLog candidateMedicationLog
    ) {
        boolean existingTaken =
                Boolean.TRUE.equals(
                        existingMedicationLog.getIsTaken()
                );

        boolean candidateTaken =
                Boolean.TRUE.equals(
                        candidateMedicationLog.getIsTaken()
                );

        if (candidateTaken && !existingTaken) {
            return candidateMedicationLog;
        }

        if (existingTaken && !candidateTaken) {
            return existingMedicationLog;
        }

        Long existingId =
                existingMedicationLog.getMedicationLogId();

        Long candidateId =
                candidateMedicationLog.getMedicationLogId();

        if (existingId == null) {
            return candidateMedicationLog;
        }

        if (candidateId == null) {
            return existingMedicationLog;
        }

        return candidateId < existingId
                ? candidateMedicationLog
                : existingMedicationLog;
    }

    private String createScheduleKey(
            Medication medication,
            LocalDate plannedDate
    ) {
        String medicationIdentifier;

        if (medication.getMedicationGroupId() != null
                && !medication.getMedicationGroupId()
                .isBlank()) {

            medicationIdentifier =
                    medication.getMedicationGroupId();

        } else {
            medicationIdentifier =
                    String.valueOf(
                            medication.getMedication_id()
                    );
        }

        return medicationIdentifier
                + "|"
                + plannedDate
                + "|"
                + medication.getMedicineTime();
    }

    private Long findSeniorIdByParentUserId(
            Long parentUserId
    ) {
        return entityManager.createQuery(
                        """
                        SELECT senior.seniorId
                        FROM Senior senior
                        WHERE senior.parentUser IS NOT NULL
                          AND senior.parentUser.usersId = :parentUserId
                        """,
                        Long.class
                )
                .setParameter(
                        "parentUserId",
                        parentUserId
                )
                .getResultStream()
                .findFirst()
                .orElse(null);
    }

    private MedicationScheduleStatus determineMedicationStatus(
            MedicationLog medicationLog,
            LocalDateTime now
    ) {
        if (Boolean.TRUE.equals(
                medicationLog.getIsTaken()
        )) {
            return MedicationScheduleStatus.TAKEN;
        }

        LocalDateTime missedAt =
                LocalDateTime.of(
                                medicationLog.getPlannedDate(),
                                medicationLog.getPlannedTime()
                        )
                        .plusMinutes(
                                MISSED_STATUS_DELAY_MINUTES
                        );

        if (!now.isBefore(
                missedAt
        )) {
            return MedicationScheduleStatus.MISSED;
        }

        return MedicationScheduleStatus.SCHEDULED;
    }

    private boolean isScheduledForDate(
            Medication medication,
            LocalDate date
    ) {
        LocalDateTime scheduledAt =
                date.atTime(
                        medication.getMedicineTime()
                );

        if (medication.getEffectiveFrom() != null
                && scheduledAt.isBefore(
                medication.getEffectiveFrom()
        )) {
            return false;
        }

        if (medication.getEffectiveTo() != null
                && !scheduledAt.isBefore(
                medication.getEffectiveTo()
        )) {
            return false;
        }

        LocalDate scheduleStartDate =
                resolveScheduleStartDate(
                        medication
                );

        if (scheduleStartDate == null) {
            hasScheduleAnchorOrWarn(
                    medication
            );

            return false;
        }

        if (date.isBefore(
                scheduleStartDate
        )) {
            return false;
        }

        if (medication.getScheduleEndDate() != null
                && date.isAfter(
                medication.getScheduleEndDate()
        )) {
            return false;
        }

        MedicationRepeatType repeatType =
                medication.getRepeatType();

        int repeatInterval =
                medication.getRepeatInterval() == null
                        || medication.getRepeatInterval() < 1
                        ? 1
                        : medication.getRepeatInterval();

        if (repeatType == null) {
            return MedicationWeekdayUtils
                    .isSelectedWeekday(
                            medication.getMedicineDays(),
                            date
                    );
        }

        return switch (repeatType) {
            case DAILY ->
                    isDailyScheduleDate(
                            scheduleStartDate,
                            date,
                            repeatInterval
                    );

            case WEEKLY ->
                    isWeeklyScheduleDate(
                            medication,
                            scheduleStartDate,
                            date,
                            repeatInterval
                    );

            case MONTHLY ->
                    isMonthlyScheduleDate(
                            scheduleStartDate,
                            date,
                            repeatInterval
                    );
        };
    }

    private LocalDate resolveScheduleStartDate(
            Medication medication
    ) {
        if (medication.getScheduleStartDate() != null) {
            return medication.getScheduleStartDate();
        }

        if (medication.getEffectiveFrom() != null) {
            return medication.getEffectiveFrom()
                    .toLocalDate();
        }

        return null;
    }

    private boolean isDailyScheduleDate(
            LocalDate scheduleStartDate,
            LocalDate targetDate,
            int repeatInterval
    ) {
        long elapsedDays =
                ChronoUnit.DAYS.between(
                        scheduleStartDate,
                        targetDate
                );

        return elapsedDays >= 0
                && elapsedDays % repeatInterval == 0;
    }

    private boolean isWeeklyScheduleDate(
            Medication medication,
            LocalDate scheduleStartDate,
            LocalDate targetDate,
            int repeatInterval
    ) {
        if (!MedicationWeekdayUtils
                .isSelectedWeekday(
                        medication.getMedicineDays(),
                        targetDate
                )) {
            return false;
        }

        LocalDate scheduleStartWeek =
                scheduleStartDate.with(
                        DayOfWeek.MONDAY
                );

        LocalDate targetWeek =
                targetDate.with(
                        DayOfWeek.MONDAY
                );

        long elapsedWeeks =
                ChronoUnit.WEEKS.between(
                        scheduleStartWeek,
                        targetWeek
                );

        return elapsedWeeks >= 0
                && elapsedWeeks % repeatInterval == 0;
    }

    private boolean isMonthlyScheduleDate(
            LocalDate scheduleStartDate,
            LocalDate targetDate,
            int repeatInterval
    ) {
        YearMonth scheduleStartMonth =
                YearMonth.from(
                        scheduleStartDate
                );

        YearMonth targetMonth =
                YearMonth.from(
                        targetDate
                );

        long elapsedMonths =
                ChronoUnit.MONTHS.between(
                        scheduleStartMonth,
                        targetMonth
                );

        if (elapsedMonths < 0
                || elapsedMonths % repeatInterval != 0) {
            return false;
        }

        int scheduledDayOfMonth =
                Math.min(
                        scheduleStartDate.getDayOfMonth(),
                        targetMonth.lengthOfMonth()
                );

        return targetDate.getDayOfMonth()
                == scheduledDayOfMonth;
    }
}
