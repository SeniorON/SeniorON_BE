package com.example.senioron.domain.senior.support;

import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.domain.user.repository.UserRepository;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class SeniorHealthInfoConsentValidator {

    private final UserRepository userRepository;

    public void validate(Senior senior) {
        User parentUser = senior.getParentUser();

        if (parentUser == null || parentUser.getRole() != Role.PARENT) {
            throw new BusinessException(ErrorCode.SENIOR_PARENT_USER_NOT_FOUND);
        }

        validate(parentUser);
    }

    public void validate(User parentUser) {
        if (!Boolean.TRUE.equals(parentUser.getHealthInfoAgreed())) {
            throw new BusinessException(ErrorCode.HEALTH_INFO_CONSENT_REQUIRED);
        }
    }

    @Transactional(
            propagation = Propagation.REQUIRES_NEW,
            readOnly = true
    )
    public boolean isHealthInfoConsentGranted(Long parentUserId) {
        return userRepository.findById(parentUserId)
                .map(User::getHealthInfoAgreed)
                .filter(Boolean.TRUE::equals)
                .isPresent();
    }
}
