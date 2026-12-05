package com.example.senioron.domain.permission.support;

import com.example.senioron.domain.permission.repository.SeniorPermissionSettingRepository;
import com.example.senioron.domain.senior.entity.Senior;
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

    public void validate(Senior senior) {
        if (!isLocationSharingEnabled(senior)) {
            throw new BusinessException(ErrorCode.SENIOR_LOCATION_SHARING_DISABLED);
        }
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
}
