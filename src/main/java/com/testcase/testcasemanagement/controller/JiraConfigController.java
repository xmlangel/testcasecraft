// src/main/java/com/testcase/testcasemanagement/controller/JiraConfigController.java
package com.testcase.testcasemanagement.controller;

import com.testcase.testcasemanagement.config.JiraConfig;
import com.testcase.testcasemanagement.dto.ErrorResponse;
import com.testcase.testcasemanagement.dto.JiraConfigDto;
import com.testcase.testcasemanagement.exception.ResourceNotFoundException;
import com.testcase.testcasemanagement.service.JiraConfigService;
import com.testcase.testcasemanagement.util.SecurityContextUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/jira")
@RequiredArgsConstructor
@Validated
@Slf4j
@Tag(name = "JIRA - Configuration", description = "JIRA 연동 설정 관리 API")
@SecurityRequirement(name = "Bearer Authentication")
public class JiraConfigController {

  private final JiraConfigService jiraConfigService;
  private final SecurityContextUtil securityContextUtil;
  private final JiraConfig.JiraProperties jiraProperties;

  @Operation(
      summary = "현재 사용자의 JIRA 서버 URL 조회",
      description = "현재 로그인한 사용자의 JIRA 설정에서 서버 URL을 조회합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "조회 성공"),
    @ApiResponse(responseCode = "404", description = "JIRA 설정이 없음 또는 URL 미설정"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @GetMapping("/server-url")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<ServerUrlResult> getJiraServerUrl() {
    String userId = securityContextUtil.getCurrentUserId();
    if (userId == null) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required.");
    }

    Optional<JiraConfigDto> jiraConfig = jiraConfigService.getActiveConfigByUserId(userId);

    if (jiraConfig.isEmpty()) {
      return ResponseEntity.noContent().build();
    }

    String serverUrl = jiraConfig.get().getServerUrl();
    if (serverUrl == null || serverUrl.trim().isEmpty()) {
      return ResponseEntity.noContent().build();
    }

    return ResponseEntity.ok(new ServerUrlResult(serverUrl));
  }

  @Operation(summary = "사용자의 활성화된 JIRA 설정 조회", description = "현재 사용자의 활성화된 JIRA 설정을 조회합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "조회 성공"),
    @ApiResponse(responseCode = "404", description = "설정을 찾을 수 없음"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @GetMapping("/config")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<JiraConfigDto> getActiveConfig() {
    String userId = securityContextUtil.getCurrentUserId();
    Optional<JiraConfigDto> config = jiraConfigService.getActiveConfigByUserId(userId);

    if (config.isPresent()) {
      log.info("JIRA 설정 조회 성공: userId={}", userId);
      return ResponseEntity.ok(config.get());
    } else {
      log.info("활성화된 JIRA 설정 없음: userId={}", userId);
      return ResponseEntity.noContent().build();
    }
  }

  @Operation(summary = "사용자의 모든 JIRA 설정 조회", description = "현재 사용자의 모든 JIRA 설정을 조회합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "조회 성공"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @GetMapping("/configs")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<List<JiraConfigDto>> getAllConfigs() {
    String userId = securityContextUtil.getCurrentUserId();
    List<JiraConfigDto> configs = jiraConfigService.getAllConfigsByUserId(userId);

    log.info("JIRA 설정 목록 조회 성공: userId={}, count={}", userId, configs.size());
    return ResponseEntity.ok(configs);
  }

  @Operation(summary = "JIRA 설정 저장", description = "새로운 JIRA 설정을 저장하거나 기존 설정을 업데이트합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "저장 성공"),
    @ApiResponse(responseCode = "400", description = "잘못된 요청 데이터"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @PostMapping("/config")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<JiraConfigDto> saveConfig(
      @Parameter(description = "JIRA 설정 정보", required = true) @Valid @RequestBody
          JiraConfigDto configDto) {

    String userId = securityContextUtil.getCurrentUserId();
    log.info("🎯 JIRA 설정 저장 요청: userId={}", userId);

    // 필수 필드 검증
    if (configDto.getServerUrl() == null || configDto.getServerUrl().trim().isEmpty()) {
      log.warn("❌ 서버 URL 누락: userId={}", userId);
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "JIRA server URL is required");
    }
    if (configDto.getUsername() == null || configDto.getUsername().trim().isEmpty()) {
      log.warn("❌ 사용자명 누락: userId={}", userId);
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Username is required");
    }
    if (configDto.getApiToken() == null || configDto.getApiToken().trim().isEmpty()) {
      log.warn("❌ API 토큰 누락: userId={}", userId);
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "API token is required");
    }

    log.debug(
        "✅ 입력 검증 통과: serverUrl={}, username={}", configDto.getServerUrl(), configDto.getUsername());

    JiraConfigDto savedConfig;
    try {
      savedConfig = jiraConfigService.saveOrUpdateConfig(userId, configDto);
    } catch (IllegalArgumentException e) {
      // 서비스의 입력 검증 실패. 전역 처리기에는 IllegalArgumentException 처리기가 없어 500 이
      // 되므로, 원래 상태 코드 400 과 메시지를 지키려고 변환한다.
      log.error("❌ JIRA 설정 저장 실패 - 잘못된 입력: {}", e.getMessage());
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
    } catch (RuntimeException e) {
      // 저장 실패 사유(암호화 키 미설정·DB 오류)는 설정 화면에 그대로 보여 줘야 한다.
      // 전역 500 처리기는 메시지를 숨기므로 전용 처리기(handleConfigSaveFailure)로 넘긴다.
      log.error("❌ JIRA 설정 저장 실패 - 런타임 오류: {}", e.getMessage());
      throw new JiraConfigSaveException(e.getMessage(), e);
    }

    // 설정 저장 후 자동으로 연결 테스트 수행
    try {
      log.info("🔄 설정 저장 후 자동 연결 테스트 시작: configId={}", savedConfig.getId());
      JiraConfigDto.TestConnectionDto testRequest = new JiraConfigDto.TestConnectionDto();
      testRequest.setServerUrl(configDto.getServerUrl());
      testRequest.setUsername(configDto.getUsername());
      testRequest.setApiToken(configDto.getApiToken());

      // 연결 테스트 실행 (결과는 DB에 자동 저장됨)
      jiraConfigService.testAndUpdateConnection(userId, testRequest);
      log.info("✅ 자동 연결 테스트 완료: configId={}", savedConfig.getId());

      // 업데이트된 설정 정보 다시 조회
      Optional<JiraConfigDto> updatedConfig = jiraConfigService.getActiveConfigByUserId(userId);
      if (updatedConfig.isPresent()) {
        savedConfig = updatedConfig.get();
        log.debug(
            "📊 연결 테스트 결과가 반영된 설정 반환: connectionVerified={}", savedConfig.getConnectionVerified());
      }

    } catch (Exception e) {
      // 외부 JIRA 연결 테스트 실패를 흡수한다. 설정 저장은 이미 끝났으므로 저장 성공(200)으로
      // 응답하고, 연결 결과는 이후 연결 상태 조회에서 확인한다.
      log.warn("⚠️ 자동 연결 테스트 실패 (설정 저장은 성공): {}", e.getMessage());
    }

    log.info("✅ JIRA 설정 저장 성공: userId={}, configId={}", userId, savedConfig.getId());
    return ResponseEntity.ok(savedConfig);
  }

  @Operation(summary = "JIRA 설정 수정", description = "기존 JIRA 설정을 수정합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "수정 성공"),
    @ApiResponse(responseCode = "400", description = "잘못된 요청 데이터"),
    @ApiResponse(responseCode = "404", description = "설정을 찾을 수 없음"),
    @ApiResponse(responseCode = "403", description = "수정 권한 없음"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @PutMapping("/config/{configId}")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<JiraConfigDto> updateConfig(
      @Parameter(description = "수정할 설정 ID", required = true) @PathVariable @NotBlank
          String configId,
      @Parameter(description = "수정할 JIRA 설정 정보", required = true) @Valid @RequestBody
          JiraConfigDto configDto) {

    String userId = securityContextUtil.getCurrentUserId();

    // 필수 필드 검증
    if (configDto.getServerUrl() == null || configDto.getServerUrl().trim().isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "JIRA server URL is required");
    }
    if (configDto.getUsername() == null || configDto.getUsername().trim().isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Username is required");
    }
    if (configDto.getApiToken() == null || configDto.getApiToken().trim().isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "API token is required");
    }

    // 설정 소유권 확인 및 수정
    JiraConfigDto updatedConfig = jiraConfigService.updateConfig(userId, configId, configDto);

    if (updatedConfig != null) {
      log.info("JIRA 설정 수정 성공: userId={}, configId={}", userId, configId);
      return ResponseEntity.ok(updatedConfig);
    } else {
      log.warn("JIRA 설정 수정 실패: userId={}, configId={} (설정을 찾을 수 없거나 권한 없음)", userId, configId);
      throw new ResourceNotFoundException("Configuration not found or you do not have permission.");
    }
  }

  @Operation(summary = "JIRA 연결 테스트", description = "JIRA 서버와의 연결을 테스트합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "테스트 완료"),
    @ApiResponse(responseCode = "400", description = "잘못된 요청 데이터"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @PostMapping("/test-connection")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<JiraConfigDto.ConnectionStatusDto> testConnection(
      @Parameter(description = "연결 테스트 정보", required = true) @Valid @RequestBody
          JiraConfigDto.TestConnectionDto testConfig) {

    try {
      String userId = securityContextUtil.getCurrentUserId();

      JiraConfigDto.ConnectionStatusDto status =
          jiraConfigService.testAndUpdateConnection(userId, testConfig);

      if (status.getIsConnected()) {
        log.info("JIRA 연결 테스트 성공: userId={}", userId);
      } else {
        log.warn("JIRA 연결 테스트 실패: userId={}, message={}", userId, status.getMessage());
      }

      return ResponseEntity.ok(status);

    } catch (Exception e) {
      // 외부 JIRA 연결 실패를 흡수한다. 연결 테스트는 실패도 정상 결과이며, 화면은 200 본문의
      // isConnected=false·status=ERROR·message 를 그대로 표시한다.
      log.error("JIRA 연결 테스트 중 오류", e);

      JiraConfigDto.ConnectionStatusDto errorStatus =
          JiraConfigDto.ConnectionStatusDto.builder()
              .isConnected(false)
              .status("ERROR")
              .message("Error during connection test: " + e.getMessage())
              .build();

      return ResponseEntity.ok(errorStatus);
    }
  }

  @Operation(summary = "JIRA 설정 삭제", description = "지정된 JIRA 설정을 삭제합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "삭제 성공"),
    @ApiResponse(responseCode = "404", description = "설정을 찾을 수 없음"),
    @ApiResponse(responseCode = "403", description = "삭제 권한 없음"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @DeleteMapping("/config/{configId}")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<MessageResult> deleteConfig(
      @Parameter(description = "삭제할 설정 ID", required = true) @PathVariable @NotBlank
          String configId) {

    String userId = securityContextUtil.getCurrentUserId();

    boolean success = jiraConfigService.deleteConfig(userId, configId);

    if (success) {
      log.info("JIRA 설정 삭제 성공: userId={}, configId={}", userId, configId);
      return ResponseEntity.ok(new MessageResult(true, "설정이 삭제되었습니다."));
    } else {
      log.warn("JIRA 설정 삭제 실패: userId={}, configId={}", userId, configId);
      throw new ResourceNotFoundException(
          "Configuration not found or you do not have permission to delete it.");
    }
  }

  @Operation(summary = "JIRA 설정 활성화", description = "지정된 JIRA 설정을 활성화합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "활성화 성공"),
    @ApiResponse(responseCode = "404", description = "설정을 찾을 수 없음"),
    @ApiResponse(responseCode = "403", description = "활성화 권한 없음"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @PostMapping("/config/{configId}/activate")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<MessageResult> activateConfig(
      @Parameter(description = "활성화할 설정 ID", required = true) @PathVariable @NotBlank
          String configId) {

    String userId = securityContextUtil.getCurrentUserId();

    boolean success = jiraConfigService.activateConfig(userId, configId);

    if (success) {
      log.info("JIRA 설정 활성화 성공: userId={}, configId={}", userId, configId);
      return ResponseEntity.ok(new MessageResult(true, "설정이 활성화되었습니다."));
    } else {
      throw new ResourceNotFoundException("Configuration not found or you do not have permission.");
    }
  }

  @Operation(summary = "JIRA 프로젝트 목록 조회", description = "연결된 JIRA 서버의 프로젝트 목록을 조회합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "조회 성공"),
    @ApiResponse(responseCode = "404", description = "JIRA 설정이 없음"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @GetMapping("/projects")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<List<JiraConfigDto.JiraProjectDto>> getJiraProjects() {
    String userId = securityContextUtil.getCurrentUserId();

    List<JiraConfigDto.JiraProjectDto> projects = jiraConfigService.getJiraProjects(userId);

    log.info("JIRA 프로젝트 목록 조회 성공: userId={}, count={}", userId, projects.size());
    return ResponseEntity.ok(projects);
  }

  @Operation(summary = "테스트 결과 JIRA 코멘트 추가", description = "테스트 결과를 JIRA 이슈에 코멘트로 추가합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "코멘트 추가 성공"),
    @ApiResponse(responseCode = "400", description = "잘못된 요청 데이터"),
    @ApiResponse(responseCode = "404", description = "JIRA 설정이 없음"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @PostMapping("/add-comment")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<MessageResult> addTestResultComment(
      @Parameter(description = "코멘트 추가 요청", required = true) @RequestBody
          Map<String, String> request) {

    String userId = securityContextUtil.getCurrentUserId();
    String issueKey = request.get("issueKey");
    String comment = request.get("comment");

    if (issueKey == null
        || issueKey.trim().isEmpty()
        || comment == null
        || comment.trim().isEmpty()) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "issueKey and comment are required.");
    }

    boolean success = jiraConfigService.addTestResultComment(userId, issueKey, comment);

    if (success) {
      log.info("JIRA 코멘트 추가 성공: userId={}, issueKey={}", userId, issueKey);
      return ResponseEntity.ok(new MessageResult(true, "코멘트가 추가되었습니다."));
    } else {
      log.warn("JIRA 코멘트 추가 실패: userId={}, issueKey={}", userId, issueKey);
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Failed to add comment.");
    }
  }

  @Operation(summary = "JIRA 연결 상태 확인", description = "현재 JIRA 설정의 연결 상태를 확인합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "상태 확인 성공"),
    @ApiResponse(responseCode = "404", description = "설정을 찾을 수 없음"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @GetMapping("/connection-status")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<Map<String, Object>> getConnectionStatus() {
    log.debug("JIRA 연결 상태 확인 시작");

    String userId = securityContextUtil.getCurrentUserId();
    log.debug("현재 사용자 ID: {}", userId);

    if (userId == null) {
      log.warn("사용자 ID가 null입니다. 인증 정보를 확인하세요.");
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User authentication required");
    }

    Optional<JiraConfigDto> config = jiraConfigService.getActiveConfigByUserId(userId);
    log.debug("JIRA 설정 조회 결과: {}", config.isPresent() ? "있음" : "없음");

    // 설정 유무에 따라 키 집합이 달라(없으면 hasConfig 하나) Map 으로 둔다.
    if (config.isPresent()) {
      JiraConfigDto configDto = config.get();

      // 저장된 플래그가 아니라 지금 인증되는지 확인한다. 그 플래그는 공개 엔드포인트만 보고
      // 통과했던 과거 값일 수 있어, 인증이 깨진 설정도 "연결됨" 으로 보이게 만든다.
      JiraConfigDto.ConnectionStatusDto verified = jiraConfigService.verifyActiveConnection(userId);
      boolean connected = verified != null && Boolean.TRUE.equals(verified.getIsConnected());

      Map<String, Object> status = new HashMap<>();
      status.put("hasConfig", true);
      status.put("isConnected", connected);
      status.put(
          "lastTested",
          verified != null && verified.getLastTested() != null
              ? verified.getLastTested()
              : configDto.getLastConnectionTest());
      status.put(
          "lastError",
          connected
              ? null
              : verified != null ? verified.getMessage() : configDto.getLastConnectionError());
      status.put("serverUrl", configDto.getServerUrl());
      status.put("username", configDto.getUsername());

      log.debug("JIRA 연결 상태 조회 성공: hasConfig=true");
      return ResponseEntity.ok(status);
    } else {
      log.debug("JIRA 연결 상태 조회 성공: hasConfig=false");
      return ResponseEntity.ok(Map.of("hasConfig", false));
    }
  }

  @Operation(summary = "JIRA 이슈 검색", description = "JQL을 사용하여 JIRA 이슈를 검색합니다.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "검색 성공"),
    @ApiResponse(responseCode = "400", description = "잘못된 요청 데이터"),
    @ApiResponse(responseCode = "404", description = "JIRA 설정이 없음"),
    @ApiResponse(responseCode = "401", description = "인증 필요")
  })
  @PostMapping("/search")
  @PreAuthorize("isAuthenticated()")
  public ResponseEntity<SearchResult> searchIssues(
      @Parameter(description = "이슈 검색 요청", required = true) @RequestBody
          Map<String, Object> searchRequest) {

    String userId = securityContextUtil.getCurrentUserId();
    String query = (String) searchRequest.get("query");
    Integer maxResults = (Integer) searchRequest.getOrDefault("maxResults", 50);

    // 필수 필드 검증
    if (query == null || query.trim().isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search query is required.");
    }

    // 최대 결과 수 제한
    if (maxResults > 100) {
      maxResults = 100;
    }

    // JIRA 설정 조회
    Optional<JiraConfigDto> config = jiraConfigService.getActiveConfigByUserId(userId);
    if (config.isEmpty()) {
      throw new ResourceNotFoundException("No active JIRA configuration.");
    }

    // 검색 실행
    List<Object> issues = jiraConfigService.searchIssues(userId, query, maxResults);

    log.info("JIRA 이슈 검색 성공: userId={}, query={}, results={}", userId, query, issues.size());
    return ResponseEntity.ok(new SearchResult(true, issues, issues.size(), maxResults, query));
  }

  /**
   * 설정 저장 실패 응답. 프런트 설정 화면은 오류 본문의 메시지를 그대로 보여 주므로 서비스가 만든 사유를 싣는다. 암호화 키 미설정은 예전과 같은
   * 코드(ENCRYPTION_KEY_NOT_SET)와 안내 문구를 유지한다.
   */
  @ExceptionHandler(JiraConfigSaveException.class)
  public ResponseEntity<ErrorResponse> handleConfigSaveFailure(JiraConfigSaveException e) {
    String reason = e.getMessage();
    if (reason != null && reason.contains("ncryption")) {
      String error = "JIRA encryption configuration error";
      String detail =
          "The JIRA_ENCRYPTION_KEY environment variable is not set on the server."
              + " Contact your administrator.";
      String solution =
          "Administrators must set the following environment variable: JIRA_ENCRYPTION_KEY";
      return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
          .body(
              new ErrorResponse(
                  "ENCRYPTION_KEY_NOT_SET",
                  error + " (" + detail + ")",
                  LocalDateTime.now(),
                  Map.of("detail", detail, "solution", solution)));
    }
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(new ErrorResponse("JIRA_CONFIG_SAVE_FAILED", reason, LocalDateTime.now(), null));
  }

  /** 설정 저장 중 서비스가 던진 실패를 전용 처리기로 넘기는 예외. */
  static class JiraConfigSaveException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    JiraConfigSaveException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /** JIRA 서버 URL 응답. 필드 이름은 기존 응답 Map 의 키와 같다. */
  public record ServerUrlResult(String serverUrl) {}

  /** 성공 여부와 메시지만 담는 응답. 필드 이름은 기존 응답 Map 의 키와 같다. */
  public record MessageResult(boolean success, String message) {}

  /** 이슈 검색 응답. 필드 이름은 기존 응답 Map 의 키와 같다. */
  public record SearchResult(
      boolean success, List<Object> issues, int total, Integer maxResults, String query) {}
}
