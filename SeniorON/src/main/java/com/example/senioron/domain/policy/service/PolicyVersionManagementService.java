package com.example.senioron.domain.policy.service;

import com.example.senioron.domain.policy.dto.request.PolicyVersionCreateRequest;
import com.example.senioron.domain.policy.dto.response.PolicyVersionResponse;
import com.example.senioron.domain.policy.entity.PolicyVersion;
import com.example.senioron.domain.policy.repository.PolicyVersionRepository;
import com.example.senioron.domain.policy.support.AppVersion;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PolicyVersionManagementService {

    private final PolicyVersionRepository policyVersionRepository;

    @Transactional
    public PolicyVersionResponse register(PolicyVersionCreateRequest request) {
        AppVersion requestedVersion = parseAppVersion(request.version());
        boolean duplicateVersion = policyVersionRepository.findAllByPolicyType(request.policyType()).stream()
                .map(policyVersion -> parseAppVersion(policyVersion.getVersion()))
                .anyMatch(existingVersion -> existingVersion.compareTo(requestedVersion) == 0);
        if (duplicateVersion) {
            throw new BusinessException(ErrorCode.DUPLICATE_POLICY_VERSION);
        }

        PolicyVersion policyVersion;
        try {
            policyVersion = policyVersionRepository.saveAndFlush(PolicyVersion.builder()
                    .policyType(request.policyType())
                    .version(request.version())
                    .contentUrl(request.contentUrl())
                    .effectiveAt(request.effectiveAt())
                    .build());
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(ErrorCode.DUPLICATE_POLICY_VERSION);
        }

        return PolicyVersionResponse.from(policyVersion);
    }

    private AppVersion parseAppVersion(String value) {
        try {
            return AppVersion.from(value);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_APP_VERSION);
        }
    }
}
