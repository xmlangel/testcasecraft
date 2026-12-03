package com.testcase.testcasemanagement.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testcase.testcasemanagement.dto.TestCaseVersionDto;
import com.testcase.testcasemanagement.exception.EncryptionKeyNotConfiguredException;
import com.testcase.testcasemanagement.exception.GlobalExceptionHandler;
import com.testcase.testcasemanagement.service.LlmConfigService;
import com.testcase.testcasemanagement.service.TestCaseVersionService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * ICT-520: TestCaseVersionController·LlmConfigController 의 오류 응답이 ErrorResponse 형식으로 모였는지, 상태 코드와
 * 화면이 읽는 값(message·errorCode)이 변경 전과 같은지 확인한다. 스프링 컨텍스트 없이 컨트롤러와 전역 처리기만 올린다.
 */
public class VersionLlmConfigErrorResponseTest {

  private static final String V = "/api/testcase-versions";
  private static final String L = "/api/llm-configs";
  private static final String CONFIG =
      "{\"name\":\"n\",\"provider\":\"OPENAI\",\"apiUrl\":\"http://x\",\"apiKey\":\"k\","
          + "\"modelName\":\"m\"}";

  private TestCaseVersionService versionService;
  private LlmConfigService llmConfigService;
  private MockMvc mvc;

  @BeforeMethod
  public void setUp() {
    versionService = mock(TestCaseVersionService.class);
    llmConfigService = mock(LlmConfigService.class);
    mvc =
        MockMvcBuilders.standaloneSetup(
                new TestCaseVersionController(versionService),
                new LlmConfigController(llmConfigService))
            .setControllerAdvice(new GlobalExceptionHandler(new SimpleMeterRegistry()))
            .build();
  }

  private static TestCaseVersionDto version() {
    TestCaseVersionDto d = new TestCaseVersionDto();
    d.setId("v1");
    return d;
  }

  // ---- TestCaseVersionController ----

  @Test
  public void historyFailureIs500WithoutCause() throws Exception {
    when(versionService.getVersionHistory("tc1")).thenThrow(new RuntimeException("jdbc secret"));
    mvc.perform(get(V + "/testcase/tc1/history"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void historyKeepsBodyShape() throws Exception {
    when(versionService.getVersionHistory("tc1")).thenReturn(List.of(version()));
    mvc.perform(get(V + "/testcase/tc1/history"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.data[0].id").value("v1"));
  }

  @Test
  public void currentVersionMissingKeeps404() throws Exception {
    when(versionService.getCurrentVersion("tc1")).thenReturn(Optional.empty());
    mvc.perform(get(V + "/testcase/tc1/current"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Current version not found"));
  }

  @Test
  public void versionDetailMissingKeeps404() throws Exception {
    when(versionService.getVersionDetail("x")).thenReturn(Optional.empty());
    mvc.perform(get(V + "/x"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Version not found"));
  }

  @Test
  public void projectCurrentVersionsFailureIs500() throws Exception {
    when(versionService.getCurrentVersionsByProject("p1")).thenThrow(new RuntimeException("db"));
    mvc.perform(get(V + "/project/p1/current")).andExpect(status().isInternalServerError());
  }

  @Test
  public void manualVersionWithoutLabelKeeps400() throws Exception {
    mvc.perform(post(V + "/tc1/manual").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Version label is required"));
  }

  @Test
  public void manualVersionBadRequestKeeps400WithMessage() throws Exception {
    when(versionService.createManualVersion(anyString(), anyString(), any()))
        .thenThrow(new IllegalArgumentException("Test case not found"));
    mvc.perform(
            post(V + "/tc1/manual")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"versionLabel\":\"v2\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Test case not found"));
  }

  @Test
  public void manualVersionKeeps201() throws Exception {
    when(versionService.createManualVersion(anyString(), anyString(), any())).thenReturn(version());
    mvc.perform(
            post(V + "/tc1/manual")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"versionLabel\":\"v2\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.data.id").value("v1"));
  }

  @Test
  public void restoreBadRequestKeeps400() throws Exception {
    when(versionService.restoreVersion("x")).thenThrow(new IllegalArgumentException("none"));
    mvc.perform(post(V + "/x/restore"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("none"));
  }

  @Test
  public void restoreFailureIs500() throws Exception {
    when(versionService.restoreVersion("v1")).thenThrow(new RuntimeException("db"));
    mvc.perform(post(V + "/v1/restore")).andExpect(status().isInternalServerError());
  }

  @Test
  public void compareBadRequestKeeps400() throws Exception {
    when(versionService.compareVersions("a", "b")).thenThrow(new IllegalArgumentException("none"));
    mvc.perform(get(V + "/a/compare/b")).andExpect(status().isBadRequest());
  }

  @Test
  public void compareKeepsBodyShape() throws Exception {
    when(versionService.compareVersions("a", "b")).thenReturn(Map.of("diff", "x"));
    mvc.perform(get(V + "/a/compare/b")).andExpect(jsonPath("$.data.diff").value("x"));
  }

  @Test
  public void cleanupFailureIs500() throws Exception {
    when(versionService.cleanupOldVersions("tc1", 10)).thenThrow(new RuntimeException("db"));
    mvc.perform(delete(V + "/testcase/tc1/cleanup").param("keepCount", "10"))
        .andExpect(status().isInternalServerError());
  }

  @Test
  public void draftCleanupBadDateStays500() throws Exception {
    mvc.perform(delete(V + "/draft/cleanup").param("cutoffDate", "not-a-date"))
        .andExpect(status().isInternalServerError());
  }

  @Test
  public void healthKeepsBodyShape() throws Exception {
    mvc.perform(get(V + "/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.status").value("UP"));
  }

  // ---- LlmConfigController ----

  @Test
  public void configMissingKeeps404() throws Exception {
    when(llmConfigService.getConfigById("x")).thenReturn(Optional.empty());
    mvc.perform(get(L + "/x"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("LLM configuration not found"));
  }

  @Test
  public void defaultConfigMissingKeeps404() throws Exception {
    when(llmConfigService.getDefaultConfig()).thenReturn(Optional.empty());
    mvc.perform(get(L + "/default"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("No default LLM configuration"));
  }

  @Test
  public void createBadRequestKeeps400() throws Exception {
    when(llmConfigService.createConfig(any())).thenThrow(new IllegalArgumentException("dup name"));
    mvc.perform(post(L).contentType(MediaType.APPLICATION_JSON).content(CONFIG))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("dup name"));
  }

  @Test
  public void createWithoutEncryptionKeyKeepsApiResponseErrorCode() throws Exception {
    when(llmConfigService.createConfig(any()))
        .thenThrow(new EncryptionKeyNotConfiguredException("no key"));
    mvc.perform(post(L).contentType(MediaType.APPLICATION_JSON).content(CONFIG))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.errorCode").value("ENCRYPTION_KEY_NOT_CONFIGURED"));
  }

  @Test
  public void createFailureIs500() throws Exception {
    when(llmConfigService.createConfig(any())).thenThrow(new RuntimeException("db"));
    mvc.perform(post(L).contentType(MediaType.APPLICATION_JSON).content(CONFIG))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void updateWithoutEncryptionKeyKeepsErrorCode() throws Exception {
    when(llmConfigService.updateConfig(anyString(), any()))
        .thenThrow(new EncryptionKeyNotConfiguredException("no key"));
    mvc.perform(put(L + "/c1").contentType(MediaType.APPLICATION_JSON).content(CONFIG))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("ENCRYPTION_KEY_NOT_CONFIGURED"));
  }

  @Test
  public void deleteDefaultConfigKeeps400() throws Exception {
    doThrow(new IllegalStateException("default cannot be deleted"))
        .when(llmConfigService)
        .deleteConfig("c1");
    mvc.perform(delete(L + "/c1"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("default cannot be deleted"));
  }

  @Test
  public void setDefaultMissingKeeps400() throws Exception {
    when(llmConfigService.setDefaultConfig("x")).thenThrow(new IllegalArgumentException("none"));
    mvc.perform(put(L + "/x/set-default")).andExpect(status().isBadRequest());
  }

  @Test
  public void toggleFailureIs500() throws Exception {
    when(llmConfigService.toggleActive("c1")).thenThrow(new RuntimeException("db"));
    mvc.perform(put(L + "/c1/toggle-active")).andExpect(status().isInternalServerError());
  }

  @Test
  public void connectionTestFailureIsAbsorbedAs400WithCause() throws Exception {
    when(llmConfigService.testConnection("c1")).thenThrow(new RuntimeException("401 from LLM"));
    mvc.perform(post(L + "/c1/test-connection"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Connection test failed: 401 from LLM"));
  }

  @Test
  public void unsavedSettingsTestFailureIsAbsorbedAs400() throws Exception {
    doThrow(new RuntimeException("timeout")).when(llmConfigService).testUnsavedSettings(any());
    mvc.perform(post(L + "/test-settings").contentType(MediaType.APPLICATION_JSON).content(CONFIG))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Connection test failed: timeout"));
  }

  @Test
  public void unsavedSettingsWithoutEncryptionKeyKeepsErrorCode() throws Exception {
    doThrow(new EncryptionKeyNotConfiguredException("no key"))
        .when(llmConfigService)
        .testUnsavedSettings(any());
    mvc.perform(post(L + "/test-settings").contentType(MediaType.APPLICATION_JSON).content(CONFIG))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("ENCRYPTION_KEY_NOT_CONFIGURED"));
  }
}
