package com.example.senioron.domain.user.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class UserConsentUpdateRequest {

    @NotBlank(message = "앱 버전을 입력해 주세요.")
    @Pattern(regexp = "\\d+(?:\\.\\d+)*", message = "앱 버전은 숫자와 점으로만 입력해 주세요.")
    @Schema(example = "1.0.1")
    private String appVersion;

    private Boolean serviceTermsAgreed;
    private Boolean privacyPolicyAgreed;
    private Boolean ageOver14Agreed;
    private Boolean marketingAgreed;
    private Boolean healthInfoAgreed;
    private Boolean locationInfoAgreed;
    private Boolean familyInfoProvisionAgreed;

    public boolean hasConsentChange() {
        return serviceTermsAgreed != null
                || privacyPolicyAgreed != null
                || ageOver14Agreed != null
                || marketingAgreed != null
                || healthInfoAgreed != null
                || locationInfoAgreed != null
                || familyInfoProvisionAgreed != null;
    }
}
