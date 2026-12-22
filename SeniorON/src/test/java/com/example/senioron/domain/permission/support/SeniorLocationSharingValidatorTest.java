package com.example.senioron.domain.permission.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.BDDMockito.given;

import com.example.senioron.domain.permission.entity.SeniorPermissionSetting;
import com.example.senioron.domain.permission.repository.SeniorPermissionSettingRepository;
import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.domain.user.repository.UserRepository;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SeniorLocationSharingValidatorTest {

    private final SeniorPermissionSettingRepository settingRepository =
            org.mockito.Mockito.mock(SeniorPermissionSettingRepository.class);
    private final UserRepository userRepository = org.mockito.Mockito.mock(UserRepository.class);
    private final SeniorLocationSharingValidator validator =
            new SeniorLocationSharingValidator(settingRepository, userRepository);

    @Test
    void rejectsLocationAccessWithConsentErrorWhenLocationInfoConsentIsWithdrawn() {
        User parent = parent(false);
        Senior senior = senior(parent);

        given(userRepository.findById(parent.getUsersId())).willReturn(Optional.of(parent));

        assertThatThrownBy(() -> validator.validate(senior))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.LOCATION_INFO_CONSENT_REQUIRED);
        assertThat(validator.isLocationSharingAllowed(senior)).isFalse();
    }

    @Test
    void rejectsLocationAccessWithConsentErrorWhenLocationInfoConsentIsNotRecorded() {
        User parent = parent(null);
        Senior senior = senior(parent);

        given(userRepository.findById(parent.getUsersId())).willReturn(Optional.of(parent));

        assertThatThrownBy(() -> validator.validate(senior))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.LOCATION_INFO_CONSENT_REQUIRED);
        assertThat(validator.isLocationSharingAllowed(senior)).isFalse();
    }

    @Test
    void rejectsLocationAccessWithSharingErrorWhenOnlyLocationSharingIsOff() {
        User parent = parent(true);
        Senior senior = senior(parent);
        SeniorPermissionSetting setting = SeniorPermissionSetting.builder()
                .senior(senior)
                .locationEnabled(false)
                .inactivityDetectionEnabled(true)
                .build();

        given(userRepository.findById(parent.getUsersId())).willReturn(Optional.of(parent));
        given(settingRepository.findById(senior.getSeniorId())).willReturn(Optional.of(setting));

        assertThatThrownBy(() -> validator.validate(senior))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.SENIOR_LOCATION_SHARING_DISABLED);
    }

    @Test
    void allowsLocationAccessWhenLocationConsentAndSharingAreEnabled() {
        User parent = parent(true);
        Senior senior = senior(parent);
        SeniorPermissionSetting setting = SeniorPermissionSetting.builder()
                .senior(senior)
                .locationEnabled(true)
                .inactivityDetectionEnabled(true)
                .build();

        given(userRepository.findById(parent.getUsersId())).willReturn(Optional.of(parent));
        given(settingRepository.findById(senior.getSeniorId())).willReturn(Optional.of(setting));

        assertThatCode(() -> validator.validate(senior)).doesNotThrowAnyException();
    }

    private User parent(Boolean locationInfoAgreed) {
        return User.builder()
                .usersId(1L)
                .role(Role.PARENT)
                .locationInfoAgreed(locationInfoAgreed)
                .build();
    }

    private Senior senior(User parent) {
        return Senior.builder()
                .seniorId(1L)
                .parentUser(parent)
                .build();
    }
}
