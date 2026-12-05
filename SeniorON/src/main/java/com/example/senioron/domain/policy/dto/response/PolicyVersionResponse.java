package com.example.senioron.domain.policy.dto.response;

import com.example.senioron.domain.policy.entity.PolicyType;
import com.example.senioron.domain.policy.entity.PolicyVersion;
import java.time.LocalDateTime;

public record PolicyVersionResponse(
        Long policyVersionId,
        PolicyType policyType,
        String version,
        String contentUrl,
        LocalDateTime effectiveAt,
        LocalDateTime createdAt
) {

    public static PolicyVersionResponse from(PolicyVersion policyVersion) {
        return new PolicyVersionResponse(
                policyVersion.getPolicyVersionId(),
                policyVersion.getPolicyType(),
                policyVersion.getVersion(),
                policyVersion.getContentUrl(),
                policyVersion.getEffectiveAt(),
                policyVersion.getCreatedAt()
        );
    }
}
