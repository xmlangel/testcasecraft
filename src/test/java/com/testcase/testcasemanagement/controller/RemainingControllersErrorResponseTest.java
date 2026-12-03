package com.testcase.testcasemanagement.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testcase.testcasemanagement.exception.EncryptionKeyNotConfiguredException;
import com.testcase.testcasemanagement.exception.GlobalExceptionHandler;
import com.testcase.testcasemanagement.exception.RagDisabledException;
import com.testcase.testcasemanagement.exception.ResourceNotFoundException;
import com.testcase.testcasemanagement.service.*;
import com.testcase.testcasemanagement.service.JunitVersionControlService.VersionControlException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.security.Principal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testng.annotations.Test;

/**
 * ICT-520 3-7: 남은 컨트롤러 16개의 오류 응답이 ErrorResponse 형식으로 모였는지, 상태 코드와 화면이 읽는 값(message)이 변경 전과 같은지
 * 확인한다. 스프링 컨텍스트 없이 컨트롤러와 전역 처리기만 올린다.
 */
public class RemainingControllersErrorResponseTest {

  private static final Principal USER =
      new UsernamePasswordAuthenticationToken("u1", null, List.of());

  /** 생성자 인자와 @Autowired 필드를 모두 목으로 채워 컨트롤러를 만든다. 만든 목은 mocks 에 타입별로 담는다. */
  private static <T> T build(Class<T> type, Map<Class<?>, Object> mocks) throws Exception {
    Constructor<?> ctor = type.getDeclaredConstructors()[0];
    for (Constructor<?> c : type.getDeclaredConstructors()) {
      if (c.getParameterCount() > ctor.getParameterCount()) ctor = c;
    }
    Object[] args = new Object[ctor.getParameterCount()];
    Class<?>[] params = ctor.getParameterTypes();
    for (int i = 0; i < args.length; i++) {
      args[i] = mocks.computeIfAbsent(params[i], k -> mock(k));
    }
    ctor.setAccessible(true);
    @SuppressWarnings("unchecked")
    T controller = (T) ctor.newInstance(args);
    for (Field f : type.getDeclaredFields()) {
      if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
      f.setAccessible(true);
      if (f.get(controller) == null && f.getType().getName().startsWith("com.testcase")) {
        f.set(controller, mocks.computeIfAbsent(f.getType(), k -> mock(k)));
      }
    }
    return controller;
  }

  private static MockMvc mvc(Object controller) {
    return MockMvcBuilders.standaloneSetup(controller)
        .setCustomArgumentResolvers(
            new org.springframework.security.web.method.annotation
                .AuthenticationPrincipalArgumentResolver())
        .setControllerAdvice(new GlobalExceptionHandler(new SimpleMeterRegistry()))
        .build();
  }

  @SuppressWarnings("unchecked")
  private static <T> T mockOf(Map<Class<?>, Object> mocks, Class<T> type) {
    return (T) mocks.get(type);
  }

  // ---- JiraBatchController ----

  @Test
  public void jiraBatchStatsFailureIs500WithoutCause() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(JiraBatchController.class, m));
    when(mockOf(m, JiraBatchProcessingService.class).getBatchOperationStats())
        .thenThrow(new RuntimeException("jira secret"));
    mvc.perform(get("/api/jira/batch/stats"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void jiraBatchCleanupFailureIs500() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(JiraBatchController.class, m));
    doThrow(new RuntimeException("x"))
        .when(mockOf(m, JiraBatchProcessingService.class))
        .cleanupOldStats();
    mvc.perform(delete("/api/jira/batch/stats/cleanup"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void jiraBatchStatsKeepsBodyShape() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(JiraBatchController.class, m));
    when(mockOf(m, JiraBatchProcessingService.class).getBatchOperationStats()).thenReturn(Map.of());
    mvc.perform(get("/api/jira/batch/stats"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.totalOperations").value(0))
        .andExpect(jsonPath("$.data").isMap());
    mvc.perform(delete("/api/jira/batch/stats/cleanup"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.message").exists());
  }

  // ---- TestExecutionController ----

  private static final String BULK = "{\"testCaseIds\":[\"t1\"],\"result\":\"PASS\"}";

  @Test
  public void bulkCompletedExecutionIs400WithTranslatedMessage() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(TestExecutionController.class, m));
    when(mockOf(m, TestExecutionService.class).updateTestResultsBulk(anyString(), any()))
        .thenThrow(new IllegalStateException("COMPLETED_EXECUTION"));
    when(mockOf(m, I18nService.class).getTranslation(anyString(), anyString())).thenReturn("완료됨");
    mvc.perform(
            post("/api/test-executions/e1/results/bulk")
                .contentType(MediaType.APPLICATION_JSON)
                .content(BULK))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("완료됨"));
  }

  @Test
  public void bulkUnexpectedFailureIs500WithoutCause() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(TestExecutionController.class, m));
    when(mockOf(m, TestExecutionService.class).updateTestResultsBulk(anyString(), any()))
        .thenThrow(new RuntimeException("db secret"));
    mvc.perform(
            post("/api/test-executions/e1/results/bulk")
                .contentType(MediaType.APPLICATION_JSON)
                .content(BULK))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void bulkAccessDeniedIsNow403() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(TestExecutionController.class, m));
    when(mockOf(m, TestExecutionService.class).updateTestResultsBulk(anyString(), any()))
        .thenThrow(new AccessDeniedException("no"));
    mvc.perform(
            post("/api/test-executions/e1/results/bulk")
                .contentType(MediaType.APPLICATION_JSON)
                .content(BULK))
        .andExpect(status().isForbidden());
  }

  @Test
  public void deletePreviousResultKeepsStatusMapping() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(TestExecutionController.class, m));
    TestExecutionService svc = mockOf(m, TestExecutionService.class);
    doThrow(new SecurityException("forbidden")).when(svc).deletePreviousTestResult("r1", "u1");
    mvc.perform(delete("/api/test-executions/results/r1").principal(USER))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.message").value("forbidden"));
    doThrow(new IllegalArgumentException("Test result not found: r2"))
        .when(svc)
        .deletePreviousTestResult("r2", "u1");
    mvc.perform(delete("/api/test-executions/results/r2").principal(USER))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Test result not found: r2"));
    doThrow(new RuntimeException("x")).when(svc).deletePreviousTestResult("r3", "u1");
    mvc.perform(delete("/api/test-executions/results/r3").principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void restartIllegalStateIs400() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(TestExecutionController.class, m));
    when(mockOf(m, TestExecutionService.class).restartTestExecution("e1"))
        .thenThrow(new IllegalStateException("not completed"));
    mvc.perform(post("/api/test-executions/e1/restart"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("not completed"));
  }

  // ---- AdminMailSettingsController ----

  @Test
  public void testMailAuthFailureIs400WithGuide() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(AdminMailSettingsController.class, m));
    doThrow(new MailAuthenticationException("bad"))
        .when(mockOf(m, MailSettingsService.class))
        .testMailSettings("a@x.com", "u1");
    mvc.perform(
            post("/api/admin/mail-settings/test").param("testRecipient", "a@x.com").principal(USER))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.message")
                .value(org.hamcrest.Matchers.startsWith("Mail server authentication failed.")));
  }

  @Test
  public void testMailStateAndSendFailureKeepStatus() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(AdminMailSettingsController.class, m));
    MailSettingsService svc = mockOf(m, MailSettingsService.class);
    doThrow(new IllegalStateException("메일 설정이 없습니다")).when(svc).testMailSettings("a@x.com", "u1");
    mvc.perform(
            post("/api/admin/mail-settings/test").param("testRecipient", "a@x.com").principal(USER))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("메일 설정이 없습니다"));
    doThrow(new RuntimeException("smtp down")).when(svc).testMailSettings("b@x.com", "u1");
    mvc.perform(
            post("/api/admin/mail-settings/test").param("testRecipient", "b@x.com").principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(
            jsonPath("$.message")
                .value("An error occurred while sending the test mail: smtp down"));
  }

  @Test
  public void disableWithoutSettingsIs400AndSuccessKeepsShape() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(AdminMailSettingsController.class, m));
    MailSettingsService svc = mockOf(m, MailSettingsService.class);
    when(svc.disableMailSettings("u1")).thenReturn(false);
    mvc.perform(post("/api/admin/mail-settings/disable").principal(USER))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("There are no mail settings to disable."));
    when(svc.disableMailSettings("u1")).thenReturn(true);
    mvc.perform(post("/api/admin/mail-settings/disable").principal(USER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.message").exists());
    doThrow(new RuntimeException("x")).when(svc).disableMailSettings("u1");
    mvc.perform(post("/api/admin/mail-settings/disable").principal(USER))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void gmailGuideKeepsBodyShape() throws Exception {
    MockMvc mvc = mvc(build(AdminMailSettingsController.class, new HashMap<>()));
    mvc.perform(get("/api/admin/mail-settings/guide"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.title").exists())
        .andExpect(jsonPath("$.steps").isArray())
        .andExpect(jsonPath("$.requirements").isArray())
        .andExpect(jsonPath("$.troubleshooting").isArray())
        .andExpect(jsonPath("$.warnings").isArray());
  }

  // ---- TranslationManagementController ----

  @Test
  public void translationSaveFailureStays400WithMessage() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(TranslationManagementController.class, m));
    when(mockOf(m, TranslationManagementService.class)
            .createOrUpdateTranslation(anyString(), anyString(), anyString(), any(), anyString()))
        .thenThrow(new RuntimeException("Unknown key"));
    mvc.perform(
            post("/api/admin/translations")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"keyName\":\"k\",\"languageCode\":\"ko\",\"value\":\"v\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.message")
                .value("An error occurred while saving the translation: Unknown key"));
  }

  @Test
  public void csvImportEmptyFileStays400() throws Exception {
    MockMvc mvc = mvc(build(TranslationManagementController.class, new HashMap<>()));
    mvc.perform(
            multipart("/api/admin/translations/import/csv")
                .file(new MockMultipartFile("file", "t.csv", "text/csv", new byte[0]))
                .principal(USER))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.message")
                .value("An error occurred while importing CSV: The uploaded file is empty"));
  }

  @Test
  public void csvExportFailureIs500WithoutCause() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(TranslationManagementController.class, m));
    when(mockOf(m, TranslationManagementService.class).exportTranslationsAsCsv(any()))
        .thenThrow(new RuntimeException("db secret"));
    mvc.perform(get("/api/admin/translations/export/csv"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  // ---- RagAdminController ----

  @Test
  public void ragCleanupFailureIs500AndDisabledIs503() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(RagAdminController.class, m));
    RagService rag = mockOf(m, RagService.class);
    when(rag.listDocuments(any(), any(), any())).thenThrow(new RuntimeException("rag down"));
    mvc.perform(post("/api/admin/rag/cleanup-orphaned-documents"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
    doThrow(new RagDisabledException()).when(rag).listDocuments(any(), any(), any());
    mvc.perform(post("/api/admin/rag/cleanup-orphaned-documents"))
        .andExpect(status().isServiceUnavailable());
  }

  // ---- LlmModelCatalogController ----

  private static final String QUERY = "{\"provider\":\"OPENROUTER\",\"apiKey\":\"k\"}";

  @Test
  public void modelListKeepsStatusMapping() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(LlmModelCatalogController.class, m));
    LlmConfigService svc = mockOf(m, LlmConfigService.class);
    when(svc.listSelectableModels(any()))
        .thenThrow(new IllegalArgumentException("API Key is required"));
    mvc.perform(
            post("/api/llm-configs/models").contentType(MediaType.APPLICATION_JSON).content(QUERY))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("API Key is required"));
    doThrow(new RuntimeException("openrouter 502")).when(svc).listSelectableModels(any());
    mvc.perform(
            post("/api/llm-configs/models").contentType(MediaType.APPLICATION_JSON).content(QUERY))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.message").value("Failed to retrieve free model list: openrouter 502"));
  }

  @Test
  public void modelListEncryptionKeyKeepsApiResponseShape() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(LlmModelCatalogController.class, m));
    when(mockOf(m, LlmConfigService.class).listSelectableModels(any()))
        .thenThrow(new EncryptionKeyNotConfiguredException("no key"));
    mvc.perform(
            post("/api/llm-configs/models").contentType(MediaType.APPLICATION_JSON).content(QUERY))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.errorCode").value(EncryptionKeyNotConfiguredException.ERROR_CODE));
  }

  @Test
  public void probeJobBusyIs429AndMissingIs404() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(LlmModelCatalogController.class, m));
    LlmConfigService svc = mockOf(m, LlmConfigService.class);
    when(svc.startProbeJob(any())).thenThrow(new IllegalStateException("busy"));
    mvc.perform(
            post("/api/llm-configs/models/probe-jobs")
                .contentType(MediaType.APPLICATION_JSON)
                .content(QUERY))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.message").value("busy"));
    when(svc.findProbeJob("j1")).thenReturn(Optional.empty());
    mvc.perform(get("/api/llm-configs/models/probe-jobs/j1"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("NOT_FOUND"));
  }

  // ---- JunitCaseAttachmentController ----

  @Test
  public void junitAttachmentErrorsKeepStatus() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(JunitCaseAttachmentController.class, m));
    JunitCaseAttachmentService svc = mockOf(m, JunitCaseAttachmentService.class);
    doThrow(new IllegalArgumentException("Attachment not found")).when(svc).delete("a1");
    mvc.perform(delete("/api/junit-results/attachments/a1"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Attachment not found"));
    when(svc.get("a2")).thenThrow(new IllegalArgumentException("Attachment not found"));
    mvc.perform(get("/api/junit-results/attachments/a2/download").accept(MediaType.ALL))
        .andExpect(status().isNotFound());
    // 로그인 정보가 없으면 401
    mvc.perform(
            multipart("/api/junit-results/cases/c1/attachments")
                .file(new MockMultipartFile("file", "a.png", "image/png", new byte[] {1})))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Unable to verify login information."));
  }

  @Test
  public void junitAttachmentListKeepsBodyShape() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(JunitCaseAttachmentController.class, m));
    when(mockOf(m, JunitCaseAttachmentService.class).list("c1")).thenReturn(List.of());
    mvc.perform(get("/api/junit-results/cases/c1/attachments"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.attachments").isArray());
  }

  // ---- UserPermissionController ----

  @Test
  public void csvExecuteFailureStays500WithoutCause() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(UserPermissionController.class, m));
    doThrow(new RuntimeException("db secret"))
        .when(mockOf(m, UserPermissionService.class))
        .processBulkPermissionChanges(any());
    mvc.perform(
            post("/api/user-permissions/csv-execute")
                .contentType(MediaType.APPLICATION_JSON)
                .content("[]"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("PERMISSION_CHANGE_FAILED"))
        .andExpect(
            jsonPath("$.message")
                .value("An error occurred while processing the permission changes."));
  }

  @Test
  public void csvUploadEmptyFileStays400() throws Exception {
    MockMvc mvc = mvc(build(UserPermissionController.class, new HashMap<>()));
    mvc.perform(
            multipart("/api/user-permissions/csv-upload")
                .file(new MockMultipartFile("file", "p.csv", "text/csv", new byte[0])))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("REQUEST_FAILED"))
        .andExpect(jsonPath("$.message").value("The file is empty."));
  }

  // ---- UserManagementController ----

  @Test
  public void verificationEmailUnknownUserIsNow404() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(UserManagementController.class, m));
    when(mockOf(m, UserManagementService.class).getUserById("x"))
        .thenThrow(new ResourceNotFoundException("User not found: x"));
    mvc.perform(post("/api/admin/users/x/send-verification-email").principal(USER))
        .andExpect(status().isNotFound());
  }

  // ---- TestPlanController ----

  @Test
  public void testPlanLookupFailureIs500WithoutCause() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(TestPlanController.class, m));
    TestPlanService svc = mockOf(m, TestPlanService.class);
    when(svc.getTestPlanById("p1")).thenThrow(new RuntimeException("db secret"));
    mvc.perform(get("/api/test-plans/p1"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
    when(svc.getTestPlanById("p2")).thenThrow(new AccessDeniedException("no"));
    mvc.perform(get("/api/test-plans/p2")).andExpect(status().isForbidden());
    when(svc.getTestPlanById("p3")).thenReturn(Optional.empty());
    mvc.perform(get("/api/test-plans/p3")).andExpect(status().isNotFound());
  }

  // ---- ProjectController ----

  @Test
  public void createProjectWithIdStays400() throws Exception {
    MockMvc mvc = mvc(build(ProjectController.class, new HashMap<>()));
    mvc.perform(
            post("/api/projects")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"p1\",\"code\":\"C\",\"name\":\"N\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.message")
                .value(
                    org.hamcrest.Matchers.startsWith(
                        "The project creation request must not include an id.")));
  }

  // ---- JunitVersionController ----

  @Test
  public void junitVersionFailureIs500WithoutCause() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(JunitVersionController.class, m));
    when(mockOf(m, JunitVersionControlService.class).getVersionHistory("t1"))
        .thenThrow(new VersionControlException("disk secret"));
    mvc.perform(get("/api/junit-versions/t1/history"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  // ---- GoogleConfigController ----

  @Test
  public void googleConfigErrorsKeepStatus() throws Exception {
    Map<Class<?>, Object> m = new HashMap<>();
    MockMvc mvc = mvc(build(GoogleConfigController.class, m));
    GoogleConfigService svc = mockOf(m, GoogleConfigService.class);
    mvc.perform(
            post("/api/google-configs")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("JSON key content is required."));
    when(svc.saveConfig("u1", "bad")).thenThrow(new IllegalArgumentException("Invalid key JSON"));
    mvc.perform(
            post("/api/google-configs")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonKeyContent\":\"bad\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid key JSON"));
    when(svc.saveConfig("u1", "boom")).thenThrow(new RuntimeException("db secret"));
    mvc.perform(
            post("/api/google-configs")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonKeyContent\":\"boom\"}"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
    mvc.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                    "/api/google-configs/last-used")
                .principal(USER)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"spreadsheetId\":\"s\",\"type\":\"x\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("A valid Type (import/export) must be specified."));
  }

  // ---- AuditLogController ----

  @Test
  public void auditLogBadDateStays400WithBody() throws Exception {
    MockMvc mvc = mvc(build(AuditLogController.class, new HashMap<>()));
    mvc.perform(get("/api/audit-logs/period").param("startDate", "bad").param("endDate", "bad"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid date range."));
  }
}
