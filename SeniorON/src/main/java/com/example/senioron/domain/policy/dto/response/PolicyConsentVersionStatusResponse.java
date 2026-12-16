package com.example.senioron.domain.policy.dto.response;

import com.example.senioron.domain.policy.entity.PolicyType;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "약관별 현재 시행 버전 및 사용자 동의 버전")
public record PolicyConsentVersionStatusResponse(
        @Schema(description = "약관 종류", example = "LOCATION_INFO") PolicyType policyType,
        @Schema(description = "현재 시점에 시행 중인 최신 약관 버전", example = "1.2.0") String currentVersion,
        @Schema(description = "사용자가 가장 최근에 동의한 약관 버전", example = "1.1.0") String agreedVersion
) {
}
