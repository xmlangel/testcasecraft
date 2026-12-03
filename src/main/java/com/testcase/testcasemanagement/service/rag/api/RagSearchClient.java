package com.testcase.testcasemanagement.service.rag.api;

import static com.testcase.testcasemanagement.service.rag.api.RagApiConstants.DEFAULT_BLOCK_TIMEOUT;

import com.testcase.testcasemanagement.dto.rag.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.reactive.function.client.WebClient;

/** ICT-521: 문서 청크 유사도 검색(기본·고급)을 RAG API 에 요청한다. RagServiceImpl 에서 옮겨 왔다. */
@Slf4j
public class RagSearchClient {

  private final WebClient ragWebClient;
  private final RagApiGuard guard;

  public RagSearchClient(WebClient ragWebClient, RagApiGuard guard) {
    this.ragWebClient = ragWebClient;
    this.guard = guard;
  }

  public RagSearchResponse searchSimilar(RagSearchRequest request) {
    guard.checkRagEnabled();
    log.info("Searching similar chunks in RAG API: query={}", request.getQueryText());

    try {
      // POST /api/v1/search/similar 호출
      RagSearchResponse response =
          ragWebClient
              .post()
              .uri("/api/v1/search/similar")
              .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
              .bodyValue(request)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API client error: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagSearchResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "Search completed successfully: totalResults={}",
          response != null ? response.getTotalResults() : 0);
      return response;
    } catch (Exception e) {
      log.error("Failed to search similar chunks in RAG API: query={}", request.getQueryText(), e);
      throw new RuntimeException("Similarity search failed: " + e.getMessage(), e);
    }
  }

  public RagSearchResponse searchAdvanced(RagAdvancedSearchRequest request) {
    guard.checkRagEnabled();
    log.info(
        "Advanced search in RAG API: query={}, method={}",
        request.getQueryText(),
        request.getSearchMethod());

    try {
      // POST /api/v1/search/advanced 호출
      RagSearchResponse response =
          ragWebClient
              .post()
              .uri("/api/v1/search/advanced")
              .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
              .bodyValue(request)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API client error: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagSearchResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "Advanced search completed successfully: totalResults={}, method={}",
          response != null ? response.getTotalResults() : 0,
          request.getSearchMethod());
      return response;
    } catch (Exception e) {
      log.error(
          "Failed to perform advanced search in RAG API: query={}, method={}",
          request.getQueryText(),
          request.getSearchMethod(),
          e);
      throw new RuntimeException("Advanced search failed: " + e.getMessage(), e);
    }
  }
}
