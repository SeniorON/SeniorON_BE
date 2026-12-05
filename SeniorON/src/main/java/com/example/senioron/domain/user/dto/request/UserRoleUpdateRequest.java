package com.example.senioron.domain.user.dto.request;

import com.example.senioron.domain.user.entity.Role;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class UserRoleUpdateRequest {

    @NotNull
    private Role role;

    /**
     * CHILD에서 PARENT로 변경할 때만 필수입니다.
     */
    private Boolean agreeLocationInfo;

    /**
     * 위치정보 동의를 함께 변경할 때 필수입니다.
     */
    @Pattern(regexp = "\\d+(?:\\.\\d+)*", message = "앱 버전은 숫자와 점으로만 입력해 주세요.")
    private String appVersion;
}
