package com.example.senioron.domain.policy.repository;

import com.example.senioron.domain.policy.entity.PolicyType;
import com.example.senioron.domain.policy.entity.UserConsentHistory;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserConsentHistoryRepository extends JpaRepository<UserConsentHistory, Long> {

    Optional<UserConsentHistory> findTopByUserUsersIdAndPolicyVersionPolicyTypeOrderByCreatedAtDescConsentHistoryIdDesc(
            Long usersId,
            PolicyType policyType
    );

    Optional<UserConsentHistory> findTopByUserUsersIdAndPolicyVersionPolicyTypeAndAgreedTrueOrderByCreatedAtDescConsentHistoryIdDesc(
            Long usersId,
            PolicyType policyType
    );
}
