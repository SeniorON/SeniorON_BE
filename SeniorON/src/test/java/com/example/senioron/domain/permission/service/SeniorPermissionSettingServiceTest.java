package com.example.senioron.domain.permission.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.example.senioron.domain.family.entity.Family;
import com.example.senioron.domain.family.repository.FamilyMemberRepository;
import com.example.senioron.domain.device.repository.DeviceRepository;
import com.example.senioron.domain.event.repository.EventRepository;
import com.example.senioron.domain.event.entity.EventType;
import com.example.senioron.domain.permission.dto.request.SeniorPermissionSettingUpdateRequest;
import com.example.senioron.domain.permission.dto.response.SeniorPermissionSettingResponse;
import com.example.senioron.domain.permission.entity.SeniorPermissionSetting;
import com.example.senioron.domain.permission.repository.SeniorPermissionSettingRepository;
import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.senior.repository.SeniorRepository;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.domain.user.repository.UserRepository;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import java.util.Optional;
import java.util.List;
import org.junit.jupiter.api.Test;

class SeniorPermissionSettingServiceTest {

    private static final Long USER_ID = 1L;
    private static final Long SENIOR_ID = 2L;

    private final SeniorPermissionSettingRepository settingRepository =
            org.mockito.Mockito.mock(SeniorPermissionSettingRepository.class);
    private final SeniorRepository seniorRepository = org.mockito.Mockito.mock(SeniorRepository.class);
    private final UserRepository userRepository = org.mockito.Mockito.mock(UserRepository.class);
    private final FamilyMemberRepository familyMemberRepository =
            org.mockito.Mockito.mock(FamilyMemberRepository.class);
    private final DeviceRepository deviceRepository =
            org.mockito.Mockito.mock(DeviceRepository.class);
    private final EventRepository eventRepository =
            org.mockito.Mockito.mock(EventRepository.class);

    private final SeniorPermissionSettingService service =
            new SeniorPermissionSettingService(
                    settingRepository,
                    seniorRepository,
                    userRepository,
                    familyMemberRepository,
                    deviceRepository,
                    eventRepository
            );

    @Test
    void familyMemberCanReadSeniorPermissionSetting() {
        User user = User.builder().usersId(USER_ID).role(Role.CHILD).build();
        Family family = Family.builder().build();
        Senior senior = Senior.builder().seniorId(SENIOR_ID).family(family).build();
        SeniorPermissionSetting setting = SeniorPermissionSetting.builder()
                .seniorId(SENIOR_ID)
                .senior(senior)
                .locationEnabled(false)
                .inactivityDetectionEnabled(true)
                .build();

        given(userRepository.findById(USER_ID)).willReturn(Optional.of(user));
        given(seniorRepository.findById(SENIOR_ID)).willReturn(Optional.of(senior));
        given(familyMemberRepository.existsByUserAndFamily(user, family)).willReturn(true);
        given(settingRepository.findById(SENIOR_ID)).willReturn(Optional.of(setting));

        SeniorPermissionSettingResponse response = service.getSetting(user, SENIOR_ID);

        assertThat(response.seniorId()).isEqualTo(SENIOR_ID);
        assertThat(response.locationEnabled()).isFalse();
        assertThat(response.inactivityDetectionEnabled()).isTrue();
    }

    @Test
    void nonFamilyMemberCannotReadSeniorPermissionSetting() {
        User user = User.builder().usersId(USER_ID).role(Role.CHILD).build();
        Family family = Family.builder().build();
        Senior senior = Senior.builder().seniorId(SENIOR_ID).family(family).build();

        given(userRepository.findById(USER_ID)).willReturn(Optional.of(user));
        given(seniorRepository.findById(SENIOR_ID)).willReturn(Optional.of(senior));
        given(familyMemberRepository.existsByUserAndFamily(user, family)).willReturn(false);

        assertThatThrownBy(() -> service.getSetting(user, SENIOR_ID))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.FORBIDDEN);
        verifyNoInteractions(settingRepository);
    }

    @Test
    void parentCanUpdateOwnSeniorPermissionSetting() {
        User parent = User.builder().usersId(USER_ID).role(Role.PARENT).build();
        Senior senior = Senior.builder()
                .seniorId(SENIOR_ID)
                .parentUser(parent)
                .address("서울특별시 종로구")
                .detailAddress("1층")
                .latitude(37.5665)
                .longitude(126.9780)
                .build();
        SeniorPermissionSetting setting = SeniorPermissionSetting.builder()
                .seniorId(SENIOR_ID)
                .senior(senior)
                .locationEnabled(true)
                .inactivityDetectionEnabled(false)
                .build();
        SeniorPermissionSettingUpdateRequest request =
                SeniorPermissionSettingUpdateRequest.builder()
                        .locationEnabled(false)
                        .build();

        given(userRepository.findById(USER_ID)).willReturn(Optional.of(parent));
        given(seniorRepository.findByParentUser(parent)).willReturn(Optional.of(senior));
        given(settingRepository.findById(SENIOR_ID)).willReturn(Optional.of(setting));

        SeniorPermissionSettingResponse response = service.updateMySetting(parent, request);

        assertThat(response.seniorId()).isEqualTo(SENIOR_ID);
        assertThat(response.locationEnabled()).isFalse();
        assertThat(response.inactivityDetectionEnabled()).isFalse();
        verify(seniorRepository).findByParentUser(parent);
    }

    @Test
    void locationConsentWithdrawalAllowsReadingPermissionSetting() {
        User child = User.builder().usersId(USER_ID).role(Role.CHILD).build();
        User parent = User.builder().usersId(3L).role(Role.PARENT).locationInfoAgreed(false).build();
        Family family = Family.builder().build();
        Senior senior = Senior.builder().seniorId(SENIOR_ID).family(family).parentUser(parent).build();
        SeniorPermissionSetting setting = SeniorPermissionSetting.builder()
                .seniorId(SENIOR_ID)
                .senior(senior)
                .locationEnabled(false)
                .inactivityDetectionEnabled(true)
                .build();

        given(userRepository.findById(USER_ID)).willReturn(Optional.of(child));
        given(seniorRepository.findById(SENIOR_ID)).willReturn(Optional.of(senior));
        given(familyMemberRepository.existsByUserAndFamily(child, family)).willReturn(true);
        given(settingRepository.findById(SENIOR_ID)).willReturn(Optional.of(setting));

        SeniorPermissionSettingResponse response = service.getSetting(child, SENIOR_ID);

        assertThat(response.locationEnabled()).isFalse();
        assertThat(response.inactivityDetectionEnabled()).isTrue();
        verify(settingRepository).findById(SENIOR_ID);
    }

    @Test
    void missingLocationConsentCreatesLocationSharingOffByDefault() {
        assertDefaultSettingHasLocationSharingDisabled(null);
    }

    @Test
    void withdrawnLocationConsentCreatesLocationSharingOffByDefault() {
        assertDefaultSettingHasLocationSharingDisabled(false);
    }

    @Test
    void locationConsentWithdrawalBlocksEnablingLocationSharing() {
        User parent = User.builder().usersId(USER_ID).role(Role.PARENT).locationInfoAgreed(false).build();
        Senior senior = Senior.builder().seniorId(SENIOR_ID).parentUser(parent).build();
        SeniorPermissionSettingUpdateRequest request = SeniorPermissionSettingUpdateRequest.builder()
                .locationEnabled(true)
                .build();

        given(userRepository.findById(USER_ID)).willReturn(Optional.of(parent));
        given(seniorRepository.findByParentUser(parent)).willReturn(Optional.of(senior));

        assertThatThrownBy(() -> service.updateMySetting(parent, request))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.LOCATION_INFO_CONSENT_REQUIRED);
        verifyNoInteractions(settingRepository);
    }

    @Test
    void missingLocationConsentBlocksEnablingLocationSharing() {
        User parent = User.builder().usersId(USER_ID).role(Role.PARENT).locationInfoAgreed(null).build();
        Senior senior = Senior.builder().seniorId(SENIOR_ID).parentUser(parent).build();
        SeniorPermissionSettingUpdateRequest request = SeniorPermissionSettingUpdateRequest.builder()
                .locationEnabled(true)
                .build();

        given(userRepository.findById(USER_ID)).willReturn(Optional.of(parent));
        given(seniorRepository.findByParentUser(parent)).willReturn(Optional.of(senior));

        assertThatThrownBy(() -> service.updateMySetting(parent, request))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.LOCATION_INFO_CONSENT_REQUIRED);
        verifyNoInteractions(settingRepository);
    }

    @Test
    void consentWithdrawalDisablesLocationSharingAndClearsLocationData() {
        User parent = User.builder().usersId(USER_ID).role(Role.PARENT).build();
        Senior senior = Senior.builder().seniorId(SENIOR_ID).parentUser(parent).build();
        SeniorPermissionSetting setting = SeniorPermissionSetting.builder()
                .seniorId(SENIOR_ID)
                .senior(senior)
                .locationEnabled(true)
                .inactivityDetectionEnabled(true)
                .build();
        given(seniorRepository.findByParentUser(parent)).willReturn(Optional.of(senior));
        given(settingRepository.findById(SENIOR_ID)).willReturn(Optional.of(setting));

        service.disableLocationSharingForConsentWithdrawal(parent);

        assertThat(setting.getLocationEnabled()).isFalse();
        assertThat(senior.getAddress()).isNull();
        assertThat(senior.getDetailAddress()).isNull();
        assertThat(senior.getLatitude()).isNull();
        assertThat(senior.getLongitude()).isNull();
        verify(seniorRepository).saveAndFlush(senior);
        verify(deviceRepository).clearLocationByUser(parent);
        verify(eventRepository).clearLocationBySeniorAndEventTypes(
                senior,
                List.of(EventType.OUTING_RETURN, EventType.SOS, EventType.INACTIVITY)
        );
    }

    @Test
    void childCannotUpdatePermissionSetting() {
        User child = User.builder().usersId(USER_ID).role(Role.CHILD).build();
        SeniorPermissionSettingUpdateRequest request =
                SeniorPermissionSettingUpdateRequest.builder()
                        .locationEnabled(false)
                        .build();

        given(userRepository.findById(USER_ID)).willReturn(Optional.of(child));

        assertThatThrownBy(() -> service.updateMySetting(child, request))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.SENIOR_PERMISSION_SETTING_PARENT_ONLY);
        verifyNoInteractions(settingRepository, seniorRepository, familyMemberRepository);
    }

    @Test
    void parentWithoutLinkedSeniorCannotUpdatePermissionSetting() {
        User parent = User.builder().usersId(USER_ID).role(Role.PARENT).build();
        SeniorPermissionSettingUpdateRequest request =
                SeniorPermissionSettingUpdateRequest.builder()
                        .locationEnabled(false)
                        .build();

        given(userRepository.findById(USER_ID)).willReturn(Optional.of(parent));
        given(seniorRepository.findByParentUser(parent)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateMySetting(parent, request))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.SENIOR_NOT_FOUND);
        verifyNoInteractions(settingRepository, familyMemberRepository);
    }

    @Test
    void emptyUpdateRequestIsRejected() {
        User parent = User.builder().usersId(USER_ID).role(Role.PARENT).build();

        given(userRepository.findById(USER_ID)).willReturn(Optional.of(parent));

        assertThatThrownBy(() -> service.updateMySetting(
                parent,
                SeniorPermissionSettingUpdateRequest.builder().build()
        ))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.SENIOR_PERMISSION_SETTING_UPDATE_EMPTY);
        verifyNoInteractions(settingRepository, seniorRepository, familyMemberRepository);
    }

    private void assertDefaultSettingHasLocationSharingDisabled(Boolean locationInfoAgreed) {
        User child = User.builder().usersId(USER_ID).role(Role.CHILD).build();
        User parent = User.builder().usersId(3L).role(Role.PARENT)
                .locationInfoAgreed(locationInfoAgreed).build();
        Family family = Family.builder().build();
        Senior senior = Senior.builder().seniorId(SENIOR_ID).family(family).parentUser(parent).build();

        given(userRepository.findById(USER_ID)).willReturn(Optional.of(child));
        given(userRepository.findById(parent.getUsersId())).willReturn(Optional.of(parent));
        given(seniorRepository.findById(SENIOR_ID)).willReturn(Optional.of(senior));
        given(familyMemberRepository.existsByUserAndFamily(child, family)).willReturn(true);
        given(settingRepository.findById(SENIOR_ID)).willReturn(Optional.empty());
        given(settingRepository.saveAndFlush(org.mockito.ArgumentMatchers.any(SeniorPermissionSetting.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        SeniorPermissionSettingResponse response = service.getSetting(child, SENIOR_ID);

        assertThat(response.locationEnabled()).isFalse();
        verify(settingRepository).saveAndFlush(org.mockito.ArgumentMatchers.any(SeniorPermissionSetting.class));
    }
}
