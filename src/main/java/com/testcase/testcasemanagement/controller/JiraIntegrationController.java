// src/main/java/com/testcase/testcasemanagement/controller/JiraIntegrationController.java
package com.testcase.testcasemanagement.controller;

import com.testcase.testcasemanagement.dto.JiraConfigDto;
import com.testcase.testcasemanagement.model.JiraSyncStatus;
import com.testcase.testcasemanagement.model.TestResult;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import com.testcase.testcasemanagement.service.DashboardService;
import com.testcase.testcasemanagement.service.JiraIntegrationService;
import com.testcase.testcasemanagement.service.JiraTestResultSyncService;
import com.testcase.testcasemanagement.util.SecurityContextUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** JIRA 통합 관련 REST API 컨트롤러 ICT-162: JIRA API 클라이언트 및 연동 서비스 구현 */
@RestController
@RequestMapping("/api/jira-integration")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "JIRA - Integration", description = "JIRA 통합 관리 API")
public class JiraIntegrationController {

  private final JiraIntegrationService jiraIntegrationService;
  private final JiraTestResultSyncService jiraTestResultSyncService;
  private final DashboardService dashboardService;
  private final SecurityContextUtil securityContextUtil;
  private final ProjectSecurityService projectSecurityService;

  /**
   * Jira 이슈 키로 조회한 테스트 결과를 <b>현재 사용자가 접근 가능한 프로젝트</b>의 것만 남긴다. 이 엔드포인트들은 projectId 가 아니라
   * jiraIssueKey 로만 조회하므로 @PreAuthorize 로 단일 프로젝트를 게이팅할 수 없다 → 결과를 프로젝트별로 후필터링해 크로스-프로젝트 유출을 막는다.
   * projectId 별 판정을 메모이즈해 반복 조회를 줄인다(시스템 ADMIN 은 canAccessProject 가 전부 true).
   */
  private List<TestResult> scopeToAccessibleProjects(List<TestResult> results) {
    Map<String, Boolean> memo = new HashMap<>();
    return results.stream()
        .filter(
            r -> {
              String projectId =
                  (r.getTestExecution() != null && r.getTestExecution().getProject() != null)
                      ? r.getTestExecution().getProject().getId()
                      : null;
              if (projectId == null) {
                return false; // 프로젝트를 특정할 수 없으면 fail-closed
              }
              return memo.computeIfAbsent(projectId, projectSecurityService::canAccessProject);
            })
        .toList();
  }

  /** 텍스트에서 JIRA 이슈 키 추출 */
  @GetMapping("/extract-issues")
  @Operation(summary = "텍스트에서 JIRA 이슈 키 추출", description = "주어진 텍스트에서 JIRA 이슈 키 패턴을 찾아 추출합니다")
  public ResponseEntity<List<String>> extractJiraIssueKeys(@RequestParam String text) {
    List<String> issueKeys = jiraIntegrationService.extractJiraIssueKeys(text);
    return ResponseEntity.ok(issueKeys);
  }

  /** JIRA 이슈 키 유효성 검증 */
  @GetMapping("/validate-issue-key")
  @Operation(summary = "JIRA 이슈 키 유효성 검증", description = "JIRA 이슈 키 형식이 올바른지 검증합니다")
  public ResponseEntity<Boolean> validateJiraIssueKey(@RequestParam String issueKey) {
    boolean isValid = jiraIntegrationService.isValidJiraIssueKey(issueKey);
    return ResponseEntity.ok(isValid);
  }

  /** JIRA 이슈 존재 여부 확인 ICT-184: 이슈 입력 시 존재 여부 검증 */
  @GetMapping("/check-issue-exists")
  @Operation(summary = "JIRA 이슈 존재 여부 확인", description = "JIRA 서버에서 실제 이슈가 존재하는지 확인합니다")
  public ResponseEntity<JiraConfigDto.IssueExistsDto> checkJiraIssueExists(
      @RequestParam String issueKey, Authentication authentication) {

    try {
      // 현재 로그인한 사용자의 실제 사용자 ID 사용 (웹 애플리케이션 내부 ID)
      String userId = securityContextUtil.getCurrentUserId();
      if (userId == null) {
        return ResponseEntity.ok(
            JiraConfigDto.IssueExistsDto.builder()
                .exists(false)
                .issueKey(issueKey)
                .errorMessage("User information not found.")
                .build());
      }

      JiraConfigDto.IssueExistsDto result =
          jiraIntegrationService.checkJiraIssueExists(userId, issueKey);
      return ResponseEntity.ok(result);

    } catch (Exception e) {
      // 외부 JIRA 호출 실패를 흡수한다. 화면은 200 본문의 exists=false·errorMessage 로
      // "이슈 확인 불가" 를 표시하며, 오류 응답으로 바꾸면 이슈 연결 입력 흐름이 끊긴다.
      log.error("JIRA 이슈 존재 확인 실패: issueKey={}", issueKey, e);
      return ResponseEntity.ok(
          JiraConfigDto.IssueExistsDto.builder()
              .exists(false)
              .issueKey(issueKey)
              .errorMessage("A system error occurred.")
              .build());
    }
  }

  /** JIRA 이슈 생성 */
  @PostMapping("/create-issue")
  @Operation(summary = "JIRA 이슈 생성", description = "테스트 결과를 기반으로 새로운 JIRA 이슈를 생성합니다")
  public ResponseEntity<JiraConfigDto.IssueCreateResponseDto> createIssue(
      @RequestBody JiraConfigDto.IssueCreateRequestDto request) {

    try {
      String userId = securityContextUtil.getCurrentUserId();
      if (userId == null) {
        return ResponseEntity.ok(
            JiraConfigDto.IssueCreateResponseDto.builder()
                .success(false)
                .errorMessage("User information not found.")
                .build());
      }

      JiraConfigDto.IssueCreateResponseDto result =
          jiraIntegrationService.createIssue(userId, request);
      return ResponseEntity.ok(result);

    } catch (Exception e) {
      // 외부 JIRA 호출 실패를 흡수한다. 화면은 200 본문의 success=false·errorMessage 를
      // 대화 상자에 그대로 보여 주므로 응답 형식을 유지한다.
      log.error("JIRA 이슈 생성 실패", e);
      return ResponseEntity.ok(
          JiraConfigDto.IssueCreateResponseDto.builder()
              .success(false)
              .errorMessage("Error while creating issue: " + e.getMessage())
              .build());
    }
  }

  /** 프로젝트별 JIRA 이슈 유형 조회 */
  @GetMapping("/issue-types")
  @Operation(summary = "JIRA 이슈 유형 조회", description = "지정된 JIRA 프로젝트에서 사용 가능한 이슈 유형 목록을 조회합니다")
  public ResponseEntity<List<JiraConfigDto.IssueTypeDto>> getIssueTypes(
      @RequestParam(required = false) String projectKey) {

    String userId = securityContextUtil.getCurrentUserId();
    if (userId == null) {
      return ResponseEntity.status(401).build();
    }

    List<JiraConfigDto.IssueTypeDto> issueTypes =
        jiraIntegrationService.getIssueTypes(userId, projectKey);
    return ResponseEntity.ok(issueTypes);
  }

  /** 개별 테스트 결과에 수동으로 JIRA 코멘트 추가 */
  @PostMapping("/add-test-result-comment")
  @Operation(summary = "테스트 결과 JIRA 코멘트 추가", description = "개별 테스트 결과를 JIRA 이슈에 코멘트로 추가합니다")
  public ResponseEntity<CommentResult> addTestResultComment(
      @RequestParam String testResultId,
      @RequestParam String jiraIssueKey,
      Authentication authentication) {

    String userId = authentication.getName();

    // 테스트 결과 조회
    TestResult testResult =
        jiraTestResultSyncService
            .findById(testResultId)
            .orElseThrow(
                () -> new IllegalArgumentException("Test result not found: " + testResultId));

    // 이슈 키 유효성 검증
    if (!jiraIntegrationService.isValidJiraIssueKey(jiraIssueKey)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid JIRA issue key");
    }

    // JIRA 코멘트 추가
    boolean success =
        jiraIntegrationService.addManualTestResultComment(userId, jiraIssueKey, testResult);

    if (success) {
      // TestResult에 JIRA 이슈 정보 업데이트
      testResult.setJiraIssueKey(jiraIssueKey);
      testResult.markJiraSyncSuccess(null); // 코멘트 ID는 실제 구현에서 반환받아야 함
      jiraTestResultSyncService.save(testResult);

      // ICT-198: 대시보드 캐시 무효화
      try {
        if (testResult.getTestExecution() != null
            && testResult.getTestExecution().getProject() != null) {
          String projectId = testResult.getTestExecution().getProject().getId();
          // 캐시 제거됨 - 직접 데이터베이스에서 조회됨
          log.info("대시보드 캐시가 무효화되었습니다. projectId: {}", projectId);
        }
      } catch (Exception e) {
        // 코멘트 등록은 이미 끝났으므로 부가 작업 실패로 응답을 바꾸지 않는다(로그만 남김).
        log.error("대시보드 캐시 무효화 실패: {}", e.getMessage());
      }

      return ResponseEntity.ok(new CommentResult(true, "테스트 결과가 JIRA 이슈에 성공적으로 추가되었습니다"));
    } else {
      return ResponseEntity.ok(new CommentResult(false, "Failed to add JIRA comment"));
    }
  }

  /** JIRA 이슈에 연결된 테스트 결과 조회 */
  @GetMapping("/test-results-by-issue")
  @Operation(
      summary = "JIRA 이슈 연결 테스트 결과 조회 (제한 있음)",
      description = "특정 JIRA 이슈에 연결된 최근 테스트 결과 목록을 조회합니다 (기본 10개)")
  public ResponseEntity<List<TestResult>> getTestResultsByJiraIssue(
      @RequestParam String jiraIssueKey, @RequestParam(defaultValue = "10") int limit) {

    if (!jiraIntegrationService.isValidJiraIssueKey(jiraIssueKey)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid JIRA issue key");
    }

    Pageable pageable = PageRequest.of(0, limit);
    List<TestResult> testResults =
        jiraTestResultSyncService.findRecentResultsByJiraIssue(jiraIssueKey, pageable);

    // 크로스-프로젝트 유출 차단: 현재 사용자가 접근 가능한 프로젝트의 결과만 반환.
    return ResponseEntity.ok(scopeToAccessibleProjects(testResults));
  }

  @GetMapping("/all-test-results-by-issue")
  @Operation(
      summary = "JIRA 이슈 연결 모든 테스트 결과 조회",
      description = "특정 JIRA 이슈에 연결된 모든 과거 테스트 결과 목록을 최신순으로 조회합니다")
  public ResponseEntity<List<TestResult>> getAllTestResultsByJiraIssue(
      @RequestParam String jiraIssueKey) {

    if (!jiraIntegrationService.isValidJiraIssueKey(jiraIssueKey)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid JIRA issue key");
    }

    List<TestResult> testResults =
        jiraTestResultSyncService.findByJiraIssueKeyOrderByExecutedAtDesc(jiraIssueKey);

    // 크로스-프로젝트 유출 차단: 현재 사용자가 접근 가능한 프로젝트의 결과만 반환.
    return ResponseEntity.ok(scopeToAccessibleProjects(testResults));
  }

  /** JIRA 동기화가 필요한 테스트 결과 조회 */
  @GetMapping("/pending-sync-results")
  @PreAuthorize(
      "(#projectId != null and @projectSecurityService.canAccessProject(#projectId)) or"
          + " hasRole('ADMIN')")
  @Operation(
      summary = "동기화 대기 테스트 결과 조회",
      description = "JIRA 동기화가 필요한 테스트 결과 목록을 조회합니다 (프로젝트 스코프 또는 관리자)")
  public ResponseEntity<List<TestResult>> getPendingSyncResults(
      @RequestParam(required = false) String projectId,
      @RequestParam(defaultValue = "50") int limit) {

    Pageable pageable = PageRequest.of(0, limit);
    List<JiraSyncStatus> syncStatuses =
        List.of(JiraSyncStatus.NOT_SYNCED, JiraSyncStatus.FAILED, JiraSyncStatus.RETRY_REQUIRED);

    List<TestResult> pendingResults;
    if (projectId != null && !projectId.isEmpty()) {
      pendingResults =
          jiraTestResultSyncService.findByProjectAndSyncStatusIn(projectId, syncStatuses);
    } else {
      pendingResults = jiraTestResultSyncService.findBySyncStatusIn(syncStatuses, pageable);
    }

    return ResponseEntity.ok(pendingResults);
  }

  /** JIRA 동기화 상태 통계 조회 */
  @GetMapping("/sync-status-statistics")
  @PreAuthorize(
      "(#projectId != null and @projectSecurityService.canAccessProject(#projectId)) or"
          + " hasRole('ADMIN')")
  @Operation(summary = "JIRA 동기화 상태 통계", description = "JIRA 동기화 상태별 통계를 조회합니다 (프로젝트 스코프 또는 관리자)")
  public ResponseEntity<List<Map<String, Object>>> getSyncStatusStatistics(
      @RequestParam(required = false) String projectId) {

    List<Map<String, Object>> statistics =
        jiraTestResultSyncService.findJiraSyncStatusStatistics(projectId);
    return ResponseEntity.ok(statistics);
  }

  /** 실패한 JIRA 동기화 재시도 */
  @PostMapping("/retry-failed-syncs")
  @PreAuthorize("hasRole('ADMIN')")
  @Operation(summary = "실패한 JIRA 동기화 재시도", description = "실패한 JIRA 동기화를 재시도합니다 (관리자 전용, 전 프로젝트 대상)")
  public ResponseEntity<RetryResult> retryFailedSyncs(
      @RequestParam(defaultValue = "30") int retryDelayMinutes,
      @RequestParam(defaultValue = "20") int batchSize) {

    LocalDateTime retryAfter = LocalDateTime.now().minusMinutes(retryDelayMinutes);
    Pageable pageable = PageRequest.of(0, batchSize);

    List<TestResult> failedSyncs =
        jiraTestResultSyncService.findFailedSyncsForRetry(retryAfter, pageable);

    if (failedSyncs.isEmpty()) {
      return ResponseEntity.ok(new RetryResult(true, "재시도할 실패한 동기화가 없습니다", 0));
    }

    // 상태를 RETRY_REQUIRED로 변경
    List<String> failedIds = failedSyncs.stream().map(TestResult::getId).toList();

    jiraTestResultSyncService.updateJiraSyncStatus(
        failedIds, JiraSyncStatus.RETRY_REQUIRED, "재시도 대상으로 설정됨 - " + LocalDateTime.now());

    return ResponseEntity.ok(new RetryResult(true, "재시도 대상으로 설정되었습니다", failedSyncs.size()));
  }

  /** 타임아웃된 진행 중 동기화 정리 */
  @PostMapping("/cleanup-timed-out-syncs")
  @PreAuthorize("hasRole('ADMIN')")
  @Operation(summary = "타임아웃 동기화 정리", description = "오래된 진행 중 상태의 동기화를 정리합니다 (관리자 전용, 전 프로젝트 대상)")
  public ResponseEntity<CleanupResult> cleanupTimedOutSyncs(
      @RequestParam(defaultValue = "30") int timeoutMinutes) {

    LocalDateTime timeoutTime = LocalDateTime.now().minusMinutes(timeoutMinutes);
    List<TestResult> timedOutSyncs =
        jiraTestResultSyncService.findTimedOutInProgressSyncs(timeoutTime);

    if (timedOutSyncs.isEmpty()) {
      return ResponseEntity.ok(new CleanupResult(true, "타임아웃된 동기화가 없습니다", 0));
    }

    // 상태를 RETRY_REQUIRED로 변경
    List<String> timedOutIds = timedOutSyncs.stream().map(TestResult::getId).toList();

    jiraTestResultSyncService.updateJiraSyncStatus(
        timedOutIds, JiraSyncStatus.RETRY_REQUIRED, "타임아웃으로 인한 재시도 설정 - " + LocalDateTime.now());

    return ResponseEntity.ok(new CleanupResult(true, "타임아웃된 동기화가 정리되었습니다", timedOutSyncs.size()));
  }

  /**
   * JIRA 이슈 키를 기반으로 최근 테스트 실행 컨텍스트 조회 스마트 리다이렉트 기능을 위해 사용됨 /** JIRA 이슈 키를 기반으로 관련 테스트 실행 컨텍스트 목록 조회
   * 다중 결과 대응 (스마트 리다이렉트 고도화)
   */
  @GetMapping("/latest-execution-context")
  @io.swagger.v3.oas.annotations.Operation(
      summary = "JIRA 이슈 기반 실행 컨텍스트 목록 조회",
      description = "특정 JIRA 이슈와 관련된 최근 테스트 실행 및 결과 정보 목록을 조회합니다")
  public org.springframework.http.ResponseEntity<java.util.List<java.util.Map<String, Object>>>
      getLatestExecutionContextByJiraIssue(
          @org.springframework.web.bind.annotation.RequestParam String issueKey) {

    if (!jiraIntegrationService.isValidJiraIssueKey(issueKey)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid JIRA issue key");
    }

    // 최근 10개의 결과를 조회하여 중복 제거된 실행 목록 생성
    org.springframework.data.domain.Pageable pageable =
        org.springframework.data.domain.PageRequest.of(0, 20);
    java.util.List<com.testcase.testcasemanagement.model.TestResult> results =
        jiraTestResultSyncService.findRecentResultsByJiraIssue(issueKey, pageable);

    if (results.isEmpty()) {
      // 프런트(JiraIssueRedirect.jsx)가 404 를 "연결된 결과 없음" 안내로 분기하므로 빈 404 를 유지한다.
      return org.springframework.http.ResponseEntity.notFound().build();
    }

    // 실행 ID 기준으로 중복을 제거하면서 정보 추출
    java.util.Map<String, java.util.Map<String, Object>> executionMap =
        new java.util.LinkedHashMap<>();

    for (com.testcase.testcasemanagement.model.TestResult res : results) {
      if (res.getTestExecution() == null) continue;

      String execId = res.getTestExecution().getId();
      if (!executionMap.containsKey(execId)) {
        java.util.Map<String, Object> info = new java.util.HashMap<>();
        info.put(
            "projectId",
            res.getTestExecution().getProject() != null
                ? res.getTestExecution().getProject().getId()
                : "");
        info.put(
            "projectName",
            res.getTestExecution().getProject() != null
                ? res.getTestExecution().getProject().getName()
                : "");
        info.put("executionId", execId);
        info.put("executionName", res.getTestExecution().getName());
        info.put("status", res.getTestExecution().getStatus().toString());
        info.put(
            "startDate",
            res.getTestExecution().getStartDate() != null
                ? res.getTestExecution().getStartDate().toString()
                : "");
        info.put("testCaseId", res.getTestCaseId()); // 대표 케이스 ID

        executionMap.put(execId, info);
      }

      // 최대 10개까지만 유지
      if (executionMap.size() >= 10) break;
    }

    return org.springframework.http.ResponseEntity.ok(
        new java.util.ArrayList<>(executionMap.values()));
  }

  /** 코멘트 추가 결과. 필드 이름은 기존 응답 Map 의 키와 같다. */
  public record CommentResult(boolean success, String message) {}

  /** 실패 동기화 재시도 설정 결과. 필드 이름은 기존 응답 Map 의 키와 같다. */
  public record RetryResult(boolean success, String message, int retryCount) {}

  /** 타임아웃 동기화 정리 결과. 필드 이름은 기존 응답 Map 의 키와 같다. */
  public record CleanupResult(boolean success, String message, int cleanupCount) {}
}
