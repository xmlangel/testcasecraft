package com.testcase.testcasemanagement.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/** ICT-531: 옮긴 케이스의 RAG 문서 갱신 순서와 시점. */
public class TestCaseRagReindexServiceTest {

  private static final String TARGET = "22222222-2222-2222-2222-222222222222";

  private TestCaseRepository repository;
  private RagService ragService;
  private TestCaseServiceSupport support;

  @BeforeMethod
  public void setUp() {
    repository = mock(TestCaseRepository.class);
    ragService = mock(RagService.class);
    support = mock(TestCaseServiceSupport.class);
    when(support.getCurrentUsername()).thenReturn("kim");
    for (String id : List.of("a", "b")) {
      when(repository.findById(id)).thenReturn(Optional.of(testCase(id, "이름-" + id)));
    }
  }

  @AfterMethod
  public void tearDown() {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  private static TestCase testCase(String id, String name) {
    Project p = new Project();
    p.setId(TARGET);
    TestCase tc = new TestCase();
    tc.setId(id);
    tc.setName(name);
    tc.setType("testcase");
    tc.setProject(p);
    return tc;
  }

  private TestCaseRagReindexService service(Executor executor) {
    return new TestCaseRagReindexService(
        repository,
        new TestCaseRagIndexService(repository, ragService, support),
        ragService,
        support,
        executor,
        mock(PlatformTransactionManager.class));
  }

  @Test
  public void deletesEveryOldDocumentBeforeIndexingIntoTargetProject() {
    service(Runnable::run).reindexAfterCommit(List.of("a", "b"));

    InOrder order = inOrder(ragService);
    order.verify(ragService).deleteTestCaseFromRAG("a");
    order.verify(ragService).deleteTestCaseFromRAG("b");
    order
        .verify(ragService)
        .vectorizeTestCaseAndWait(
            eq("a"), eq("이름-a"), anyString(), eq(UUID.fromString(TARGET)), eq("kim"));
    order
        .verify(ragService)
        .vectorizeTestCaseAndWait(
            eq("b"), eq("이름-b"), anyString(), eq(UUID.fromString(TARGET)), eq("kim"));
  }

  @Test
  public void waitsForCommit() {
    TransactionSynchronizationManager.initSynchronization();
    service(Runnable::run).reindexAfterCommit(List.of("a"));
    verifyNoInteractions(ragService);

    TransactionSynchronizationManager.getSynchronizations()
        .forEach(TransactionSynchronization::afterCommit);
    verify(ragService).deleteTestCaseFromRAG("a");
  }

  @Test
  public void oneFailureOrDeletedCaseDoesNotStopTheRest() {
    when(repository.findById("gone")).thenReturn(Optional.empty());
    doThrow(new RuntimeException("rag down"))
        .when(ragService)
        .vectorizeTestCaseAndWait(eq("a"), any(), any(), any(), any());

    service(Runnable::run).reindexAfterCommit(List.of("gone", "a", "b"));

    verify(ragService).deleteTestCaseFromRAG("gone");
    verify(ragService, never()).vectorizeTestCaseAndWait(eq("gone"), any(), any(), any(), any());
    verify(ragService).vectorizeTestCaseAndWait(eq("b"), any(), any(), any(), any());
  }

  @Test
  public void fullQueueStillRemovesOldDocuments() {
    service(
            task -> {
              throw new RejectedExecutionException("full");
            })
        .reindexAfterCommit(List.of("a"));
    verify(ragService, timeout(5000)).deleteTestCaseFromRAG("a");
  }

  @Test
  public void emptyListDoesNothing() {
    service(Runnable::run).reindexAfterCommit(List.of());
    verifyNoInteractions(ragService);
  }
}
