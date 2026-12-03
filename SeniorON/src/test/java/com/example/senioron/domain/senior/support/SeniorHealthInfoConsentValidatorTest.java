package com.example.senioron.domain.senior.support;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import org.junit.jupiter.api.Test;

class SeniorHealthInfoConsentValidatorTest {

    private final SeniorHealthInfoConsentValidator validator =
            new SeniorHealthInfoConsentValidator();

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
}
