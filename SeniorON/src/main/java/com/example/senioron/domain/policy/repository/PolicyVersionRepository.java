package com.example.senioron.domain.policy.repository;

import com.example.senioron.domain.policy.entity.PolicyType;
import com.example.senioron.domain.policy.entity.PolicyVersion;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PolicyVersionRepository extends JpaRepository<PolicyVersion, Long> {

    Optional<PolicyVersion> findByPolicyTypeAndVersion(PolicyType policyType, String version);

    List<PolicyVersion> findAllByPolicyType(PolicyType policyType);

    boolean existsByPolicyType(PolicyType policyType);
}
