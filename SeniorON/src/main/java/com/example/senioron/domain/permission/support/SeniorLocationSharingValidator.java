package com.example.senioron.domain.permission.support;

import com.example.senioron.domain.permission.repository.SeniorPermissionSettingRepository;
import com.example.senioron.domain.senior.entity.Senior;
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
public class SeniorLocationSharingValidator {

    private final SeniorPermissionSettingRepository settingRepository;
    private final UserRepository userRepository;

    public void validate(Senior senior) {
        if (isLocationInfoConsentNotGranted(senior)) {
            throw new BusinessException(ErrorCode.LOCATION_INFO_CONSENT_REQUIRED);
        }

        if (!isLocationSharingEnabled(senior)) {
            throw new BusinessException(ErrorCode.SENIOR_LOCATION_SHARING_DISABLED);
        }
    }

    public boolean isLocationSharingAllowed(Senior senior) {
        return !isLocationInfoConsentNotGranted(senior) && isLocationSharingEnabled(senior);
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public boolean isLocationSharingEnabled(Senior senior) {
        if (senior == null || senior.getSeniorId() == null) {
            return true;
        }

        return settingRepository.findById(senior.getSeniorId())
                .map(setting -> Boolean.TRUE.equals(setting.getLocationEnabled()))
                .orElse(true);
    }

    private boolean isLocationInfoConsentNotGranted(Senior senior) {
        if (senior == null || senior.getParentUser() == null) {
            return false;
        }

        User parentUser = senior.getParentUser();
        if (parentUser.getUsersId() != null) {
            parentUser = userRepository.findById(parentUser.getUsersId()).orElse(parentUser);
        }

        return !Boolean.TRUE.equals(parentUser.getLocationInfoAgreed());
    }
}
