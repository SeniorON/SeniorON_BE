package com.example.senioron.domain.policy.service;

import com.example.senioron.domain.policy.entity.PolicyType;
import com.example.senioron.domain.policy.entity.PolicyVersion;
import com.example.senioron.domain.policy.entity.UserConsentHistory;
import com.example.senioron.domain.policy.repository.PolicyVersionRepository;
import com.example.senioron.domain.policy.repository.UserConsentHistoryRepository;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class UserConsentHistoryService {

    private final PolicyVersionRepository policyVersionRepository;
    private final UserConsentHistoryRepository userConsentHistoryRepository;

    public void recordSignupConsents(User user) {
        LocalDateTime now = LocalDateTime.now();

        recordIfPresent(user, PolicyType.SERVICE_TERMS, user.getServiceTermsAgreed(), now);
        recordIfPresent(user, PolicyType.PRIVACY_POLICY, user.getPrivacyPolicyAgreed(), now);
        recordIfPresent(user, PolicyType.AGE_OVER_14, user.getAgeOver14Agreed(), now);
        recordIfPresent(user, PolicyType.MARKETING, user.getMarketingAgreed(), now);
        recordIfPresent(user, PolicyType.HEALTH_INFO, user.getHealthInfoAgreed(), now);
        recordIfPresent(user, PolicyType.LOCATION_INFO, user.getLocationInfoAgreed(), now);
        recordIfPresent(user, PolicyType.FAMILY_INFO_PROVISION, user.getFamilyInfoProvisionAgreed(), now);
    }

    public void recordConsentChange(User user, PolicyType policyType, Boolean agreed) {
        recordIfPresent(user, policyType, agreed, LocalDateTime.now());
    }

    private void recordIfPresent(
            User user,
            PolicyType policyType,
            Boolean agreed,
            LocalDateTime now
    ) {
        if (agreed == null) {
            return;
        }

        PolicyVersion policyVersion = policyVersionRepository
                .findFirstByPolicyTypeAndEffectiveAtLessThanEqualOrderByEffectiveAtDescPolicyVersionIdDesc(
                        policyType,
                        now
                )
                .orElseThrow(() -> new BusinessException(ErrorCode.ACTIVE_POLICY_VERSION_NOT_FOUND));

        userConsentHistoryRepository.save(UserConsentHistory.builder()
                .user(user)
                .policyVersion(policyVersion)
                .agreed(agreed)
                .build());
    }
}
