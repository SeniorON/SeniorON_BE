package com.example.senioron.domain.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.example.senioron.domain.device.entity.Device;
import com.example.senioron.domain.device.entity.DeviceStatus;
import com.example.senioron.domain.device.repository.DeviceRepository;
import com.example.senioron.domain.event.entity.Event;
import com.example.senioron.domain.event.entity.EventType;
import com.example.senioron.domain.event.util.FcmSender;
import com.example.senioron.domain.family.entity.Family;
import com.example.senioron.domain.family.entity.FamilyMember;
import com.example.senioron.domain.family.repository.FamilyMemberRepository;
import com.example.senioron.domain.notification.dto.response.ParentDeviceStatusResponse;
import com.example.senioron.domain.notification.entity.Notification;
import com.example.senioron.domain.notification.entity.NotificationSetting;
import com.example.senioron.domain.notification.entity.NotificationSettingType;
import com.example.senioron.domain.notification.entity.NotificationType;
import com.example.senioron.domain.notification.repository.NotificationRepository;
import com.example.senioron.domain.notification.repository.NotificationSettingRepository;
import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.senior.repository.SeniorRepository;
import com.example.senioron.domain.user.entity.ManagerType;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.domain.user.repository.UserRepository;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class NotificationServiceTest {

    private static final Long CHILD_ID = 1L;
    private static final Long PARENT_ID = 2L;
    private static final Long SENIOR_ID = 11L;
    private static final Long CHILD_MEMBER_ID = 21L;

    private final NotificationRepository notificationRepository =
            org.mockito.Mockito.mock(NotificationRepository.class);
    private final NotificationSettingRepository notificationSettingRepository =
            org.mockito.Mockito.mock(NotificationSettingRepository.class);
    private final UserRepository userRepository =
            org.mockito.Mockito.mock(UserRepository.class);
    private final SeniorRepository seniorRepository =
            org.mockito.Mockito.mock(SeniorRepository.class);
    private final FamilyMemberRepository familyMemberRepository =
            org.mockito.Mockito.mock(FamilyMemberRepository.class);
    private final DeviceRepository deviceRepository =
            org.mockito.Mockito.mock(DeviceRepository.class);
    private final FcmSender fcmSender =
            org.mockito.Mockito.mock(FcmSender.class);
    private final MeterRegistry meterRegistry = new SimpleMeterRegistry();

    private NotificationService notificationService;
    private Family family;
    private User child;
    private User parent;
    private Senior senior;
    private FamilyMember childMember;
    private NotificationSetting childSetting;

    @BeforeEach
    void setUp() {
        notificationService = new NotificationService(
                notificationRepository,
                notificationSettingRepository,
                userRepository,
                seniorRepository,
                familyMemberRepository,
                deviceRepository,
                fcmSender,
                meterRegistry,
                org.mockito.Mockito.mock(NotificationHomeWebSocketService.class)
        );

        family = Family.builder().familyId(10L).build();
        child = User.builder()
                .usersId(CHILD_ID)
                .family(family)
                .role(Role.CHILD)
                .build();
        parent = User.builder()
                .usersId(PARENT_ID)
                .family(family)
                .role(Role.PARENT)
                .locationInfoAgreed(true)
                .build();
        senior = Senior.builder()
                .seniorId(SENIOR_ID)
                .family(family)
                .registeredBy(child)
                .parentUser(parent)
                .build();

        given(userRepository.findById(CHILD_ID)).willReturn(Optional.of(child));
        given(seniorRepository.findById(SENIOR_ID)).willReturn(Optional.of(senior));
        childMember = FamilyMember.builder()
                .id(CHILD_MEMBER_ID)
                .user(child)
                .family(family)
                .managerType(ManagerType.PRIMARY)
                .build();
        childSetting = NotificationSetting.builder()
                .familyMemberId(CHILD_MEMBER_ID)
                .familyMember(childMember)
                .build();

        given(familyMemberRepository.existsByUserAndFamily(child, family)).willReturn(true);
        given(familyMemberRepository.findByUserAndFamily(child, family)).willReturn(Optional.of(childMember));
        given(notificationSettingRepository.findById(CHILD_MEMBER_ID)).willReturn(Optional.of(childSetting));
    }

    @AfterEach
    void tearDown() {
        notificationService.shutdownDispatchExecutors();
        meterRegistry.close();
    }

    @Test
    void eventWithSeniorSendsToChildrenInSeniorFamily() {
        given(familyMemberRepository.findAllBySeniorIdAndUserRole(SENIOR_ID, Role.CHILD))
                .willReturn(List.of(FamilyMember.builder()
                        .user(child)
                        .family(family)
                        .managerType(ManagerType.NONE)
                        .build()));
        given(deviceRepository.findAllByUserIn(List.of(child))).willReturn(List.of());

        Event event = Event.builder()
                .eventId(100L)
                .user(parent)
                .triggeredUser(parent)
                .senior(senior)
                .eventType(EventType.INACTIVITY)
                .build();

        TransactionSynchronizationManager.initSynchronization();
        try {
            var result = notificationService.createFormEvent(event);
            assertThat(result.notificationStatus().name()).isEqualTo("NOT_DISPATCHED");
            assertThat(result.reason()).isEqualTo("NO_DEVICE_TOKEN");
            assertThat(result.receiverCount()).isEqualTo(1);
            assertThat(result.targets().get(0).seniorId()).isEqualTo(SENIOR_ID);

            verify(notificationRepository).saveAll(
                    org.mockito.ArgumentMatchers.argThat(items -> {
                        var saved = new java.util.ArrayList<Notification>();
                        items.forEach(saved::add);
                        return saved.size() == 1
                                && saved.get(0).getReceiverUser() == child;
                    })
            );
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void generalPushIncludesSeniorIdAndStartsOnlyAfterCommit() {
        given(familyMemberRepository.findAllBySeniorIdAndUserRole(SENIOR_ID, Role.CHILD))
                .willReturn(List.of(FamilyMember.builder().user(child).family(family)
                        .managerType(ManagerType.NONE).build()));
        given(deviceRepository.findAllByUserIn(List.of(child)))
                .willReturn(List.of(Device.builder().user(child).deviceToken("child-token").build()));
        Event event = Event.builder().eventId(100L).triggeredUser(parent).user(parent)
                .senior(senior).eventType(EventType.INACTIVITY).build();
        TransactionSynchronizationManager.initSynchronization();
        try {
            var result = notificationService.createFormEvent(event);
            assertThat(result.notificationStatus().name()).isEqualTo("DISPATCH_REQUESTED");
            assertThat(result.reason()).isNull();
            org.mockito.Mockito.verifyNoInteractions(fcmSender);
            TransactionSynchronizationManager.getSynchronizations().forEach(
                    org.springframework.transaction.support.TransactionSynchronization::afterCommit);
            org.mockito.Mockito.verify(fcmSender, org.mockito.Mockito.timeout(2000))
                    .send("child-token", "무활동 감지 알림", "무활동 감지됨", 100L, SENIOR_ID);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void eventSendsToAllChildrenRegardlessOfManagerType() {
        User primary = User.builder().usersId(3L).role(Role.CHILD).build();
        User sub = User.builder().usersId(4L).role(Role.CHILD).build();
        User none = User.builder().usersId(5L).role(Role.CHILD).build();
        List<User> receivers = List.of(primary, sub, none);

        given(familyMemberRepository.findAllBySeniorIdAndUserRole(SENIOR_ID, Role.CHILD))
                .willReturn(List.of(
                        familyMember(primary, ManagerType.PRIMARY),
                        familyMember(sub, ManagerType.SUB),
                        familyMember(none, ManagerType.NONE)
                ));
        given(deviceRepository.findAllByUserIn(receivers)).willReturn(List.of(
                Device.builder().user(primary).deviceToken("primary-token").build(),
                Device.builder().user(sub).deviceToken("sub-token").build(),
                Device.builder().user(none).deviceToken("none-token").build()
        ));

        Event event = Event.builder()
                .eventId(101L)
                .user(parent)
                .triggeredUser(parent)
                .senior(senior)
                .eventType(EventType.SOS)
                .build();

        List<com.example.senioron.domain.notification.dto.NotificationDispatchTarget> targets =
                notificationService.prepareSosNotifications(event);

        assertThat(targets).extracting(
                        com.example.senioron.domain.notification.dto.NotificationDispatchTarget::receiverId)
                .containsExactly(3L, 4L, 5L);
        assertThat(targets).extracting(
                        com.example.senioron.domain.notification.dto.NotificationDispatchTarget::deviceTokens)
                .containsExactly(
                        List.of("primary-token"),
                        List.of("sub-token"),
                        List.of("none-token")
                );
        verify(notificationRepository).saveAll(
                org.mockito.ArgumentMatchers.argThat(items -> {
                    var saved = new java.util.ArrayList<Notification>();
                    items.forEach(saved::add);
                    return saved.size() == 3;
                })
        );
    }

    private FamilyMember familyMember(
            User user,
            ManagerType managerType
    ) {
        return FamilyMember.builder()
                .user(user)
                .family(family)
                .managerType(managerType)
                .build();
    }

    @Test
    void updateSettingDoesNotRequireParentDeviceOnline() {
        var response = notificationService.updateSetting(
                CHILD_ID,
                SENIOR_ID,
                NotificationSettingType.INACTIVITY,
                true
        );

        assertThat(response.getType()).isEqualTo(NotificationSettingType.INACTIVITY);
        assertThat(response.getEnabled()).isTrue();
        verify(notificationSettingRepository).findById(CHILD_MEMBER_ID);
        verifyNoInteractions(deviceRepository);
    }

    @Test
    void outingReturnIsDisabledAndNotDispatchedUntilHomeLocationIsRegistered() {
        given(familyMemberRepository.findAllBySeniorIdAndUserRole(SENIOR_ID, Role.CHILD))
                .willReturn(List.of(familyMember(child, ManagerType.PRIMARY)));

        var home = notificationService.getHomeSettings(CHILD_ID, SENIOR_ID);
        var outing = home.getItems().stream()
                .filter(item -> item.getType() == NotificationType.OUTING_RETURN)
                .findFirst().orElseThrow();
        assertThat(outing.isEnabled()).isFalse();
        assertThat(home.getEnabledCount()).isEqualTo(3);

        Event event = Event.builder().eventId(200L).triggeredUser(parent).user(parent)
                .senior(senior).eventType(EventType.OUTING_RETURN).build();
        var result = notificationService.createFormEvent(event);
        assertThat(result.notificationStatus()).isEqualTo(
                com.example.senioron.domain.notification.dto.NotificationPreparationResult.Status.NOT_DISPATCHED);
        assertThat(result.reason()).isEqualTo("HOME_LOCATION_NOT_REGISTERED");
        verify(notificationRepository, org.mockito.Mockito.never()).saveAll(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void outingReturnCanOnlyBeEnabledAfterHomeLocationRegistration() {
        assertThatThrownBy(() -> notificationService.updateSetting(
                CHILD_ID, SENIOR_ID, NotificationSettingType.OUTING_RETURN, true
        ))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.SENIOR_HOME_LOCATION_NOT_FOUND);
        org.mockito.Mockito.verifyNoInteractions(deviceRepository);

        senior = Senior.builder().seniorId(SENIOR_ID).family(family).registeredBy(child)
                .parentUser(parent).latitude(37.5665).longitude(126.9780).build();
        given(seniorRepository.findById(SENIOR_ID)).willReturn(Optional.of(senior));
        childSetting.updateOutingReturnEnabled(false);
        var response = notificationService.updateSetting(
                CHILD_ID, SENIOR_ID, NotificationSettingType.OUTING_RETURN, true);
        assertThat(response.getEnabled()).isTrue();
        assertThat(childSetting.getOutingReturnEnabled()).isTrue();
    }

    @Test
    void outingReturnCannotBeEnabledWhenSeniorHasNotAgreedToLocationInfo() {
        parent.updateLocationInfoAgreement(false);
        senior = Senior.builder().seniorId(SENIOR_ID).family(family).registeredBy(child)
                .parentUser(parent).latitude(37.5665).longitude(126.9780).build();
        given(seniorRepository.findById(SENIOR_ID)).willReturn(Optional.of(senior));
        given(userRepository.findById(PARENT_ID)).willReturn(Optional.of(parent));
        childSetting.updateOutingReturnEnabled(false);

        assertThatThrownBy(() -> notificationService.updateSetting(
                CHILD_ID, SENIOR_ID, NotificationSettingType.OUTING_RETURN, true
        ))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.LOCATION_INFO_CONSENT_REQUIRED);

        assertThat(childSetting.getOutingReturnEnabled()).isFalse();
    }

    @Test
    void outingReturnCannotBeEnabledWhenLocationInfoConsentIsNotRecorded() {
        parent.updateLocationInfoAgreement(null);
        senior = Senior.builder().seniorId(SENIOR_ID).family(family).registeredBy(child)
                .parentUser(parent).latitude(37.5665).longitude(126.9780).build();
        given(seniorRepository.findById(SENIOR_ID)).willReturn(Optional.of(senior));
        given(userRepository.findById(PARENT_ID)).willReturn(Optional.of(parent));
        childSetting.updateOutingReturnEnabled(false);

        assertThatThrownBy(() -> notificationService.updateSetting(
                CHILD_ID, SENIOR_ID, NotificationSettingType.OUTING_RETURN, true
        ))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.LOCATION_INFO_CONSENT_REQUIRED);

        assertThat(childSetting.getOutingReturnEnabled()).isFalse();
    }

    @Test
    void outingReturnCanBeTurnedOffWithoutHomeLocation() {
        var response = notificationService.updateSetting(
                CHILD_ID, SENIOR_ID, NotificationSettingType.OUTING_RETURN, false);

        assertThat(response.getEnabled()).isFalse();
    }

    @Test
    void updateSettingRejectsSeniorFromDifferentFamily() {
        Family otherFamily = Family.builder().familyId(20L).build();
        Senior otherSenior = Senior.builder()
                .seniorId(SENIOR_ID)
                .family(otherFamily)
                .registeredBy(parent)
                .parentUser(parent)
                .build();
        given(seniorRepository.findById(SENIOR_ID)).willReturn(Optional.of(otherSenior));

        assertThatThrownBy(() -> notificationService.updateSetting(
                CHILD_ID,
                SENIOR_ID,
                NotificationSettingType.INACTIVITY,
                true
        ))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.SENIOR_MANAGEMENT_ACCESS_DENIED);
    }

    @Test
    void updateSettingChangesOnlyRequesterSetting() {
        User sub = User.builder().usersId(4L).role(Role.CHILD).build();
        FamilyMember subMember = FamilyMember.builder()
                .id(22L).user(sub).family(family).managerType(ManagerType.SUB).build();
        NotificationSetting subSetting = NotificationSetting.builder()
                .familyMemberId(22L).familyMember(subMember).build();
        given(notificationSettingRepository.findById(22L)).willReturn(Optional.of(subSetting));

        notificationService.updateSetting(CHILD_ID, SENIOR_ID, NotificationSettingType.INACTIVITY, false);

        assertThat(childSetting.getInactivityEnabled()).isFalse();
        assertThat(subSetting.getInactivityEnabled()).isTrue();
        verify(notificationSettingRepository).findById(CHILD_MEMBER_ID);
        verify(notificationSettingRepository, org.mockito.Mockito.never()).findById(22L);
    }

    @Test
    void homeSettingsCreatesDefaultSettingForRequester() {
        given(notificationSettingRepository.findById(CHILD_MEMBER_ID)).willReturn(Optional.empty());
        given(notificationSettingRepository.saveAndFlush(org.mockito.ArgumentMatchers.any(NotificationSetting.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        var home = notificationService.getHomeSettings(CHILD_ID, SENIOR_ID);

        assertThat(home.getEnabledCount()).isEqualTo(3);
        verify(notificationSettingRepository).saveAndFlush(org.mockito.ArgumentMatchers.argThat(
                setting -> setting.getFamilyMember() == childMember));
    }

    @Test
    void eventIsDispatchedOnlyToReceiversWithSettingEnabled() {
        User sub = User.builder().usersId(4L).role(Role.CHILD).build();
        FamilyMember subMember = FamilyMember.builder()
                .id(22L).user(sub).family(family).managerType(ManagerType.SUB).build();
        childSetting.updateInactivityEnabled(false);
        given(familyMemberRepository.findAllBySeniorIdAndUserRole(SENIOR_ID, Role.CHILD))
                .willReturn(List.of(childMember, subMember));
        given(notificationSettingRepository.findAllById(List.of(CHILD_MEMBER_ID, 22L)))
                .willReturn(List.of(childSetting));
        given(deviceRepository.findAllByUserIn(List.of(sub))).willReturn(List.of());

        Event event = Event.builder().eventId(300L).triggeredUser(parent).user(parent)
                .senior(senior).eventType(EventType.INACTIVITY).build();
        TransactionSynchronizationManager.initSynchronization();
        try {
            var result = notificationService.createFormEvent(event);

            assertThat(result.receiverCount()).isEqualTo(1);
            assertThat(result.targets()).extracting(
                            com.example.senioron.domain.notification.dto.NotificationDispatchTarget::receiverId)
                    .containsExactly(4L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void eventIsNotDispatchedWhenAllReceiversDisabledSetting() {
        childSetting.updateRiskLinkEnabled(false);
        given(familyMemberRepository.findAllBySeniorIdAndUserRole(SENIOR_ID, Role.CHILD))
                .willReturn(List.of(childMember));
        given(notificationSettingRepository.findAllById(List.of(CHILD_MEMBER_ID)))
                .willReturn(List.of(childSetting));

        Event event = Event.builder().eventId(301L).triggeredUser(parent).user(parent)
                .senior(senior).eventType(EventType.RISK_LINK).build();
        var result = notificationService.createFormEvent(event);

        assertThat(result.reason()).isEqualTo("SETTING_DISABLED");
        verify(notificationRepository, org.mockito.Mockito.never()).saveAll(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void parentDeviceStatusUsesSeniorParentDevice() {
        given(deviceRepository.findAllByUserIn(List.of(parent))).willReturn(List.of(
                Device.builder()
                        .connectionStatus(DeviceStatus.ONLINE)
                        .build()
        ));

        ParentDeviceStatusResponse response =
                notificationService.getParentDeviceStatus(CHILD_ID, SENIOR_ID);

        assertThat(response.isOnline()).isTrue();
    }

    @Test
    void getNotificationListRejectsSeniorFromDifferentFamily() {
        Family otherFamily = Family.builder().familyId(20L).build();
        Senior otherSenior = Senior.builder()
                .seniorId(SENIOR_ID)
                .family(otherFamily)
                .registeredBy(parent)
                .parentUser(parent)
                .build();
        given(seniorRepository.findById(SENIOR_ID)).willReturn(Optional.of(otherSenior));

        assertThatThrownBy(() -> notificationService.getNotificationList(
                CHILD_ID,
                SENIOR_ID,
                NotificationType.SOS,
                null,
                20
        ))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.SENIOR_MANAGEMENT_ACCESS_DENIED);
    }
}
