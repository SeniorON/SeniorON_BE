package com.example.senioron.domain.user.service;

import com.example.senioron.domain.user.dto.request.SignupEmailVerificationCodeSendRequest;
import com.example.senioron.domain.user.dto.request.SignupEmailVerificationCodeVerifyRequest;
import com.example.senioron.domain.user.dto.request.TokenRefreshRequest;
import com.example.senioron.domain.user.dto.request.MedicationConsentUpdateRequest;
import com.example.senioron.domain.user.dto.request.UserConsentUpdateRequest;
import com.example.senioron.domain.user.dto.request.UserLoginRequest;
import com.example.senioron.domain.user.dto.request.UserRoleUpdateRequest;
import com.example.senioron.domain.user.dto.request.UserSignUpRequest;
import com.example.senioron.domain.user.dto.request.UserWithdrawalRequest;
import com.example.senioron.domain.user.dto.response.*;
import com.example.senioron.domain.device.repository.DeviceRepository;
import com.example.senioron.domain.family.entity.Family;
import com.example.senioron.domain.family.entity.FamilyMember;
import com.example.senioron.domain.family.repository.FamilyMemberRepository;
import com.example.senioron.domain.family.repository.FamilyRepository;
import com.example.senioron.domain.family.service.FamilyConnectionService;
import com.example.senioron.domain.family.service.FamilyPhotoWithdrawalService;
import com.example.senioron.domain.health.service.HealthInfoDataCleanupService;
import com.example.senioron.domain.senior.entity.Senior;
import com.example.senioron.domain.senior.service.SeniorWithdrawalService;
import com.example.senioron.domain.user.entity.RefreshToken;
import com.example.senioron.domain.user.entity.SignupEmailVerificationCode;
import com.example.senioron.domain.device.service.DeviceCredentialIssueResult;
import com.example.senioron.domain.device.service.DeviceService;
import com.example.senioron.domain.inactivity.service.InactivitySettingService;
import com.example.senioron.domain.policy.entity.PolicyType;
import com.example.senioron.domain.policy.service.UserConsentHistoryService;
import com.example.senioron.domain.permission.service.SeniorPermissionSettingService;
import com.example.senioron.domain.socialaccount.repository.SocialAccountRepository;
import com.example.senioron.domain.user.entity.ManagerType;
import com.example.senioron.domain.user.entity.Role;
import com.example.senioron.domain.user.entity.User;
import com.example.senioron.domain.user.entity.UserStatus;
import com.example.senioron.domain.user.event.SignupEmailVerificationCodeSendEvent;
import com.example.senioron.domain.user.repository.RefreshTokenRepository;
import com.example.senioron.domain.user.repository.SignupEmailVerificationCodeRepository;
import com.example.senioron.domain.user.repository.UserRepository;
import com.example.senioron.global.apiPayload.code.ErrorCode;
import com.example.senioron.global.apiPayload.exception.BusinessException;
import com.example.senioron.global.jwt.JwtUtil;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class UserService {

    private static final int VERIFICATION_CODE_BOUND = 1_000_000;
    private static final int VERIFICATION_CODE_EXPIRATION_MINUTES = 5;
    public static final String WITHDRAWAL_CONFIRMATION = "회원 탈퇴";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final SignupEmailVerificationCodeRepository signupEmailVerificationCodeRepository;
    private final SignupEmailVerificationCodeIssuer signupEmailVerificationCodeIssuer;
    private final SocialAccountRepository socialAccountRepository;
    private final RefreshTokenService refreshTokenService;
    private final DeviceRepository deviceRepository;
    private final SeniorWithdrawalService seniorWithdrawalService;
    private final FamilyMemberRepository familyMemberRepository;
    private final FamilyRepository familyRepository;
    private final FamilyConnectionService familyConnectionService;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final InactivitySettingService inactivitySettingService;
    private final DeviceService deviceService;
    private final ApplicationEventPublisher eventPublisher;
    private final EmailVerificationRateLimitService emailVerificationRateLimitService;
    private final FamilyPhotoWithdrawalService familyPhotoWithdrawalService;
    private final UserConsentHistoryService userConsentHistoryService;
    private final SeniorPermissionSettingService seniorPermissionSettingService;
    private final HealthInfoDataCleanupService healthInfoDataCleanupService;

    // 아이디 중복 확인 서비스
    public LoginIdCheckResponse checkLoginId(String loginId) {
        boolean exists = userRepository.existsByLoginId(loginId);

        return LoginIdCheckResponse.builder()
                .isAvailable(!exists)
                .build();
    }


    // 최종 회원가입 서비스
    public UserSignUpResponse signUp(UserSignUpRequest request) {
        SignupTermsAgreementValidator.validate(
                request.getAgreeServiceTerms(),
                request.getAgreePrivacyPolicy(),
                request.getAgreeAgeOver14(),
                request.getAgreeLocationInfo(),
                request.getAgreeFamilyInfoProvision()
        );

        if (userRepository.existsByLoginId(request.getLoginId())) {
            throw new BusinessException(ErrorCode.DUPLICATE_LOGIN_ID);
        }

        validateSignupEmailAvailable(request.getEmail());

        if (!request.getPassword().equals(request.getPasswordCheck())) {
            throw new BusinessException(ErrorCode.PASSWORD_MISMATCH);
        }

        SignupEmailVerificationCode verificationCode = signupEmailVerificationCodeRepository
                .findByEmail(request.getEmail())
                .orElseThrow(() -> new BusinessException(ErrorCode.SIGNUP_EMAIL_VERIFICATION_CODE_NOT_FOUND));
        validateSignupEmailVerified(verificationCode, LocalDateTime.now());

        User user = User.builder()
                .loginId(request.getLoginId())
                .email(request.getEmail())
                .password(passwordEncoder.encode(request.getPassword()))
                .name(request.getName())
                .birth(request.getBirth())
                .role(request.getRole())
                .status(UserStatus.ACTIVE)
                .serviceTermsAgreed(request.getAgreeServiceTerms())
                .privacyPolicyAgreed(request.getAgreePrivacyPolicy())
                .ageOver14Agreed(request.getAgreeAgeOver14())
                .marketingAgreed(request.getAgreeMarketing())
                .healthInfoAgreed(request.getAgreeHealthInfo())
                .locationInfoAgreed(request.getAgreeLocationInfo())
                .familyInfoProvisionAgreed(request.getAgreeFamilyInfoProvision())
                .build();

        User savedUser = userRepository.save(user);
        userConsentHistoryService.recordSignupConsents(savedUser, request.getAppVersion());
        inactivitySettingService.createDefaultSetting(savedUser);
        signupEmailVerificationCodeRepository.delete(verificationCode);

        return UserSignUpResponse.builder()
                .usersId(savedUser.getUsersId())
                .name(savedUser.getName())
                .loginId(savedUser.getLoginId())
                .role(savedUser.getRole())
                .build();
    }

    public SignupEmailVerificationCodeSendResponse sendSignupEmailVerificationCode(
            SignupEmailVerificationCodeSendRequest request,
            String clientIp
    ) {
        validateSignupEmailAvailable(request.getEmail());

        emailVerificationRateLimitService.checkAndRecord(request.getEmail(), clientIp);

        LocalDateTime now = LocalDateTime.now();
        String verificationCode = generateVerificationCode();
        String codeHash = passwordEncoder.encode(verificationCode);

        LocalDateTime expiresAt = now.plusMinutes(VERIFICATION_CODE_EXPIRATION_MINUTES);
        SignupEmailVerificationCode savedCode = issueSignupEmailVerificationCode(
                request.getEmail(),
                codeHash,
                now,
                expiresAt
        );

        eventPublisher.publishEvent(new SignupEmailVerificationCodeSendEvent(
                savedCode.getEmail(),
                verificationCode
        ));

        return SignupEmailVerificationCodeSendResponse.builder()
                .sent(true)
                .verificationId(savedCode.getSignupEmailVerificationCodeId())
                .build();
    }

    private SignupEmailVerificationCode issueSignupEmailVerificationCode(
            String email,
            String codeHash,
            LocalDateTime issuedAt,
            LocalDateTime expiresAt
    ) {
        try {
            return signupEmailVerificationCodeIssuer.createOrReissue(
                    email,
                    codeHash,
                    issuedAt,
                    expiresAt
            );
        } catch (DataIntegrityViolationException e) {
            return signupEmailVerificationCodeIssuer.reissueExisting(
                    email,
                    codeHash,
                    issuedAt,
                    expiresAt
            );
        }
    }

    public SignupEmailVerificationCodeVerifyResponse verifySignupEmailVerificationCode(
            SignupEmailVerificationCodeVerifyRequest request
    ) {
        validateSignupEmailAvailable(request.getEmail());

        SignupEmailVerificationCode savedCode = signupEmailVerificationCodeRepository.findByEmail(request.getEmail())
                .orElseThrow(() -> new BusinessException(ErrorCode.SIGNUP_EMAIL_VERIFICATION_CODE_NOT_FOUND));

        if (savedCode.isVerified()) {
            throw new BusinessException(ErrorCode.SIGNUP_EMAIL_ALREADY_VERIFIED);
        }

        LocalDateTime now = LocalDateTime.now();
        if (savedCode.isExpired(now)) {
            throw new BusinessException(ErrorCode.EXPIRED_SIGNUP_EMAIL_VERIFICATION_CODE);
        }

        if (!passwordEncoder.matches(request.getVerificationCode(), savedCode.getCodeHash())) {
            throw new BusinessException(ErrorCode.INVALID_SIGNUP_EMAIL_VERIFICATION_CODE);
        }

        savedCode.verify(now);

        return SignupEmailVerificationCodeVerifyResponse.builder()
                .verified(true)
                .build();
    }

    private void validateSignupEmailAvailable(String email) {
        Optional<User> existingUser = userRepository.findByEmail(email);
        if (existingUser.isEmpty()) {
            return;
        }

        User user = existingUser.get();
        if (hasGeneralLoginCredentials(user) || !socialAccountRepository.existsByUser(user)) {
            throw new BusinessException(ErrorCode.DUPLICATE_EMAIL);
        }

        throw new BusinessException(ErrorCode.SOCIAL_EMAIL_ALREADY_EXISTS);
    }

    private boolean hasGeneralLoginCredentials(User user) {
        return hasText(user.getLoginId()) || hasText(user.getPassword());
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }


    // 로그인 서비스
    public UserLoginResponse login(UserLoginRequest request) {
        User user = userRepository.findByLoginId(request.getLoginId())
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        validateActiveUser(user);

        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new BusinessException(ErrorCode.INVALID_PASSWORD);
        }

        DeviceCredentialIssueResult deviceCredentialIssueResult =
                deviceService.registerDevice(user, request.getDeviceIdentifier());

        if(request.getFcmToken() != null && !request.getFcmToken().isBlank()){
            deviceService.updateFcmToken(user, request.getFcmToken(), request.getDeviceIdentifier());
        }

        String refreshToken = jwtUtil.createRefreshToken(user);
        RefreshToken loginSession = refreshTokenService.saveOrRotate(
                user,
                request.getDeviceIdentifier(),
                refreshToken
        );
        String accessToken = jwtUtil.createAccessToken(user, loginSession.getSessionId());

        return UserLoginResponse.builder()
                .usersId(user.getUsersId())
                .name(user.getName())
                .loginId(user.getLoginId())
                .role(user.getRole())
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .deviceAuthToken(deviceAuthToken(deviceCredentialIssueResult))
                .build();
    }

    // 로그아웃 서비스: 같은 기기에서 다른 계정이 로그인해도 이전 계정으로 알림이 가지 않도록
    // 로그아웃하는 기기의 FCM 토큰을 비활성화하고 Refresh Token을 revoke한다.
    public void logout(User user, String deviceIdentifier) {
        deviceService.clearToken(user, deviceIdentifier);
        refreshTokenService.revoke(user, deviceIdentifier);
    }

    public OnboardingStatusResponse getOnboardingStatus(User principal) {
        if (principal == null) {
            throw new BusinessException(ErrorCode.USER_NOT_AUTHENTICATED);
        }

        User user = userRepository.findById(principal.getUsersId())
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        List<OnboardingStatusResponse.FamilyStatus> families =
                familyMemberRepository.findAllByUserWithFamilyAndSeniorOrderByIdAsc(user)
                        .stream()
                        .map(this::toOnboardingFamilyStatus)
                        .toList();
        boolean hasFamily = !families.isEmpty();
        boolean onboardingCompleted = hasFamily
                && families.stream()
                .anyMatch(family -> isOnboardingCompleted(user, family));

        return OnboardingStatusResponse.builder()
                .currentUserRole(user.getRole())
                .hasFamily(hasFamily)
                .onboardingCompleted(onboardingCompleted)
                .families(families)
                .build();
    }

    @Transactional(readOnly = true)
    public MedicationConsentResponse getMedicationConsent(User principal) {
        User user = findAuthenticatedUser(principal);

        return MedicationConsentResponse.builder()
                .medicationConsent(Boolean.TRUE.equals(user.getHealthInfoAgreed()))
                .build();
    }

    public MedicationConsentResponse updateMedicationConsent(
            User principal,
            MedicationConsentUpdateRequest request
    ) {
        if (request == null || request.getMedicationConsent() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }

        User user = findAuthenticatedUserForUpdate(principal);
        userConsentHistoryService.validateApplicablePolicyVersions(
                request.getAppVersion(), List.of(PolicyType.HEALTH_INFO));
        boolean withdrawn = Boolean.TRUE.equals(user.getHealthInfoAgreed())
                && Boolean.FALSE.equals(request.getMedicationConsent());
        user.updateHealthInfoAgreement(request.getMedicationConsent());
        userConsentHistoryService.recordConsentChange(
                user,
                PolicyType.HEALTH_INFO,
                request.getMedicationConsent(),
                request.getAppVersion()
        );
        if (withdrawn) {
            healthInfoDataCleanupService.deleteForConsentWithdrawal(user);
        }

        return MedicationConsentResponse.builder()
                .medicationConsent(user.getHealthInfoAgreed())
                .build();
    }

    public UserConsentResponse getConsents(User principal) {
        User user = findAuthenticatedUser(principal);
        return UserConsentResponse.from(
                user,
                userConsentHistoryService.getPolicyConsentVersionStatuses(user)
        );
    }

    public UserConsentResponse updateConsents(
            User principal,
            UserConsentUpdateRequest request
    ) {
        if (request == null || !request.hasConsentChange()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }

        User user = findAuthenticatedUserForUpdate(principal);

        userConsentHistoryService.validateApplicablePolicyVersions(
                request.getAppVersion(), requestedPolicyTypes(request));

        updateConsentIfPresent(user, PolicyType.SERVICE_TERMS, request.getServiceTermsAgreed(),
                request.getAppVersion());
        updateConsentIfPresent(user, PolicyType.PRIVACY_POLICY, request.getPrivacyPolicyAgreed(),
                request.getAppVersion());
        updateConsentIfPresent(user, PolicyType.AGE_OVER_14, request.getAgeOver14Agreed(),
                request.getAppVersion());
        updateConsentIfPresent(user, PolicyType.MARKETING, request.getMarketingAgreed(),
                request.getAppVersion());
        updateConsentIfPresent(user, PolicyType.HEALTH_INFO, request.getHealthInfoAgreed(),
                request.getAppVersion());
        updateConsentIfPresent(user, PolicyType.LOCATION_INFO, request.getLocationInfoAgreed(),
                request.getAppVersion());
        updateConsentIfPresent(user, PolicyType.FAMILY_INFO_PROVISION,
                request.getFamilyInfoProvisionAgreed(), request.getAppVersion());

        return UserConsentResponse.from(user);
    }

    private User findAuthenticatedUser(User principal) {
        if (principal == null) {
            throw new BusinessException(ErrorCode.USER_NOT_AUTHENTICATED);
        }

        return userRepository.findById(principal.getUsersId())
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
    }

    private User findAuthenticatedUserForUpdate(User principal) {
        if (principal == null) {
            throw new BusinessException(ErrorCode.USER_NOT_AUTHENTICATED);
        }

        return userRepository.findByIdForUpdate(principal.getUsersId())
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
    }

    private OnboardingStatusResponse.FamilyStatus toOnboardingFamilyStatus(
            FamilyMember familyMember
    ) {
        Family family = familyMember.getFamily();
        Senior senior = family.getSenior();

        return OnboardingStatusResponse.FamilyStatus.builder()
                .familyId(family.getFamilyId())
                .managerType(familyMember.getManagerType())
                .parentUserId(senior == null || senior.getParentUser() == null
                        ? null
                        : senior.getParentUser().getUsersId())
                .relation(familyMember.getRelation())
                .seniorId(senior == null ? null : senior.getSeniorId())
                .seniorName(senior == null ? null : senior.getName())
                .seniorProfileCompleted(senior != null)
                .build();
    }

    private boolean isOnboardingCompleted(
            User user,
            OnboardingStatusResponse.FamilyStatus family
    ) {
        if (user.getRole() == Role.PARENT) {
            return Objects.equals(family.getParentUserId(), user.getUsersId())
                    && family.getSeniorId() != null
                    && family.isSeniorProfileCompleted();
        }

        return family.getManagerType() != null
                && family.getManagerType() != ManagerType.NONE
                && family.getSeniorId() != null
                && family.isSeniorProfileCompleted()
                && family.getRelation() != null;
    }

    public TokenRefreshResponse refreshToken(TokenRefreshRequest request) {
        String refreshToken = request.getRefreshToken();

        Long usersId = getRefreshTokenUsersId(refreshToken);
        String tokenHash = refreshTokenService.hashToken(refreshToken);

        RefreshToken savedRefreshToken = refreshTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN));

        if (!Objects.equals(savedRefreshToken.getTokenHash(), tokenHash)
                || !Objects.equals(savedRefreshToken.getUser().getUsersId(), usersId)) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        if (savedRefreshToken.isRevoked()) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        if (refreshTokenService.isExpired(savedRefreshToken)) {
            throw new BusinessException(ErrorCode.EXPIRED_REFRESH_TOKEN);
        }

        if (!Objects.equals(savedRefreshToken.getDeviceIdentifier(), request.getDeviceIdentifier())) {
            throw new BusinessException(ErrorCode.REFRESH_TOKEN_DEVICE_MISMATCH);
        }

        User user = savedRefreshToken.getUser();
        validateActiveUser(user);

        String newRefreshToken = jwtUtil.createRefreshToken(user);
        refreshTokenService.rotateAfterRefresh(savedRefreshToken, newRefreshToken);
        String newAccessToken = jwtUtil.createAccessToken(user, savedRefreshToken.getSessionId());

        return TokenRefreshResponse.builder()
                .accessToken(newAccessToken)
                .refreshToken(newRefreshToken)
                .build();
    }

    public void withdraw(User principal, UserWithdrawalRequest request) {
        if (principal == null) {
            throw new BusinessException(ErrorCode.USER_NOT_AUTHENTICATED);
        }

        User user = userRepository.findByIdForUpdate(principal.getUsersId())
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        if (user.getStatus() == UserStatus.WITHDRAWN) {
            throw new BusinessException(ErrorCode.WITHDRAWN_USER);
        }

        if (!WITHDRAWAL_CONFIRMATION.equals(request.getConfirmation())) {
            throw new BusinessException(ErrorCode.INVALID_WITHDRAWAL_CONFIRMATION);
        }

        familyConnectionService.withdrawPrimaryMemberships(user);

        familyPhotoWithdrawalService.deleteUploadedPhotos(user);

        if (user.getRole() == Role.PARENT) {
            seniorWithdrawalService.withdrawParent(user);
        }

        refreshTokenRepository.deleteAllByUser(user);
        deviceRepository.deleteAllByUser(user);
        socialAccountRepository.deleteAllByUser(user);
        familyMemberRepository.deleteAllByUser(user);

        anonymizeAndWithdraw(user);
    }

    // 계정의 역할 수정 서비스

    public UserRoleUpdateResponse updateRole(
            User principal,
            UserRoleUpdateRequest request
    ) {
        if (request == null || request.getRole() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }

        Role requestedRole = request.getRole();

        if (requestedRole != Role.PARENT && requestedRole != Role.CHILD) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }

        User user = userRepository.findByIdForUpdate(principal.getUsersId())
                .orElseThrow(() ->
                        new BusinessException(ErrorCode.USER_NOT_FOUND)
                );

        if (user.getRole() != requestedRole) {
            if (getOnboardingStatus(user).isOnboardingCompleted()) {
                throw new BusinessException(
                        ErrorCode.ROLE_CHANGE_AFTER_ONBOARDING_FORBIDDEN
                );
            }

            if (user.getRole() == Role.CHILD && requestedRole == Role.PARENT) {
                validateNoOtherParentMembership(user);
                if (request.getAgreeLocationInfo() != null) {
                    userConsentHistoryService.validateApplicablePolicyVersions(
                            request.getAppVersion(), List.of(PolicyType.LOCATION_INFO));
                    user.updateLocationInfoAgreement(request.getAgreeLocationInfo());
                    userConsentHistoryService.recordConsentChange(
                            user,
                            PolicyType.LOCATION_INFO,
                            request.getAgreeLocationInfo(),
                            request.getAppVersion()
                    );
                }
            }
            user.updateRole(requestedRole);
        }

        return UserRoleUpdateResponse.builder()
                .usersId(user.getUsersId())
                .name(user.getName())
                .role(user.getRole())
                .build();
    }

    private void updateConsentIfPresent(
            User user,
            PolicyType policyType,
            Boolean agreed,
            String appVersion
    ) {
        if (agreed == null) {
            return;
        }

        boolean healthInfoWithdrawn = policyType == PolicyType.HEALTH_INFO
                && Boolean.TRUE.equals(user.getHealthInfoAgreed())
                && Boolean.FALSE.equals(agreed);

        switch (policyType) {
            case SERVICE_TERMS -> user.updateServiceTermsAgreement(agreed);
            case PRIVACY_POLICY -> user.updatePrivacyPolicyAgreement(agreed);
            case AGE_OVER_14 -> user.updateAgeOver14Agreement(agreed);
            case MARKETING -> user.updateMarketingAgreement(agreed);
            case HEALTH_INFO -> user.updateHealthInfoAgreement(agreed);
            case LOCATION_INFO -> user.updateLocationInfoAgreement(agreed);
            case FAMILY_INFO_PROVISION -> user.updateFamilyInfoProvisionAgreement(agreed);
        }

        userConsentHistoryService.recordConsentChange(user, policyType, agreed, appVersion);

        if (policyType == PolicyType.LOCATION_INFO && Boolean.FALSE.equals(agreed)) {
            seniorPermissionSettingService.disableLocationSharingForConsentWithdrawal(user);
        }
        if (healthInfoWithdrawn) {
            healthInfoDataCleanupService.deleteForConsentWithdrawal(user);
        }
    }

    private List<PolicyType> requestedPolicyTypes(UserConsentUpdateRequest request) {
        List<PolicyType> policyTypes = new java.util.ArrayList<>();
        if (request.getServiceTermsAgreed() != null) policyTypes.add(PolicyType.SERVICE_TERMS);
        if (request.getPrivacyPolicyAgreed() != null) policyTypes.add(PolicyType.PRIVACY_POLICY);
        if (request.getAgeOver14Agreed() != null) policyTypes.add(PolicyType.AGE_OVER_14);
        if (request.getMarketingAgreed() != null) policyTypes.add(PolicyType.MARKETING);
        if (request.getHealthInfoAgreed() != null) policyTypes.add(PolicyType.HEALTH_INFO);
        if (request.getLocationInfoAgreed() != null) policyTypes.add(PolicyType.LOCATION_INFO);
        if (request.getFamilyInfoProvisionAgreed() != null) policyTypes.add(PolicyType.FAMILY_INFO_PROVISION);
        return policyTypes;
    }

    private void validateNoOtherParentMembership(User user) {
        boolean hasOtherParent = familyMemberRepository.findAllByUser(user).stream()
                .map(FamilyMember::getFamily)
                .map(family -> familyRepository.findByIdForUpdate(family.getFamilyId())
                        .orElseThrow(() -> new BusinessException(ErrorCode.FAMILY_NOT_FOUND)))
                .flatMap(lockedFamily -> familyMemberRepository
                        .findAllByFamilyOrderByIdAsc(lockedFamily)
                        .stream())
                .anyMatch(member -> member.getUser().getRole() == Role.PARENT
                        && !Objects.equals(member.getUser().getUsersId(), user.getUsersId()));
        if (hasOtherParent) {
            throw new BusinessException(ErrorCode.FAMILY_PARENT_ALREADY_EXISTS);
        }
    }


    private String generateVerificationCode() {
        return String.format("%06d", SECURE_RANDOM.nextInt(VERIFICATION_CODE_BOUND));
    }

    private String deviceAuthToken(DeviceCredentialIssueResult deviceCredentialIssueResult) {
        return deviceCredentialIssueResult == null ? null : deviceCredentialIssueResult.deviceAuthToken();
    }

    private void validateActiveUser(User user) {
        if (user.getStatus() == UserStatus.WITHDRAWN) {
            throw new BusinessException(ErrorCode.WITHDRAWN_USER);
        }
    }

    private void validateSignupEmailVerified(
            SignupEmailVerificationCode verificationCode,
            LocalDateTime now
    ) {
        if (!verificationCode.isVerified()) {
            throw new BusinessException(ErrorCode.SIGNUP_EMAIL_NOT_VERIFIED);
        }

        if (verificationCode.isExpired(now)) {
            throw new BusinessException(ErrorCode.EXPIRED_SIGNUP_EMAIL_VERIFICATION_CODE);
        }
    }

    private void anonymizeAndWithdraw(User user) {
        String suffix = user.getUsersId() + "_" + UUID.randomUUID().toString().replace("-", "");
        String anonymizedPassword = passwordEncoder.encode("withdrawn_" + suffix);

        user.withdraw(
                "withdrawn_" + suffix,
                "withdrawn_" + suffix + "@deleted.local",
                anonymizedPassword,
                LocalDateTime.now()
        );
    }

    private Long getRefreshTokenUsersId(String refreshToken) {
        try {
            if (!jwtUtil.isRefreshToken(refreshToken)) {
                throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
            }

            return jwtUtil.getUsersId(refreshToken);
        } catch (ExpiredJwtException e) {
            throw new BusinessException(ErrorCode.EXPIRED_REFRESH_TOKEN);
        } catch (JwtException | IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
    }

}
