package com.example.senioron.domain.user.dto.response;

import com.example.senioron.domain.policy.dto.response.PolicyConsentVersionStatusResponse;
import com.example.senioron.domain.user.entity.User;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import lombok.Builder;
import lombok.Getter;
import java.util.List;

@Getter
@Builder
@JsonPropertyOrder({
        "serviceTermsAgreed",
        "privacyPolicyAgreed",
        "ageOver14Agreed",
        "marketingAgreed",
        "healthInfoAgreed",
        "locationInfoAgreed",
        "familyInfoProvisionAgreed",
        "policyVersionStatuses"
})
public class UserConsentResponse {

    private Boolean serviceTermsAgreed;
    private Boolean privacyPolicyAgreed;
    private Boolean ageOver14Agreed;
    private Boolean marketingAgreed;
    private Boolean healthInfoAgreed;
    private Boolean locationInfoAgreed;
    private Boolean familyInfoProvisionAgreed;
    private List<PolicyConsentVersionStatusResponse> policyVersionStatuses;

    public static UserConsentResponse from(User user) {
        return from(user, null);
    }

    public static UserConsentResponse from(
            User user,
            List<PolicyConsentVersionStatusResponse> policyVersionStatuses
    ) {
        return UserConsentResponse.builder()
                .serviceTermsAgreed(user.getServiceTermsAgreed())
                .privacyPolicyAgreed(user.getPrivacyPolicyAgreed())
                .ageOver14Agreed(user.getAgeOver14Agreed())
                .marketingAgreed(user.getMarketingAgreed())
                .healthInfoAgreed(user.getHealthInfoAgreed())
                .locationInfoAgreed(user.getLocationInfoAgreed())
                .familyInfoProvisionAgreed(user.getFamilyInfoProvisionAgreed())
                .policyVersionStatuses(policyVersionStatuses)
                .build();
    }
}
