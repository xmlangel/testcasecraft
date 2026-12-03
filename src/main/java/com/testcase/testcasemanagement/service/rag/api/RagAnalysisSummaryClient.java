package com.testcase.testcasemanagement.service.rag.api;

import static com.testcase.testcasemanagement.service.rag.api.RagApiConstants.DEFAULT_BLOCK_TIMEOUT;

import com.testcase.testcasemanagement.dto.rag.*;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;

/** ICT-521: LLM 분석 결과로 만든 요약을 RAG API 에 만들고 읽고 고치고 지운다. RagServiceImpl 에서 옮겨 왔다. */
@Slf4j
public class RagAnalysisSummaryClient {

  private final WebClient ragWebClient;

  public RagAnalysisSummaryClient(WebClient ragWebClient) {
    this.ragWebClient = ragWebClient;
  }

  public RagAnalysisSummaryResponse createAnalysisSummary(RagAnalysisSummaryRequest request) {
    log.info("Creating analysis summary: title={}", request.getTitle());

    try {
      RagAnalysisSummaryResponse response =
          ragWebClient
              .post()
              .uri("/api/v1/analysis-summaries/")
              .contentType(MediaType.APPLICATION_JSON)
              .bodyValue(request)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("Failed to create summary: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagAnalysisSummaryResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "Analysis summary created successfully: summaryId={}",
          response != null ? response.getId() : "N/A");
      return response;
    } catch (Exception e) {
      log.error("Failed to create analysis summary", e);
      throw new RuntimeException("Failed to create summary: " + e.getMessage(), e);
    }
  }

  public RagAnalysisSummaryResponse getAnalysisSummary(UUID summaryId) {
    log.info("Fetching analysis summary: summaryId={}", summaryId);

    try {
      RagAnalysisSummaryResponse response =
          ragWebClient
              .get()
              .uri("/api/v1/analysis-summaries/{summaryId}", summaryId)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(
                              error ->
                                  new RuntimeException("Failed to retrieve summary: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagAnalysisSummaryResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "Analysis summary retrieved: summaryId={}, title={}",
          summaryId,
          response != null ? response.getTitle() : "N/A");
      return response;
    } catch (Exception e) {
      log.error("Failed to fetch analysis summary", e);
      throw new RuntimeException("Failed to retrieve summary: " + e.getMessage(), e);
    }
  }

  public List<RagAnalysisSummaryResponse> listAnalysisSummaries(
      UUID documentId, UUID userId, Boolean isPublic, Integer skip, Integer limit) {
    log.info(
        "Listing analysis summaries: documentId={}, userId={}, isPublic={}, skip={}, limit={}",
        documentId,
        userId,
        isPublic,
        skip,
        limit);

    try {
      // FastAPI는 List를 직접 반환하므로 ParameterizedTypeReference 사용
      List<RagAnalysisSummaryResponse> response =
          ragWebClient
              .get()
              .uri(
                  uriBuilder -> {
                    var builder = uriBuilder.path("/api/v1/analysis-summaries/");
                    if (documentId != null) builder.queryParam("document_id", documentId);
                    if (userId != null) builder.queryParam("user_id", userId);
                    if (isPublic != null) builder.queryParam("is_public", isPublic);
                    if (skip != null) builder.queryParam("skip", skip);
                    if (limit != null) builder.queryParam("limit", limit);
                    return builder.build();
                  })
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(
                              error ->
                                  new RuntimeException(
                                      "Failed to retrieve summary list: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToFlux(RagAnalysisSummaryResponse.class)
              .collectList()
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info("Analysis summaries retrieved: count={}", response != null ? response.size() : 0);
      return response;
    } catch (Exception e) {
      log.error("Failed to list analysis summaries", e);
      throw new RuntimeException("Failed to retrieve summary list: " + e.getMessage(), e);
    }
  }

  public RagAnalysisSummaryResponse updateAnalysisSummary(
      UUID summaryId, RagAnalysisSummaryRequest request) {
    log.info("Updating analysis summary: summaryId={}", summaryId);

    try {
      RagAnalysisSummaryResponse response =
          ragWebClient
              .put()
              .uri("/api/v1/analysis-summaries/{summaryId}", summaryId)
              .contentType(MediaType.APPLICATION_JSON)
              .bodyValue(request)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("Failed to update summary: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagAnalysisSummaryResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info("Analysis summary updated successfully: summaryId={}", summaryId);
      return response;
    } catch (Exception e) {
      log.error("Failed to update analysis summary", e);
      throw new RuntimeException("Failed to update summary: " + e.getMessage(), e);
    }
  }

  public String deleteAnalysisSummary(UUID summaryId) {
    log.info("Deleting analysis summary: summaryId={}", summaryId);

    try {
      String response =
          ragWebClient
              .delete()
              .uri("/api/v1/analysis-summaries/{summaryId}", summaryId)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("Failed to delete summary: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(String.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info("Analysis summary deleted successfully: summaryId={}", summaryId);
      return response != null ? response : "요약이 성공적으로 삭제되었습니다.";
    } catch (Exception e) {
      log.error("Failed to delete analysis summary", e);
      throw new RuntimeException("Failed to delete summary: " + e.getMessage(), e);
    }
  }
}
