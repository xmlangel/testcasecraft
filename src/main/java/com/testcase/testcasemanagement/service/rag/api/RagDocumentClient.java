package com.testcase.testcasemanagement.service.rag.api;

import static com.testcase.testcasemanagement.service.rag.api.RagApiConstants.DEFAULT_BLOCK_TIMEOUT;
import static com.testcase.testcasemanagement.service.rag.api.RagApiConstants.DEFAULT_PDF_PARSER;

import com.testcase.testcasemanagement.dto.rag.*;
import com.testcase.testcasemanagement.service.RagService;
import java.time.Duration;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * ICT-521: RAG 문서(프로젝트 문서와 글로벌 문서)의 업로드·분석·임베딩·조회·목록·삭제·다운로드·청크 조회·글로벌 이동을 RAG API 에 요청한다.
 * RagServiceImpl 에서 옮겨 왔다.
 */
@Slf4j
public class RagDocumentClient {

  private final WebClient ragWebClient;
  private final RagApiGuard guard;

  public RagDocumentClient(WebClient ragWebClient, RagApiGuard guard) {
    this.ragWebClient = ragWebClient;
    this.guard = guard;
  }

  public RagDocumentResponse uploadDocument(MultipartFile file, UUID projectId, String uploadedBy) {
    guard.checkRagEnabled();
    guard.checkVectorWriteEnabled();
    log.info(
        "Uploading document to RAG API: file={}, projectId={}",
        file.getOriginalFilename(),
        projectId);

    try {
      // MultipartBodyBuilder로 multipart/form-data 요청 생성
      MultipartBodyBuilder builder = new MultipartBodyBuilder();
      builder
          .part("file", file.getResource())
          .filename(file.getOriginalFilename())
          .contentType(org.springframework.http.MediaType.parseMediaType(file.getContentType()));
      builder.part("project_id", projectId.toString());
      if (uploadedBy != null && !uploadedBy.isEmpty()) {
        builder.part("uploaded_by", uploadedBy);
      }

      // WebClient로 POST /api/v1/documents/upload 호출
      RagDocumentResponse response =
          ragWebClient
              .post()
              .uri("/api/v1/documents/upload")
              .contentType(org.springframework.http.MediaType.MULTIPART_FORM_DATA)
              .bodyValue(builder.build())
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
              .bodyToMono(RagDocumentResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "Document uploaded successfully: documentId={}",
          response != null ? response.getId() : "null");
      return response;
    } catch (Exception e) {
      log.error("Failed to upload document to RAG API", e);
      throw new RuntimeException("Failed to upload document: " + e.getMessage(), e);
    }
  }

  public RagDocumentResponse analyzeDocument(UUID documentId, String parser) {
    guard.checkRagEnabled();
    guard.checkVectorWriteEnabled();
    log.info("Analyzing document in RAG API: documentId={}, parser={}", documentId, parser);

    try {
      // POST /api/v1/documents/{documentId}/analyze 호출
      // FastAPI는 query parameters만 받고 body는 받지 않음
      RagDocumentResponse response =
          ragWebClient
              .post()
              .uri(
                  uriBuilder ->
                      uriBuilder
                          .path("/api/v1/documents/{documentId}/analyze")
                          .queryParam("parser", parser != null ? parser : DEFAULT_PDF_PARSER)
                          .build(documentId))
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
              .bodyToMono(RagDocumentResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      if (response != null) {
        log.info(
            "Document analysis request accepted: documentId={}, status={}",
            documentId,
            response.getAnalysisStatus());
      } else {
        log.warn("Document analysis request returned empty response: documentId={}", documentId);
      }
      return response;
    } catch (Exception e) {
      log.error("Failed to analyze document in RAG API: documentId={}", documentId, e);
      throw new RuntimeException("Failed to analyze document: " + e.getMessage(), e);
    }
  }

  public RagDocumentResponse generateEmbeddings(UUID documentId) {
    guard.checkRagEnabled();
    guard.checkVectorWriteEnabled();
    log.info("Generating embeddings in RAG API: documentId={}", documentId);

    try {
      // RagEmbeddingRequest 생성
      RagEmbeddingRequest request = RagEmbeddingRequest.builder().documentId(documentId).build();

      // POST /api/v1/embeddings/generate 호출
      RagEmbeddingResponse embeddingResponse =
          ragWebClient
              .post()
              .uri("/api/v1/embeddings/generate")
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
              .bodyToMono(RagEmbeddingResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      // RagEmbeddingResponse를 RagDocumentResponse로 변환
      RagDocumentResponse response =
          RagDocumentResponse.builder()
              .id(embeddingResponse != null ? embeddingResponse.getDocumentId() : documentId)
              .totalChunks(embeddingResponse != null ? embeddingResponse.getTotalChunks() : 0)
              .message(
                  embeddingResponse != null
                      ? embeddingResponse.getMessage()
                      : "Embedding generation started")
              .build();

      log.info(
          "Embedding generation request accepted: documentId={}, message={}",
          documentId,
          embeddingResponse != null ? embeddingResponse.getMessage() : "N/A");
      return response;
    } catch (Exception e) {
      log.error("Failed to generate embeddings in RAG API: documentId={}", documentId, e);
      throw new RuntimeException("Failed to create embedding: " + e.getMessage(), e);
    }
  }

  public RagDocumentResponse getDocument(UUID documentId) {
    guard.checkRagEnabled();
    log.info("Getting document from RAG API: documentId={}", documentId);

    try {
      RagDocumentResponse response = fetchDocument(documentId);

      log.info(
          "Document retrieved successfully: documentId={}, fileName={}",
          documentId,
          response != null ? response.getFileName() : "null");
      return response;
    } catch (Exception e) {
      log.error("Failed to get document from RAG API: documentId={}", documentId, e);
      throw new RuntimeException("Failed to retrieve document: " + e.getMessage(), e);
    }
  }

  public RagDocumentResponse fetchDocument(UUID documentId) {
    return ragWebClient
        .get()
        .uri("/api/v1/documents/{documentId}", documentId)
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
        .bodyToMono(RagDocumentResponse.class)
        .block(DEFAULT_BLOCK_TIMEOUT);
  }

  public RagDocumentListResponse listDocuments(UUID projectId, Integer page, Integer size) {
    return listDocuments(projectId, null, page, size);
  }

  /** ICT-531: 파일명이 정확히 같은 문서만 조회한다. 전체 문서가 몇 건이든 한 번의 호출로 찾는다. */
  public RagDocumentListResponse listDocumentsByFileName(String fileName, int page, int size) {
    return listDocuments(null, fileName, page, size);
  }

  private RagDocumentListResponse listDocuments(
      UUID projectId, String fileName, Integer page, Integer size) {
    guard.checkRagEnabled();
    log.info(
        "Listing documents from RAG API: projectId={}, fileName={}, page={}, size={}",
        projectId,
        fileName,
        page,
        size);

    try {
      // GET /api/v1/documents/?project_id={projectId}&page={page}&page_size={size} 호출
      RagDocumentListResponse response =
          ragWebClient
              .get()
              .uri(
                  uriBuilder -> {
                    uriBuilder.path("/api/v1/documents/");
                    if (projectId != null) {
                      uriBuilder.queryParam("project_id", projectId.toString());
                    }
                    if (fileName != null) {
                      uriBuilder.queryParam("file_name", fileName);
                    }
                    if (page != null) {
                      uriBuilder.queryParam("page", page);
                    }
                    if (size != null) {
                      uriBuilder.queryParam("page_size", size);
                    }
                    return uriBuilder.build();
                  })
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
              .bodyToMono(RagDocumentListResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "Documents retrieved successfully: total={}, page={}, size={}",
          response != null ? response.getTotal() : 0,
          response != null ? response.getPage() : 0,
          response != null ? response.getPageSize() : 0);
      return response;
    } catch (Exception e) {
      log.error("Failed to list documents from RAG API: projectId={}", projectId, e);
      throw new RuntimeException("Failed to retrieve document list: " + e.getMessage(), e);
    }
  }

  public String deleteDocument(UUID documentId) {
    guard.checkRagEnabled();
    log.info("Deleting document from RAG API: documentId={}", documentId);

    try {
      // DELETE /api/v1/documents/{documentId} 호출
      String response =
          ragWebClient
              .delete()
              .uri("/api/v1/documents/{documentId}", documentId)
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
              .bodyToMono(String.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info("Document deleted successfully: documentId={}", documentId);
      return response != null ? response : "Document deleted successfully";
    } catch (Exception e) {
      log.error("Failed to delete document from RAG API: documentId={}", documentId, e);
      throw new RuntimeException("Failed to delete document: " + e.getMessage(), e);
    }
  }

  public byte[] downloadDocument(UUID documentId) {
    guard.checkRagEnabled();
    log.info("Downloading document from RAG API: documentId={}", documentId);

    try {
      // GET /api/v1/documents/{documentId}/download 호출
      byte[] fileData =
          ragWebClient
              .get()
              .uri("/api/v1/documents/{documentId}/download", documentId)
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
              .bodyToMono(byte[].class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "Document downloaded successfully: documentId={}, size={} bytes",
          documentId,
          fileData != null ? fileData.length : 0);
      return fileData;
    } catch (Exception e) {
      log.error("Failed to download document from RAG API: documentId={}", documentId, e);
      throw new RuntimeException("Failed to download document: " + e.getMessage(), e);
    }
  }

  public RagChunkListResponse getDocumentChunks(UUID documentId, Integer skip, Integer limit) {
    guard.checkRagEnabled();
    log.info(
        "Getting document chunks from RAG API: documentId={}, skip={}, limit={}",
        documentId,
        skip,
        limit);

    try {
      // GET /api/v1/documents/{documentId}/chunks 호출 (페이지네이션 파라미터 포함)
      RagChunkListResponse response =
          ragWebClient
              .get()
              .uri(
                  uriBuilder ->
                      uriBuilder
                          .path("/api/v1/documents/{documentId}/chunks")
                          .queryParam("skip", skip != null ? skip : 0)
                          .queryParam("limit", limit != null ? limit : 50)
                          .build(documentId))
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
              .bodyToMono(RagChunkListResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "Document chunks retrieved successfully: documentId={}, total={}, returned={}",
          documentId,
          response != null ? response.getTotal() : 0,
          response != null ? response.getChunks().size() : 0);
      return response;
    } catch (Exception e) {
      log.error("Failed to get document chunks from RAG API: documentId={}", documentId, e);
      throw new RuntimeException("Failed to retrieve document chunks: " + e.getMessage(), e);
    }
  }

  public RagDocumentResponse uploadGlobalDocument(MultipartFile file, String uploadedBy) {
    guard.checkRagEnabled();
    guard.checkVectorWriteEnabled();
    log.info(
        "Uploading global document to RAG API: file={}, globalProjectId={}",
        file.getOriginalFilename(),
        RagService.GLOBAL_PROJECT_ID);

    try {
      // MultipartBodyBuilder로 multipart/form-data 요청 생성
      MultipartBodyBuilder builder = new MultipartBodyBuilder();
      builder
          .part("file", file.getResource())
          .filename(file.getOriginalFilename())
          .contentType(org.springframework.http.MediaType.parseMediaType(file.getContentType()));

      // 글로벌 문서를 위한 특수 프로젝트 ID 전송
      builder.part("project_id", RagService.GLOBAL_PROJECT_ID.toString());

      if (uploadedBy != null && !uploadedBy.isEmpty()) {
        builder.part("uploaded_by", uploadedBy);
      }

      // WebClient로 POST /api/v1/documents/upload 호출
      RagDocumentResponse response =
          ragWebClient
              .post()
              .uri("/api/v1/documents/upload")
              .contentType(org.springframework.http.MediaType.MULTIPART_FORM_DATA)
              .bodyValue(builder.build())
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
              .bodyToMono(RagDocumentResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      log.info(
          "Global document uploaded successfully: documentId={}",
          response != null ? response.getId() : "null");
      return response;
    } catch (Exception e) {
      log.error("Failed to upload global document to RAG API", e);
      throw new RuntimeException("Failed to upload global document: " + e.getMessage(), e);
    }
  }

  public RagDocumentListResponse listGlobalDocuments(Integer page, Integer size) {
    log.info(
        "Listing global documents from RAG API: globalProjectId={}, page={}, size={}",
        RagService.GLOBAL_PROJECT_ID,
        page,
        size);

    try {
      // GET
      // /api/v1/documents/?project_id={GLOBAL_PROJECT_ID}&page={page}&page_size={size}
      // 호출
      RagDocumentListResponse response =
          ragWebClient
              .get()
              .uri(
                  uriBuilder -> {
                    uriBuilder.path("/api/v1/documents/");
                    // 글로벌 문서를 위한 특수 프로젝트 ID로 필터링
                    uriBuilder.queryParam("project_id", RagService.GLOBAL_PROJECT_ID.toString());
                    if (page != null) {
                      uriBuilder.queryParam("page", page);
                    }
                    if (size != null) {
                      uriBuilder.queryParam("page_size", size);
                    }
                    return uriBuilder.build();
                  })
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
              .bodyToMono(RagDocumentListResponse.class)
              .block(DEFAULT_BLOCK_TIMEOUT);

      // FastAPI가 이미 project_id로 필터링하여 반환하므로 추가 필터링 불필요
      if (response != null) {
        log.info(
            "Global documents retrieved successfully: total={}",
            response.getTotal() != null ? response.getTotal() : 0);
      }

      return response;
    } catch (Exception e) {
      log.error("Failed to list global documents from RAG API", e);
      throw new RuntimeException("Failed to retrieve shared document list: " + e.getMessage(), e);
    }
  }

  public RagDocumentResponse moveDocumentToGlobal(
      UUID documentId, String requestedBy, String reason) {
    log.info(
        "Moving document to global project: documentId={}, requestedBy={}",
        documentId,
        requestedBy);

    try {
      RagDocumentMoveRequest moveRequest =
          RagDocumentMoveRequest.builder()
              .targetProjectId(RagService.GLOBAL_PROJECT_ID)
              .requestedBy(requestedBy)
              .reason(reason)
              .build();

      RagDocumentResponse response =
          ragWebClient
              .post()
              .uri("/api/v1/documents/{documentId}/move-to-project", documentId)
              .contentType(MediaType.APPLICATION_JSON)
              .bodyValue(moveRequest)
              .retrieve()
              .onStatus(
                  status -> status.is4xxClientError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("Failed to move document: " + error)))
              .onStatus(
                  status -> status.is5xxServerError(),
                  clientResponse ->
                      clientResponse
                          .bodyToMono(String.class)
                          .map(error -> new RuntimeException("RAG API server error: " + error)))
              .bodyToMono(RagDocumentResponse.class)
              .block(Duration.ofSeconds(30));

      log.info("Document moved to global project successfully: documentId={}", documentId);
      return response;
    } catch (Exception e) {
      log.error("Failed to move document to global project", e);
      throw new RuntimeException("Failed to move shared document: " + e.getMessage(), e);
    }
  }
}
