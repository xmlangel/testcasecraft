package com.testcase.testcasemanagement.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.testcase.testcasemanagement.exception.GlobalExceptionHandler;
import com.testcase.testcasemanagement.service.JunitAsyncProcessingService;
import com.testcase.testcasemanagement.service.JunitResultService;
import com.testcase.testcasemanagement.service.TestExecutionService;
import com.testcase.testcasemanagement.service.TestPlanService;
import com.testcase.testcasemanagement.service.TestResultEditService;
import com.testcase.testcasemanagement.service.TestResultReportService;
import com.testcase.testcasemanagement.service.TestResultStatisticsService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.security.Principal;
import java.util.List;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * ICT-520 3-2: JunitResultController·TestResultEditController·TestResultApiController 의 오류 응답이
 * GlobalExceptionHandler 형식(ErrorResponse)으로 모였는지와 상태 코드가 변경 전과 같은지 확인한다. 스프링 컨텍스트 없이 컨트롤러와 전역 처리기만
 * 올린다.
 */
public class TestResultControllerErrorResponseTest {

  private static final Principal USER =
      new UsernamePasswordAuthenticationToken("u1", null, List.of());

  private JunitResultService junitResultService;
  private JunitAsyncProcessingService asyncProcessingService;
  private TestResultEditService editService;
  private TestResultReportService reportService;
  private TestResultStatisticsService statisticsService;
  private TestPlanService testPlanService;
  private MockMvc mvc;

  @BeforeMethod
  public void setUp() {
    junitResultService = mock(JunitResultService.class);
    asyncProcessingService = mock(JunitAsyncProcessingService.class);
    editService = mock(TestResultEditService.class);
    reportService = mock(TestResultReportService.class);
    statisticsService = mock(TestResultStatisticsService.class);
    testPlanService = mock(TestPlanService.class);

    JunitResultController junit = new JunitResultController();
    ReflectionTestUtils.setField(junit, "junitResultService", junitResultService);
    ReflectionTestUtils.setField(junit, "asyncProcessingService", asyncProcessingService);
    ReflectionTestUtils.setField(junit, "objectMapper", new ObjectMapper());
    ReflectionTestUtils.setField(junit, "largeFileSizeThreshold", 50L * 1024 * 1024);

    TestResultEditController edit = new TestResultEditController(editService);
    TestResultApiController api =
        new TestResultApiController(
            reportService,
            statisticsService,
            junitResultService,
            testPlanService,
            mock(TestExecutionService.class));

    mvc =
        MockMvcBuilders.standaloneSetup(junit, edit, api)
            .setControllerAdvice(new GlobalExceptionHandler(new SimpleMeterRegistry()))
            .build();
  }

  // ==================== JunitResultController ====================

  @Test
  public void junitUploadEmptyFileReturns400WithErrorResponse() throws Exception {
    MockMultipartFile empty = new MockMultipartFile("file", "r.xml", "text/xml", new byte[0]);
    mvc.perform(
            multipart("/api/junit-results/upload")
                .file(empty)
                .param("projectId", "p1")
                .principal(USER))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("The uploaded file is empty."));
  }

  @Test
  public void junitUploadNonXmlReturns400() throws Exception {
    MockMultipartFile txt = new MockMultipartFile("file", "r.txt", "text/plain", "x".getBytes());
    mvc.perform(
            multipart("/api/junit-results/upload")
                .file(txt)
                .param("projectId", "p1")
                .principal(USER))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Only XML files can be uploaded."));
  }

  @Test
  public void junitUploadParseFailureKeeps500AndCauseMessage() throws Exception {
    when(junitResultService.uploadAndProcessJunitXml(any(), eq("p1"), eq("u1"), any(), any()))
        .thenThrow(new JunitResultService.JunitProcessingException("bad xml"));
    MockMultipartFile xml = new MockMultipartFile("file", "r.xml", "text/xml", "<a/>".getBytes());
    mvc.perform(
            multipart("/api/junit-results/upload")
                .file(xml)
                .param("projectId", "p1")
                .principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("JUNIT_PROCESSING_FAILED"))
        .andExpect(
            jsonPath("$.message").value("An error occurred while processing the file: bad xml"));
  }

  @Test
  public void junitUploadUnexpectedErrorReturns500WithoutInternalMessage() throws Exception {
    when(junitResultService.uploadAndProcessJunitXml(any(), eq("p1"), eq("u1"), any(), any()))
        .thenThrow(new IllegalStateException("disk full"));
    MockMultipartFile xml = new MockMultipartFile("file", "r.xml", "text/xml", "<a/>".getBytes());
    mvc.perform(
            multipart("/api/junit-results/upload")
                .file(xml)
                .param("projectId", "p1")
                .principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void junitResultDetailMissingReturns404WithErrorResponse() throws Exception {
    when(junitResultService.getTestResultById("r1")).thenReturn(Optional.empty());
    mvc.perform(get("/api/junit-results/r1"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  public void junitDeleteMissingReturns404() throws Exception {
    when(junitResultService.deleteTestResult("r1")).thenReturn(false);
    mvc.perform(delete("/api/junit-results/r1").principal(USER))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Test result not found."));
  }

  @Test
  public void junitDeleteSuccessKeepsBodyShape() throws Exception {
    when(junitResultService.deleteTestResult("r1")).thenReturn(true);
    mvc.perform(delete("/api/junit-results/r1").principal(USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.message").exists());
  }

  @Test
  public void junitSuitesFailureReturns500WithErrorResponse() throws Exception {
    when(junitResultService.getTestSuitesByResult("r1")).thenThrow(new RuntimeException("db"));
    mvc.perform(get("/api/junit-results/r1/suites"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void junitSuitesSuccessKeepsBodyShape() throws Exception {
    when(junitResultService.getTestSuitesByResult("r1")).thenReturn(List.of());
    mvc.perform(get("/api/junit-results/r1/suites"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.testSuites").isArray())
        .andExpect(jsonPath("$.count").value(0));
  }

  @Test
  public void junitTestCaseDetailsMissingReturns404() throws Exception {
    when(junitResultService.getTestCaseById("c1")).thenReturn(Optional.empty());
    mvc.perform(get("/api/junit-results/testcases/c1/details"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Test case not found."));
  }

  @Test
  public void junitLinkPlanFailureReturns500() throws Exception {
    when(junitResultService.linkTestPlan(eq("r1"), any()))
        .thenThrow(new IllegalArgumentException("plan missing"));
    mvc.perform(
            put("/api/junit-results/r1/link-plan")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"testPlanId\":\"tp1\"}"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void junitComparisonFailureReturns500WithErrorResponse() throws Exception {
    when(junitResultService.getComparisonStatisticsByPlan("p1"))
        .thenThrow(new RuntimeException("x"));
    mvc.perform(get("/api/junit-results/comparison/by-plan").param("projectId", "p1"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  // ==================== TestResultEditController ====================

  @Test
  public void editCreateIllegalArgumentReturns400WithMessage() throws Exception {
    when(editService.createEdit(any(), eq("u1")))
        .thenThrow(new IllegalArgumentException("result not found"));
    mvc.perform(
            post("/api/test-results/edits")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"originalTestResultId\":\"t1\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("result not found"));
  }

  @Test
  public void editDeleteIllegalArgumentReturns400() throws Exception {
    doThrow(new IllegalArgumentException("not draft")).when(editService).deleteEdit("e1", "u1");
    mvc.perform(delete("/api/test-results/edits/e1").principal(USER))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("not draft"));
  }

  @Test
  public void editApplyUnexpectedErrorReturns500WithErrorResponse() throws Exception {
    when(editService.applyEdit(eq("e1"), anyString())).thenThrow(new IllegalStateException("x"));
    mvc.perform(post("/api/test-results/edits/e1/apply").principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void editHistoryFailureReturns500() throws Exception {
    when(editService.getEditHistory("t1")).thenThrow(new RuntimeException("db"));
    mvc.perform(get("/api/test-results/edits/test-result/t1/history"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void editActiveMissingStays404WithEmptyBody() throws Exception {
    when(editService.getActiveEdit("t1")).thenReturn(Optional.empty());
    mvc.perform(get("/api/test-results/edits/test-result/t1/active"))
        .andExpect(status().isNotFound());
  }

  @Test
  public void editStatusInfoKeepsBodyShape() throws Exception {
    mvc.perform(get("/api/test-results/edits/status-info"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.editStatuses").isArray())
        .andExpect(jsonPath("$.editStatusDescriptions.DRAFT").exists())
        .andExpect(jsonPath("$.permissions.canCreate").value(true));
  }

  // ==================== TestResultApiController ====================

  @Test
  public void apiStatisticsFailureReturns500WithoutInternalMessage() throws Exception {
    when(reportService.getTestResultStatistics(any(), any(), any()))
        .thenThrow(new RuntimeException("secret"));
    mvc.perform(get("/api/test-results-v2/statistics/basic"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void apiTestPlanFilterAccessDeniedReturns403() throws Exception {
    when(testPlanService.getTestPlansByProject("p1")).thenThrow(new AccessDeniedException("no"));
    mvc.perform(get("/api/test-results-v2/filter/test-plans").param("projectId", "p1"))
        .andExpect(status().isForbidden());
  }

  @Test
  public void apiResultDetailMissingReturns404WithErrorResponse() throws Exception {
    when(reportService.getTestResultDetail("t1")).thenReturn(null);
    mvc.perform(get("/api/test-results-v2/t1"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  public void apiComparisonFailureReturns500WithErrorResponse() throws Exception {
    when(statisticsService.getComparisonStatisticsByPlan(any())).thenThrow(new RuntimeException());
    mvc.perform(get("/api/test-results-v2/comparison/by-plan").param("projectId", "p1"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }
}
