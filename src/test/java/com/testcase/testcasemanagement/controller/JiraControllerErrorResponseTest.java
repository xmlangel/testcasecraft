package com.testcase.testcasemanagement.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testcase.testcasemanagement.config.JiraConfig;
import com.testcase.testcasemanagement.dto.JiraConfigDto;
import com.testcase.testcasemanagement.exception.GlobalExceptionHandler;
import com.testcase.testcasemanagement.model.TestResult;
import com.testcase.testcasemanagement.repository.TestResultRepository;
import com.testcase.testcasemanagement.repository.UserRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import com.testcase.testcasemanagement.service.DashboardService;
import com.testcase.testcasemanagement.service.JiraConfigService;
import com.testcase.testcasemanagement.service.JiraIntegrationService;
import com.testcase.testcasemanagement.service.JiraStatusAggregationService;
import com.testcase.testcasemanagement.service.JiraTestResultSyncService;
import com.testcase.testcasemanagement.service.UserAccountService;
import com.testcase.testcasemanagement.util.SecurityContextUtil;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.security.Principal;
import java.util.List;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * ICT-520 3-3: JiraIntegrationController·JiraConfigController·JiraStatusController 의 오류 응답이
 * GlobalExceptionHandler 형식(ErrorResponse)으로 모였는지, 상태 코드가 변경 전과 같은지, 외부 JIRA 호출 실패를 일부러 흡수하는 경로가
 * 그대로인지 확인한다. 스프링 컨텍스트 없이 컨트롤러와 전역 처리기만 올린다.
 */
public class JiraControllerErrorResponseTest {

  private static final Principal USER =
      new UsernamePasswordAuthenticationToken("u1", null, List.of());

  private static final String VALID_CONFIG =
      "{\"serverUrl\":\"https://x.atlassian.net\",\"username\":\"u\",\"apiToken\":\"t\"}";

  private JiraIntegrationService integrationService;
  private TestResultRepository testResultRepository;
  private SecurityContextUtil securityContextUtil;
  private JiraConfigService configService;
  private JiraStatusAggregationService aggregationService;
  private MockMvc mvc;

  @BeforeMethod
  public void setUp() {
    integrationService = mock(JiraIntegrationService.class);
    testResultRepository = mock(TestResultRepository.class);
    securityContextUtil = mock(SecurityContextUtil.class);
    configService = mock(JiraConfigService.class);
    aggregationService = mock(JiraStatusAggregationService.class);
    UserRepository userRepository = mock(UserRepository.class);

    when(securityContextUtil.getCurrentUserId()).thenReturn("u1");
    when(userRepository.findByUsername(anyString())).thenReturn(Optional.empty());

    JiraIntegrationController integration =
        new JiraIntegrationController(
            integrationService,
            new JiraTestResultSyncService(testResultRepository),
            mock(DashboardService.class),
            securityContextUtil,
            mock(ProjectSecurityService.class));
    JiraConfigController config =
        new JiraConfigController(
            configService, securityContextUtil, mock(JiraConfig.JiraProperties.class));
    JiraStatusController jiraStatus =
        new JiraStatusController(aggregationService, new UserAccountService(userRepository));

    mvc =
        MockMvcBuilders.standaloneSetup(integration, config, jiraStatus)
            .setControllerAdvice(new GlobalExceptionHandler(new SimpleMeterRegistry()))
            .build();
  }

  // ==================== JiraStatusController ====================

  @Test
  public void statusSummaryFailureUsesGlobal500() throws Exception {
    when(aggregationService.getProjectJiraStatusSummary(anyString(), eq("p1")))
        .thenThrow(new RuntimeException("db down"));

    mvc.perform(get("/api/jira-status/projects/p1/summary").principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void statusDetailInvalidKeyIs400WithMessage() throws Exception {
    mvc.perform(get("/api/jira-status/issues/not-a-key").principal(USER))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid JIRA issue key format"));
  }

  @Test
  public void statusDetailMissingKeepsEmpty404() throws Exception {
    mvc.perform(get("/api/jira-status/issues/ABC-1").principal(USER))
        .andExpect(status().isNotFound())
        .andExpect(content().string(""));
  }

  @Test
  public void statusBatchProjectEmptyListIs400() throws Exception {
    mvc.perform(
            post("/api/jira-status/projects/batch-summary")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("[]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Project ID list is required"));
  }

  @Test
  public void statusBatchProjectOverLimitIs400() throws Exception {
    StringBuilder ids = new StringBuilder("[");
    for (int i = 0; i < 21; i++) {
      ids.append(i == 0 ? "" : ",").append("\"p").append(i).append('"');
    }
    ids.append(']');

    mvc.perform(
            post("/api/jira-status/projects/batch-summary")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(ids.toString()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("A maximum of 20 projects can be queried at once"));
  }

  @Test
  public void statusBatchProjectAbsorbsPerProjectFailure() throws Exception {
    when(aggregationService.getProjectJiraStatusSummary(anyString(), eq("bad")))
        .thenThrow(new RuntimeException("jira down"));
    when(aggregationService.getProjectJiraStatusSummary(anyString(), eq("ok")))
        .thenReturn(List.of());

    mvc.perform(
            post("/api/jira-status/projects/batch-summary")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("[\"bad\",\"ok\"]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.bad").isArray())
        .andExpect(jsonPath("$.ok").isArray());
  }

  @Test
  public void statusStatisticsWithoutProjectIs400() throws Exception {
    mvc.perform(get("/api/jira-status/statistics").principal(USER))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Project ID is required"));
  }

  @Test
  public void statusBatchIssuesEmptyListIs400() throws Exception {
    mvc.perform(
            post("/api/jira-status/issues/batch-summary")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("[]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("JIRA issue key list is required"));
  }

  @Test
  public void statusSyncConfigMissingKeepsPlainText400() throws Exception {
    when(aggregationService.syncJiraStatusToDatabase(anyString(), any()))
        .thenThrow(new IllegalStateException("JIRA_CONFIG_MISSING"));

    mvc.perform(
            post("/api/jira-status/issues/sync-to-database")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("[\"ABC-1\"]"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string("JIRA_CONFIG_MISSING"));
  }

  @Test
  public void statusSyncOtherFailureUsesGlobal500() throws Exception {
    when(aggregationService.syncJiraStatusToDatabase(anyString(), any()))
        .thenThrow(new IllegalStateException("other"));

    mvc.perform(
            post("/api/jira-status/issues/sync-to-database")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("[\"ABC-1\"]"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void statusSyncSuccessKeepsBodyShape() throws Exception {
    when(aggregationService.syncJiraStatusToDatabase(anyString(), any())).thenReturn(3);

    mvc.perform(
            post("/api/jira-status/issues/sync-to-database")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("[\"ABC-1\"]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.updatedCount").value(3))
        .andExpect(jsonPath("$.message").isString());
  }

  // ==================== JiraIntegrationController ====================

  @Test
  public void integrationExtractFailureUsesGlobal500() throws Exception {
    when(integrationService.extractJiraIssueKeys(anyString()))
        .thenThrow(new RuntimeException("boom"));

    mvc.perform(get("/api/jira-integration/extract-issues").param("text", "ABC-1"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void integrationCheckIssueExistsAbsorbsJiraFailure() throws Exception {
    when(integrationService.checkJiraIssueExists(anyString(), anyString()))
        .thenThrow(new RuntimeException("jira down"));

    mvc.perform(get("/api/jira-integration/check-issue-exists").param("issueKey", "ABC-1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.exists").value(false))
        .andExpect(jsonPath("$.errorMessage").value("A system error occurred."));
  }

  @Test
  public void integrationCreateIssueAbsorbsJiraFailure() throws Exception {
    when(integrationService.createIssue(anyString(), any()))
        .thenThrow(new RuntimeException("jira down"));

    mvc.perform(
            post("/api/jira-integration/create-issue")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.errorMessage").value("Error while creating issue: jira down"));
  }

  @Test
  public void integrationAddCommentInvalidKeyIs400WithMessage() throws Exception {
    when(testResultRepository.findById("r1")).thenReturn(Optional.of(new TestResult()));
    when(integrationService.isValidJiraIssueKey("bad")).thenReturn(false);

    mvc.perform(
            post("/api/jira-integration/add-test-result-comment")
                .principal(USER)
                .param("testResultId", "r1")
                .param("jiraIssueKey", "bad"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid JIRA issue key"));
  }

  @Test
  public void integrationAddCommentSuccessKeepsBodyShape() throws Exception {
    when(testResultRepository.findById("r1")).thenReturn(Optional.of(new TestResult()));
    when(integrationService.isValidJiraIssueKey("ABC-1")).thenReturn(true);
    when(integrationService.addManualTestResultComment(anyString(), eq("ABC-1"), any()))
        .thenReturn(false);

    mvc.perform(
            post("/api/jira-integration/add-test-result-comment")
                .principal(USER)
                .param("testResultId", "r1")
                .param("jiraIssueKey", "ABC-1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.message").value("Failed to add JIRA comment"));
  }

  @Test
  public void integrationResultsByIssueInvalidKeyIs400() throws Exception {
    when(integrationService.isValidJiraIssueKey("bad")).thenReturn(false);

    mvc.perform(get("/api/jira-integration/test-results-by-issue").param("jiraIssueKey", "bad"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid JIRA issue key"));
  }

  @Test
  public void integrationLatestContextNoResultKeepsEmpty404() throws Exception {
    when(integrationService.isValidJiraIssueKey("ABC-1")).thenReturn(true);
    when(testResultRepository.findRecentResultsByJiraIssue(eq("ABC-1"), any()))
        .thenReturn(List.of());

    mvc.perform(get("/api/jira-integration/latest-execution-context").param("issueKey", "ABC-1"))
        .andExpect(status().isNotFound())
        .andExpect(content().string(""));
  }

  @Test
  public void integrationRetryNothingKeepsBodyShape() throws Exception {
    when(testResultRepository.findFailedSyncsForRetry(any(), any())).thenReturn(List.of());

    mvc.perform(post("/api/jira-integration/retry-failed-syncs"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.retryCount").value(0))
        .andExpect(jsonPath("$.message").isString());
  }

  // ==================== JiraConfigController ====================

  @Test
  public void configServerUrlWithoutUserIs401() throws Exception {
    when(securityContextUtil.getCurrentUserId()).thenReturn(null);

    mvc.perform(get("/api/jira/server-url"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Authentication required."));
  }

  @Test
  public void configServerUrlSuccessKeepsBodyShape() throws Exception {
    when(configService.getActiveConfigByUserId("u1"))
        .thenReturn(Optional.of(JiraConfigDto.builder().serverUrl("https://x").build()));

    mvc.perform(get("/api/jira/server-url"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.serverUrl").value("https://x"));
  }

  @Test
  public void configGetFailureUsesGlobal500() throws Exception {
    when(configService.getActiveConfigByUserId("u1")).thenThrow(new RuntimeException("db"));

    mvc.perform(get("/api/jira/config"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void configSaveMissingFieldIs400WithMessage() throws Exception {
    mvc.perform(
            post("/api/jira/config")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"u\",\"apiToken\":\"t\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("JIRA server URL is required"));
  }

  @Test
  public void configSaveServiceValidationIs400WithMessage() throws Exception {
    when(configService.saveOrUpdateConfig(anyString(), any()))
        .thenThrow(new IllegalArgumentException("Server URL is required"));

    mvc.perform(
            post("/api/jira/config").contentType(MediaType.APPLICATION_JSON).content(VALID_CONFIG))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Server URL is required"));
  }

  @Test
  public void configSaveEncryptionFailureKeepsCodeAndGuide() throws Exception {
    when(configService.saveOrUpdateConfig(anyString(), any()))
        .thenThrow(new RuntimeException("An error occurred during encryption"));

    mvc.perform(
            post("/api/jira/config").contentType(MediaType.APPLICATION_JSON).content(VALID_CONFIG))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("ENCRYPTION_KEY_NOT_SET"))
        .andExpect(
            jsonPath("$.details.solution")
                .value(
                    "Administrators must set the following environment variable:"
                        + " JIRA_ENCRYPTION_KEY"));
  }

  @Test
  public void configSaveOtherFailureShowsReason() throws Exception {
    when(configService.saveOrUpdateConfig(anyString(), any()))
        .thenThrow(new RuntimeException("An error occurred while saving to the database"));

    mvc.perform(
            post("/api/jira/config").contentType(MediaType.APPLICATION_JSON).content(VALID_CONFIG))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("JIRA_CONFIG_SAVE_FAILED"))
        .andExpect(jsonPath("$.message").value("An error occurred while saving to the database"));
  }

  @Test
  public void configSaveAbsorbsConnectionTestFailure() throws Exception {
    when(configService.saveOrUpdateConfig(anyString(), any()))
        .thenReturn(JiraConfigDto.builder().id("c1").build());
    when(configService.testAndUpdateConnection(anyString(), any()))
        .thenThrow(new RuntimeException("jira down"));

    mvc.perform(
            post("/api/jira/config").contentType(MediaType.APPLICATION_JSON).content(VALID_CONFIG))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("c1"));
  }

  @Test
  public void configUpdateMissingFieldIs400() throws Exception {
    mvc.perform(
            put("/api/jira/config/c1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"serverUrl\":\"https://x\",\"apiToken\":\"t\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Username is required"));
  }

  @Test
  public void configUpdateNotFoundIs404WithErrorResponse() throws Exception {
    when(configService.updateConfig(anyString(), eq("c1"), any())).thenReturn(null);

    mvc.perform(
            put("/api/jira/config/c1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_CONFIG))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  public void configTestConnectionAbsorbsJiraFailure() throws Exception {
    when(configService.testAndUpdateConnection(anyString(), any()))
        .thenThrow(new RuntimeException("jira down"));

    mvc.perform(
            post("/api/jira/test-connection")
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_CONFIG))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.isConnected").value(false))
        .andExpect(jsonPath("$.status").value("ERROR"));
  }

  @Test
  public void configDeleteNotFoundIs404WithMessage() throws Exception {
    when(configService.deleteConfig("u1", "c1")).thenReturn(false);

    mvc.perform(delete("/api/jira/config/c1"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
        .andExpect(
            jsonPath("$.message")
                .value("Configuration not found or you do not have permission to delete it."));
  }

  @Test
  public void configActivateSuccessKeepsBodyShape() throws Exception {
    when(configService.activateConfig("u1", "c1")).thenReturn(true);

    mvc.perform(post("/api/jira/config/c1/activate"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.message").isString());
  }

  @Test
  public void configAddCommentFailureIs400WithMessage() throws Exception {
    when(configService.addTestResultComment("u1", "ABC-1", "hi")).thenReturn(false);

    mvc.perform(
            post("/api/jira/add-comment")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"issueKey\":\"ABC-1\",\"comment\":\"hi\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Failed to add comment."));
  }

  @Test
  public void configAddCommentMissingFieldIs400() throws Exception {
    mvc.perform(
            post("/api/jira/add-comment")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"issueKey\":\"ABC-1\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("issueKey and comment are required."));
  }

  @Test
  public void configConnectionStatusWithoutConfigKeepsBody() throws Exception {
    when(configService.getActiveConfigByUserId("u1")).thenReturn(Optional.empty());

    mvc.perform(get("/api/jira/connection-status"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.hasConfig").value(false));
  }

  @Test
  public void configConnectionStatusFailureUsesGlobal500() throws Exception {
    when(configService.getActiveConfigByUserId("u1")).thenThrow(new RuntimeException("db"));

    mvc.perform(get("/api/jira/connection-status"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void configSearchWithoutConfigIs404() throws Exception {
    when(configService.getActiveConfigByUserId("u1")).thenReturn(Optional.empty());

    mvc.perform(
            post("/api/jira/search")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"project = ABC\"}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("No active JIRA configuration."));
  }

  @Test
  public void configSearchSuccessKeepsBodyShape() throws Exception {
    when(configService.getActiveConfigByUserId("u1"))
        .thenReturn(Optional.of(JiraConfigDto.builder().id("c1").build()));
    when(configService.searchIssues(eq("u1"), anyString(), anyInt()))
        .thenReturn(List.<Object>of("a"));

    mvc.perform(
            post("/api/jira/search")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"project = ABC\",\"maxResults\":500}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.maxResults").value(100))
        .andExpect(jsonPath("$.query").value("project = ABC"))
        .andExpect(jsonPath("$.issues[0]").value("a"));
  }
}
