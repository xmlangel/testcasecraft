package com.testcase.testcasemanagement.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

import com.testcase.testcasemanagement.dto.rag.RagDocumentListResponse;
import com.testcase.testcasemanagement.dto.rag.RagDocumentResponse;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository.CaseProject;
import com.testcase.testcasemanagement.service.RagTestCaseDocumentCleanupService.Report;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/** ICT-531: 쌓인 테스트케이스 문서 정리 대상 선정과 삭제 조건. */
public class RagTestCaseDocumentCleanupServiceTest {

  private static final UUID P1 = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID P2 = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 1, 0, 0);

  private final Map<String, String> projectOf = new HashMap<>();
  private final List<RagDocumentResponse> docs = new ArrayList<>();
  private RagService ragService;
  private TestCaseRepository repository;
  private TestCaseRagReindexService reindexService;
  private RagTestCaseDocumentCleanupService service;

  @BeforeMethod
  public void setUp() {
    projectOf.clear();
    docs.clear();
    ragService = mock(RagService.class);
    repository = mock(TestCaseRepository.class);
    reindexService = mock(TestCaseRagReindexService.class);
    when(ragService.listDocuments(isNull(), anyInt(), anyInt()))
        .thenAnswer(
            inv -> {
              int page = inv.getArgument(1);
              int size = inv.getArgument(2);
              int from = Math.min((page - 1) * size, docs.size());
              int to = Math.min(from + size, docs.size());
              return RagDocumentListResponse.builder()
                  .total(docs.size())
                  .documents(docs.subList(from, to))
                  .build();
            });
    when(repository.findCaseProjects(any()))
        .thenAnswer(
            inv -> {
              Collection<String> ids = inv.getArgument(0);
              return ids.stream().filter(projectOf::containsKey).map(this::row).toList();
            });
    service =
        new RagTestCaseDocumentCleanupService(
            ragService, repository, reindexService, Runnable::run);
  }

  private CaseProject row(String id) {
    CaseProject row = mock(CaseProject.class);
    when(row.getId()).thenReturn(id);
    when(row.getProjectId()).thenReturn(projectOf.get(id));
    return row;
  }

  private UUID doc(UUID project, String fileName, int day) {
    return doc(project, fileName, day, "completed", "completed");
  }

  private UUID doc(UUID project, String fileName, int day, String analysis, String embedding) {
    UUID id = UUID.randomUUID();
    docs.add(
        RagDocumentResponse.builder()
            .id(id)
            .projectId(project)
            .fileName(fileName)
            .uploadDate(T0.plusDays(day))
            .analysisStatus(analysis)
            .metaData(embedding == null ? null : Map.of("embedding_status", embedding))
            .build());
    return id;
  }

  private static String file(String caseId) {
    return "testcase_" + caseId + ".txt";
  }

  @Test
  public void findsTargetsBeyondFirstThousandAndKeepsNewestInOwnProject() {
    for (int i = 0; i < 1500; i++) doc(P1, "guide-" + i + ".pdf", 0);
    String dup = UUID.randomUUID().toString();
    String moved = UUID.randomUUID().toString();
    String deleted = UUID.randomUUID().toString();
    projectOf.put(dup, P1.toString());
    projectOf.put(moved, P2.toString());
    UUID newest = doc(P1, file(dup), 9);
    UUID old1 = doc(P1, file(dup), 1);
    UUID old2 = doc(P1, file(dup), 2);
    UUID otherProject = doc(P1, file(moved), 5);
    UUID orphan = doc(P1, file(deleted), 5);

    Report dry = service.cleanup(true);
    Assert.assertEquals(dry.scannedDocuments(), 1505);
    Assert.assertEquals(dry.testCaseDocuments(), 5);
    Assert.assertEquals(dry.deletedCaseDocuments(), 1);
    Assert.assertEquals(dry.otherProjectDocuments(), 1);
    Assert.assertEquals(dry.duplicateDocuments(), 2);
    Assert.assertEquals(dry.totalToDelete(), 4);
    Assert.assertEquals(dry.casesToReindex(), 1);
    verify(ragService, never()).deleteDocument(any());
    verifyNoInteractions(reindexService);

    Assert.assertTrue(service.cleanup(false).started());
    for (UUID id : List.of(old1, old2, otherProject, orphan)) verify(ragService).deleteDocument(id);
    verify(ragService, never()).deleteDocument(newest);
    verify(ragService, times(4)).deleteDocument(any());
    verify(reindexService).reindexAfterCommit(List.of(moved));
  }

  @DataProvider
  public Object[][] newestDocumentStates() {
    return new Object[][] {
      {"completed", "completed", false},
      {"completed", null, false},
      {"completed", "failed", true},
      {"completed", "pending", true},
      {"failed", "pending", true},
      {null, null, true},
    };
  }

  @Test(dataProvider = "newestDocumentStates")
  public void reindexesCaseWhenNewestDocumentIsNotSearchable(
      String analysis, String embedding, boolean reindexed) {
    String caseId = UUID.randomUUID().toString();
    projectOf.put(caseId, P1.toString());
    UUID old = doc(P1, file(caseId), 1);
    doc(P1, file(caseId), 2, analysis, embedding);

    Assert.assertEquals(service.cleanup(false).casesToReindex(), reindexed ? 1 : 0);
    verify(ragService).deleteDocument(old);
    verify(reindexService).reindexAfterCommit(reindexed ? List.of(caseId) : List.of());
  }

  @Test
  public void leavesCommonAndUserDocumentsAlone() {
    doc(RagServiceImpl.GLOBAL_PROJECT_ID, file(UUID.randomUUID().toString()), 1);
    doc(P1, "testcase_guide.txt", 1);
    doc(P1, "manual.pdf", 1);
    doc(P1, null, 1);
    Assert.assertEquals(service.cleanup(false).totalToDelete(), 0);
    verify(ragService, never()).deleteDocument(any());
  }

  @Test
  public void skipsCaseCommittedAfterScan() {
    String late = UUID.randomUUID().toString();
    doc(P1, file(late), 1);
    when(repository.existsById(late)).thenReturn(true);
    service.cleanup(false);
    verify(ragService, never()).deleteDocument(any());
  }

  @Test
  public void pageFailureDeletesNothing() {
    for (int i = 0; i < 1001; i++) doc(P1, file(UUID.randomUUID().toString()), 1);
    doThrow(new RuntimeException("rag down")).when(ragService).listDocuments(null, 2, 1000);
    Assert.expectThrows(RuntimeException.class, () -> service.cleanup(false));
    verify(ragService, never()).deleteDocument(any());
  }

  @Test
  public void oneDeleteFailureDoesNotStopTheRest_andNextRunCanStart() {
    UUID first = doc(P1, file(UUID.randomUUID().toString()), 1);
    UUID second = doc(P1, file(UUID.randomUUID().toString()), 1);
    when(ragService.deleteDocument(first)).thenThrow(new RuntimeException("x"));
    Assert.assertTrue(service.cleanup(false).started());
    verify(ragService).deleteDocument(second);
    Assert.assertTrue(service.cleanup(false).started());
  }
}
