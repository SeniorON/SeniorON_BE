package com.example.senioron.domain.senior.support;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.mockito.BDDMockito.given;

import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.domain.user.repository.UserRepository;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SeniorHealthInfoConsentValidatorTest {

    private final UserRepository userRepository =
            org.mockito.Mockito.mock(UserRepository.class);
    private final SeniorHealthInfoConsentValidator validator =
            new SeniorHealthInfoConsentValidator(userRepository);

    @Test
    void rejectsSeniorWhoseParentWithdrewHealthInfoConsent() {
        User parent = User.builder()
                .role(Role.PARENT)
                .healthInfoAgreed(false)
                .build();
        Senior senior = Senior.builder()
                .parentUser(parent)
                .build();

        assertThatThrownBy(() -> validator.validate(senior))
                .asInstanceOf(type(BusinessException.class))
                .extracting(BusinessException::getCode)
                .isEqualTo(ErrorCode.HEALTH_INFO_CONSENT_REQUIRED);
    }

    @Test
    void allowsSeniorWhoseParentAgreedToHealthInfoUse() {
        User parent = User.builder()
                .role(Role.PARENT)
                .healthInfoAgreed(true)
                .build();
        Senior senior = Senior.builder()
                .parentUser(parent)
                .build();

        assertThatCode(() -> validator.validate(senior))
                .doesNotThrowAnyException();
    }

    @Test
    void readsCurrentConsentStateWhenNotificationIsAboutToBeSent() {
        User parent = User.builder()
                .usersId(1L)
                .role(Role.PARENT)
                .healthInfoAgreed(false)
                .build();

        given(userRepository.findById(1L))
                .willReturn(Optional.of(parent));

        org.assertj.core.api.Assertions
                .assertThat(validator.isHealthInfoConsentGranted(1L))
                .isFalse();
    }

    @Test
    void allowsNotificationWhenCurrentConsentStateIsGrantedAgain() {
        User parent = User.builder()
                .usersId(1L)
                .role(Role.PARENT)
                .healthInfoAgreed(true)
                .build();

        given(userRepository.findById(1L))
                .willReturn(Optional.of(parent));

        org.assertj.core.api.Assertions
                .assertThat(validator.isHealthInfoConsentGranted(1L))
                .isTrue();
    }
}
