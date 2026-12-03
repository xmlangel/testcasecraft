package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.dto.rag.*;
import com.testcase.testcasemanagement.repository.LlmConfigRepository;
import com.testcase.testcasemanagement.security.EncryptionUtil;
import com.testcase.testcasemanagement.service.rag.api.RagAnalysisSummaryClient;
import com.testcase.testcasemanagement.service.rag.api.RagApiGuard;
import com.testcase.testcasemanagement.service.rag.api.RagDocumentClient;
import com.testcase.testcasemanagement.service.rag.api.RagIndexingClient;
import com.testcase.testcasemanagement.service.rag.api.RagLlmAnalysisClient;
import com.testcase.testcasemanagement.service.rag.api.RagSearchClient;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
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
  private final RagIndexingClient ragIndexingClient;
  private final RagDocumentClient ragDocumentClient;
  private final RagSearchClient ragSearchClient;
  private final RagLlmAnalysisClient ragLlmAnalysisClient;
  private final RagAnalysisSummaryClient ragAnalysisSummaryClient;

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
    this.ragIndexingClient =
        new RagIndexingClient(ragWebClient, systemSettingService, guard, ragDocumentClient);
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

  @Override
  @Async("ragVectorizationExecutor")
  public void vectorizeTestCase(
      String testCaseId,
      String testCaseName,
      String testCaseContent,
      UUID projectId,
      String uploadedBy) {
    ragIndexingClient.vectorizeTestCase(
        testCaseId, testCaseName, testCaseContent, projectId, uploadedBy);
  }

  @Override
  public void deleteTestCaseFromRAG(String testCaseId) {
    ragIndexingClient.deleteTestCaseFromRAG(testCaseId);
  }

  @Override
  public boolean isTestCaseVectorized(String testCaseId) {
    return ragIndexingClient.isTestCaseVectorized(testCaseId);
  }

  @Override
  public void invalidateDocumentListCache() {
    ragIndexingClient.invalidateDocumentListCache();
  }

  @Override
  public RagConversationMessageIndexResponse indexConversationMessage(
      RagConversationMessageIndexRequest request) {
    return ragIndexingClient.indexConversationMessage(request);
  }

  @Override
  public void deleteConversationMessage(UUID messageId) {
    ragIndexingClient.deleteConversationMessage(messageId);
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
