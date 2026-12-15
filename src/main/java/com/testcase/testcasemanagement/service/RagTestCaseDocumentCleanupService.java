package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.dto.rag.RagDocumentListResponse;
import com.testcase.testcasemanagement.dto.rag.RagDocumentResponse;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository.CaseProject;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * ICT-531: 이미 쌓인 테스트케이스 RAG 문서를 정리한다.
 *
 * <p>지우는 대상은 셋이다. 케이스가 지워진 문서, 케이스가 지금 속한 프로젝트와 다른 프로젝트의 문서, 같은 케이스의 옛 문서(가장 최근 것만 남긴다). 사용자가 올린
 * 문서와 공통 문서는 건드리지 않는다.
 */
@Slf4j
@Service
public class RagTestCaseDocumentCleanupService {

  private static final int PAGE_SIZE = 1000;
  private static final int ID_BATCH = 500;
  private static final Pattern TEST_CASE_FILE =
      Pattern.compile("testcase_([0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12})\\.txt");

  /**
   * 정리 결과.
   *
   * @param casesToReindex 지금 프로젝트에 검색되는 문서가 없어 다시 등록할 케이스 수
   * @param started 실제 삭제를 배경에서 시작했는지
   */
  public record Report(
      boolean dryRun,
      int scannedDocuments,
      int testCaseDocuments,
      int deletedCaseDocuments,
      int otherProjectDocuments,
      int duplicateDocuments,
      int totalToDelete,
      int casesToReindex,
      boolean started,
      String message) {}

  private enum Reason {
    CASE_DELETED,
    OTHER_PROJECT,
    DUPLICATE
  }

  private record Target(UUID documentId, String testCaseId, Reason reason) {}

  private final RagService ragService;
  private final TestCaseRepository testCaseRepository;
  private final TestCaseRagReindexService reindexService;
  private final Executor executor;
  private final AtomicBoolean running = new AtomicBoolean();

  public RagTestCaseDocumentCleanupService(
      RagService ragService,
      TestCaseRepository testCaseRepository,
      TestCaseRagReindexService reindexService,
      @Qualifier("ragVectorizationExecutor") Executor executor) {
    this.ragService = ragService;
    this.testCaseRepository = testCaseRepository;
    this.reindexService = reindexService;
    this.executor = executor;
  }

  public Report cleanup(boolean dryRun) {
    Collection<RagDocumentResponse> documents = fetchAllDocuments();
    Map<String, List<RagDocumentResponse>> byCase = groupByCase(documents);
    Map<String, String> projectOf = loadProjects(new ArrayList<>(byCase.keySet()));

    List<Target> targets = new ArrayList<>();
    List<String> reindexIds = new ArrayList<>();
    byCase.forEach((caseId, docs) -> collectTargets(caseId, docs, projectOf, targets, reindexIds));

    boolean started = false;
    String message = "지울 건수만 셌습니다. 실제로 지우려면 dryRun=false 로 부르세요.";
    if (!dryRun) {
      started = running.compareAndSet(false, true);
      message = started ? "배경에서 삭제를 시작했습니다." : "이미 정리 작업이 돌고 있어 새로 시작하지 않았습니다.";
      if (started) start(targets, reindexIds);
    }
    Report report =
        new Report(
            dryRun,
            documents.size(),
            byCase.values().stream().mapToInt(List::size).sum(),
            count(targets, Reason.CASE_DELETED),
            count(targets, Reason.OTHER_PROJECT),
            count(targets, Reason.DUPLICATE),
            targets.size(),
            reindexIds.size(),
            started,
            message);
    log.info("RAG 테스트케이스 문서 정리: {}", report);
    return report;
  }

  /** 모든 페이지를 읽는다. 한 페이지라도 실패하면 예외가 나가 아무것도 지우지 않는다. */
  private Collection<RagDocumentResponse> fetchAllDocuments() {
    Map<UUID, RagDocumentResponse> all = new LinkedHashMap<>();
    for (int page = 1; ; page++) {
      RagDocumentListResponse response = ragService.listDocuments(null, page, PAGE_SIZE);
      if (response == null || response.getDocuments() == null) {
        throw new IllegalStateException("RAG document list is empty: page=" + page);
      }
      response.getDocuments().forEach(d -> all.put(d.getId(), d));
      if (response.getDocuments().size() < PAGE_SIZE) return all.values();
    }
  }

  private Map<String, List<RagDocumentResponse>> groupByCase(
      Collection<RagDocumentResponse> documents) {
    Map<String, List<RagDocumentResponse>> byCase = new LinkedHashMap<>();
    for (RagDocumentResponse doc : documents) {
      if (doc.getFileName() == null || RagServiceImpl.GLOBAL_PROJECT_ID.equals(doc.getProjectId()))
        continue;
      Matcher m = TEST_CASE_FILE.matcher(doc.getFileName());
      if (m.matches()) byCase.computeIfAbsent(m.group(1), k -> new ArrayList<>()).add(doc);
    }
    return byCase;
  }

  private Map<String, String> loadProjects(List<String> caseIds) {
    Map<String, String> projectOf = new HashMap<>();
    for (int i = 0; i < caseIds.size(); i += ID_BATCH) {
      List<String> batch = caseIds.subList(i, Math.min(i + ID_BATCH, caseIds.size()));
      for (CaseProject c : testCaseRepository.findCaseProjects(batch)) {
        projectOf.put(c.getId(), c.getProjectId());
      }
    }
    return projectOf;
  }

  private static void collectTargets(
      String caseId,
      List<RagDocumentResponse> docs,
      Map<String, String> projectOf,
      List<Target> targets,
      List<String> reindexIds) {
    if (!projectOf.containsKey(caseId)) {
      docs.forEach(d -> targets.add(new Target(d.getId(), caseId, Reason.CASE_DELETED)));
      return;
    }
    String projectId = projectOf.get(caseId);
    if (projectId == null) return; // 소속을 모르는 케이스는 판단하지 않는다

    List<RagDocumentResponse> own = new ArrayList<>();
    for (RagDocumentResponse d : docs) {
      if (projectId.equals(Objects.toString(d.getProjectId(), null))) own.add(d);
      else targets.add(new Target(d.getId(), caseId, Reason.OTHER_PROJECT));
    }
    if (own.isEmpty()) {
      reindexIds.add(caseId);
      return;
    }
    own.sort(
        Comparator.comparing(
                RagTestCaseDocumentCleanupService::uploadedAt,
                Comparator.nullsFirst(Comparator.naturalOrder()))
            .reversed());
    // 가장 최근 문서가 검색되지 않는 상태면 옛 문서만 지우고 끝낼 수 없다. 케이스를 다시 등록한다.
    if (!isSearchable(own.get(0))) reindexIds.add(caseId);
    own.stream().skip(1).forEach(d -> targets.add(new Target(d.getId(), caseId, Reason.DUPLICATE)));
  }

  /** 분석과 임베딩이 모두 끝나야 검색된다. 임베딩 상태를 기록하지 않던 때의 문서는 분석 상태만 본다. */
  private static boolean isSearchable(RagDocumentResponse doc) {
    Object embedding = doc.getMetaData() == null ? null : doc.getMetaData().get("embedding_status");
    return "completed".equalsIgnoreCase(doc.getAnalysisStatus())
        && (embedding == null || "completed".equalsIgnoreCase(embedding.toString()));
  }

  private static LocalDateTime uploadedAt(RagDocumentResponse doc) {
    return doc.getUploadDate() != null ? doc.getUploadDate() : doc.getCreatedAt();
  }

  private static int count(List<Target> targets, Reason reason) {
    return (int) targets.stream().filter(t -> t.reason() == reason).count();
  }

  private void start(List<Target> targets, List<String> reindexIds) {
    try {
      executor.execute(
          () -> {
            try {
              deleteAll(targets);
              reindexService.reindexAfterCommit(reindexIds);
            } finally {
              running.set(false);
            }
          });
    } catch (RuntimeException e) {
      running.set(false);
      throw e;
    }
  }

  private void deleteAll(List<Target> targets) {
    int deleted = 0;
    int failed = 0;
    for (Target t : targets) {
      // 저장 중이던 새 케이스는 문서가 먼저 올라가고 커밋이 늦을 수 있어, 지우기 직전에 한 번 더 확인한다.
      if (t.reason() == Reason.CASE_DELETED && testCaseRepository.existsById(t.testCaseId())) {
        continue;
      }
      try {
        ragService.deleteDocument(t.documentId());
        deleted++;
      } catch (Exception e) {
        failed++;
        log.error("RAG 문서 삭제 실패: documentId={}, 이유={}", t.documentId(), t.reason(), e);
      }
    }
    ragService.invalidateDocumentListCache();
    log.info("RAG 테스트케이스 문서 정리 끝: 대상 {}, 삭제 {}, 실패 {}", targets.size(), deleted, failed);
  }
}
