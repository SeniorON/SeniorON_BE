package com.example.senioron.domain.user.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class MedicationConsentUpdateRequest {

    @NotNull(message = "복약 정보 동의 여부를 입력해 주세요.")
    private Boolean medicationConsent;

    @NotBlank(message = "앱 버전을 입력해 주세요.")
    @Pattern(regexp = "\\d+(?:\\.\\d+)*", message = "앱 버전은 숫자와 점으로만 입력해 주세요.")
    private String appVersion;
}
