package com.example.senioron.domain.policy.repository;

import com.example.senioron.domain.policy.entity.PolicyType;
import com.example.senioron.domain.policy.entity.PolicyVersion;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PolicyVersionRepository extends JpaRepository<PolicyVersion, Long> {

    Optional<PolicyVersion> findByPolicyTypeAndVersion(PolicyType policyType, String version);

    Optional<PolicyVersion> findFirstByPolicyTypeAndEffectiveAtLessThanEqualOrderByEffectiveAtDescPolicyVersionIdDesc(
            PolicyType policyType,
            LocalDateTime effectiveAt
    );
}
