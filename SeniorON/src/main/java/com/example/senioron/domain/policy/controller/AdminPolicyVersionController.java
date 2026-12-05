package com.example.senioron.domain.policy.controller;

import com.example.senioron.domain.admin.entity.Admin;
import com.example.senioron.domain.policy.dto.request.PolicyVersionCreateRequest;
import com.example.senioron.domain.policy.dto.response.PolicyVersionResponse;
import com.example.senioron.domain.policy.service.PolicyVersionManagementService;
import com.example.senioron.domain.user.service.ClientIpResolver;
import com.example.senioron.global.apiPayload.code.ResultCode;
import com.example.senioron.global.apiPayload.response.Response;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "관리자 약관 버전", description = "약관 버전 등록 API")
@RequestMapping("/api/admin/policy-versions")
@RequiredArgsConstructor
public class AdminPolicyVersionController {

    private final PolicyVersionManagementService policyVersionManagementService;
    private final ClientIpResolver clientIpResolver;

    @Operation(summary = "약관 버전 등록", description = "SUPER 관리자가 약관 종류별 앱 버전과 원문 URL을 등록합니다.")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Response<PolicyVersionResponse> register(
            @AuthenticationPrincipal Admin admin,
            @Valid @RequestBody PolicyVersionCreateRequest request,
            HttpServletRequest servletRequest
    ) {
        return Response.ok(
                ResultCode.CREATED,
                policyVersionManagementService.register(
                        admin,
                        request,
                        clientIpResolver.resolve(servletRequest)
                )
        );
    }
}
