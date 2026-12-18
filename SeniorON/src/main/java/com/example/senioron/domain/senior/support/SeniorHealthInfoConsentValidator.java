package com.example.senioron.domain.senior.support;

import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.domain.user.repository.UserRepository;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import java.util.Optional;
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

    /**
     * 건강정보를 생성·수정하기 전에 실제 시니어 계정 행을 잠근 뒤 최신 동의 상태를 확인한다.
     * 호출자는 트랜잭션 안에서 이 메서드를 호출해야 하며, 반환된 User를 이용해 저장해야 한다.
     */
    public User lockAndValidateForWrite(Long parentUserId) {
        User parentUser = userRepository.findByIdForUpdate(parentUserId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        validate(parentUser);
        return parentUser;
    }

    /**
     * 스케줄러처럼 HTTP 예외를 반환할 수 없는 건강정보 쓰기 작업에서 사용한다.
     * 동의가 철회된 계정은 같은 사용자 행을 잠근 상태에서 빈 값으로 반환하여 저장을 건너뛴다.
     */
    public Optional<User> findHealthInfoConsentingUserForWrite(Long parentUserId) {
        return userRepository.findByIdForUpdate(parentUserId)
                .filter(user -> Boolean.TRUE.equals(user.getHealthInfoAgreed()));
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
