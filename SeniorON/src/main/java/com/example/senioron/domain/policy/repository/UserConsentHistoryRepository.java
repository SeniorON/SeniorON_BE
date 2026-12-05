package com.example.senioron.domain.policy.repository;

import com.example.senioron.domain.policy.entity.UserConsentHistory;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserConsentHistoryRepository extends JpaRepository<UserConsentHistory, Long> {
}
