package com.example.senioron.domain.policy.service;

import com.example.senioron.domain.policy.entity.PolicyType;
import com.example.senioron.domain.policy.entity.PolicyVersion;
import com.example.senioron.domain.policy.entity.UserConsentHistory;
import com.example.senioron.domain.policy.repository.PolicyVersionRepository;
import com.example.senioron.domain.policy.repository.UserConsentHistoryRepository;
import com.example.senioron.domain.policy.support.AppVersion;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import java.util.Comparator;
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
        AppVersion requestedVersion;
        try {
            requestedVersion = AppVersion.from(appVersion);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_APP_VERSION);
        }

        return policyVersionRepository.findAllByPolicyType(policyType).stream()
                .filter(policyVersion -> AppVersion.from(policyVersion.getVersion())
                        .compareTo(requestedVersion) <= 0)
                .max(Comparator.comparing(policyVersion -> AppVersion.from(policyVersion.getVersion())))
                .orElseThrow(() -> new BusinessException(ErrorCode.POLICY_VERSION_NOT_REGISTERED));
    }
}
