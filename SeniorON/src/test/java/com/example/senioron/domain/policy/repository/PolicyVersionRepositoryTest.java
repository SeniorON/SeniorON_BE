package com.example.senioron.domain.policy.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.senioron.domain.policy.entity.PolicyType;
import com.example.senioron.domain.policy.entity.PolicyVersion;
import com.example.senioron.domain.policy.entity.UserConsentHistory;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.domain.user.repository.UserRepository;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;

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

    private PolicyVersion policyVersion(PolicyType policyType, String version) {
        return PolicyVersion.builder()
                .policyType(policyType)
                .version(version)
                .effectiveAt(LocalDateTime.of(2026, 12, 5, 0, 0))
                .contentUrl("https://senioron.site/policies/" + policyType.name().toLowerCase())
                .build();
    }
}
