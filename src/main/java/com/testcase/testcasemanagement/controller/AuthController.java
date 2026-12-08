// src/main/java/com/testcase/testcasemanagement/controller/AuthController.java
package com.testcase.testcasemanagement.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.testcase.testcasemanagement.dto.EmailVerificationDto;
import com.testcase.testcasemanagement.dto.ErrorResponse;
import com.testcase.testcasemanagement.dto.UserDto;
import com.testcase.testcasemanagement.model.RefreshToken;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.service.CustomUserDetailsService;
import com.testcase.testcasemanagement.service.EmailVerificationService;
import com.testcase.testcasemanagement.service.RefreshTokenService;
import com.testcase.testcasemanagement.service.UserAccountService;
import com.testcase.testcasemanagement.service.UserManagementService;
import com.testcase.testcasemanagement.util.JwtTokenUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@Slf4j
@Tag(name = "System - Authentication", description = "사용자 인증 및 토큰 관리 API")
@RestController
@RequestMapping("/api/auth")
public class AuthController {

  private static final String RESERVED_USERNAME_PREFIX = "service-account";

  private final AuthenticationManager authenticationManager;
  private final JwtTokenUtil jwtTokenUtil;
  private final CustomUserDetailsService userDetailsService;
  private final UserAccountService userAccountService;
  private final PasswordEncoder passwordEncoder;
  private final RefreshTokenService refreshTokenService;
  private final UserManagementService userManagementService;
  private final EmailVerificationService emailVerificationService;
  private final ObjectMapper objectMapper;

  public AuthController(
      AuthenticationManager authenticationManager,
      JwtTokenUtil jwtTokenUtil,
      CustomUserDetailsService userDetailsService,
      UserAccountService userAccountService,
      PasswordEncoder passwordEncoder,
      RefreshTokenService refreshTokenService,
      UserManagementService userManagementService,
      EmailVerificationService emailVerificationService,
      ObjectMapper objectMapper) {
    this.authenticationManager = authenticationManager;
    this.jwtTokenUtil = jwtTokenUtil;
    this.userDetailsService = userDetailsService;
    this.userAccountService = userAccountService;
    this.passwordEncoder = passwordEncoder;
    this.refreshTokenService = refreshTokenService;
    this.userManagementService = userManagementService;
    this.emailVerificationService = emailVerificationService;
    this.objectMapper = objectMapper;
  }

  @Operation(summary = "사용자 등록", description = "새로운 사용자를 등록합니다.")
  @PostMapping("/register")
  public ResponseEntity<RegisterResponse> registerUser(@RequestBody User user) {
    // 입력값 null 체크 (username, password 등 필수값)
    if (user == null || user.getUsername() == null || user.getPassword() == null) {
      throw authError(
          HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Username and password are required");
    }

    // ICT-441: 예전 API 키 가상 계정 이름(service-account)과 겹치는 사용자명은 받지 않는다.
    if (isReservedUsername(user.getUsername())) {
      throw authError(
          HttpStatus.BAD_REQUEST,
          "USERNAME_RESERVED",
          "This username is reserved and cannot be used.",
          Map.of("field", "username"));
    }

    // 중복 응답은 요청에 담겨 온 값(사용자명·이름·이메일·역할)을 되돌려 보내지 않는다. 어느 칸이 겹쳤는지만 details.field 로
    // 알린다(ICT-520).
    if (userAccountService.existsByUsername(user.getUsername())) {
      throw authError(
          HttpStatus.CONFLICT,
          "USERNAME_ALREADY_EXISTS",
          "Username is already in use.",
          Map.of("field", "username"));
    }

    if (user.getEmail() != null && userAccountService.existsByEmail(user.getEmail())) {
      throw authError(
          HttpStatus.CONFLICT,
          "EMAIL_ALREADY_EXISTS",
          "Email is already registered.",
          Map.of("field", "email"));
    }

    User newUser = new User();
    newUser.setUsername(user.getUsername());
    newUser.setPassword(passwordEncoder.encode(user.getPassword()));
    newUser.setName(user.getName());
    newUser.setEmail(user.getEmail());
    // 보안: 회원가입은 비인증(permitAll) 엔드포인트이므로 클라이언트가 보낸 role은 절대 신뢰하지 않는다.
    // 특권 role 부여는 인증된 관리자용 API(UserManagementService.changeUserRole 등)로만 가능해야 한다.
    newUser.setRole("TESTER");

    userAccountService.save(newUser);

    return ResponseEntity.ok(
        new RegisterResponse(
            newUser.getUsername(),
            newUser.getName(),
            newUser.getEmail(),
            newUser.getRole(),
            "User registered successfully"));
  }

  /** 시스템 예약 사용자명인지 확인한다. service-account 로 시작하면 대소문자와 앞뒤 공백에 관계없이 예약어다. */
  static boolean isReservedUsername(String username) {
    return username != null
        && username.trim().toLowerCase(Locale.ROOT).startsWith(RESERVED_USERNAME_PREFIX);
  }

  @Operation(summary = "로그인", description = "사용자 인증 후 액세스 토큰과 리프레시 토큰을 발급합니다.")
  @PostMapping("/login")
  public ResponseEntity<LoginResponse> createAuthenticationToken(@RequestBody User user) {
    try {
      // 사용자 인증
      Authentication authentication =
          authenticationManager.authenticate(
              new UsernamePasswordAuthenticationToken(user.getUsername(), user.getPassword()));

      // 사용자 정보 조회
      final UserDetails userDetails = userDetailsService.loadUserByUsername(user.getUsername());
      Optional<User> userEntityOpt = userAccountService.findByUsername(user.getUsername());

      if (userEntityOpt.isEmpty()) {
        throw authError(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found");
      }

      User userEntity = userEntityOpt.get();

      // ICT-169: 비활성화된 사용자 추가 검증 (보안 강화)
      if (!userEntity.getIsActive()) {
        log.warn("SECURITY - Login blocked for inactive user: {}", userEntity.getUsername());
        throw authError(
            HttpStatus.FORBIDDEN,
            "ACCOUNT_DISABLED",
            "Account is disabled. Please contact an administrator.");
      }

      // Access Token 생성
      final String accessToken = jwtTokenUtil.generateAccessToken(userDetails);

      // 기존 Refresh Token들 무효화 (선택사항: 보안을 높이려면 활성화)
      // refreshTokenService.revokeAllUserTokens(userEntity.getId());

      // Refresh Token 생성
      RefreshToken refreshToken = refreshTokenService.createRefreshToken(userEntity.getId());

      // user 는 Map.of 로 둔다. 역할이 비어 있는 계정은 Map.of 가 NullPointerException 을 던져 아래 catch 가 401 로
      // 바꾸는데, 레코드로 바꾸면 그 계정이 로그인되어 동작이 달라진다(ICT-520).
      Map<String, Object> userInfo =
          Map.of(
              "id",
              userEntity.getId(),
              "username",
              userEntity.getUsername(),
              "name",
              userEntity.getName(),
              "email",
              userEntity.getEmail(),
              "role",
              userEntity.getRole(),
              "emailVerified",
              userEntity.getEmailVerified(),
              "preferredLanguage",
              userEntity.getPreferredLanguage() != null ? userEntity.getPreferredLanguage() : "ko",
              "timezone",
              userEntity.getTimezone() != null ? userEntity.getTimezone() : "UTC");

      return ResponseEntity.ok(
          new LoginResponse(
              accessToken,
              refreshToken.getToken(),
              "Bearer",
              jwtTokenUtil.getAccessTokenExpirationTime(), // 밀리초
              jwtTokenUtil.getRefreshTokenExpirationTime(), // 밀리초
              userInfo));

    } catch (AuthApiException e) {
      // 위에서 정한 404·403 은 그대로 내보낸다. 아래 Exception 처리에 걸리면 401 로 바뀐다.
      throw e;

    } catch (org.springframework.security.authentication.DisabledException e) {
      // ICT-169: 비활성화된 계정 로그인 시도 처리
      log.warn("SECURITY - Disabled account login attempt: {}", e.getMessage());
      throw authError(
          HttpStatus.FORBIDDEN,
          "ACCOUNT_DISABLED",
          "Account is disabled. Please contact an administrator.");
    } catch (org.springframework.security.authentication.BadCredentialsException e) {
      // 잘못된 자격 증명 처리. 사용자명이 없는 경우도 스프링이 BadCredentialsException 으로 바꿔 같은 응답이 나간다.
      throw authError(
          HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid username or password.");
    } catch (Exception e) {
      // 남긴 catch: 로그인 실패는 원인(계정 잠금·인증 저장소 오류 등)과 관계없이 401 과 같은 문구로 답한다. 전역 처리기로 보내면
      // 500 이 되어 agent·mcp-server 가 인증 실패로 분기하지 못한다. 원인은 로그에만 남긴다(ICT-520).
      log.error("ERROR - Authentication failure", e);
      throw authError(
          HttpStatus.UNAUTHORIZED,
          "AUTHENTICATION_FAILED",
          "Authentication failed. Please try again.");
    }
  }

  @Operation(summary = "내 정보 수정", description = "현재 사용자의 정보를 수정합니다.")
  @PutMapping("/me")
  public ResponseEntity<UserProfileResponse> updateMyInfo(
      Authentication authentication, @RequestBody Map<String, String> updateRequest) {
    // 인증 정보가 없는 경우
    if (authentication == null) {
      throw authRequired();
    }

    // 인증된 사용자의 username 추출
    String username = authentication.getName();

    // DB에서 사용자 조회 (username으로)
    Optional<User> userOpt = userAccountService.findByUsername(username);
    if (userOpt.isEmpty()) {
      throw authError(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found");
    }
    User user = userOpt.get();

    // 입력값에서 name, email, timezone 추출
    String newName = updateRequest.get("name");
    String newEmail = updateRequest.get("email");
    String newTimezone = updateRequest.get("timezone");

    boolean changed = false;
    if (newName != null && !newName.trim().isEmpty()) {
      user.setName(newName.trim());
      changed = true;
    }
    if (newEmail != null && !newEmail.trim().isEmpty()) {
      user.setEmail(newEmail.trim());
      changed = true;
    }
    if (newTimezone != null && !newTimezone.trim().isEmpty()) {
      user.setTimezone(newTimezone.trim());
      changed = true;
    }
    if (changed) {
      userAccountService.save(user);
    }
    return ResponseEntity.ok(
        new UserProfileResponse(
            user.getUsername(),
            user.getName(),
            user.getEmail(),
            user.getRole(),
            user.getTimezone() != null ? user.getTimezone() : "UTC"));
  }

  @Operation(summary = "내 정보 조회", description = "현재 인증된 사용자의 상세 정보를 조회합니다.")
  @GetMapping("/me")
  public ResponseEntity<MyInfoResponse> getMyInfo(Authentication authentication) {
    // 인증 정보가 없는 경우 - JWT 토큰이 유효하지 않거나 없음
    if (authentication == null) {
      throw authError(
          HttpStatus.UNAUTHORIZED,
          "AUTHENTICATION_REQUIRED",
          "Authentication required. Please log in and try again.",
          Map.of(
              "reason",
              "The JWT token is invalid or has expired. Check localStorage and log in again."));
    }

    String username = authentication.getName();
    Optional<User> userOpt = userAccountService.findByUsername(username);

    if (userOpt.isEmpty()) {
      throw authError(
          HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found.", Map.of("username", username));
    }

    User user = userOpt.get();
    return ResponseEntity.ok(
        new MyInfoResponse(
            user.getId(),
            user.getUsername(),
            user.getName(),
            user.getEmail(),
            user.getRole(),
            user.getEmailVerified() != null ? user.getEmailVerified() : false,
            user.getPreferredLanguage() != null ? user.getPreferredLanguage() : "ko",
            user.getTimezone() != null ? user.getTimezone() : "UTC"));
  }

  /** 현재 사용자의 UI 환경설정(JSON 텍스트) 조회. 비어 있으면 빈 객체 문자열 "{}" 반환. */
  @Operation(summary = "UI 환경설정 조회", description = "사용자별 UI 환경설정(JSON 텍스트)을 조회합니다.")
  @GetMapping("/me/preferences")
  public ResponseEntity<UiPreferencesResponse> getMyPreferences(Authentication authentication) {
    if (authentication == null) {
      throw authError(
          HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication required.");
    }
    String username = authentication.getName();
    Optional<User> userOpt = userAccountService.findByUsername(username);
    if (userOpt.isEmpty()) {
      throw authError(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found");
    }
    String json = userOpt.get().getUiPreferences();
    return ResponseEntity.ok(new UiPreferencesResponse(json != null ? json : "{}"));
  }

  /** 현재 사용자의 UI 환경설정을 저장. body 의 uiPreferences (JSON 문자열) 그대로 보관. */
  @Operation(summary = "UI 환경설정 저장", description = "사용자별 UI 환경설정(JSON 텍스트)을 저장합니다.")
  @PutMapping("/me/preferences")
  public ResponseEntity<UiPreferencesResponse> updateMyPreferences(
      Authentication authentication, @RequestBody Map<String, Object> body) {
    if (authentication == null) {
      throw authError(
          HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication required.");
    }
    String username = authentication.getName();
    Optional<User> userOpt = userAccountService.findByUsername(username);
    if (userOpt.isEmpty()) {
      throw authError(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found");
    }
    Object raw = body == null ? null : body.get("uiPreferences");
    String json = raw == null ? "{}" : raw.toString();
    if (json.length() > 32_000) {
      throw authError(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "uiPreferences too large");
    }
    User user = userOpt.get();
    user.setUiPreferences(json);
    userAccountService.save(user);
    return ResponseEntity.ok(new UiPreferencesResponse(json));
  }

  /**
   * 부분 갱신(PATCH) — body 의 단일 key 만 기존 JSON 에 merge 후 저장. body: {"key": "fieldVisibility", "value":
   * {...}}.
   *
   * <p>두 PATCH 가 동시에 들어와도 한쪽 변경이 손실되지 않도록 PESSIMISTIC_WRITE 락으로 read-modify-write 를 직렬화한다.
   * {@code @Transactional} 이 락 획득~커밋까지의 범위를 보장한다.
   */
  @Operation(summary = "UI 환경설정 일부 갱신", description = "사용자별 UI 환경설정의 단일 키만 patch 저장합니다.")
  @org.springframework.web.bind.annotation.PatchMapping("/me/preferences")
  @Transactional
  public ResponseEntity<UiPreferencesResponse> patchMyPreferences(
      Authentication authentication, @RequestBody Map<String, Object> body) {
    if (authentication == null) {
      throw authError(
          HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication required.");
    }
    Object key = body == null ? null : body.get("key");
    if (!(key instanceof String) || ((String) key).isBlank()) {
      throw authError(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "key required");
    }
    String username = authentication.getName();
    Optional<User> userOpt = userAccountService.findByUsernameForUpdate(username);
    if (userOpt.isEmpty()) {
      throw authError(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found");
    }
    Object value = body.get("value");
    User user = userOpt.get();
    String existing = user.getUiPreferences();
    Map<String, Object> prefs;
    String json;
    try {
      // 저장된 값이 깨진 JSON 이면 원래처럼 500 이 난다. 전역 처리기가 같은 상태 코드를 주고 예외 문구는 숨긴다.
      if (existing == null || existing.isBlank()) {
        prefs = new HashMap<>();
      } else {
        prefs = objectMapper.readValue(existing, new TypeReference<Map<String, Object>>() {});
      }
      prefs.put((String) key, value);
      json = objectMapper.writeValueAsString(prefs);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("uiPreferences merge failed", e);
    }
    if (json.length() > 32_000) {
      throw authError(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "uiPreferences too large");
    }
    user.setUiPreferences(json);
    userAccountService.save(user);
    return ResponseEntity.ok(new UiPreferencesResponse(json));
  }

  /** Refresh Token을 사용하여 새로운 Access Token 발급 */
  @Operation(summary = "토큰 갱신", description = "리프레시 토큰을 사용하여 새로운 액세스 토큰을 발급합니다.")
  @PostMapping("/refresh")
  public ResponseEntity<TokenRefreshResponse> refreshToken(
      @RequestBody Map<String, String> request) {
    String refreshTokenValue = request.get("refreshToken");

    if (refreshTokenValue == null || refreshTokenValue.trim().isEmpty()) {
      throw authError(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Refresh token is required");
    }

    // Refresh Token으로 새로운 Access Token 생성. 저장소 오류는 전역 처리기가 같은 500 으로 답하고 예외 문구는 숨긴다.
    Optional<String> newAccessTokenOpt = refreshTokenService.refreshAccessToken(refreshTokenValue);

    if (newAccessTokenOpt.isEmpty()) {
      throw authError(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Invalid refresh token");
    }

    return ResponseEntity.ok(
        new TokenRefreshResponse(
            newAccessTokenOpt.get(), "Bearer", jwtTokenUtil.getAccessTokenExpirationTime()));
  }

  /** 로그아웃 - Refresh Token 무효화 */
  @Operation(summary = "로그아웃", description = "현재 세션의 리프레시 토큰을 무효화합니다.")
  @PostMapping("/logout")
  public ResponseEntity<MessageResponse> logout(
      Authentication authentication, @RequestBody Map<String, String> request) {
    String refreshTokenValue = request.get("refreshToken");

    // Refresh Token이 제공된 경우 무효화
    if (refreshTokenValue != null && !refreshTokenValue.trim().isEmpty()) {
      refreshTokenService.revokeToken(refreshTokenValue);
    }

    // 현재 사용자의 모든 토큰 무효화 (선택사항)
    if (authentication != null) {
      String username = authentication.getName();
      Optional<User> userOpt = userAccountService.findByUsername(username);
      if (userOpt.isPresent()) {
        // refreshTokenService.revokeAllUserTokens(userOpt.get().getId());
      }
    }

    return ResponseEntity.ok(new MessageResponse("로그아웃이 완료되었습니다"));
  }

  /** 모든 디바이스에서 로그아웃 - 사용자의 모든 Refresh Token 무효화 */
  @Operation(summary = "전체 기기 로그아웃", description = "사용자의 모든 리프레시 토큰을 무효화하여 모든 기기에서 로그아웃 처리합니다.")
  @PostMapping("/logout-all")
  public ResponseEntity<MessageResponse> logoutAll(Authentication authentication) {
    if (authentication == null) {
      throw authError(
          HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication required");
    }

    String username = authentication.getName();
    Optional<User> userOpt = userAccountService.findByUsername(username);

    if (userOpt.isEmpty()) {
      throw authError(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found");
    }

    // 사용자의 모든 Refresh Token 무효화
    refreshTokenService.revokeAllUserTokens(userOpt.get().getId());

    return ResponseEntity.ok(new MessageResponse("모든 디바이스에서 로그아웃이 완료되었습니다"));
  }

  /** 본인 비밀번호 변경 */
  @Operation(summary = "비밀번호 변경", description = "현재 사용자의 비밀번호를 변경합니다.")
  @PutMapping("/change-password")
  public ResponseEntity<PasswordChangeResponse> changeMyPassword(
      Authentication authentication, @RequestBody UserDto.ChangePasswordRequest passwordRequest) {
    // 인증 확인
    if (authentication == null) {
      throw authRequired();
    }

    // 입력값 검증
    if (passwordRequest.getCurrentPassword() == null
        || passwordRequest.getCurrentPassword().trim().isEmpty()) {
      throw authError(
          HttpStatus.BAD_REQUEST, "CURRENT_PASSWORD_REQUIRED", "Current password is required.");
    }

    if (passwordRequest.getNewPassword() == null
        || passwordRequest.getNewPassword().trim().isEmpty()) {
      throw authError(HttpStatus.BAD_REQUEST, "NEW_PASSWORD_REQUIRED", "New password is required.");
    }

    // 비밀번호 변경 처리. 남긴 catch: 비밀번호 변경 화면(passwordService.js)이 errorCode 로 분기하므로 서비스 예외를 화면이 아는
    // 코드(VALIDATION_ERROR·USER_NOT_FOUND·INTERNAL_SERVER_ERROR)로 바꾼다. 전역 처리기는
    // VALIDATION_FAILED·RESOURCE_NOT_FOUND·
    // INTERNAL_ERROR 를 주어 화면의 분기가 기본 문구로 떨어진다(ICT-520).
    UserDto.Response updatedUser;
    try {
      updatedUser = userManagementService.changeMyPassword(passwordRequest);
    } catch (com.testcase.testcasemanagement.exception.ResourceNotValidException e) {
      throw authError(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", e.getMessage());
    } catch (com.testcase.testcasemanagement.exception.ResourceNotFoundException e) {
      throw authError(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", e.getMessage());
    } catch (RuntimeException e) {
      // 원래는 예외 문구를 본문에 붙였다. 내부 정보가 새지 않도록 문구는 고정하고 원인은 로그에만 남긴다.
      log.error("비밀번호 변경 중 오류", e);
      throw authError(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "INTERNAL_SERVER_ERROR",
          "An error occurred while changing the password.");
    }

    return ResponseEntity.ok(
        new PasswordChangeResponse(
            "비밀번호가 성공적으로 변경되었습니다.",
            new PasswordChangedUser(
                updatedUser.getId(),
                updatedUser.getUsername(),
                updatedUser.getName(),
                updatedUser.getEmail())));
  }

  /** 토큰 검증 API (개발/디버깅 용도) */
  @Operation(summary = "토큰 검증", description = "입력된 액세스 토큰 또는 리프레시 토큰의 유효성을 검증합니다.")
  @PostMapping("/validate")
  public ResponseEntity<Map<String, Object>> validateToken(
      @RequestBody Map<String, String> request) {
    // 응답 키가 요청에 들어온 토큰 종류에 따라 생기거나 빠지므로 Map 으로 둔다.
    String accessToken = request.get("accessToken");
    String refreshToken = request.get("refreshToken");

    Map<String, Object> result = new HashMap<>();

    if (accessToken != null) {
      try {
        String username = jwtTokenUtil.extractUsername(accessToken);
        UserDetails userDetails = userDetailsService.loadUserByUsername(username);
        boolean isValid = jwtTokenUtil.validateAccessToken(accessToken, userDetails);

        result.put(
            "accessToken",
            Map.of(
                "valid", isValid,
                "username", username,
                "expired", jwtTokenUtil.isTokenExpired(accessToken)));
      } catch (Exception e) {
        // 남긴 catch: 검증 API 라서 해석할 수 없는 토큰은 오류가 아니라 valid=false 결과다.
        result.put("accessToken", Map.of("valid", false, "error", e.getMessage()));
      }
    }

    if (refreshToken != null) {
      boolean isValid = refreshTokenService.validateRefreshToken(refreshToken);
      result.put("refreshToken", Map.of("valid", isValid));
    }

    return ResponseEntity.ok(result);
  }

  /** 사용자 선호 언어 업데이트 */
  @Operation(summary = "선호 언어 설정", description = "사용자의 선호 언어를 업데이트합니다.")
  @PutMapping("/preferred-language")
  public ResponseEntity<PreferredLanguageResponse> updatePreferredLanguage(
      Authentication authentication, @RequestBody Map<String, String> request) {
    if (authentication == null) {
      throw authError(
          HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication required");
    }

    String languageCode = request.get("languageCode");
    if (languageCode == null || languageCode.trim().isEmpty()) {
      throw authError(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Language code is required");
    }

    String username = authentication.getName();
    Optional<User> userOpt = userAccountService.findByUsername(username);

    if (userOpt.isEmpty()) {
      throw authError(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found");
    }

    User user = userOpt.get();
    user.setPreferredLanguage(languageCode);
    userAccountService.save(user);

    return ResponseEntity.ok(
        new PreferredLanguageResponse(
            "선호 언어가 성공적으로 업데이트되었습니다",
            languageCode,
            new LanguageUser(user.getId(), user.getUsername(), user.getPreferredLanguage())));
  }

  /** 본인 이메일 인증 발송 */
  @Operation(summary = "이메일 인증 발송", description = "현재 사용자에게 이메일 인증 링크를 발송합니다.")
  @PostMapping("/me/send-verification-email")
  public ResponseEntity<VerificationEmailResponse> sendMyVerificationEmail(
      Authentication authentication, jakarta.servlet.http.HttpServletRequest request) {
    if (authentication == null) {
      throw authError(
          HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication required");
    }

    String username = authentication.getName();
    Optional<User> userOpt = userAccountService.findByUsername(username);

    if (userOpt.isEmpty()) {
      throw authError(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found");
    }

    User user = userOpt.get();

    // Extract base URL from request
    String baseUrl =
        request.getScheme() + "://" + request.getServerName() + ":" + request.getServerPort();

    // EmailVerificationService 호출. 발송 준비 중 오류는 전역 처리기가 같은 500 으로 답한다.
    EmailVerificationDto.CommonResponse result =
        emailVerificationService.createVerificationToken(user.getId(), user.getEmail(), baseUrl);
    if (!result.isSuccess()) {
      throw authError(HttpStatus.BAD_REQUEST, "VERIFICATION_EMAIL_REJECTED", result.getMessage());
    }
    // ICT-439: 발송은 비동기다. 화면이 requestId 로 발송 결과를 조회한다
    return ResponseEntity.ok(
        new VerificationEmailResponse(true, result.getMessage(), result.getRequestId()));
  }

  private static AuthApiException authRequired() {
    return authError(
        HttpStatus.UNAUTHORIZED,
        "AUTHENTICATION_REQUIRED",
        "Authentication required. Please log in and try again.");
  }

  private static AuthApiException authError(HttpStatus status, String code, String message) {
    return new AuthApiException(status, code, message, null);
  }

  private static AuthApiException authError(
      HttpStatus status, String code, String message, Map<String, String> details) {
    return new AuthApiException(status, code, message, details);
  }

  /**
   * 인증 API 가 정한 상태 코드와 errorCode 를 실어 나르는 예외. 아래 처리기가 ErrorResponse 로 바꾼다. 비밀번호 변경 화면이 errorCode 로
   * 분기하고, agent·mcp-server·python-client 는 상태 코드와 message 를 읽으므로 두 값을 이전 응답과 같게 둔다(ICT-520).
   */
  static class AuthApiException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final HttpStatus status;
    private final String errorCode;
    private final transient Map<String, String> details;

    AuthApiException(
        HttpStatus status, String errorCode, String message, Map<String, String> details) {
      super(message);
      this.status = status;
      this.errorCode = errorCode;
      this.details = details;
    }
  }

  @ExceptionHandler(AuthApiException.class)
  public ResponseEntity<ErrorResponse> handleAuthApi(AuthApiException e) {
    return ResponseEntity.status(e.status)
        .body(new ErrorResponse(e.errorCode, e.getMessage(), LocalDateTime.now(), e.details));
  }

  /** 가입 성공 응답 */
  public record RegisterResponse(
      String username, String name, String email, String role, String message) {}

  /** 로그인 성공 응답. user 는 Map.of 로 만든다(위 로그인 메서드 주석 참고). */
  public record LoginResponse(
      String accessToken,
      String refreshToken,
      String tokenType,
      Long accessTokenExpiration,
      Long refreshTokenExpiration,
      Map<String, Object> user) {}

  /** 내 정보 수정 응답 */
  public record UserProfileResponse(
      String username, String name, String email, String role, String timezone) {}

  /** 내 정보 조회 응답 */
  public record MyInfoResponse(
      String id,
      String username,
      String name,
      String email,
      String role,
      Boolean emailVerified,
      String preferredLanguage,
      String timezone) {}

  /** UI 환경설정 응답 */
  public record UiPreferencesResponse(String uiPreferences) {}

  /** 토큰 갱신 응답 */
  public record TokenRefreshResponse(
      String accessToken, String tokenType, Long accessTokenExpiration) {}

  /** 메시지만 담은 응답 */
  public record MessageResponse(String message) {}

  /** 비밀번호 변경 응답 */
  public record PasswordChangeResponse(String message, PasswordChangedUser user) {}

  /** 비밀번호 변경 응답의 사용자 */
  public record PasswordChangedUser(String id, String username, String name, String email) {}

  /** 선호 언어 변경 응답 */
  public record PreferredLanguageResponse(
      String message, String preferredLanguage, LanguageUser user) {}

  /** 선호 언어 변경 응답의 사용자 */
  public record LanguageUser(String id, String username, String preferredLanguage) {}

  /** 인증 메일 발송 응답 */
  public record VerificationEmailResponse(boolean success, String message, String requestId) {}
}
