package com.testcase.testcasemanagement.service.rag.api;

import static com.testcase.testcasemanagement.service.rag.api.RagApiConstants.DEFAULT_BLOCK_TIMEOUT;

import com.testcase.testcasemanagement.dto.rag.*;
import com.testcase.testcasemanagement.model.LlmConfig;
import com.testcase.testcasemanagement.repository.LlmConfigRepository;
import com.testcase.testcasemanagement.security.EncryptionUtil;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * ICT-521: 문서 청크를 LLM 으로 분석하는 작업(비용 추정·시작·상태·결과·일시정지·재개·취소·목록)을 RAG API 에 요청한다. RagServiceImpl 에서
 * 옮겨 왔다.
 *
 * <p>LLM 설정 ID 가 있으면 저장된 설정으로 요청을 보강한다. 비용 추정에는 API 키를 싣지 않고, 분석 시작과 재개에는 복호화한 키를 싣는다.
 */
@Slf4j
public class RagLlmAnalysisClient {

  private final WebClient ragWebClient;
  private final LlmConfigRepository llmConfigRepository;
  private final EncryptionUtil encryptionUtil;
  private final RagApiGuard guard;

  public RagLlmAnalysisClient(
      WebClient ragWebClient,
      LlmConfigRepository llmConfigRepository,
      EncryptionUtil encryptionUtil,
      RagApiGuard guard) {
    this.ragWebClient = ragWebClient;
    this.llmConfigRepository = llmConfigRepository;
    this.encryptionUtil = encryptionUtil;
    this.guard = guard;
  }

  public RagCostEstimateResponse estimateAnalysisCost(
      UUID documentId, RagCostEstimateRequest request) {
    log.info(
        "Estimating LLM analysis cost: documentId={}, llmConfigId={}, llmProvider={}, llmModel={}",
        documentId,
        request.getLlmConfigId(),
        request.getLlmProvider(),
        request.getLlmModel());

    try {
      // llmConfigId가 있으면 LLM Config를 조회하여 실제 설정 사용
      RagCostEstimateRequest enrichedRequest = enrichCostEstimateRequest(request);

      log.info(
          "Sending cost estimate request with provider={}, model={}, baseUrl={}",
          enrichedRequest.getLlmProvider(),
          enrichedRequest.getLlmModel(),
          enrichedRequest.getLlmBaseUrl());

      RagCostEstimateResponse response =
          ragWebClient
              .post()
              .uri("/api/v1/llm-analysis/{documentId}/estimate-analysis-cost", documentId)
              .contentType(MediaType.APPLICATION_JSON)
              .bodyValue(enrichedRequest)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("Cost estimation failed: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagCostEstimateResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "Cost estimation completed: documentId={}, estimatedTotalCost=${}",
          documentId,
          response != null && response.getCostBreakdown() != null
              ? response.getCostBreakdown().getTotalCostUsd()
              : "N/A");
      return response;
    } catch (Exception e) {
      log.error("Failed to estimate LLM analysis cost", e);
      throw new RuntimeException("Cost estimation failed: " + e.getMessage(), e);
    }
  }

  /**
   * LLM Config ID가 있으면 실제 설정을 조회하여 request를 보강
   *
   * <p>비용 추정은 실제 LLM API를 호출하지 않으므로 llm_api_key와 llm_base_url은 불필요
   */
  private RagCostEstimateRequest enrichCostEstimateRequest(RagCostEstimateRequest request) {
    String configId = request.getLlmConfigId();
    if (configId == null || configId.isEmpty()) {
      return request;
    }

    try {
      // LlmConfig Entity를 직접 조회
      LlmConfig llmConfig =
          llmConfigRepository
              .findById(configId)
              .orElseThrow(() -> new RuntimeException("LLM Config not found: " + configId));

      log.info(
          "Enriching cost estimate request with LLM Config: id={}, provider={}, model={}",
          configId,
          llmConfig.getProvider(),
          llmConfig.getModelName());

      // 비용 추정은 provider, model, promptTemplate, maxTokens만 필요
      // API key와 base URL은 실제 분석 시에만 필요
      return RagCostEstimateRequest.builder()
          .llmProvider(llmConfig.getProvider().name().toLowerCase())
          .llmModel(llmConfig.getModelName())
          .promptTemplate(request.getPromptTemplate())
          .maxTokens(request.getMaxTokens())
          .build();
    } catch (Exception e) {
      log.warn("Failed to load LLM Config {}, using request as-is: {}", configId, e.getMessage());
      return request;
    }
  }

  public RagLlmAnalysisResponse analyzeDocumentWithLlm(
      UUID documentId, RagLlmAnalysisRequest request) {
    guard.checkVectorWriteEnabled();
    log.info(
        "Starting LLM analysis: documentId={}, llmConfigId={}, llmProvider={}, llmModel={},"
            + " batchSize={}",
        documentId,
        request.getLlmConfigId(),
        request.getLlmProvider(),
        request.getLlmModel(),
        request.getChunkBatchSize());

    try {
      // llmConfigId가 있으면 LLM Config를 조회하여 실제 설정 사용
      RagLlmAnalysisRequest enrichedRequest = enrichLlmAnalysisRequest(request);

      log.info(
          "Sending LLM analysis request: llmConfigId={}, provider={}, model={}, baseUrl={}",
          enrichedRequest.getLlmConfigId(),
          enrichedRequest.getLlmProvider(),
          enrichedRequest.getLlmModel(),
          enrichedRequest.getLlmBaseUrl());

      RagLlmAnalysisResponse response =
          ragWebClient
              .post()
              .uri("/api/v1/llm-analysis/{documentId}/analyze-chunks-with-llm", documentId)
              .contentType(MediaType.APPLICATION_JSON)
              .bodyValue(enrichedRequest)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(
                              error ->
                                  new RuntimeException("Failed to start LLM analysis: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagLlmAnalysisResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "LLM analysis started successfully: documentId={}, jobId={}, status={}",
          documentId,
          response != null ? response.getJobId() : "N/A",
          response != null ? response.getStatus() : "N/A");
      return response;
    } catch (Exception e) {
      log.error("Failed to start LLM analysis", e);
      throw new RuntimeException("Failed to start LLM analysis: " + e.getMessage(), e);
    }
  }

  /** LLM Config ID가 있으면 실제 설정을 조회하여 request를 보강 */
  private RagLlmAnalysisRequest enrichLlmAnalysisRequest(RagLlmAnalysisRequest request) {
    String configId = request.getLlmConfigId();
    if (configId == null || configId.isEmpty()) {
      return request;
    }

    try {
      // LlmConfig Entity를 직접 조회
      LlmConfig llmConfig =
          llmConfigRepository
              .findById(configId)
              .orElseThrow(() -> new RuntimeException("LLM Config not found: " + configId));

      // 암호화된 API key 복호화
      String decryptedApiKey = encryptionUtil.decrypt(llmConfig.getEncryptedApiKey());

      log.info(
          "Enriching request with LLM Config: id={}, provider={}, model={}",
          configId,
          llmConfig.getProvider(),
          llmConfig.getModelName());

      return RagLlmAnalysisRequest.builder()
          .llmConfigId(configId) // Resume 시 필요하므로 반드시 전달
          .llmProvider(llmConfig.getProvider().name().toLowerCase())
          .llmModel(llmConfig.getModelName())
          .llmApiKey(decryptedApiKey)
          .llmBaseUrl(llmConfig.getApiUrl())
          .promptTemplate(request.getPromptTemplate())
          .chunkBatchSize(request.getChunkBatchSize())
          .pauseAfterBatch(request.getPauseAfterBatch())
          .maxTokens(request.getMaxTokens())
          .temperature(request.getTemperature())
          .build();
    } catch (Exception e) {
      log.warn("Failed to load LLM Config {}, using request as-is: {}", configId, e.getMessage());
      return request;
    }
  }

  public RagLlmAnalysisStatusResponse getLlmAnalysisStatus(UUID documentId) {
    log.debug("Fetching LLM analysis status: documentId={}", documentId);

    try {
      // FastAPI로부터 받은 응답을 DTO로 변환
      RagLlmAnalysisStatusResponse response =
          ragWebClient
              .get()
              .uri("/api/v1/llm-analysis/{documentId}/llm-analysis-status", documentId)
              .exchangeToMono(
                  clientResponse -> {
                    HttpStatusCode statusCode = clientResponse.statusCode();

                    if (statusCode.value() == HttpStatus.NOT_FOUND.value()) {
                      log.info(
                          "No existing LLM analysis job for document {}. Returning default"
                              + " not_started status.",
                          documentId);
                      return Mono.just(buildNotStartedStatus(documentId));
                    }

                    if (statusCode.is4xxClientError()) {
                      return clientResponse
                          .bodyToMono(String.class)
                          .flatMap(
                              error ->
                                  Mono.error(
                                      new RuntimeException(
                                          "Failed to retrieve analysis status: " + error)));
                    }

                    if (statusCode.is5xxServerError()) {
                      return clientResponse
                          .bodyToMono(String.class)
                          .flatMap(
                              error ->
                                  Mono.error(
                                      new RuntimeException("RAG API server error: " + error)));
                    }

                    return clientResponse.bodyToMono(RagLlmAnalysisStatusResponse.class);
                  })
              .block(DEFAULT_BLOCK_TIMEOUT);

      // llmConfigId를 사용하여 llmProvider와 llmModel 정보 보강
      if (response != null
          && response.getLlmConfigId() != null
          && !response.getLlmConfigId().isEmpty()) {
        try {
          llmConfigRepository
              .findById(response.getLlmConfigId())
              .ifPresent(
                  llmConfig -> {
                    response.setLlmProvider(llmConfig.getProvider().name());
                    response.setLlmModel(llmConfig.getModelName());
                    log.debug(
                        "Enriched LLM status response with provider={} and model={}",
                        llmConfig.getProvider().name(),
                        llmConfig.getModelName());
                  });
        } catch (Exception e) {
          log.warn("Failed to enrich LLM status response with config details: {}", e.getMessage());
        }
      }

      log.debug(
          "LLM analysis status retrieved: documentId={}, status={}, progress={}%",
          documentId,
          response != null ? response.getStatus() : "N/A",
          response != null && response.getPercentage() != null ? response.getPercentage() : "N/A");
      return response;
    } catch (Exception e) {
      log.error("Failed to fetch LLM analysis status", e);
      throw new RuntimeException("Failed to retrieve analysis status: " + e.getMessage(), e);
    }
  }

  private RagLlmAnalysisStatusResponse buildNotStartedStatus(UUID documentId) {
    return RagLlmAnalysisStatusResponse.builder()
        .documentId(documentId)
        .status("not_started")
        .progress(
            RagLlmAnalysisStatusResponse.ProgressInfo.builder()
                .totalChunks(0)
                .processedChunks(0)
                .percentage(0.0)
                .build())
        .message("LLM 분석이 아직 시작되지 않았습니다.")
        .build();
  }

  public RagLlmAnalysisResultsResponse getLlmAnalysisResults(
      UUID documentId, Integer skip, Integer limit) {
    log.info(
        "Fetching LLM analysis results: documentId={}, skip={}, limit={}", documentId, skip, limit);

    try {
      RagLlmAnalysisResultsResponse response =
          ragWebClient
              .get()
              .uri(
                  uriBuilder ->
                      uriBuilder
                          .path("/api/v1/llm-analysis/{documentId}/llm-analysis-results")
                          .queryParam("skip", skip != null ? skip : 0)
                          .queryParam("limit", limit != null ? limit : 50)
                          .build(documentId))
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(
                              error ->
                                  new RuntimeException(
                                      "Failed to retrieve analysis results: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagLlmAnalysisResultsResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "LLM analysis results retrieved: documentId={}, totalResults={}",
          documentId,
          response != null ? response.getTotal() : "N/A");
      return response;
    } catch (Exception e) {
      log.error("Failed to fetch LLM analysis results", e);
      throw new RuntimeException("Failed to retrieve analysis results: " + e.getMessage(), e);
    }
  }

  public RagLlmAnalysisStatusResponse pauseAnalysis(UUID documentId) {
    log.info("Pausing LLM analysis: documentId={}", documentId);

    try {
      RagLlmAnalysisStatusResponse response =
          ragWebClient
              .post()
              .uri("/api/v1/llm-analysis/{documentId}/pause-analysis", documentId)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("Failed to pause analysis: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagLlmAnalysisStatusResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "LLM analysis paused: documentId={}, processedChunks={}",
          documentId,
          response != null && response.getProgress() != null
              ? response.getProgress().getProcessedChunks()
              : "N/A");
      return response;
    } catch (Exception e) {
      log.error("Failed to pause LLM analysis", e);
      throw new RuntimeException("Failed to pause analysis: " + e.getMessage(), e);
    }
  }

  public RagLlmAnalysisStatusResponse resumeAnalysis(UUID documentId) {
    log.info("Resuming LLM analysis: documentId={}", documentId);

    try {
      // 1. 현재 Job 상태 조회 (llmConfigId 확인용)
      RagLlmAnalysisStatusResponse statusResponse = getLlmAnalysisStatus(documentId);

      // 2. Resume 요청 Body 준비
      Map<String, Object> resumeRequest = new HashMap<>();

      // 3. llmConfigId가 있으면 LLM Config에서 API key 조회
      if (statusResponse.getLlmConfigId() != null && !statusResponse.getLlmConfigId().isEmpty()) {
        try {
          LlmConfig llmConfig =
              llmConfigRepository
                  .findById(statusResponse.getLlmConfigId())
                  .orElseThrow(
                      () ->
                          new RuntimeException(
                              "LLM Config not found: " + statusResponse.getLlmConfigId()));

          String decryptedApiKey = encryptionUtil.decrypt(llmConfig.getEncryptedApiKey());

          log.info(
              "Resume with LLM Config: id={}, provider={}, model={}",
              llmConfig.getId(),
              llmConfig.getProvider(),
              llmConfig.getModelName());

          resumeRequest.put("llm_config_id", llmConfig.getId());
          resumeRequest.put("llm_api_key", decryptedApiKey);
          resumeRequest.put("llm_base_url", llmConfig.getApiUrl());
        } catch (Exception e) {
          log.warn(
              "Failed to load LLM Config {}, resuming without API key: {}",
              statusResponse.getLlmConfigId(),
              e.getMessage());
        }
      }

      // 4. Resume API 호출
      RagLlmAnalysisStatusResponse response =
          ragWebClient
              .post()
              .uri("/api/v1/llm-analysis/{documentId}/resume-analysis", documentId)
              .contentType(MediaType.APPLICATION_JSON)
              .bodyValue(resumeRequest)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(
                              error -> new RuntimeException("Failed to resume analysis: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagLlmAnalysisStatusResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "LLM analysis resumed: documentId={}, status={}",
          documentId,
          response != null ? response.getStatus() : "N/A");
      return response;
    } catch (Exception e) {
      log.error("Failed to resume LLM analysis", e);
      throw new RuntimeException("Failed to resume analysis: " + e.getMessage(), e);
    }
  }

  public RagLlmAnalysisStatusResponse cancelAnalysis(UUID documentId) {
    log.info("Cancelling LLM analysis: documentId={}", documentId);

    try {
      RagLlmAnalysisStatusResponse response =
          ragWebClient
              .post()
              .uri("/api/v1/llm-analysis/{documentId}/cancel-analysis", documentId)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(
                              error -> new RuntimeException("Failed to cancel analysis: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagLlmAnalysisStatusResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "LLM analysis cancelled: documentId={}, processedChunks={}, totalCost=${}",
          documentId,
          response != null && response.getProgress() != null
              ? response.getProgress().getProcessedChunks()
              : "N/A",
          response != null && response.getActualCostSoFar() != null
              ? response.getActualCostSoFar().getTotalCostUsd()
              : "N/A");
      return response;
    } catch (Exception e) {
      log.error("Failed to cancel LLM analysis", e);
      throw new RuntimeException("Failed to cancel analysis: " + e.getMessage(), e);
    }
  }

  public RagLlmAnalysisJobListResponse listLlmAnalysisJobs(
      UUID projectId, String status, Integer page, Integer size) {
    log.info(
        "Listing LLM analysis jobs: projectId={}, status={}, page={}, size={}",
        projectId,
        status,
        page,
        size);

    try {
      // URI 빌더를 사용하여 쿼리 파라미터 추가
      RagLlmAnalysisJobListResponse response =
          ragWebClient
              .get()
              .uri(
                  uriBuilder -> {
                    uriBuilder.path("/api/v1/llm-analysis/jobs");
                    if (projectId != null) {
                      uriBuilder.queryParam("project_id", projectId);
                    }
                    if (status != null && !status.isEmpty()) {
                      uriBuilder.queryParam("status", status);
                    }
                    if (page != null) {
                      uriBuilder.queryParam("page", page);
                    }
                    if (size != null) {
                      uriBuilder.queryParam("size", size);
                    }
                    return uriBuilder.build();
                  })
              .retrieve()
              .onStatus(
                  statusCode -> statusCode.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(
                              error ->
                                  new RuntimeException("Failed to retrieve job list: " + error)))
              .onStatus(
                  statusCode -> statusCode.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagLlmAnalysisJobListResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "LLM analysis jobs retrieved: totalCount={}",
          response != null ? response.getTotalCount() : 0);
      return response;
    } catch (Exception e) {
      log.error("Failed to list LLM analysis jobs", e);
      throw new RuntimeException("Failed to retrieve job list: " + e.getMessage(), e);
    }
  }
}
