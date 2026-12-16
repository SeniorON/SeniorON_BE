package com.example.senioron.domain.policy.service;

import com.example.senioron.domain.policy.dto.response.PolicyConsentVersionStatusResponse;
import com.example.senioron.domain.policy.entity.PolicyType;
import com.example.senioron.domain.policy.entity.PolicyVersion;
import com.example.senioron.domain.policy.entity.UserConsentHistory;
import com.example.senioron.domain.policy.repository.PolicyVersionRepository;
import com.example.senioron.domain.policy.repository.UserConsentHistoryRepository;
import com.example.senioron.domain.policy.support.AppVersion;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.Collection;
import java.util.Arrays;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class UserConsentHistoryService {

    private final PolicyVersionRepository policyVersionRepository;
    private final UserConsentHistoryRepository userConsentHistoryRepository;

    public void recordSignupConsents(User user, String appVersion) {
        validateApplicablePolicyVersions(appVersion, java.util.List.of(
                PolicyType.SERVICE_TERMS,
                PolicyType.PRIVACY_POLICY,
                PolicyType.AGE_OVER_14,
                PolicyType.MARKETING,
                PolicyType.HEALTH_INFO,
                PolicyType.LOCATION_INFO,
                PolicyType.FAMILY_INFO_PROVISION
        ));
        recordIfPresent(user, PolicyType.SERVICE_TERMS, user.getServiceTermsAgreed(), appVersion);
        recordIfPresent(user, PolicyType.PRIVACY_POLICY, user.getPrivacyPolicyAgreed(), appVersion);
        recordIfPresent(user, PolicyType.AGE_OVER_14, user.getAgeOver14Agreed(), appVersion);
        recordIfPresent(user, PolicyType.MARKETING, user.getMarketingAgreed(), appVersion);
        recordIfPresent(user, PolicyType.HEALTH_INFO, user.getHealthInfoAgreed(), appVersion);
        recordIfPresent(user, PolicyType.LOCATION_INFO, user.getLocationInfoAgreed(), appVersion);
        recordIfPresent(user, PolicyType.FAMILY_INFO_PROVISION, user.getFamilyInfoProvisionAgreed(), appVersion);
    }

    public void recordConsentChange(
            User user,
            PolicyType policyType,
            Boolean agreed,
            String appVersion
    ) {
        recordIfPresent(user, policyType, agreed, appVersion);
    }

    @Transactional(readOnly = true)
    public List<PolicyConsentVersionStatusResponse> getPolicyConsentVersionStatuses(User user) {
        LocalDateTime now = LocalDateTime.now();
        return Arrays.stream(PolicyType.values())
                .map(policyType -> new PolicyConsentVersionStatusResponse(
                        policyType,
                        findCurrentVersion(policyType, now),
                        findAgreedVersion(user, policyType)
                ))
                .toList();
    }

    /**
     * 요청한 앱 버전에서 각 동의 항목에 적용 가능한 약관 버전이 존재하는지 먼저 검증한다.
     * 약관 종류별로 개정 시점이 달라도, 요청 앱 버전 이하의 최신 버전을 재사용할 수 있다.
     */
    public void validateApplicablePolicyVersions(String appVersion, Collection<PolicyType> policyTypes) {
        AppVersion requestedVersion = parseAppVersion(appVersion);
        List<PolicyType> distinctPolicyTypes = policyTypes.stream()
                .distinct()
                .toList();
        validatePolicyTypesRegistered(distinctPolicyTypes);
        distinctPolicyTypes.stream()
                .forEach(policyType -> resolveApplicablePolicyVersion(policyType, requestedVersion));
    }

    private void validatePolicyTypesRegistered(Collection<PolicyType> policyTypes) {
        boolean hasUnregisteredPolicyType = policyTypes.stream()
                .anyMatch(policyType -> !policyVersionRepository.existsByPolicyType(policyType));
        if (hasUnregisteredPolicyType) {
            throw new BusinessException(ErrorCode.POLICY_VERSION_NOT_REGISTERED);
        }
    }

    private void recordIfPresent(
            User user,
            PolicyType policyType,
            Boolean agreed,
            String appVersion
    ) {
        if (agreed == null) {
            return;
        }

        PolicyVersion policyVersion = resolveApplicablePolicyVersion(policyType, appVersion);
        boolean alreadyRecorded = userConsentHistoryRepository
                .findTopByUserUsersIdAndPolicyVersionPolicyTypeOrderByCreatedAtDescConsentHistoryIdDesc(
                        user.getUsersId(),
                        policyType
                )
                .filter(history -> history.getPolicyVersion().getPolicyVersionId()
                        .equals(policyVersion.getPolicyVersionId()))
                .filter(history -> history.getAgreed().equals(agreed))
                .isPresent();

        if (alreadyRecorded) {
            return;
        }

        userConsentHistoryRepository.save(UserConsentHistory.builder()
                .user(user)
                .policyVersion(policyVersion)
                .agreed(agreed)
                .build());
    }

    private PolicyVersion resolveApplicablePolicyVersion(PolicyType policyType, String appVersion) {
        return resolveApplicablePolicyVersion(policyType, parseAppVersion(appVersion));
    }

    private PolicyVersion resolveApplicablePolicyVersion(PolicyType policyType, AppVersion requestedVersion) {
        return policyVersionRepository.findAllByPolicyType(policyType).stream()
                .filter(policyVersion -> AppVersion.from(policyVersion.getVersion())
                        .compareTo(requestedVersion) <= 0)
                .max(Comparator.comparing(policyVersion -> AppVersion.from(policyVersion.getVersion())))
                .orElseThrow(() -> new BusinessException(ErrorCode.POLICY_VERSION_NOT_REGISTERED));
    }

    private String findCurrentVersion(PolicyType policyType, LocalDateTime now) {
        return policyVersionRepository.findAllByPolicyType(policyType).stream()
                .filter(policyVersion -> !policyVersion.getEffectiveAt().isAfter(now))
                .max(Comparator.comparing(policyVersion -> AppVersion.from(policyVersion.getVersion())))
                .map(PolicyVersion::getVersion)
                .orElse(null);
    }

    private String findAgreedVersion(User user, PolicyType policyType) {
        if (user.getUsersId() == null) {
            return null;
        }

        return userConsentHistoryRepository
                .findTopByUserUsersIdAndPolicyVersionPolicyTypeAndAgreedTrueOrderByCreatedAtDescConsentHistoryIdDesc(
                        user.getUsersId(), policyType
                )
                .map(history -> history.getPolicyVersion().getVersion())
                .orElse(null);
    }

    private AppVersion parseAppVersion(String appVersion) {
        try {
            return AppVersion.from(appVersion);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_APP_VERSION);
        }
    }

}
