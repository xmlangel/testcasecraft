package com.testcase.testcasemanagement.service;

import static com.testcase.testcasemanagement.service.rag.api.RagApiConstants.DEFAULT_BLOCK_TIMEOUT;
import static com.testcase.testcasemanagement.service.rag.api.RagApiConstants.DEFAULT_PDF_PARSER;
import static com.testcase.testcasemanagement.service.rag.api.RagApiConstants.EMBEDDING_STATUS_SKIPPED;
import static com.testcase.testcasemanagement.service.rag.api.RagApiConstants.RAG_DOCUMENT_NOT_FOUND_MESSAGE;

import com.testcase.testcasemanagement.dto.rag.*;
import com.testcase.testcasemanagement.exception.RagDisabledException;
import com.testcase.testcasemanagement.repository.LlmConfigRepository;
import com.testcase.testcasemanagement.security.EncryptionUtil;
import com.testcase.testcasemanagement.service.rag.api.RagAnalysisSummaryClient;
import com.testcase.testcasemanagement.service.rag.api.RagApiGuard;
import com.testcase.testcasemanagement.service.rag.api.RagDocumentClient;
import com.testcase.testcasemanagement.service.rag.api.RagLlmAnalysisClient;
import com.testcase.testcasemanagement.service.rag.api.RagSearchClient;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * RAG API 클라이언트 서비스 구현체
 *
 * <p>WebClient를 사용하여 FastAPI RAG 서비스와 통신합니다.
 */
@Slf4j
@Service
public class RagServiceImpl implements RagService {

  /** 글로벌 문서를 위한 특수 프로젝트 ID 모든 프로젝트에서 접근 가능한 공통 문서를 식별하는 데 사용됩니다. */
  public static final UUID GLOBAL_PROJECT_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000000");

  private final WebClient ragWebClient;
  private final String ragApiUrl;
  private final LlmConfigRepository llmConfigRepository;
  private final EncryptionUtil encryptionUtil;
  private final SystemSettingService systemSettingService;
  private final RagApiGuard guard;
  private final RagDocumentClient ragDocumentClient;
  private final RagSearchClient ragSearchClient;
  private final RagLlmAnalysisClient ragLlmAnalysisClient;
  private final RagAnalysisSummaryClient ragAnalysisSummaryClient;

  // ICT-Performance: RAG 문서 목록 캐시 (N+1 조회를 방지하기 위해 10초간 유지)
  private RagDocumentListResponse documentListCache;
  private long lastCacheUpdate = 0;
  private static final long CACHE_TTL_MS = 10000; // 10초

  public RagServiceImpl(
      WebClient ragWebClient,
      @Value("${rag.api.url:http://localhost:8001}") String ragApiUrl,
      LlmConfigRepository llmConfigRepository,
      EncryptionUtil encryptionUtil,
      SystemSettingService systemSettingService) {
    this.ragWebClient = ragWebClient;
    this.ragApiUrl = ragApiUrl;
    this.llmConfigRepository = llmConfigRepository;
    this.encryptionUtil = encryptionUtil;
    this.systemSettingService = systemSettingService;
    this.guard = new RagApiGuard(systemSettingService);
    this.ragAnalysisSummaryClient = new RagAnalysisSummaryClient(ragWebClient);
    this.ragSearchClient = new RagSearchClient(ragWebClient, guard);
    this.ragDocumentClient = new RagDocumentClient(ragWebClient, guard);
    this.ragLlmAnalysisClient =
        new RagLlmAnalysisClient(ragWebClient, llmConfigRepository, encryptionUtil, guard);
    log.info("RAG Service initialized with API URL: {}", ragApiUrl);
  }

  @Override
  public RagDocumentResponse uploadDocument(MultipartFile file, UUID projectId, String uploadedBy) {
    return ragDocumentClient.uploadDocument(file, projectId, uploadedBy);
  }

  @Override
  public RagDocumentResponse analyzeDocument(UUID documentId, String parser) {
    return ragDocumentClient.analyzeDocument(documentId, parser);
  }

  @Override
  public RagDocumentResponse generateEmbeddings(UUID documentId) {
    return ragDocumentClient.generateEmbeddings(documentId);
  }

  @Override
  public RagSearchResponse searchSimilar(RagSearchRequest request) {
    return ragSearchClient.searchSimilar(request);
  }

  @Override
  public RagSearchResponse searchAdvanced(RagAdvancedSearchRequest request) {
    return ragSearchClient.searchAdvanced(request);
  }

  @Override
  public RagDocumentResponse getDocument(UUID documentId) {
    return ragDocumentClient.getDocument(documentId);
  }

  @Override
  public RagDocumentListResponse listDocuments(UUID projectId, Integer page, Integer size) {
    return ragDocumentClient.listDocuments(projectId, page, size);
  }

  @Override
  public String deleteDocument(UUID documentId) {
    return ragDocumentClient.deleteDocument(documentId);
  }

  @Override
  public byte[] downloadDocument(UUID documentId) {
    return ragDocumentClient.downloadDocument(documentId);
  }

  @Override
  public RagChunkListResponse getDocumentChunks(UUID documentId, Integer skip, Integer limit) {
    return ragDocumentClient.getDocumentChunks(documentId, skip, limit);
  }

  /**
   * Wait until document analysis completes or fails by polling the RAG API. 문서 분석이 완료되거나 실패할 때까지
   * RAG API를 폴링하여 대기합니다.
   */
  private boolean waitForAnalysisCompletion(
      UUID documentId, Duration timeout, Duration pollInterval) {
    long deadline = System.currentTimeMillis() + timeout.toMillis();

    while (System.currentTimeMillis() < deadline) {
      try {
        RagDocumentResponse document = ragDocumentClient.fetchDocument(documentId);
        if (document != null && document.getAnalysisStatus() != null) {
          String status = document.getAnalysisStatus().toLowerCase();
          if ("completed".equals(status)) {
            log.info(
                "Document analysis completed: documentId={}, totalChunks={}",
                documentId,
                document.getTotalChunks());
            return true;
          }
          if ("failed".equals(status)) {
            log.warn("Document analysis failed while waiting: documentId={}", documentId);
            return false;
          }
        }
      } catch (RuntimeException e) {
        // 문서가 삭제된 경우 (404) 즉시 대기 중단
        if (e.getMessage() != null && e.getMessage().contains(RAG_DOCUMENT_NOT_FOUND_MESSAGE)) {
          log.info(
              "Document not found while waiting for analysis (likely superseded): documentId={}",
              documentId);
          return false;
        }
        log.warn(
            "Failed to fetch document status while waiting for analysis: documentId={}, reason={}",
            documentId,
            e.getMessage());
      } catch (Exception e) {
        log.warn(
            "Unexpected error while waiting for analysis: documentId={}, reason={}",
            documentId,
            e.getMessage());
      }

      try {
        Thread.sleep(pollInterval.toMillis());
      } catch (InterruptedException ie) {
        Thread.currentThread().interrupt();
        log.warn("Interrupted while waiting for analysis completion: documentId={}", documentId);
        return false;
      }
    }

    log.warn("Timed out waiting for document analysis completion: documentId={}", documentId);
    return false;
  }

  /**
   * Wait until embedding generation completes or fails by polling the RAG API. 임베딩 생성이 완료되거나 실패할
   * 때까지 RAG API를 폴링하여 대기합니다.
   */
  private boolean waitForEmbeddingCompletion(
      UUID documentId, Duration timeout, Duration pollInterval) {
    long deadline = System.currentTimeMillis() + timeout.toMillis();

    while (System.currentTimeMillis() < deadline) {
      try {
        RagDocumentResponse document = ragDocumentClient.fetchDocument(documentId);
        if (document != null && document.getMetaData() != null) {
          Object statusObj = document.getMetaData().get("embedding_status");
          if (statusObj != null) {
            String status = statusObj.toString().toLowerCase();
            if ("completed".equals(status)) {
              log.info("Embedding generation completed: documentId={}", documentId);
              return true;
            }
            if ("failed".equals(status)) {
              log.warn("Embedding generation failed: documentId={}", documentId);
              return false;
            }
            if ("generating".equals(status)) {
              log.debug("Embedding generation in progress: documentId={}", documentId);
            }
          }
        }
      } catch (RuntimeException e) {
        // 문서가 삭제된 경우 (404) 즉시 대기 중단
        if (e.getMessage() != null && e.getMessage().contains(RAG_DOCUMENT_NOT_FOUND_MESSAGE)) {
          log.info(
              "Document not found while waiting for embedding (likely superseded): documentId={}",
              documentId);
          return false;
        }
        log.warn(
            "Failed to fetch embedding status while waiting: documentId={}, reason={}",
            documentId,
            e.getMessage());
      } catch (Exception e) {
        log.warn(
            "Unexpected error while waiting for embedding: documentId={}, reason={}",
            documentId,
            e.getMessage());
      }

      try {
        Thread.sleep(pollInterval.toMillis());
      } catch (InterruptedException ie) {
        Thread.currentThread().interrupt();
        log.warn("Interrupted while waiting for embedding completion: documentId={}", documentId);
        return false;
      }
    }

    log.warn("Timed out waiting for embedding generation: documentId={}", documentId);
    return false;
  }

  @Override
  @Async("ragVectorizationExecutor")
  public void vectorizeTestCase(
      String testCaseId,
      String testCaseName,
      String testCaseContent,
      UUID projectId,
      String uploadedBy) {
    if (!systemSettingService.getBooleanSetting(RagDisabledException.SETTING_KEY, true)) {
      log.warn("RAG feature is disabled. Skipping vectorizeTestCase: testCaseId={}", testCaseId);
      return;
    }

    // 배경에서 도는 색인이다. 예외를 던지면 테스트케이스 저장까지 실패로 보이므로 건너뛴다.
    if (!guard.isVectorWriteEnabled()) {
      log.info("벡터 색인이 중지되어 테스트케이스 벡터화를 건너뜁니다: testCaseId={}", testCaseId);
      return;
    }

    log.info(
        "[비동기] Vectorizing TestCase to RAG: testCaseId={}, testCaseName={}, projectId={},"
            + " thread={}",
        testCaseId,
        testCaseName,
        projectId,
        Thread.currentThread().getName());

    try {
      // ICT-388: 동일한 testCaseId의 기존 문서가 있으면 먼저 삭제 (1개만 유지)
      try {
        deleteTestCaseFromRAG(testCaseId);
        log.info("기존 TestCase 문서 삭제 완료: testCaseId={}", testCaseId);
      } catch (Exception e) {
        // 기존 문서가 없으면 무시
        log.debug("기존 TestCase 문서 없음 (정상): testCaseId={}", testCaseId);
      }

      // TestCase 내용을 .txt 파일로 변환
      String fileName = String.format("testcase_%s.txt", testCaseId);
      byte[] contentBytes = testCaseContent.getBytes(java.nio.charset.StandardCharsets.UTF_8);

      // 커스텀 MultipartFile 구현 (프로덕션 코드용)
      MultipartFile multipartFile =
          new MultipartFile() {
            @Override
            public String getName() {
              return "file";
            }

            @Override
            public String getOriginalFilename() {
              return fileName;
            }

            @Override
            public String getContentType() {
              return "text/plain";
            }

            @Override
            public boolean isEmpty() {
              return contentBytes.length == 0;
            }

            @Override
            public long getSize() {
              return contentBytes.length;
            }

            @Override
            public byte[] getBytes() {
              return contentBytes;
            }

            @Override
            public java.io.InputStream getInputStream() {
              return new java.io.ByteArrayInputStream(contentBytes);
            }

            @Override
            public void transferTo(java.io.File dest) throws IOException {
              java.nio.file.Files.write(dest.toPath(), contentBytes);
            }
          };

      // 1. RAG API에 업로드
      RagDocumentResponse uploadResponse = uploadDocument(multipartFile, projectId, uploadedBy);

      if (uploadResponse == null || uploadResponse.getId() == null) {
        throw new RuntimeException("TestCase upload failed: response is null");
      }

      UUID documentId = uploadResponse.getId();
      log.info("TestCase uploaded successfully: documentId={}", documentId);

      // 2. 문서 분석 (pymupdf4llm 파서 사용 - LLM 최적화 마크다운 추출)
      boolean analysisCompleted = false;
      try {
        RagDocumentResponse analyzeResponse = analyzeDocument(documentId, DEFAULT_PDF_PARSER);
        log.info(
            "TestCase analysis started: status={}",
            analyzeResponse != null ? analyzeResponse.getAnalysisStatus() : "unknown");

        analysisCompleted =
            waitForAnalysisCompletion(documentId, Duration.ofMinutes(10), Duration.ofSeconds(2));

        if (!analysisCompleted) {
          log.warn("TestCase 분석이 제한 시간 내에 완료되지 않았습니다: documentId={}", documentId);
        }
      } catch (Exception e) {
        log.warn("TestCase 분석 실패, 계속 진행: {}", e.getMessage());
      }

      if (!analysisCompleted) {
        log.warn(
            "Skipping embedding generation because analysis did not complete: documentId={}",
            documentId);
        return;
      }

      // 3. 임베딩 생성
      try {
        generateEmbeddings(documentId);
        boolean embeddingsCompleted =
            waitForEmbeddingCompletion(documentId, Duration.ofMinutes(10), Duration.ofSeconds(2));

        if (!embeddingsCompleted) {
          // Check if document was deleted (superseded)
          try {
            ragDocumentClient.fetchDocument(documentId);
            // If we are here, document exists, so it was a real timeout or failure
            throw new RuntimeException(
                "TestCase embedding creation did not complete within the time limit"
                    + " (Timeout/Failure).");
          } catch (RuntimeException e) {
            if (e.getMessage() != null && e.getMessage().contains(RAG_DOCUMENT_NOT_FOUND_MESSAGE)) {
              log.info(
                  "TestCase vectorization process was superseded (Document deleted): testCaseId={}",
                  testCaseId);
              return;
            }
            throw e; // Other errors
          }
        }

        log.info("TestCase embeddings generated successfully: documentId={}", documentId);

        // ✅ 임베딩 완료 후 문서 목록 캐시 무효화 → isTestCaseVectorized()가 즉시 최신 상태 반영
        invalidateDocumentListCache();
        log.info("RAG 문서 목록 캐시 무효화 완료 (벡터화 성공): testCaseId={}", testCaseId);

      } catch (Exception e) {
        // If it was our superseded check above, we shouldn't log error again if we
        // handled it.
        // But wait, I returned above.
        log.error("TestCase 임베딩 생성 실패: {}", e.getMessage());
        throw new RuntimeException("Failed to create TestCase embedding: " + e.getMessage(), e);
      }

    } catch (Exception e) {
      log.error("Failed to vectorize TestCase to RAG: testCaseId={}", testCaseId, e);
      throw new RuntimeException("Failed to vectorize TestCase: " + e.getMessage(), e);
    }
  }

  @Override
  public void deleteTestCaseFromRAG(String testCaseId) {
    if (!systemSettingService.getBooleanSetting(RagDisabledException.SETTING_KEY, true)) {
      log.warn(
          "RAG feature is disabled. Skipping deleteTestCaseFromRAG: testCaseId={}", testCaseId);
      return;
    }
    log.info("Deleting TestCase from RAG: testCaseId={}", testCaseId);

    try {
      // TestCase ID로 문서 검색 (파일명 기반)
      String searchFileName = String.format("testcase_%s.txt", testCaseId);

      // 전체 문서 목록에서 해당 TestCase 찾기
      RagDocumentListResponse documents = listDocuments(null, 1, 1000);

      if (documents != null && documents.getDocuments() != null) {
        // ICT-388: 중복 문서 방지 - 동일한 파일명의 모든 문서를 삭제
        List<RagDocumentResponse> matchingDocs =
            documents.getDocuments().stream()
                .filter(
                    doc -> doc.getFileName() != null && doc.getFileName().equals(searchFileName))
                .collect(java.util.stream.Collectors.toList());

        log.info(
            "Found {} matching TestCase documents to delete: testCaseId={}",
            matchingDocs.size(),
            testCaseId);

        for (RagDocumentResponse doc : matchingDocs) {
          try {
            deleteDocument(doc.getId());
            log.info(
                "TestCase deleted from RAG successfully: testCaseId={}, documentId={}",
                testCaseId,
                doc.getId());
          } catch (Exception e) {
            log.error("Failed to delete TestCase document: documentId={}", doc.getId(), e);
          }
        }
      }
    } catch (Exception e) {
      log.error("Failed to delete TestCase from RAG: testCaseId={}", testCaseId, e);
      // 삭제 실패는 무시 (RAG 시스템 장애 시에도 TestCase 삭제는 계속 진행)
    }
  }

  @Override
  public boolean isTestCaseVectorized(String testCaseId) {
    try {
      // TestCase ID로 문서 검색 (파일명 기반)
      String searchFileName = String.format("testcase_%s.txt", testCaseId);

      // 캐시 확인 및 업데이트 (10초간 유지)
      long currentTime = System.currentTimeMillis();
      RagDocumentListResponse documents;

      synchronized (this) {
        if (documentListCache == null || (currentTime - lastCacheUpdate) > CACHE_TTL_MS) {
          log.debug("Refreshing RAG document list cache for vectorization check");
          documentListCache = listDocuments(null, 1, 1000);
          lastCacheUpdate = currentTime;
        }
        documents = documentListCache;
      }

      if (documents != null && documents.getDocuments() != null) {
        boolean exists =
            documents.getDocuments().stream()
                .anyMatch(
                    doc -> doc.getFileName() != null && doc.getFileName().equals(searchFileName));

        log.debug("TestCase vectorization check: testCaseId={}, exists={}", testCaseId, exists);
        return exists;
      }

      return false;
    } catch (Exception e) {
      log.warn("Failed to check TestCase vectorization status: testCaseId={}", testCaseId, e);
      return false; // RAG 시스템 장애 시 false 반환
    }
  }

  @Override
  public void invalidateDocumentListCache() {
    synchronized (this) {
      documentListCache = null;
      lastCacheUpdate = 0;
      log.debug("RAG 문서 목록 캐시 무효화 완료");
    }
  }

  @Override
  public RagConversationMessageIndexResponse indexConversationMessage(
      RagConversationMessageIndexRequest request) {
    guard.checkRagEnabled();

    // 채팅이 부르는 색인이다. 예외를 던지면 호출부가 그것을 잡아 메시지를 "failed" 로
    // 기록한다. 끈 것을 실패로 남기면 나중에 원인을 되짚을 수 없으므로 상태로 알린다.
    if (!guard.isVectorWriteEnabled()) {
      log.info("벡터 색인이 중지되어 대화 메시지 색인을 건너뜁니다: messageId={}", request.getMessageId());
      return RagConversationMessageIndexResponse.builder()
          .messageId(request.getMessageId())
          .status(EMBEDDING_STATUS_SKIPPED)
          .build();
    }

    log.info("Indexing conversation message in RAG: messageId={}", request.getMessageId());

    try {
      return ragWebClient
          .post()
          .uri("/api/v1/conversations/messages")
          .contentType(MediaType.APPLICATION_JSON)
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
          .bodyToMono(RagConversationMessageIndexResponse.class)
          .block(DEFAULT_BLOCK_TIMEOUT);
    } catch (Exception e) {
      log.error("Failed to index conversation message in RAG", e);
      throw new RuntimeException(
          "Failed to save conversation message embedding: " + e.getMessage(), e);
    }
  }

  @Override
  public void deleteConversationMessage(UUID messageId) {
    guard.checkRagEnabled();
    log.info("Deleting conversation message from RAG: messageId={}", messageId);

    try {
      ragWebClient
          .delete()
          .uri(
              uriBuilder ->
                  uriBuilder.path("/api/v1/conversations/messages/{messageId}").build(messageId))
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
          .toBodilessEntity()
          .block(DEFAULT_BLOCK_TIMEOUT);
    } catch (Exception e) {
      log.error("Failed to delete conversation message in RAG", e);
      throw new RuntimeException(
          "Failed to delete conversation message embedding: " + e.getMessage(), e);
    }
  }

  @Override
  public RagDocumentResponse uploadGlobalDocument(MultipartFile file, String uploadedBy) {
    return ragDocumentClient.uploadGlobalDocument(file, uploadedBy);
  }

  @Override
  public RagDocumentListResponse listGlobalDocuments(Integer page, Integer size) {
    return ragDocumentClient.listGlobalDocuments(page, size);
  }

  @Override
  public RagDocumentResponse moveDocumentToGlobal(
      UUID documentId, String requestedBy, String reason) {
    return ragDocumentClient.moveDocumentToGlobal(documentId, requestedBy, reason);
  }

  // ==================== LLM 분석 기능 구현 ====================

  @Override
  public RagCostEstimateResponse estimateAnalysisCost(
      UUID documentId, RagCostEstimateRequest request) {
    return ragLlmAnalysisClient.estimateAnalysisCost(documentId, request);
  }

  @Override
  public RagLlmAnalysisResponse analyzeDocumentWithLlm(
      UUID documentId, RagLlmAnalysisRequest request) {
    return ragLlmAnalysisClient.analyzeDocumentWithLlm(documentId, request);
  }

  @Override
  public RagLlmAnalysisStatusResponse getLlmAnalysisStatus(UUID documentId) {
    return ragLlmAnalysisClient.getLlmAnalysisStatus(documentId);
  }

  @Override
  public RagLlmAnalysisResultsResponse getLlmAnalysisResults(
      UUID documentId, Integer skip, Integer limit) {
    return ragLlmAnalysisClient.getLlmAnalysisResults(documentId, skip, limit);
  }

  @Override
  public RagLlmAnalysisStatusResponse pauseAnalysis(UUID documentId) {
    return ragLlmAnalysisClient.pauseAnalysis(documentId);
  }

  @Override
  public RagLlmAnalysisStatusResponse resumeAnalysis(UUID documentId) {
    return ragLlmAnalysisClient.resumeAnalysis(documentId);
  }

  @Override
  public RagLlmAnalysisStatusResponse cancelAnalysis(UUID documentId) {
    return ragLlmAnalysisClient.cancelAnalysis(documentId);
  }

  @Override
  public RagLlmAnalysisJobListResponse listLlmAnalysisJobs(
      UUID projectId, String status, Integer page, Integer size) {
    return ragLlmAnalysisClient.listLlmAnalysisJobs(projectId, status, page, size);
  }

  // ==================== 분석 요약 CRUD 구현 ====================

  @Override
  public RagAnalysisSummaryResponse createAnalysisSummary(RagAnalysisSummaryRequest request) {
    return ragAnalysisSummaryClient.createAnalysisSummary(request);
  }

  @Override
  public RagAnalysisSummaryResponse getAnalysisSummary(UUID summaryId) {
    return ragAnalysisSummaryClient.getAnalysisSummary(summaryId);
  }

  @Override
  public List<RagAnalysisSummaryResponse> listAnalysisSummaries(
      UUID documentId, UUID userId, Boolean isPublic, Integer skip, Integer limit) {
    return ragAnalysisSummaryClient.listAnalysisSummaries(
        documentId, userId, isPublic, skip, limit);
  }

  @Override
  public RagAnalysisSummaryResponse updateAnalysisSummary(
      UUID summaryId, RagAnalysisSummaryRequest request) {
    return ragAnalysisSummaryClient.updateAnalysisSummary(summaryId, request);
  }

  @Override
  public String deleteAnalysisSummary(UUID summaryId) {
    return ragAnalysisSummaryClient.deleteAnalysisSummary(summaryId);
  }
}
