package com.example.senioron.domain.policy.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.senioron.domain.policy.entity.PolicyType;
import com.example.senioron.domain.policy.entity.PolicyVersion;
import com.example.senioron.domain.policy.entity.UserConsentHistory;
import com.example.senioron.domain.policy.service.UserConsentHistoryService;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.domain.user.repository.UserRepository;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;

@DataJpaTest
class PolicyVersionRepositoryTest {

    @Autowired
    private PolicyVersionRepository policyVersionRepository;

    @Autowired
    private UserConsentHistoryRepository userConsentHistoryRepository;

    @Autowired
    private UserRepository userRepository;

    @Test
    void rejectsDuplicatePolicyTypeAndVersion() {
        policyVersionRepository.saveAndFlush(policyVersion(PolicyType.HEALTH_INFO, "2026-12-05"));

        assertThatThrownBy(() -> policyVersionRepository.saveAndFlush(
                policyVersion(PolicyType.HEALTH_INFO, "2026-12-05")
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void preservesEachConsentChangeAsANewHistoryRow() {
        User user = userRepository.saveAndFlush(User.builder()
                .loginId("consent-history-" + UUID.randomUUID())
                .email("consent-history-" + UUID.randomUUID() + "@test.com")
                .password("encoded-password")
                .name("테스트 사용자")
                .role(Role.PARENT)
                .build());
        PolicyVersion policyVersion = policyVersionRepository.saveAndFlush(
                policyVersion(PolicyType.HEALTH_INFO, "2026-12-05")
        );

        userConsentHistoryRepository.saveAndFlush(UserConsentHistory.builder()
                .user(user)
                .policyVersion(policyVersion)
                .agreed(true)
                .build());
        userConsentHistoryRepository.saveAndFlush(UserConsentHistory.builder()
                .user(user)
                .policyVersion(policyVersion)
                .agreed(false)
                .build());

        assertThat(userConsentHistoryRepository.count()).isEqualTo(2L);
    }

    @Test
    void recordsConsentChangeAgainstLatestRegisteredVersionNotGreaterThanAppVersion() {
        User user = userRepository.saveAndFlush(User.builder()
                .loginId("consent-policy-" + UUID.randomUUID())
                .email("consent-policy-" + UUID.randomUUID() + "@test.com")
                .password("encoded-password")
                .name("테스트 사용자")
                .role(Role.PARENT)
                .build());
        LocalDateTime now = LocalDateTime.now();
        policyVersionRepository.saveAndFlush(policyVersion(
                PolicyType.HEALTH_INFO,
                "1.0.0",
                now.minusDays(1)
        ));
        PolicyVersion current = policyVersionRepository.saveAndFlush(policyVersion(
                PolicyType.HEALTH_INFO,
                "1.0.1",
                now.minusMinutes(1)
        ));
        policyVersionRepository.saveAndFlush(policyVersion(
                PolicyType.HEALTH_INFO,
                "1.0.2",
                now.plusDays(1)
        ));

        UserConsentHistoryService userConsentHistoryService = new UserConsentHistoryService(
                policyVersionRepository,
                userConsentHistoryRepository
        );
        userConsentHistoryService.recordConsentChange(user, PolicyType.HEALTH_INFO, true, "1.0.1");

        assertThat(userConsentHistoryRepository.findAll())
                .singleElement()
                .satisfies(history -> {
                    assertThat(history.getPolicyVersion().getPolicyVersionId())
                            .isEqualTo(current.getPolicyVersionId());
                    assertThat(history.getAgreed()).isTrue();
                });
    }

    @Test
    void skipsDuplicateConsentHistoryButRecordsSameConsentForRevisedPolicy() {
        User user = userRepository.saveAndFlush(User.builder()
                .loginId("consent-revision-" + UUID.randomUUID())
                .email("consent-revision-" + UUID.randomUUID() + "@test.com")
                .password("encoded-password")
                .name("테스트 사용자")
                .role(Role.PARENT)
                .build());
        policyVersionRepository.saveAndFlush(policyVersion(PolicyType.HEALTH_INFO, "1.0.0"));
        policyVersionRepository.saveAndFlush(policyVersion(PolicyType.HEALTH_INFO, "1.0.1"));
        UserConsentHistoryService userConsentHistoryService = new UserConsentHistoryService(
                policyVersionRepository,
                userConsentHistoryRepository
        );

        userConsentHistoryService.recordConsentChange(user, PolicyType.HEALTH_INFO, true, "1.0.0");
        userConsentHistoryService.recordConsentChange(user, PolicyType.HEALTH_INFO, true, "1.0.0");
        userConsentHistoryService.recordConsentChange(user, PolicyType.HEALTH_INFO, true, "1.0.1");

        assertThat(userConsentHistoryRepository.findAll())
                .hasSize(2)
                .extracting(history -> history.getPolicyVersion().getVersion())
                .containsExactlyInAnyOrder("1.0.0", "1.0.1");
    }

    @Test
    void validatesRequestedPolicyTypesAgainstTheLatestVersionNotGreaterThanAppVersion() {
        policyVersionRepository.saveAndFlush(policyVersion(PolicyType.HEALTH_INFO, "1.0.0"));
        policyVersionRepository.saveAndFlush(policyVersion(PolicyType.LOCATION_INFO, "1.0.1"));
        UserConsentHistoryService service = new UserConsentHistoryService(
                policyVersionRepository, userConsentHistoryRepository);

        service.validateApplicablePolicyVersions("1.0.1", java.util.List.of(PolicyType.HEALTH_INFO));

        assertThatThrownBy(() -> service.validateApplicablePolicyVersions(
                "1.0.1", java.util.List.of(PolicyType.MARKETING)))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getCode())
                                .isEqualTo(ErrorCode.POLICY_VERSION_NOT_REGISTERED));
        service.validateApplicablePolicyVersions("9.9.9", java.util.List.of(PolicyType.HEALTH_INFO));
    }

    @Test
    void requiresAnInitialRegistrationForEveryPolicyTypeDuringSignupValidation() {
        Arrays.stream(PolicyType.values())
                .filter(policyType -> policyType != PolicyType.FAMILY_INFO_PROVISION)
                .forEach(policyType -> policyVersionRepository.saveAndFlush(
                        policyVersion(policyType, "1.0.0")
                ));
        UserConsentHistoryService service = new UserConsentHistoryService(
                policyVersionRepository, userConsentHistoryRepository);

        assertThatThrownBy(() -> service.validateApplicablePolicyVersions(
                "1.0.1", Arrays.asList(PolicyType.values())))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getCode())
                                .isEqualTo(ErrorCode.POLICY_VERSION_NOT_REGISTERED));
    }

    @Test
    void acceptsSignupAppVersionWhenAllPolicyTypesHaveOlderRegisteredVersions() {
        Arrays.stream(PolicyType.values())
                .forEach(policyType -> policyVersionRepository.saveAndFlush(
                        policyVersion(policyType, "1.0.0")
                ));
        UserConsentHistoryService service = new UserConsentHistoryService(
                policyVersionRepository, userConsentHistoryRepository);

        service.validateApplicablePolicyVersions("1.0.1", Arrays.asList(PolicyType.values()));
    }

    @Test
    void returnsCurrentEffectiveAndLatestAgreedVersionForEachPolicyType() {
        User user = userRepository.saveAndFlush(User.builder()
                .loginId("consent-status-" + UUID.randomUUID())
                .email("consent-status-" + UUID.randomUUID() + "@test.com")
                .password("encoded-password")
                .name("테스트 사용자")
                .role(Role.PARENT)
                .build());
        LocalDateTime now = LocalDateTime.now();
        PolicyVersion agreedVersion = policyVersionRepository.saveAndFlush(policyVersion(
                PolicyType.LOCATION_INFO, "1.0.0", now.minusDays(10)
        ));
        policyVersionRepository.saveAndFlush(policyVersion(
                PolicyType.LOCATION_INFO, "1.1.0", now.minusDays(1)
        ));
        policyVersionRepository.saveAndFlush(policyVersion(
                PolicyType.LOCATION_INFO, "1.2.0", now.plusDays(1)
        ));
        userConsentHistoryRepository.saveAndFlush(UserConsentHistory.builder()
                .user(user)
                .policyVersion(agreedVersion)
                .agreed(true)
                .build());

        UserConsentHistoryService service = new UserConsentHistoryService(
                policyVersionRepository, userConsentHistoryRepository);

        assertThat(service.getPolicyConsentVersionStatuses(user))
                .anySatisfy(status -> {
                    assertThat(status.policyType()).isEqualTo(PolicyType.LOCATION_INFO);
                    assertThat(status.currentVersion()).isEqualTo("1.1.0");
                    assertThat(status.agreedVersion()).isEqualTo("1.0.0");
                });
    }

    private PolicyVersion policyVersion(PolicyType policyType, String version) {
        return policyVersion(policyType, version, LocalDateTime.of(2026, 12, 5, 0, 0));
    }

    private PolicyVersion policyVersion(
            PolicyType policyType,
            String version,
            LocalDateTime effectiveAt
    ) {
        return PolicyVersion.builder()
                .policyType(policyType)
                .version(version)
                .effectiveAt(effectiveAt)
                .contentUrl("https://senioron.site/policies/" + policyType.name().toLowerCase())
                .build();
    }
}
