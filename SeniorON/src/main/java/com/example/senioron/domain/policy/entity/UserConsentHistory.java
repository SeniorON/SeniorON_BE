package com.example.senioron.domain.policy.entity;

import com.example.senioron.common.entity.BaseEntity;
import com.example.senioron.domain.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(
        name = "user_consent_history",
        indexes = {
                @Index(
                        name = "idx_user_consent_history_user_created_at",
                        columnList = "users_id, created_at"
                ),
                @Index(
                        name = "idx_user_consent_history_policy_version",
                        columnList = "policy_version_id"
                )
        }
)
@Getter
@Builder
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserConsentHistory extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "consent_history_id")
    private Long consentHistoryId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "users_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_user_consent_history_users")
    )
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "policy_version_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_user_consent_history_policy_version")
    )
    private PolicyVersion policyVersion;

    @Column(name = "agreed", nullable = false)
    private Boolean agreed;
}
