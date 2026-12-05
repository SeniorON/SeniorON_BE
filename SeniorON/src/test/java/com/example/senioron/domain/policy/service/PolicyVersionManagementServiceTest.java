package com.example.senioron.domain.policy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.example.senioron.domain.admin.entity.Admin;
import com.example.senioron.domain.admin.entity.AdminActivityTargetType;
import com.example.senioron.domain.admin.entity.AdminActivityType;
import com.example.senioron.domain.admin.entity.AdminRole;
import com.example.senioron.domain.admin.entity.AdminStatus;
import com.example.senioron.domain.admin.service.AdminActivityLogService;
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
    private final AdminActivityLogService adminActivityLogService = mock(AdminActivityLogService.class);
    private PolicyVersionManagementService service;

    @BeforeEach
    void setUp() {
        service = new PolicyVersionManagementService(policyVersionRepository, adminActivityLogService);
    }

    @Test
    void registersPolicyVersionAndRecordsOperatorActivity() {
        Admin actor = admin();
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

        PolicyVersionResponse response = service.register(actor, request, "127.0.0.1");

        assertThat(response.policyVersionId()).isEqualTo(10L);
        assertThat(response.version()).isEqualTo("1.0.1");
        verify(adminActivityLogService).record(
                eq(actor),
                eq(AdminActivityType.POLICY_VERSION_REGISTERED),
                eq(AdminActivityTargetType.POLICY_VERSION),
                eq(10L),
                eq("HEALTH_INFO"),
                any(String.class),
                eq("127.0.0.1")
        );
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

        assertThatThrownBy(() -> service.register(admin(), request("1.0.0"), "127.0.0.1"))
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

    private Admin admin() {
        return Admin.builder()
                .adminId(1L)
                .email("operator@example.com")
                .name("운영자")
                .adminRole(AdminRole.SUPER)
                .status(AdminStatus.ACTIVE)
                .build();
    }
}
