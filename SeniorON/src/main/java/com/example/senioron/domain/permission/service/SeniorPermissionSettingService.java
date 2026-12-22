package com.example.senioron.domain.permission.service;

import com.example.senioron.domain.family.repository.FamilyMemberRepository;
import com.example.senioron.domain.device.repository.DeviceRepository;
import com.example.senioron.domain.event.entity.EventType;
import com.example.senioron.domain.event.repository.EventRepository;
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
import lombok.RequiredArgsConstructor;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SeniorPermissionSettingService {

    private final SeniorPermissionSettingRepository seniorPermissionSettingRepository;
    private final SeniorRepository seniorRepository;
    private final UserRepository userRepository;
    private final FamilyMemberRepository familyMemberRepository;
    private final DeviceRepository deviceRepository;
    private final EventRepository eventRepository;

    @Transactional
    public SeniorPermissionSettingResponse getSetting(User principal, Long seniorId) {
        User user = resolveCurrentUser(principal);
        Senior senior = seniorRepository.findById(seniorId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SENIOR_NOT_FOUND));

        if (senior.getFamily() == null
                || !familyMemberRepository.existsByUserAndFamily(user, senior.getFamily())) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }

        SeniorPermissionSetting setting = seniorPermissionSettingRepository.findById(senior.getSeniorId())
                .orElseGet(() -> createDefaultSetting(senior));
        return SeniorPermissionSettingResponse.from(setting);
    }

    @Transactional
    public SeniorPermissionSettingResponse updateMySetting(
            User principal,
            SeniorPermissionSettingUpdateRequest request
    ) {
        User user = resolveCurrentUser(principal);
        if (user.getRole() != Role.PARENT) {
            throw new BusinessException(ErrorCode.SENIOR_PERMISSION_SETTING_PARENT_ONLY);
        }
        if (request == null || !request.hasAnyValue()) {
            throw new BusinessException(ErrorCode.SENIOR_PERMISSION_SETTING_UPDATE_EMPTY);
        }

        Senior senior = seniorRepository.findByParentUser(user)
                .orElseThrow(() -> new BusinessException(ErrorCode.SENIOR_NOT_FOUND));
        if (Boolean.TRUE.equals(request.getLocationEnabled())) {
            validateLocationInfoConsent(senior);
        }
        SeniorPermissionSetting setting = seniorPermissionSettingRepository.findById(senior.getSeniorId())
                .orElseGet(() -> createDefaultSetting(senior));

        setting.update(request.getLocationEnabled(), request.getInactivityDetectionEnabled());

        return SeniorPermissionSettingResponse.from(setting);
    }

    /**
     * 위치정보 약관 철회 시, 본인 시니어의 위치 공유를 중단하고 기존 위치 정보를 제거한다.
     * 시니어 프로필이 아직 없는 계정은 제거할 위치 정보도 없으므로 처리하지 않는다.
     */
    @Transactional
    public void disableLocationSharingForConsentWithdrawal(User user) {
        if (user == null || user.getRole() != Role.PARENT) {
            return;
        }

        seniorRepository.findByParentUser(user).ifPresent(senior -> {
            SeniorPermissionSetting setting = seniorPermissionSettingRepository
                    .findById(senior.getSeniorId())
                    .orElseGet(() -> createDefaultSetting(senior));

            setting.update(false, null);
            seniorPermissionSettingRepository.saveAndFlush(setting);
            clearLocationInformation(senior);
        });
    }

    private void clearLocationInformation(Senior senior) {
        senior.clearLocationInformation();
        seniorRepository.saveAndFlush(senior);

        User parentUser = senior.getParentUser();
        if (parentUser != null) {
            deviceRepository.clearLocationByUser(parentUser);
        }

        eventRepository.clearLocationBySeniorAndEventTypes(
                senior,
                List.of(EventType.OUTING_RETURN, EventType.SOS, EventType.INACTIVITY)
        );
    }

    private void validateLocationInfoConsent(Senior senior) {
        if (!isLocationInfoConsentGranted(senior)) {
            throw new BusinessException(ErrorCode.LOCATION_INFO_CONSENT_REQUIRED);
        }
    }

    private boolean isLocationInfoConsentGranted(Senior senior) {
        User parentUser = senior.getParentUser();
        if (parentUser == null) {
            return true;
        }

        if (parentUser.getUsersId() != null) {
            parentUser = userRepository.findById(parentUser.getUsersId()).orElse(parentUser);
        }

        return Boolean.TRUE.equals(parentUser.getLocationInfoAgreed());
    }

    private SeniorPermissionSetting createDefaultSetting(Senior senior) {
        try {
            SeniorPermissionSetting setting = SeniorPermissionSetting.builder()
                    .senior(senior)
                    .locationEnabled(isLocationInfoConsentGranted(senior))
                    .inactivityDetectionEnabled(true)
                    .build();
            return seniorPermissionSettingRepository.saveAndFlush(setting);
        } catch (DataIntegrityViolationException e) {
            return seniorPermissionSettingRepository.findById(senior.getSeniorId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        }
    }

    private User resolveCurrentUser(User principal) {
        if (principal == null) {
            throw new BusinessException(ErrorCode.USER_NOT_AUTHENTICATED);
        }
        return userRepository.findById(principal.getUsersId())
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
    }
}
