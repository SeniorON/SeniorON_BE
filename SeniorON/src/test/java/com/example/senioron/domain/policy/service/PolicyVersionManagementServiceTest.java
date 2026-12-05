package com.example.senioron.domain.policy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.example.senioron.domain.policy.dto.request.PolicyVersionCreateRequest;
import com.example.senioron.domain.policy.dto.response.PolicyVersionResponse;
import com.example.senioron.domain.policy.entity.PolicyType;
import com.example.senioron.domain.policy.entity.PolicyVersion;
import com.example.senioron.domain.policy.repository.PolicyVersionRepository;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PolicyVersionManagementServiceTest {

    private final PolicyVersionRepository policyVersionRepository = mock(PolicyVersionRepository.class);
    private PolicyVersionManagementService service;

    @BeforeEach
    void setUp() {
        service = new PolicyVersionManagementService(policyVersionRepository);
    }

    @Test
    void registersPolicyVersionWithoutAuthentication() {
        PolicyVersionCreateRequest request = request("1.0.1");
        PolicyVersion saved = PolicyVersion.builder()
                .policyVersionId(10L)
                .policyType(PolicyType.HEALTH_INFO)
                .version("1.0.1")
                .contentUrl("https://example.com/policies/health/1.0.1")
                .effectiveAt(request.effectiveAt())
                .build();

        given(policyVersionRepository.findAllByPolicyType(PolicyType.HEALTH_INFO)).willReturn(List.of());
        given(policyVersionRepository.saveAndFlush(any(PolicyVersion.class))).willReturn(saved);

        PolicyVersionResponse response = service.register(request);

        assertThat(response.policyVersionId()).isEqualTo(10L);
        assertThat(response.version()).isEqualTo("1.0.1");
    }

    @Test
    void rejectsNumericallyEquivalentVersionForSamePolicyType() {
        PolicyVersion existing = PolicyVersion.builder()
                .policyVersionId(1L)
                .policyType(PolicyType.HEALTH_INFO)
                .version("1.0")
                .contentUrl("https://example.com/policies/health/1.0")
                .effectiveAt(LocalDateTime.of(2026, 1, 1, 0, 0))
                .build();
        given(policyVersionRepository.findAllByPolicyType(PolicyType.HEALTH_INFO)).willReturn(List.of(existing));

        assertThatThrownBy(() -> service.register(request("1.0.0")))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_POLICY_VERSION.getCode()));
    }

    private PolicyVersionCreateRequest request(String version) {
        return new PolicyVersionCreateRequest(
                PolicyType.HEALTH_INFO,
                version,
                "https://example.com/policies/health/" + version,
                LocalDateTime.of(2026, 1, 1, 0, 0)
        );
    }

}
