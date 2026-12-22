package com.example.senioron.domain.event.service;

import com.example.senioron.domain.device.repository.DeviceRepository;
import com.example.senioron.domain.event.dto.request.*;
import com.example.senioron.domain.event.dto.response.InactivityResponse;
import com.example.senioron.domain.event.dto.response.SosEventResponse;
import com.example.senioron.domain.event.entity.Event;
import com.example.senioron.domain.event.entity.OutingPhase;
import com.example.senioron.domain.event.entity.OutingDetectionType;
import com.example.senioron.domain.event.entity.RiskCheckResult;
import com.example.senioron.domain.event.repository.EventRepository;
import com.example.senioron.domain.event.util.*;
import com.example.senioron.domain.family.entity.Family;
import com.example.senioron.domain.family.repository.FamilyMemberRepository;
import com.example.senioron.domain.notification.repository.*;
import com.example.senioron.domain.notification.service.NotificationService;
import com.example.senioron.domain.permission.support.SeniorLocationSharingValidator;
import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.senior.repository.SeniorRepository;
import com.example.senioron.domain.user.entity.*;
import com.example.senioron.domain.user.repository.UserRepository;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

class EventNotificationPolicyTest {
    private final EventRepository events = mock(EventRepository.class);
    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final SeniorRepository seniors = mock(SeniorRepository.class);
    private final FamilyMemberRepository members = mock(FamilyMemberRepository.class);
    private final SafeBrowsingClient safeBrowsing = mock(SafeBrowsingClient.class);
    private final GeocodingClient geocoding = mock(GeocodingClient.class);
    private final ApplicationContext context = mock(ApplicationContext.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final SeniorLocationSharingValidator locationSharingValidator =
            mock(SeniorLocationSharingValidator.class);
    private final com.example.senioron.domain.permission.repository.SeniorPermissionSettingRepository
            seniorPermissionSettings = mock(com.example.senioron.domain.permission.repository.SeniorPermissionSettingRepository.class);
    private final NotificationService notificationService = new NotificationService(
            notifications, mock(NotificationSettingRepository.class), mock(UserRepository.class),
            seniors, members, mock(DeviceRepository.class), mock(FcmSender.class), metrics,
            mock(com.example.senioron.domain.notification.service.NotificationHomeWebSocketService.class));
    private final EventService service = new EventService(events, notificationService,
            geocoding, safeBrowsing, context, mock(UserRepository.class), seniors, members,
            metrics,
            locationSharingValidator,
            seniorPermissionSettings);
    private final User parent = User.builder().usersId(10L).role(Role.PARENT).build();

    @BeforeEach
    void setUp() {
        given(context.getBean(EventService.class)).willReturn(service);
        given(events.save(any(Event.class))).willAnswer(call -> {
            Event event = call.getArgument(0);
            ReflectionTestUtils.setField(event, "eventId", 123L);
            return event;
        });
        TransactionSynchronizationManager.initSynchronization();
    }

    @Test
    void locationSharingOffAllowsSosAndInactivityWithoutStoringLocationButStillBlocksOuting() {
        Family family = Family.builder().familyId(1L).build();
        Senior senior = Senior.builder().seniorId(100L).family(family).parentUser(parent).build();
        given(seniors.findByParentUser(parent)).willReturn(Optional.of(senior));
        given(members.existsByUserAndFamily(parent, family)).willReturn(true);
        doThrow(new BusinessException(ErrorCode.SENIOR_LOCATION_SHARING_DISABLED))
                .when(locationSharingValidator).validate(senior);
        given(locationSharingValidator.isLocationSharingAllowed(senior)).willReturn(false);

        SosEventResponse sos = service.createSosEvent(parent, new SosEventRequest());
        InactivityResponse inactivity = service.createInactivityEvent(parent, new InactivityRequest());
        assertError(() -> service.createOutingReturnEvent(parent,
                        new OutingReturnRequest(OutingPhase.OUTING, BigDecimal.ONE, BigDecimal.ONE, 80)),
                ErrorCode.SENIOR_LOCATION_SHARING_DISABLED);

        assertThat(sos.getLatitude()).isNull();
        assertThat(sos.getLongitude()).isNull();
        assertThat(sos.getAddress()).isNull();
        assertThat(inactivity.getLatitude()).isNull();
        assertThat(inactivity.getLongitude()).isNull();
        assertThat(inactivity.getAddress()).isNull();
        verify(events, times(2)).save(any(Event.class));
        verifyNoInteractions(geocoding);
        verify(locationSharingValidator).validate(senior);
    }

    @Test
    void inactivityDetectionOffSkipsEventAndNotificationCreation() {
        Family family = Family.builder().familyId(1L).build();
        Senior senior = Senior.builder().seniorId(100L).family(family).parentUser(parent).build();
        com.example.senioron.domain.permission.entity.SeniorPermissionSetting setting =
                com.example.senioron.domain.permission.entity.SeniorPermissionSetting.builder()
                        .seniorId(100L).senior(senior).inactivityDetectionEnabled(false).build();
        given(seniors.findByParentUser(parent)).willReturn(Optional.of(senior));
        given(members.existsByUserAndFamily(parent, family)).willReturn(true);
        given(seniorPermissionSettings.findById(100L)).willReturn(Optional.of(setting));

        assertThat(service.createInactivityEvent(parent, new InactivityRequest())).isNull();

        verifyNoInteractions(events, geocoding, notifications);
    }

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.clearSynchronization();
        ReflectionTestUtils.invokeMethod(notificationService, "shutdownDispatchExecutors");
        metrics.close();
    }

    @Test
    void unlinkedSosIsSavedAndReturnsNonDispatchReason() {
        var response = service.createSosEvent(parent, new SosEventRequest());
        assertThat(response.getId()).isEqualTo(123L);
        assertThat(response.getSeniorId()).isNull();
        assertThat(response.getNotificationStatus().name()).isEqualTo("NOT_DISPATCHED");
        assertThat(response.getReason()).isEqualTo("SENIOR_NOT_LINKED");
        assertThat(response.getReceiverCount()).isZero();
        ArgumentCaptor<Event> saved = ArgumentCaptor.forClass(Event.class);
        verify(events).save(saved.capture());
        assertThat(saved.getValue().getSenior()).isNull();
        verifyNoInteractions(notifications);
    }

    @Test
    void unlinkedInactivityAndOutingAreSavedWithoutNotifications() {
        var inactivity = service.saveInactivityEvent("주소", parent, new InactivityRequest());
        var outing = service.saveOutingReturnEvent("주소", parent,
                new OutingReturnRequest(OutingPhase.OUTING, BigDecimal.ONE, BigDecimal.ONE, 80));
        assertThat(inactivity.getId()).isEqualTo(123L);
        assertThat(inactivity.getReason()).isEqualTo("SENIOR_NOT_LINKED");
        assertThat(outing.getId()).isEqualTo(123L);
        assertThat(outing.getReason()).isEqualTo("SENIOR_NOT_LINKED");
        assertThat(inactivity.getNotificationStatus().name()).isEqualTo("NOT_DISPATCHED");
        assertThat(outing.getNotificationStatus().name()).isEqualTo("NOT_DISPATCHED");
        verify(events, times(2)).save(any(Event.class));
        verifyNoInteractions(notifications);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(OutingDetectionType.class)
    void outingDetectionTypeIsSaved(OutingDetectionType detectionType) {
        service.saveOutingReturnEvent("주소", parent,
                new OutingReturnRequest(OutingPhase.OUTING, BigDecimal.ONE, BigDecimal.ONE, 80, detectionType));

        ArgumentCaptor<Event> saved = ArgumentCaptor.forClass(Event.class);
        verify(events).save(saved.capture());
        assertThat(saved.getValue().getDetectionType()).isEqualTo(detectionType);
        assertThat(saved.getValue().getPhase()).isEqualTo(OutingPhase.OUTING);
    }

    @Test
    void legacyOutingRequestIsSavedAsTransition() {
        service.saveOutingReturnEvent("주소", parent,
                new OutingReturnRequest(OutingPhase.RETURN, BigDecimal.ONE, BigDecimal.ONE, 80));

        ArgumentCaptor<Event> saved = ArgumentCaptor.forClass(Event.class);
        verify(events).save(saved.capture());
        assertThat(saved.getValue().getDetectionType()).isEqualTo(OutingDetectionType.TRANSITION);
        assertThat(saved.getValue().getPhase()).isEqualTo(OutingPhase.RETURN);
    }

    @Test
    void outingMetadataIsSavedWithKoreaLocalTimestamp() {
        var request = OutingReturnRequest.builder().phase(OutingPhase.RETURN)
                .detectionType(OutingDetectionType.RECONNECTION).clientEventId("event-123")
                .detectedAt(java.time.OffsetDateTime.parse("2026-10-19T05:00:00Z"))
                .latitude(BigDecimal.ONE).longitude(BigDecimal.ONE).deviceBattery(80).build();
        var response = service.saveOutingReturnEvent("주소", parent, request);
        ArgumentCaptor<Event> saved = ArgumentCaptor.forClass(Event.class);
        verify(events).save(saved.capture());
        assertThat(saved.getValue().getClientEventId()).isEqualTo("event-123");
        assertThat(saved.getValue().getDetectedAt()).isEqualTo(LocalDateTime.parse("2026-10-19T14:00:00"));
        assertThat(response.getOccurredAt()).isEqualTo(saved.getValue().getDetectedAt());
        assertThat(response.getDetectedAt().getOffset()).isEqualTo(java.time.ZoneOffset.ofHours(9));
        assertThat(response.getClientEventId()).isEqualTo("event-123");
    }

    @Test
    void inactivityWithoutLocationSkipsGeocodingAndIsSaved() {
        InactivityRequest request = new InactivityRequest();
        ReflectionTestUtils.setField(request, "deviceBattery", 80);
        ReflectionTestUtils.setField(request, "lastSeenAt", LocalDateTime.now().minusMinutes(10));

        var response = service.createInactivityEvent(parent, request);

        assertThat(response.getId()).isEqualTo(123L);
        ArgumentCaptor<Event> saved = ArgumentCaptor.forClass(Event.class);
        verify(events).save(saved.capture());
        assertThat(saved.getValue().getLatitude()).isNull();
        assertThat(saved.getValue().getLongitude()).isNull();
        assertThat(saved.getValue().getAddress()).isNull();
        verifyNoInteractions(geocoding);
    }

    @Test
    void inactivityWithLocationUsesGeocodedAddress() {
        InactivityRequest request = new InactivityRequest();
        BigDecimal latitude = new BigDecimal("37.5665");
        BigDecimal longitude = new BigDecimal("126.9780");
        ReflectionTestUtils.setField(request, "latitude", latitude);
        ReflectionTestUtils.setField(request, "longitude", longitude);
        ReflectionTestUtils.setField(request, "deviceBattery", 80);
        ReflectionTestUtils.setField(request, "lastSeenAt", LocalDateTime.now().minusMinutes(10));
        given(geocoding.reverseGeocode(latitude, longitude)).willReturn("서울특별시 중구");

        service.createInactivityEvent(parent, request);

        ArgumentCaptor<Event> saved = ArgumentCaptor.forClass(Event.class);
        verify(events).save(saved.capture());
        assertThat(saved.getValue().getLatitude()).isEqualByComparingTo(latitude);
        assertThat(saved.getValue().getLongitude()).isEqualByComparingTo(longitude);
        assertThat(saved.getValue().getAddress()).isEqualTo("서울특별시 중구");
        verify(geocoding).reverseGeocode(latitude, longitude);
    }

    @Test
    void unlinkedDangerousLinkIsSavedWithoutNotifications() {
        RiskLinkRequest request = new RiskLinkRequest();
        ReflectionTestUtils.setField(request, "linkUrl", "https://danger.example");
        given(safeBrowsing.checkUrl(request.getLinkUrl())).willReturn(RiskCheckResult.DANGEROUS);
        var response = service.saveRiskLinkEvent(parent, request);
        assertThat(response.getId()).isEqualTo(123L);
        assertThat(response.getReason()).isEqualTo("SENIOR_NOT_LINKED");
        assertThat(response.getNotificationStatus().name()).isEqualTo("NOT_DISPATCHED");
        verify(events).save(any(Event.class));
        verifyNoInteractions(notifications);
    }

    @Test
    void childCannotCreateAnyEvent() {
        User child = User.builder().usersId(20L).role(Role.CHILD).build();
        assertError(() -> service.createSosEvent(child, new SosEventRequest()), ErrorCode.EVENT_PARENT_ONLY);
        assertError(() -> service.createInactivityEvent(child, new InactivityRequest()), ErrorCode.EVENT_PARENT_ONLY);
        assertError(() -> service.createOutingReturnEvent(child, null), ErrorCode.EVENT_PARENT_ONLY);
        assertError(() -> service.saveRiskLinkEvent(child, new RiskLinkRequest()), ErrorCode.EVENT_PARENT_ONLY);
        verifyNoInteractions(events, geocoding, safeBrowsing, notifications);
    }

    @Test
    void removedParentCannotUseStaleSeniorLink() {
        Family family = Family.builder().familyId(1L).build();
        given(seniors.findByParentUser(parent)).willReturn(Optional.of(
                Senior.builder().seniorId(100L).family(family).parentUser(parent).build()));
        given(members.existsByUserAndFamily(parent, family)).willReturn(false);
        assertError(() -> service.createSosEvent(parent, new SosEventRequest()), ErrorCode.EVENT_SENIOR_ACCESS_DENIED);
        verifyNoInteractions(events, notifications);
    }

    private void assertError(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, ErrorCode code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.getCode()).isEqualTo(code));
    }
}
