package com.testcase.testcasemanagement.service.rag.characterization;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.testcase.testcasemanagement.dto.rag.RagAnalysisSummaryRequest;
import com.testcase.testcasemanagement.dto.rag.RagAnalysisSummaryResponse;
import com.testcase.testcasemanagement.dto.rag.RagCostEstimateRequest;
import com.testcase.testcasemanagement.dto.rag.RagCostEstimateResponse;
import com.testcase.testcasemanagement.dto.rag.RagLlmAnalysisJobListResponse;
import com.testcase.testcasemanagement.dto.rag.RagLlmAnalysisRequest;
import com.testcase.testcasemanagement.dto.rag.RagLlmAnalysisResponse;
import com.testcase.testcasemanagement.dto.rag.RagLlmAnalysisResultsResponse;
import com.testcase.testcasemanagement.dto.rag.RagLlmAnalysisStatusResponse;
import com.testcase.testcasemanagement.exception.RagDisabledException;
import com.testcase.testcasemanagement.exception.RagVectorWriteDisabledException;
import com.testcase.testcasemanagement.model.LlmConfig;
import com.testcase.testcasemanagement.repository.LlmConfigRepository;
import com.testcase.testcasemanagement.security.EncryptionUtil;
import com.testcase.testcasemanagement.service.RagServiceImpl;
import com.testcase.testcasemanagement.service.SystemSettingService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * ICT-521: RagServiceImpl 분해 전 LLM 분석 작업·분석 요약의 현재 동작을 고정한다.
 *
 * <p>LLM 설정으로 요청을 보강하는 규칙(비용 추정은 키를 빼고, 분석·재개는 복호화한 키를 넣는다)과 오류 문구를 본다.
 */
public class RagServiceAnalysisCharacterizationTest {

  private static final UUID DOC = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID PROJECT = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final UUID SUMMARY = UUID.fromString("33333333-3333-3333-3333-333333333333");
  private static final UUID JOB = UUID.fromString("44444444-4444-4444-4444-444444444444");

  private FakeRagApi api;
  private SystemSettingService settings;
  private LlmConfigRepository configs;
  private EncryptionUtil encryption;
  private RagServiceImpl service;

  @BeforeMethod
  public void setUp() {
    api = new FakeRagApi();
    settings = mock(SystemSettingService.class);
    when(settings.getBooleanSetting(eq(RagDisabledException.SETTING_KEY), anyBoolean()))
        .thenReturn(true);
    when(settings.getBooleanSetting(eq(RagVectorWriteDisabledException.SETTING_KEY), anyBoolean()))
        .thenReturn(true);
    configs = mock(LlmConfigRepository.class);
    encryption = mock(EncryptionUtil.class);
    LlmConfig config = new LlmConfig();
    config.setId("cfg-1");
    config.setProvider(LlmConfig.LlmProvider.OPENAI);
    config.setModelName("gpt-x");
    config.setApiUrl("https://llm.example");
    config.setEncryptedApiKey("enc");
    when(configs.findById("cfg-1")).thenReturn(Optional.of(config));
    when(encryption.decrypt("enc")).thenReturn("plain-key");
    service = new RagServiceImpl(api.webClient(), "http://rag.test", configs, encryption, settings);
  }

  private static String status(String state, String configId) {
    return "{\"jobId\":\""
        + JOB
        + "\",\"documentId\":\""
        + DOC
        + "\",\"status\":\""
        + state
        + "\""
        + (configId == null ? "" : ",\"llmConfigId\":\"" + configId + "\"")
        + "}";
  }

  // ---------------- 비용 추정·분석 시작 ----------------

  @Test
  public void estimateCost_enrichesProviderAndModelButNeverSendsKey() {
    api.on(
        "POST /api/v1/llm-analysis/" + DOC + "/estimate-analysis-cost",
        200,
        "{\"documentId\":\""
            + DOC
            + "\",\"totalChunks\":3,\"costBreakdown\":{\"totalCostUsd\":0.5}}");

    RagCostEstimateResponse res =
        service.estimateAnalysisCost(
            DOC,
            RagCostEstimateRequest.builder()
                .llmConfigId("cfg-1")
                .llmApiKey("should-not-go")
                .promptTemplate("p")
                .maxTokens(100)
                .build());

    Assert.assertEquals(res.getTotalChunks(), Integer.valueOf(3));
    String body = api.last().body();
    Assert.assertTrue(body.contains("\"llm_provider\":\"openai\""), body);
    Assert.assertTrue(body.contains("\"llm_model\":\"gpt-x\""), body);
    Assert.assertTrue(body.contains("\"prompt_template\":\"p\""), body);
    Assert.assertFalse(body.contains("key"), body);
    Assert.assertFalse(body.contains("llm.example"), body);
  }

  @Test
  public void estimateCost_unknownConfigUsesRequestAsIsAndErrorsAreWrapped() {
    api.on("POST /api/v1/llm-analysis/" + DOC + "/estimate-analysis-cost", 400, "bad");

    RuntimeException e =
        Assert.expectThrows(
            RuntimeException.class,
            () ->
                service.estimateAnalysisCost(
                    DOC,
                    RagCostEstimateRequest.builder()
                        .llmConfigId("missing")
                        .llmProvider("ollama")
                        .build()));

    Assert.assertTrue(api.last().body().contains("\"llm_provider\":\"ollama\""));
    Assert.assertEquals(
        e.getMessage(), "Cost estimation failed: Cost estimation failed: bad", e.getMessage());
  }

  @Test
  public void analyze_sendsDecryptedKeyAndConfigFields() {
    api.on(
        "POST /api/v1/llm-analysis/" + DOC + "/analyze-chunks-with-llm",
        200,
        "{\"jobId\":\"" + JOB + "\",\"status\":\"running\",\"totalChunks\":3}");

    RagLlmAnalysisResponse res =
        service.analyzeDocumentWithLlm(
            DOC, RagLlmAnalysisRequest.builder().llmConfigId("cfg-1").promptTemplate("p").build());

    Assert.assertEquals(res.getJobId(), JOB);
    String body = api.last().body();
    Assert.assertTrue(body.contains("\"llm_config_id\":\"cfg-1\""), body);
    Assert.assertTrue(body.contains("\"llm_provider\":\"openai\""), body);
    Assert.assertTrue(body.contains("\"llm_api_key\":\"plain-key\""), body);
    Assert.assertTrue(body.contains("\"llm_base_url\":\"https://llm.example\""), body);
  }

  @Test
  public void analyze_blockedWhenVectorWriteDisabledButNotWhenRagDisabled() {
    when(settings.getBooleanSetting(eq(RagVectorWriteDisabledException.SETTING_KEY), anyBoolean()))
        .thenReturn(false);
    Assert.expectThrows(
        RagVectorWriteDisabledException.class,
        () -> service.analyzeDocumentWithLlm(DOC, RagLlmAnalysisRequest.builder().build()));
    Assert.assertTrue(api.calls().isEmpty());

    // RAG 자체가 꺼져 있어도 분석·요약 메서드는 RAG 사용 여부를 확인하지 않는다(현재 동작).
    when(settings.getBooleanSetting(eq(RagVectorWriteDisabledException.SETTING_KEY), anyBoolean()))
        .thenReturn(true);
    when(settings.getBooleanSetting(eq(RagDisabledException.SETTING_KEY), anyBoolean()))
        .thenReturn(false);
    api.on("GET /api/v1/analysis-summaries/" + SUMMARY, 200, "{\"id\":\"" + SUMMARY + "\"}");
    Assert.assertEquals(service.getAnalysisSummary(SUMMARY).getId(), SUMMARY);
  }

  // ---------------- 상태·결과·작업 제어 ----------------

  @Test
  public void status_notFoundBecomesNotStartedAndConfigEnrichesProvider() {
    RagLlmAnalysisStatusResponse none = service.getLlmAnalysisStatus(DOC);
    Assert.assertEquals(none.getStatus(), "not_started");
    Assert.assertEquals(none.getDocumentId(), DOC);
    Assert.assertEquals(none.getProgress().getTotalChunks(), Integer.valueOf(0));
    Assert.assertEquals(none.getMessage(), "LLM 분석이 아직 시작되지 않았습니다.");

    api.on(
        "GET /api/v1/llm-analysis/" + DOC + "/llm-analysis-status",
        200,
        status("running", "cfg-1"));
    RagLlmAnalysisStatusResponse running = service.getLlmAnalysisStatus(DOC);
    Assert.assertEquals(running.getStatus(), "running");
    Assert.assertEquals(running.getLlmProvider(), "OPENAI");
    Assert.assertEquals(running.getLlmModel(), "gpt-x");
  }

  @Test
  public void status_otherErrorsAreWrapped() {
    api.on("GET /api/v1/llm-analysis/" + DOC + "/llm-analysis-status", 400, "bad");
    RuntimeException client =
        Assert.expectThrows(RuntimeException.class, () -> service.getLlmAnalysisStatus(DOC));
    Assert.assertEquals(
        client.getMessage(),
        "Failed to retrieve analysis status: Failed to retrieve analysis status: bad");

    api.on("GET /api/v1/llm-analysis/" + DOC + "/llm-analysis-status", 500, "boom");
    RuntimeException server =
        Assert.expectThrows(RuntimeException.class, () -> service.getLlmAnalysisStatus(DOC));
    Assert.assertEquals(
        server.getMessage(), "Failed to retrieve analysis status: RAG API server error: boom");
  }

  @Test
  public void results_useDefaultPaging() {
    api.on(
        "GET /api/v1/llm-analysis/" + DOC + "/llm-analysis-results",
        200,
        "{\"documentId\":\"" + DOC + "\",\"total\":0,\"results\":[]}");

    RagLlmAnalysisResultsResponse res = service.getLlmAnalysisResults(DOC, null, null);

    Assert.assertEquals(res.getTotal(), Integer.valueOf(0));
    Assert.assertEquals(
        api.last().pathAndQuery(),
        "/api/v1/llm-analysis/" + DOC + "/llm-analysis-results?skip=0&limit=50");
  }

  @Test
  public void pauseAndCancel_postAndWrapErrors() {
    api.on("POST /api/v1/llm-analysis/" + DOC + "/pause-analysis", 200, status("paused", null));
    Assert.assertEquals(service.pauseAnalysis(DOC).getStatus(), "paused");

    api.on("POST /api/v1/llm-analysis/" + DOC + "/cancel-analysis", 409, "busy");
    RuntimeException e =
        Assert.expectThrows(RuntimeException.class, () -> service.cancelAnalysis(DOC));
    Assert.assertEquals(
        e.getMessage(), "Failed to cancel analysis: Failed to cancel analysis: busy");
  }

  @Test
  public void resume_readsStatusThenSendsDecryptedKey() {
    api.on(
            "GET /api/v1/llm-analysis/" + DOC + "/llm-analysis-status",
            200,
            status("paused", "cfg-1"))
        .on("POST /api/v1/llm-analysis/" + DOC + "/resume-analysis", 200, status("running", null));

    Assert.assertEquals(service.resumeAnalysis(DOC).getStatus(), "running");

    Assert.assertEquals(api.calls().size(), 2);
    Assert.assertEquals(api.calls().get(0).method(), "GET");
    String body = api.last().body();
    Assert.assertTrue(body.contains("\"llm_config_id\":\"cfg-1\""), body);
    Assert.assertTrue(body.contains("\"llm_api_key\":\"plain-key\""), body);
    Assert.assertTrue(body.contains("\"llm_base_url\":\"https://llm.example\""), body);
  }

  @Test
  public void resume_withoutConfigSendsEmptyBody() {
    // 상태 조회가 404 면 not_started 로 바뀌고, 설정 ID 가 없으니 빈 본문으로 재개를 요청한다.
    api.on("POST /api/v1/llm-analysis/" + DOC + "/resume-analysis", 200, status("running", null));

    service.resumeAnalysis(DOC);

    Assert.assertEquals(api.last().body(), "{}");
  }

  @Test
  public void listJobs_addsOnlyGivenFilters() {
    api.on("GET /api/v1/llm-analysis/jobs", 200, "{\"jobs\":[],\"totalCount\":0}");

    RagLlmAnalysisJobListResponse all = service.listLlmAnalysisJobs(null, null, null, null);
    Assert.assertEquals(all.getTotalCount(), Integer.valueOf(0));
    Assert.assertEquals(api.last().pathAndQuery(), "/api/v1/llm-analysis/jobs");

    service.listLlmAnalysisJobs(PROJECT, "running", 2, 5);
    Assert.assertEquals(
        api.last().pathAndQuery(),
        "/api/v1/llm-analysis/jobs?project_id=" + PROJECT + "&status=running&page=2&size=5");
  }

  // ---------------- 분석 요약 ----------------

  @Test
  public void summaries_crudPathsAndBodies() {
    String summaryJson = "{\"id\":\"" + SUMMARY + "\",\"title\":\"t\",\"isPublic\":true}";
    api.on("POST /api/v1/analysis-summaries/", 200, summaryJson)
        .on("GET /api/v1/analysis-summaries/" + SUMMARY, 200, summaryJson)
        .on("PUT /api/v1/analysis-summaries/" + SUMMARY, 200, summaryJson)
        .on("GET /api/v1/analysis-summaries/?", 200, "[" + summaryJson + "]")
        .on("DELETE /api/v1/analysis-summaries/" + SUMMARY, 200, "gone");

    RagAnalysisSummaryRequest request =
        RagAnalysisSummaryRequest.builder().documentId(DOC).title("t").summaryContent("c").build();
    RagAnalysisSummaryResponse created = service.createAnalysisSummary(request);
    Assert.assertEquals(created.getTitle(), "t");
    Assert.assertTrue(api.last().body().contains("\"document_id\":\"" + DOC + "\""));
    Assert.assertTrue(api.last().body().contains("\"summary_content\":\"c\""));

    Assert.assertEquals(service.getAnalysisSummary(SUMMARY).getId(), SUMMARY);
    Assert.assertEquals(
        service.updateAnalysisSummary(SUMMARY, request).getIsPublic(), Boolean.TRUE);
    Assert.assertEquals(api.last().method(), "PUT");

    List<RagAnalysisSummaryResponse> list =
        service.listAnalysisSummaries(DOC, null, Boolean.TRUE, null, 10);
    Assert.assertEquals(list.size(), 1);
    Assert.assertEquals(
        api.last().pathAndQuery(),
        "/api/v1/analysis-summaries/?document_id=" + DOC + "&is_public=true&limit=10");

    Assert.assertEquals(service.deleteAnalysisSummary(SUMMARY), "gone");
  }

  @Test
  public void summaries_errorsAreWrapped() {
    RuntimeException missing =
        Assert.expectThrows(RuntimeException.class, () -> service.getAnalysisSummary(SUMMARY));
    Assert.assertEquals(
        missing.getMessage(),
        "Failed to retrieve summary: Failed to retrieve summary: {\"detail\":\"Document not"
            + " found\"}");

    api.on("DELETE /api/v1/analysis-summaries/" + SUMMARY, 500, "boom");
    RuntimeException server =
        Assert.expectThrows(RuntimeException.class, () -> service.deleteAnalysisSummary(SUMMARY));
    Assert.assertEquals(
        server.getMessage(), "Failed to delete summary: RAG API server error: boom");
  }
}
