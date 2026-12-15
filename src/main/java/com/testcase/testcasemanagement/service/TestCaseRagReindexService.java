package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ICT-531: 케이스가 다른 프로젝트로 옮겨졌을 때 RAG 문서를 새 프로젝트 소속으로 바꾼다.
 *
 * <p>옛 문서를 먼저 모두 지우고 나서 하나씩 다시 등록한다. 등록은 건마다 시간이 걸리므로, 순서를 바꾸면 그동안 옛 프로젝트의 채팅에서 옮겨 간 케이스가 검색된다.
 */
@Slf4j
@Service
public class TestCaseRagReindexService {

  private final TestCaseRepository testCaseRepository;
  private final TestCaseRagIndexService ragIndexService;
  private final RagService ragService;
  private final TestCaseServiceSupport support;
  private final Executor executor;
  private final TransactionTemplate readOnlyTx;

  public TestCaseRagReindexService(
      TestCaseRepository testCaseRepository,
      TestCaseRagIndexService ragIndexService,
      RagService ragService,
      TestCaseServiceSupport support,
      @Qualifier("ragVectorizationExecutor") Executor executor,
      PlatformTransactionManager transactionManager) {
    this.testCaseRepository = testCaseRepository;
    this.ragIndexService = ragIndexService;
    this.ragService = ragService;
    this.support = support;
    this.executor = executor;
    this.readOnlyTx = new TransactionTemplate(transactionManager);
    this.readOnlyTx.setReadOnly(true);
  }

  /** 지금 트랜잭션이 커밋된 뒤 배경에서 다시 등록한다. 롤백되면 아무것도 하지 않는다. */
  public void reindexAfterCommit(List<String> testCaseIds) {
    if (testCaseIds.isEmpty()) return;
    List<String> ids = List.copyOf(testCaseIds);
    String username = support.getCurrentUsername(); // 배경 스레드에는 로그인 정보가 없다

    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      submit(ids, username);
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            submit(ids, username);
          }
        });
  }

  private void submit(List<String> ids, String username) {
    Runnable task = () -> reindex(ids, username);
    try {
      executor.execute(task);
    } catch (RejectedExecutionException e) {
      // 일괄 등록으로 대기열이 찬 경우다. 옛 문서를 남기면 안 되므로 공용 스레드에서라도 처리한다.
      log.warn("RAG 대기열이 가득 차 공용 스레드에서 처리합니다: 케이스 {}건", ids.size());
      CompletableFuture.runAsync(task);
    }
  }

  void reindex(List<String> ids, String username) {
    log.info("옮긴 케이스의 RAG 문서 갱신 시작: {}건", ids.size());
    ids.forEach(ragIndexService::deleteTestCaseFromRAG);

    int failed = 0;
    for (String id : ids) {
      try {
        // 차례가 왔을 때 다시 읽는다. 기다리는 사이에 고친 내용이나 지운 케이스를 옛 내용으로 되돌리지 않기 위해서다.
        Document doc = readOnlyTx.execute(status -> load(id));
        if (doc != null) {
          ragService.vectorizeTestCaseAndWait(
              id, doc.name(), doc.content(), doc.projectId(), username);
        }
      } catch (Exception e) {
        failed++;
        log.error("옮긴 케이스의 RAG 재등록 실패: testCaseId={}", id, e);
      }
    }
    log.info("옮긴 케이스의 RAG 문서 갱신 끝: {}건, 실패 {}건", ids.size(), failed);
  }

  private Document load(String id) {
    TestCase testCase = testCaseRepository.findById(id).orElse(null);
    if (testCase == null || testCase.getProject() == null) return null;
    return new Document(
        testCase.getName(),
        ragIndexService.formatTestCaseForRAG(testCase),
        UUID.fromString(testCase.getProject().getId()));
  }

  private record Document(String name, String content, UUID projectId) {}
}
