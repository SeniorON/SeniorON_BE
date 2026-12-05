CREATE TABLE policy_version (
    policy_version_id BIGINT NOT NULL AUTO_INCREMENT,
    policy_type VARCHAR(50) NOT NULL,
    version VARCHAR(100) NOT NULL,
    effective_at DATETIME(6) NOT NULL,
    content_url VARCHAR(2048) NOT NULL,
    created_at DATETIME(6) NULL,
    updated_at DATETIME(6) NULL,

    PRIMARY KEY (policy_version_id),

    CONSTRAINT uk_policy_version_type_version
        UNIQUE (policy_type, version),

    INDEX idx_policy_version_type_effective_at (policy_type, effective_at)
);

CREATE TABLE user_consent_history (
    consent_history_id BIGINT NOT NULL AUTO_INCREMENT,
    users_id BIGINT NOT NULL,
    policy_version_id BIGINT NOT NULL,
    agreed BIT NOT NULL,
    created_at DATETIME(6) NULL,
    updated_at DATETIME(6) NULL,

    PRIMARY KEY (consent_history_id),

    CONSTRAINT fk_user_consent_history_users
        FOREIGN KEY (users_id)
            REFERENCES users (users_id),

    CONSTRAINT fk_user_consent_history_policy_version
        FOREIGN KEY (policy_version_id)
            REFERENCES policy_version (policy_version_id),

    INDEX idx_user_consent_history_user_created_at (users_id, created_at),
    INDEX idx_user_consent_history_policy_version (policy_version_id)
);
