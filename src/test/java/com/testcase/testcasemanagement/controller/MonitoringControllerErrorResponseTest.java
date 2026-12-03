package com.testcase.testcasemanagement.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testcase.testcasemanagement.dto.TestCaseStatisticsDto;
import com.testcase.testcasemanagement.exception.GlobalExceptionHandler;
import com.testcase.testcasemanagement.mapper.TestPlanMapper;
import com.testcase.testcasemanagement.repository.TestPlanRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import com.testcase.testcasemanagement.service.DashboardService;
import com.testcase.testcasemanagement.service.JiraMonitoringService;
import com.testcase.testcasemanagement.service.MonitoringService;
import com.testcase.testcasemanagement.service.PageVisitMetricsService;
import com.testcase.testcasemanagement.service.TestPlanService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * ICT-520 3-4: MonitoringController·JiraMonitoringController·DashboardController 의 오류 응답이
 * GlobalExceptionHandler 형식(ErrorResponse)으로 모였는지, 상태 코드가 변경 전과 같은지, 헬스 체크·지표 대체·대시보드 위젯 흡수 경로가
 * 그대로인지 확인한다. 스프링 컨텍스트 없이 컨트롤러와 전역 처리기만 올린다.
 */
public class MonitoringControllerErrorResponseTest {

  private static final Principal USER =
      new UsernamePasswordAuthenticationToken("u1", null, List.of());

  private MonitoringService monitoringService;
  private JiraMonitoringService jiraMonitoringService;
  private DashboardService dashboardService;
  private TestPlanRepository testPlanRepository;
  private MockMvc mvc;

  @BeforeMethod
  @SuppressWarnings("unchecked")
  public void setUp() {
    monitoringService = mock(MonitoringService.class);
    jiraMonitoringService = mock(JiraMonitoringService.class);
    dashboardService = mock(DashboardService.class);
    testPlanRepository = mock(TestPlanRepository.class);

    // 실제 서비스처럼 작업을 실행하고 예외는 그대로 다시 던진다.
    when(monitoringService.measureDashboardApiTime(anyString(), any()))
        .thenAnswer(inv -> ((Supplier<Object>) inv.getArgument(1)).get());

    MonitoringController monitoring = new MonitoringController();
    ReflectionTestUtils.setField(monitoring, "monitoringService", monitoringService);
    ReflectionTestUtils.setField(monitoring, "meterRegistry", new SimpleMeterRegistry());
    ReflectionTestUtils.setField(
        monitoring, "pageVisitMetricsService", mock(PageVisitMetricsService.class));

    JiraMonitoringController jiraMonitoring = new JiraMonitoringController(jiraMonitoringService);

    DashboardController dashboard = new DashboardController();
    ReflectionTestUtils.setField(dashboard, "dashboardService", dashboardService);
    ReflectionTestUtils.setField(
        dashboard,
        "testPlanService",
        new TestPlanService(
            testPlanRepository, mock(TestPlanMapper.class), mock(ProjectSecurityService.class)));
    ReflectionTestUtils.setField(dashboard, "monitoringService", monitoringService);

    mvc =
        MockMvcBuilders.standaloneSetup(monitoring, jiraMonitoring, dashboard)
            .setControllerAdvice(new GlobalExceptionHandler(new SimpleMeterRegistry()))
            .build();
  }

  // ==================== MonitoringController ====================

  @Test
  public void monitoringHealthDashboardKeeps503Down() throws Exception {
    when(monitoringService.getCurrentConcurrentUsers()).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/monitoring/health/dashboard"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.status").value("DOWN"));
  }

  @Test
  public void monitoringMetricsAbsorbsSingleMetricFailure() throws Exception {
    when(monitoringService.getCurrentConcurrentUsers()).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/monitoring/metrics/dashboard"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.performanceMetrics.activeConnections").value(0))
        .andExpect(jsonPath("$.cacheMetrics.projectCache.hitCount").value(0))
        .andExpect(jsonPath("$.timestamp").exists());
  }

  @Test
  public void monitoringSystemResourcesKeepsBodyShape() throws Exception {
    mvc.perform(get("/api/monitoring/system/resources"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.cpuUsage").isNumber())
        .andExpect(jsonPath("$.memoryUsage").isNumber())
        .andExpect(jsonPath("$.diskUsage").isNumber())
        .andExpect(jsonPath("$.timestamp").exists());
  }

  @Test
  public void monitoringServerTimeKeepsBodyShape() throws Exception {
    mvc.perform(get("/api/monitoring/server-time"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.serverTime").isString())
        .andExpect(jsonPath("$.serverTimeISO").isString())
        .andExpect(jsonPath("$.utcTime").isString())
        .andExpect(jsonPath("$.utcTimeISO").isString())
        .andExpect(jsonPath("$.timezone").isString())
        .andExpect(jsonPath("$.timezoneOffset").isString())
        .andExpect(jsonPath("$.isUTC").isBoolean())
        .andExpect(jsonPath("$.timestamp").isNumber());
  }

  @Test
  public void monitoringServerTimeIsoKeepsBodyShape() throws Exception {
    mvc.perform(get("/api/monitoring/server-time-iso"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.serverTime").isString());
  }

  // ==================== JiraMonitoringController ====================

  @Test
  public void jiraMonitoringHealthFailureUsesGlobal500() throws Exception {
    when(jiraMonitoringService.health()).thenThrow(new RuntimeException("secret detail"));

    mvc.perform(get("/api/jira/monitoring/health"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"))
        .andExpect(jsonPath("$.error").doesNotExist());
  }

  @Test
  public void jiraMonitoringMetricsFailureUsesGlobal500() throws Exception {
    when(jiraMonitoringService.getSystemMetrics()).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/jira/monitoring/metrics"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void jiraMonitoringHourlyFailureUsesGlobal500() throws Exception {
    when(jiraMonitoringService.getHourlyMetrics()).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/jira/monitoring/metrics/hourly"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void jiraMonitoringHourlySuccessKeepsBodyShape() throws Exception {
    when(jiraMonitoringService.getHourlyMetrics()).thenReturn(Map.of());

    mvc.perform(get("/api/jira/monitoring/metrics/hourly"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.timestamp").isString())
        .andExpect(jsonPath("$.hourlyMetrics").isMap())
        .andExpect(jsonPath("$.totalHours").value(0));
  }

  @Test
  public void jiraMonitoringReportJsonFailureUsesGlobal500() throws Exception {
    when(jiraMonitoringService.getSystemMetrics()).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/jira/monitoring/report/json"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void jiraMonitoringReportTextKeepsPlain500() throws Exception {
    when(jiraMonitoringService.generateSystemReport()).thenThrow(new RuntimeException("disk"));

    mvc.perform(get("/api/jira/monitoring/report"))
        .andExpect(status().isInternalServerError())
        .andExpect(content().string("An error occurred while generating the system report: disk"));
  }

  @Test
  public void jiraMonitoringResetFailureUsesGlobal500() throws Exception {
    doThrow(new RuntimeException("x")).when(jiraMonitoringService).resetMetrics();

    mvc.perform(delete("/api/jira/monitoring/metrics"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void jiraMonitoringResetSuccessKeepsBodyShape() throws Exception {
    mvc.perform(delete("/api/jira/monitoring/metrics"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.message").isString())
        .andExpect(jsonPath("$.timestamp").isString());
  }

  @Test
  public void jiraMonitoringSummaryFailureUsesGlobal500() throws Exception {
    when(jiraMonitoringService.getSystemMetrics()).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/jira/monitoring/summary"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void jiraMonitoringPingFailureUsesGlobal500() throws Exception {
    when(jiraMonitoringService.getSystemMetrics()).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/jira/monitoring/ping"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void jiraMonitoringPingSuccessKeepsBodyShape() throws Exception {
    JiraMonitoringService.SystemMetrics metrics = mock(JiraMonitoringService.SystemMetrics.class);
    when(metrics.isSystemHealthy()).thenReturn(true);
    when(metrics.isMonitoringEnabled()).thenReturn(true);
    when(jiraMonitoringService.getSystemMetrics()).thenReturn(metrics);

    mvc.perform(get("/api/jira/monitoring/ping"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.timestamp").isString())
        .andExpect(jsonPath("$.status").value("UP"))
        .andExpect(jsonPath("$.monitoringEnabled").value(true));
  }

  // ==================== DashboardController ====================

  @Test
  public void dashboardSummaryFailureUsesGlobal500() throws Exception {
    when(dashboardService.getTestCaseStatistics("p1")).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/dashboard/projects/p1/test-results-summary").principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void dashboardSummarySuccessKeepsBodyShape() throws Exception {
    when(dashboardService.getTestCaseStatistics("p1"))
        .thenReturn(new TestCaseStatisticsDto(10, 5, 1, 1, 1, 2));

    mvc.perform(get("/api/dashboard/projects/p1/test-results-summary").principal(USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projectId").value("p1"))
        .andExpect(jsonPath("$.totalCases").value(10))
        .andExpect(jsonPath("$.lastResult").isMap())
        .andExpect(jsonPath("$.completeRate").value(80))
        .andExpect(jsonPath("$.lastUpdated").isString());
  }

  @Test
  public void dashboardOpenTestRunFailureUsesGlobal500() throws Exception {
    when(dashboardService.getOpenTestRunAssigneeResultsByProject(eq("p1"), anyInt()))
        .thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/dashboard/projects/p1/open-testrun-results").principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void dashboardOpenTestRunSuccessKeepsBodyShape() throws Exception {
    when(dashboardService.getOpenTestRunAssigneeResultsByProject(eq("p1"), anyInt()))
        .thenReturn(List.of());

    mvc.perform(get("/api/dashboard/projects/p1/open-testrun-results").principal(USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projectId").value("p1"))
        .andExpect(jsonPath("$.openTestRunResults").isArray())
        .andExpect(jsonPath("$.resultCount").value(0))
        .andExpect(jsonPath("$.lastUpdated").isString());
  }

  @Test
  public void dashboardOverviewFailureUsesGlobal500() throws Exception {
    when(dashboardService.getProjectStatistics("p1")).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/dashboard/projects/p1/overview").principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void dashboardTrendFailureUsesGlobal500() throws Exception {
    when(dashboardService.getTestResultsTrend(eq("p1"), any(), any()))
        .thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/dashboard/projects/p1/test-results-trend").principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void dashboardTrendSuccessKeepsBodyShape() throws Exception {
    when(dashboardService.getTestResultsTrend(eq("p1"), any(), any())).thenReturn(List.of());

    mvc.perform(get("/api/dashboard/projects/p1/test-results-trend").principal(USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projectId").value("p1"))
        .andExpect(jsonPath("$.testResultsHistory").isArray())
        .andExpect(jsonPath("$.dataCount").value(0))
        .andExpect(jsonPath("$.startDate").isString())
        .andExpect(jsonPath("$.endDate").isString())
        .andExpect(jsonPath("$.period").value("7일"));
  }

  @Test
  public void dashboardTestPlansAbsorbsFailure() throws Exception {
    when(testPlanRepository.findAll()).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/dashboard/test-plans"))
        .andExpect(status().isOk())
        .andExpect(content().json("[]"));
  }

  @Test
  public void dashboardStatisticsAbsorbsFailure() throws Exception {
    when(dashboardService.getProjectStatistics("p1")).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/dashboard/projects/p1/statistics"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projectId").value("p1"))
        .andExpect(jsonPath("$.totalTestCases").value(0));
  }

  @Test
  public void dashboardRecentResultsFailureUsesGlobal500AndEndsSession() throws Exception {
    when(dashboardService.getRecentTestResults(anyInt())).thenThrow(new RuntimeException("x"));

    mvc.perform(get("/api/dashboard/recent-test-results").principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
    verify(monitoringService).recordUserSessionEnd();
  }
}
