package com.example.senioron.domain.policy.dto.request;

import com.example.senioron.domain.policy.entity.PolicyType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;

public record PolicyVersionCreateRequest(
        @NotNull PolicyType policyType,
        @NotBlank
        @Pattern(regexp = "\\d+(?:\\.\\d+)*", message = "버전은 숫자와 점으로만 입력해 주세요.")
        @Size(max = 100) @Schema(example = "1.0.1") String version,
        @NotBlank @Size(max = 2048) String contentUrl,
        @NotNull LocalDateTime effectiveAt
) {
}
