package com.testcase.testcasemanagement.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.testcase.testcasemanagement.dto.EmailVerificationDto;
import com.testcase.testcasemanagement.dto.UserDto;
import com.testcase.testcasemanagement.exception.GlobalExceptionHandler;
import com.testcase.testcasemanagement.exception.ResourceNotFoundException;
import com.testcase.testcasemanagement.exception.ResourceNotValidException;
import com.testcase.testcasemanagement.model.RefreshToken;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.repository.UserRepository;
import com.testcase.testcasemanagement.service.CustomUserDetailsService;
import com.testcase.testcasemanagement.service.EmailVerificationService;
import com.testcase.testcasemanagement.service.RefreshTokenService;
import com.testcase.testcasemanagement.service.UserAccountService;
import com.testcase.testcasemanagement.service.UserManagementService;
import com.testcase.testcasemanagement.util.JwtTokenUtil;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * ICT-520: AuthController 의 오류 응답 상태 코드와 소비자가 읽는 필드(message·errorCode)를 고정한다. 프런트 토큰 갱신 세 벌은 상태
 * 코드만, mcp-server·python-client 는 상태 코드와 message, agent 는 401·403 만, 비밀번호 변경 화면은 errorCode 를 읽는다.
 * 스프링 컨텍스트 없이 컨트롤러와 전역 처리기만 올린다.
 */
public class AuthControllerErrorResponseTest {

  private static final String A = "/api/auth";

  private AuthenticationManager authManager;
  private JwtTokenUtil jwt;
  private CustomUserDetailsService userDetailsService;
  private UserRepository userRepository;
  private RefreshTokenService refreshTokenService;
  private UserManagementService userManagementService;
  private EmailVerificationService emailVerificationService;
  private MockMvc mvc;

  @BeforeMethod
  public void setUp() {
    authManager = mock(AuthenticationManager.class);
    jwt = mock(JwtTokenUtil.class);
    userDetailsService = mock(CustomUserDetailsService.class);
    userRepository = mock(UserRepository.class);
    refreshTokenService = mock(RefreshTokenService.class);
    userManagementService = mock(UserManagementService.class);
    emailVerificationService = mock(EmailVerificationService.class);
    PasswordEncoder encoder = mock(PasswordEncoder.class);
    when(encoder.encode(anyString())).thenReturn("enc");
    when(jwt.getAccessTokenExpirationTime()).thenReturn(1000L);
    when(jwt.getRefreshTokenExpirationTime()).thenReturn(2000L);
    mvc =
        MockMvcBuilders.standaloneSetup(
                new AuthController(
                    authManager,
                    jwt,
                    userDetailsService,
                    new UserAccountService(userRepository),
                    encoder,
                    refreshTokenService,
                    userManagementService,
                    emailVerificationService,
                    new ObjectMapper()))
            .setControllerAdvice(new GlobalExceptionHandler(new SimpleMeterRegistry()))
            .build();
  }

  private static User user() {
    User u = new User();
    u.setId("u1");
    u.setUsername("u1");
    u.setName("User One");
    u.setEmail("u1@example.com");
    u.setRole("TESTER");
    u.setIsActive(true);
    u.setEmailVerified(false);
    return u;
  }

  private void existing() {
    when(userRepository.findByUsername("u1")).thenReturn(Optional.of(user()));
    when(userRepository.findByUsernameForUpdate("u1")).thenReturn(Optional.of(user()));
  }

  private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b) {
    return b.principal(new UsernamePasswordAuthenticationToken("u1", null, List.of()));
  }

  private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
    return b.contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private static final String LOGIN = "{\"username\":\"u1\",\"password\":\"pw\"}";

  // ---- 가입 ----

  @Test
  public void registerMissingFieldsIs400() throws Exception {
    mvc.perform(json(post(A + "/register"), "{\"username\":\"x\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Username and password are required"));
  }

  @Test
  public void registerReservedNameIs400() throws Exception {
    mvc.perform(
            json(post(A + "/register"), "{\"username\":\"service-account-1\",\"password\":\"p\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("This username is reserved and cannot be used."));
  }

  @Test
  public void registerDuplicateUsernameIs409() throws Exception {
    when(userRepository.existsByUsername("u1")).thenReturn(true);
    mvc.perform(json(post(A + "/register"), LOGIN))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.message").value("Username is already in use."));
  }

  @Test
  public void registerDuplicateEmailIs409() throws Exception {
    when(userRepository.existsByEmail("u1@example.com")).thenReturn(true);
    mvc.perform(
            json(
                post(A + "/register"),
                "{\"username\":\"u1\",\"password\":\"pw\",\"email\":\"u1@example.com\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.message").value("Email is already registered."));
  }

  @Test
  public void registerKeepsBodyShape() throws Exception {
    mvc.perform(
            json(
                post(A + "/register"),
                "{\"username\":\"u2\",\"password\":\"pw\",\"name\":\"N\",\"email\":\"e@x\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.username").value("u2"))
        .andExpect(jsonPath("$.name").value("N"))
        .andExpect(jsonPath("$.email").value("e@x"))
        .andExpect(jsonPath("$.role").value("TESTER"))
        .andExpect(jsonPath("$.message").value("User registered successfully"));
  }

  // ---- 로그인 ----

  @Test
  public void loginBadCredentialsIs401() throws Exception {
    when(authManager.authenticate(any())).thenThrow(new BadCredentialsException("bad"));
    mvc.perform(json(post(A + "/login"), LOGIN))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"))
        .andExpect(jsonPath("$.message").value("Invalid username or password."));
  }

  @Test
  public void loginDisabledAccountIs403() throws Exception {
    when(authManager.authenticate(any())).thenThrow(new DisabledException("disabled"));
    mvc.perform(json(post(A + "/login"), LOGIN))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DISABLED"));
  }

  @Test
  public void loginOtherFailureIs401WithoutDetail() throws Exception {
    when(authManager.authenticate(any()))
        .thenThrow(new InternalAuthenticationServiceException("db down at 10.0.0.1"));
    mvc.perform(json(post(A + "/login"), LOGIN))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_FAILED"))
        .andExpect(jsonPath("$.message").value("Authentication failed. Please try again."));
  }

  @Test
  public void loginInactiveUserIs403() throws Exception {
    User u = user();
    u.setIsActive(false);
    when(userRepository.findByUsername("u1")).thenReturn(Optional.of(u));
    mvc.perform(json(post(A + "/login"), LOGIN))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.errorCode").value("ACCOUNT_DISABLED"));
  }

  @Test
  public void loginKeepsBodyShape() throws Exception {
    existing();
    when(jwt.generateAccessToken(any())).thenReturn("at");
    RefreshToken rt = mock(RefreshToken.class);
    when(rt.getToken()).thenReturn("rt");
    when(refreshTokenService.createRefreshToken("u1")).thenReturn(rt);
    mvc.perform(json(post(A + "/login"), LOGIN))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken").value("at"))
        .andExpect(jsonPath("$.refreshToken").value("rt"))
        .andExpect(jsonPath("$.tokenType").value("Bearer"))
        .andExpect(jsonPath("$.accessTokenExpiration").value(1000))
        .andExpect(jsonPath("$.refreshTokenExpiration").value(2000))
        .andExpect(jsonPath("$.user.id").value("u1"))
        .andExpect(jsonPath("$.user.role").value("TESTER"))
        .andExpect(jsonPath("$.user.emailVerified").value(false))
        .andExpect(jsonPath("$.user.preferredLanguage").value("ko"))
        .andExpect(jsonPath("$.user.timezone").value("UTC"));
  }

  // ---- 내 정보·환경설정 ----

  @Test
  public void getMeWithoutAuthIs401() throws Exception {
    mvc.perform(get(A + "/me"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_REQUIRED"));
  }

  @Test
  public void getMeMissingUserIs404() throws Exception {
    mvc.perform(as(get(A + "/me")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("USER_NOT_FOUND"));
  }

  @Test
  public void getMeKeepsBodyShape() throws Exception {
    existing();
    mvc.perform(as(get(A + "/me")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("u1"))
        .andExpect(jsonPath("$.username").value("u1"))
        .andExpect(jsonPath("$.name").value("User One"))
        .andExpect(jsonPath("$.email").value("u1@example.com"))
        .andExpect(jsonPath("$.role").value("TESTER"))
        .andExpect(jsonPath("$.emailVerified").value(false))
        .andExpect(jsonPath("$.preferredLanguage").value("ko"))
        .andExpect(jsonPath("$.timezone").value("UTC"));
  }

  @Test
  public void putMeWithoutAuthIs401() throws Exception {
    mvc.perform(json(put(A + "/me"), "{}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_REQUIRED"));
  }

  @Test
  public void putMeMissingUserIs404() throws Exception {
    mvc.perform(as(json(put(A + "/me"), "{}"))).andExpect(status().isNotFound());
  }

  @Test
  public void putMeKeepsBodyShape() throws Exception {
    existing();
    mvc.perform(as(json(put(A + "/me"), "{\"name\":\"New\"}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.username").value("u1"))
        .andExpect(jsonPath("$.name").value("New"))
        .andExpect(jsonPath("$.email").value("u1@example.com"))
        .andExpect(jsonPath("$.role").value("TESTER"))
        .andExpect(jsonPath("$.timezone").value("UTC"));
  }

  @Test
  public void getPreferencesWithoutAuthIs401() throws Exception {
    mvc.perform(get(A + "/me/preferences"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Authentication required."));
  }

  @Test
  public void getPreferencesMissingUserIs404() throws Exception {
    mvc.perform(as(get(A + "/me/preferences")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("User not found"));
  }

  @Test
  public void getPreferencesKeepsBodyShape() throws Exception {
    existing();
    mvc.perform(as(get(A + "/me/preferences"))).andExpect(jsonPath("$.uiPreferences").value("{}"));
  }

  @Test
  public void putPreferencesTooLargeIs400() throws Exception {
    existing();
    String big = "x".repeat(32_001);
    mvc.perform(as(json(put(A + "/me/preferences"), "{\"uiPreferences\":\"" + big + "\"}")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("uiPreferences too large"));
  }

  @Test
  public void patchPreferencesWithoutKeyIs400() throws Exception {
    mvc.perform(as(json(patch(A + "/me/preferences"), "{}")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("key required"));
  }

  @Test
  public void patchPreferencesBrokenJsonIs500() throws Exception {
    User u = user();
    u.setUiPreferences("{broken");
    when(userRepository.findByUsernameForUpdate("u1")).thenReturn(Optional.of(u));
    mvc.perform(as(json(patch(A + "/me/preferences"), "{\"key\":\"k\",\"value\":1}")))
        .andExpect(status().isInternalServerError());
  }

  @Test
  public void patchPreferencesKeepsBodyShape() throws Exception {
    existing();
    mvc.perform(as(json(patch(A + "/me/preferences"), "{\"key\":\"k\",\"value\":1}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.uiPreferences").value("{\"k\":1}"));
  }

  // ---- 토큰 갱신·로그아웃 ----

  @Test
  public void refreshWithoutTokenIs400() throws Exception {
    mvc.perform(json(post(A + "/refresh"), "{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Refresh token is required"));
  }

  @Test
  public void refreshInvalidTokenIs401() throws Exception {
    when(refreshTokenService.refreshAccessToken("bad")).thenReturn(Optional.empty());
    mvc.perform(json(post(A + "/refresh"), "{\"refreshToken\":\"bad\"}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Invalid refresh token"));
  }

  @Test
  public void refreshServiceFailureIs500() throws Exception {
    when(refreshTokenService.refreshAccessToken("rt")).thenThrow(new RuntimeException("db"));
    mvc.perform(json(post(A + "/refresh"), "{\"refreshToken\":\"rt\"}"))
        .andExpect(status().isInternalServerError());
  }

  @Test
  public void refreshKeepsBodyShape() throws Exception {
    when(refreshTokenService.refreshAccessToken("rt")).thenReturn(Optional.of("at2"));
    mvc.perform(json(post(A + "/refresh"), "{\"refreshToken\":\"rt\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken").value("at2"))
        .andExpect(jsonPath("$.tokenType").value("Bearer"))
        .andExpect(jsonPath("$.accessTokenExpiration").value(1000));
  }

  @Test
  public void logoutServiceFailureIs500() throws Exception {
    org.mockito.Mockito.doThrow(new RuntimeException("db"))
        .when(refreshTokenService)
        .revokeToken("rt");
    mvc.perform(json(post(A + "/logout"), "{\"refreshToken\":\"rt\"}"))
        .andExpect(status().isInternalServerError());
  }

  @Test
  public void logoutKeepsBodyShape() throws Exception {
    mvc.perform(json(post(A + "/logout"), "{\"refreshToken\":\"rt\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.message").value("로그아웃이 완료되었습니다"));
  }

  @Test
  public void logoutAllWithoutAuthIs401() throws Exception {
    mvc.perform(post(A + "/logout-all"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Authentication required"));
  }

  @Test
  public void logoutAllMissingUserIs404() throws Exception {
    mvc.perform(as(post(A + "/logout-all")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("User not found"));
  }

  // ---- 비밀번호 변경 (화면이 errorCode 로 분기) ----

  private static final String PW = "{\"currentPassword\":\"a\",\"newPassword\":\"b\"}";

  @Test
  public void changePasswordWithoutAuthIs401() throws Exception {
    mvc.perform(json(put(A + "/change-password"), PW))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_REQUIRED"));
  }

  @Test
  public void changePasswordMissingCurrentIs400() throws Exception {
    mvc.perform(as(json(put(A + "/change-password"), "{\"newPassword\":\"b\"}")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("CURRENT_PASSWORD_REQUIRED"));
  }

  @Test
  public void changePasswordMissingNewIs400() throws Exception {
    mvc.perform(as(json(put(A + "/change-password"), "{\"currentPassword\":\"a\"}")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("NEW_PASSWORD_REQUIRED"));
  }

  @Test
  public void changePasswordValidationFailureIs400() throws Exception {
    when(userManagementService.changeMyPassword(any()))
        .thenThrow(
            new ResourceNotValidException("Current password is incorrect.", java.util.Map.of()));
    mvc.perform(as(json(put(A + "/change-password"), PW)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.message").value("Current password is incorrect."));
  }

  @Test
  public void changePasswordMissingUserIs404() throws Exception {
    when(userManagementService.changeMyPassword(any()))
        .thenThrow(new ResourceNotFoundException("User not found"));
    mvc.perform(as(json(put(A + "/change-password"), PW)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("USER_NOT_FOUND"));
  }

  @Test
  public void changePasswordUnexpectedFailureIs500() throws Exception {
    when(userManagementService.changeMyPassword(any())).thenThrow(new RuntimeException("db"));
    mvc.perform(as(json(put(A + "/change-password"), PW)))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_SERVER_ERROR"));
  }

  @Test
  public void changePasswordKeepsBodyShape() throws Exception {
    UserDto.Response r = new UserDto.Response();
    r.setId("u1");
    r.setUsername("u1");
    r.setName("User One");
    r.setEmail("u1@example.com");
    when(userManagementService.changeMyPassword(any())).thenReturn(r);
    mvc.perform(as(json(put(A + "/change-password"), PW)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.message").value("비밀번호가 성공적으로 변경되었습니다."))
        .andExpect(jsonPath("$.user.id").value("u1"))
        .andExpect(jsonPath("$.user.username").value("u1"))
        .andExpect(jsonPath("$.user.name").value("User One"))
        .andExpect(jsonPath("$.user.email").value("u1@example.com"));
  }

  // ---- 토큰 검증·선호 언어·인증 메일 ----

  @Test
  public void validateBrokenAccessTokenIsAbsorbedAs200() throws Exception {
    when(jwt.extractUsername("bad")).thenThrow(new RuntimeException("malformed"));
    mvc.perform(json(post(A + "/validate"), "{\"accessToken\":\"bad\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken.valid").value(false));
  }

  @Test
  public void validateRefreshFailureIs500() throws Exception {
    when(refreshTokenService.validateRefreshToken("rt")).thenThrow(new RuntimeException("db"));
    mvc.perform(json(post(A + "/validate"), "{\"refreshToken\":\"rt\"}"))
        .andExpect(status().isInternalServerError());
  }

  @Test
  public void preferredLanguageMissingCodeIs400() throws Exception {
    mvc.perform(as(json(put(A + "/preferred-language"), "{}")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Language code is required"));
  }

  @Test
  public void preferredLanguageSaveFailureIs500() throws Exception {
    existing();
    when(userRepository.save(any())).thenThrow(new RuntimeException("db"));
    mvc.perform(as(json(put(A + "/preferred-language"), "{\"languageCode\":\"en\"}")))
        .andExpect(status().isInternalServerError());
  }

  @Test
  public void preferredLanguageKeepsBodyShape() throws Exception {
    existing();
    mvc.perform(as(json(put(A + "/preferred-language"), "{\"languageCode\":\"en\"}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.message").value("선호 언어가 성공적으로 업데이트되었습니다"))
        .andExpect(jsonPath("$.preferredLanguage").value("en"))
        .andExpect(jsonPath("$.user.id").value("u1"))
        .andExpect(jsonPath("$.user.username").value("u1"))
        .andExpect(jsonPath("$.user.preferredLanguage").value("en"));
  }

  @Test
  public void verificationEmailWithoutAuthIs401() throws Exception {
    mvc.perform(post(A + "/me/send-verification-email"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Authentication required"));
  }

  @Test
  public void verificationEmailRejectedIs400() throws Exception {
    existing();
    when(emailVerificationService.createVerificationToken(any(), any(), any()))
        .thenReturn(new EmailVerificationDto.CommonResponse(false, "Already verified", null));
    mvc.perform(as(post(A + "/me/send-verification-email")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Already verified"));
  }

  @Test
  public void verificationEmailServiceFailureIs500() throws Exception {
    existing();
    when(emailVerificationService.createVerificationToken(any(), any(), any()))
        .thenThrow(new RuntimeException("smtp"));
    mvc.perform(as(post(A + "/me/send-verification-email")))
        .andExpect(status().isInternalServerError());
  }

  @Test
  public void verificationEmailKeepsBodyShape() throws Exception {
    existing();
    when(emailVerificationService.createVerificationToken(any(), any(), any()))
        .thenReturn(EmailVerificationDto.CommonResponse.accepted("sent", "req-1"));
    mvc.perform(as(post(A + "/me/send-verification-email")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.message").value("sent"))
        .andExpect(jsonPath("$.requestId").value("req-1"));
  }

  // ---- 본문 형식 (ErrorResponse) ----

  @Test
  public void duplicateRegisterUsesErrorResponseWithoutEchoingRequest() throws Exception {
    when(userRepository.existsByEmail("u1@example.com")).thenReturn(true);
    mvc.perform(
            json(
                post(A + "/register"),
                "{\"username\":\"u1\",\"password\":\"pw\",\"email\":\"u1@example.com\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.errorCode").value("EMAIL_ALREADY_EXISTS"))
        .andExpect(jsonPath("$.details.field").value("email"))
        .andExpect(jsonPath("$.timestamp").exists())
        .andExpect(jsonPath("$.email").doesNotExist())
        .andExpect(jsonPath("$.username").doesNotExist())
        .andExpect(jsonPath("$.password").doesNotExist());
  }

  @Test
  public void loginFailureUsesErrorResponseWithoutCause() throws Exception {
    when(authManager.authenticate(any()))
        .thenThrow(new InternalAuthenticationServiceException("db down at 10.0.0.1"));
    mvc.perform(json(post(A + "/login"), LOGIN))
        .andExpect(jsonPath("$.timestamp").exists())
        .andExpect(
            jsonPath("$.message")
                .value(
                    org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("10.0.0.1"))));
  }

  @Test
  public void unknownUserAndWrongPasswordLookTheSame() throws Exception {
    when(authManager.authenticate(any())).thenThrow(new BadCredentialsException("Bad credentials"));
    String unknown =
        mvc.perform(json(post(A + "/login"), "{\"username\":\"nobody\",\"password\":\"x\"}"))
            .andExpect(status().isUnauthorized())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String wrong =
        mvc.perform(json(post(A + "/login"), LOGIN))
            .andExpect(status().isUnauthorized())
            .andReturn()
            .getResponse()
            .getContentAsString();
    ObjectMapper om = new ObjectMapper();
    com.fasterxml.jackson.databind.node.ObjectNode a =
        (com.fasterxml.jackson.databind.node.ObjectNode) om.readTree(unknown);
    com.fasterxml.jackson.databind.node.ObjectNode b =
        (com.fasterxml.jackson.databind.node.ObjectNode) om.readTree(wrong);
    a.remove("timestamp");
    b.remove("timestamp");
    org.testng.Assert.assertEquals(a, b);
  }

  @Test
  public void putMeMissingUserNowReturnsJsonMessage() throws Exception {
    mvc.perform(as(json(put(A + "/me"), "{}")))
        .andExpect(jsonPath("$.errorCode").value("USER_NOT_FOUND"))
        .andExpect(jsonPath("$.message").value("User not found"));
  }

  @Test
  public void refreshFailureHidesCause() throws Exception {
    when(refreshTokenService.refreshAccessToken("rt"))
        .thenThrow(new RuntimeException("jdbc:postgresql://secret"));
    mvc.perform(json(post(A + "/refresh"), "{\"refreshToken\":\"rt\"}"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"))
        .andExpect(
            jsonPath("$.message")
                .value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("jdbc"))));
  }
}
