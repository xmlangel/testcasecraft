package com.testcase.testcasemanagement.service.rag;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

import com.testcase.testcasemanagement.dto.rag.RagChatContext;
import com.testcase.testcasemanagement.dto.rag.RagChatRequest;
import com.testcase.testcasemanagement.dto.rag.RagSearchRequest;
import com.testcase.testcasemanagement.dto.rag.RagSearchResponse;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.repository.TestResultRepository;
import com.testcase.testcasemanagement.service.DashboardService;
import com.testcase.testcasemanagement.service.RagService;
import com.testcase.testcasemanagement.service.ontology.OntologyQueryResult;
import com.testcase.testcasemanagement.service.ontology.OntologyQueryService;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery;
import com.testcase.testcasemanagement.service.rag.RagQueryAnalyzer.QueryIntent;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.mockito.ArgumentCaptor;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * 재료 수집 동작을 고정한다.
 *
 * <p>이 클래스는 실패를 삼키는 성질이 있다. DB 조회가 실패해도 예외를 올리지 않고 그만큼 빈 재료로 답한다. 그래서 <b>실패했을 때 무엇이 남는지</b>를 시험으로
 * 남기는 것이 중요하다. 예외가 올라가지 않는다는 것만 확인하면, 조회가 통째로 실패해도 시험이 통과한다.
 */
public class RagContextCollectorTest {

  private static final RagProjectScope SCOPE = new RagProjectScope("p-1", "결제", "PAY");

  private RagService ragService;
  private DashboardService dashboardService;
  private TestCaseRepository testCaseRepository;
  private TestResultRepository testResultRepository;
  private OntologyQueryService ontologyQueryService;
  private RagContextCollector collector;

  @BeforeMethod
  public void setUp() {
    ragService = mock(RagService.class);
    dashboardService = mock(DashboardService.class);
    testCaseRepository = mock(TestCaseRepository.class);
    testResultRepository = mock(TestResultRepository.class);
    ontologyQueryService = mock(OntologyQueryService.class);
    collector =
        new RagContextCollector(
            ragService,
            dashboardService,
            testCaseRepository,
            testResultRepository,
            ontologyQueryService);
  }

  // ---------- 문서 검색 ----------

  @Test(description = "요청이 값을 주지 않으면 기본 유사도와 개수로 검색한다")
  public void usesDefaultSearchSettings() {
    when(ragService.searchSimilar(any())).thenReturn(emptySearchResponse());

    collector.searchRelevantContext(request("질문"));

    ArgumentCaptor<RagSearchRequest> captor = ArgumentCaptor.forClass(RagSearchRequest.class);
    verify(ragService).searchSimilar(captor.capture());
    assertEquals(captor.getValue().getSimilarityThreshold(), 0.7, "기본 유사도");
    assertEquals(captor.getValue().getMaxResults().intValue(), 5, "기본 개수");
  }

  @Test(description = "요청이 값을 주면 그 값으로 검색한다")
  public void honoursRequestedSearchSettings() {
    when(ragService.searchSimilar(any())).thenReturn(emptySearchResponse());
    RagChatRequest request = request("질문");
    request.setSimilarityThreshold(0.9);
    request.setMaxContextResults(3);

    collector.searchRelevantContext(request);

    ArgumentCaptor<RagSearchRequest> captor = ArgumentCaptor.forClass(RagSearchRequest.class);
    verify(ragService).searchSimilar(captor.capture());
    assertEquals(captor.getValue().getSimilarityThreshold(), 0.9);
    assertEquals(captor.getValue().getMaxResults().intValue(), 3);
  }

  @Test(description = "대화 기록 문서는 스레드 제목을 제목으로 쓴다")
  public void prefersThreadTitleOverFileName() {
    // RAG 문서가 지난 대화라면 파일명이 뜻을 담지 않는다. 메타데이터의 스레드 제목이 더 낫다.
    when(ragService.searchSimilar(any()))
        .thenReturn(
            searchResponse(result("chunk-1.txt", "지난 대화 내용", Map.of("threadTitle", "배포 절차 문의"))));

    List<RagChatContext> contexts = collector.searchRelevantContext(request("질문"));

    assertEquals(contexts.size(), 1);
    assertEquals(contexts.get(0).getTitle(), "배포 절차 문의", "스레드 제목을 제목으로 쓴다");
    assertEquals(contexts.get(0).getFileName(), "chunk-1.txt", "파일명은 그대로 남긴다");
  }

  @Test(description = "스네이크 표기 스레드 제목도 읽는다")
  public void readsSnakeCaseThreadTitle() {
    // 저장 시점에 따라 두 표기가 섞여 있다. 한쪽만 읽으면 절반이 파일명으로 떨어진다.
    when(ragService.searchSimilar(any()))
        .thenReturn(
            searchResponse(result("chunk-2.txt", "내용", Map.of("thread_title", "권한 오류 문의"))));

    List<RagChatContext> contexts = collector.searchRelevantContext(request("질문"));

    assertEquals(contexts.get(0).getTitle(), "권한 오류 문의");
  }

  @Test(description = "스레드 제목이 없거나 비면 파일명으로 대체한다")
  public void fallsBackToFileNameForTitle() {
    when(ragService.searchSimilar(any()))
        .thenReturn(
            searchResponse(
                result("절차서.md", "내용", null), result("규정.md", "내용", Map.of("threadTitle", "   "))));

    List<RagChatContext> contexts = collector.searchRelevantContext(request("질문"));

    assertEquals(contexts.get(0).getTitle(), "절차서.md", "메타데이터가 없으면 파일명");
    assertEquals(contexts.get(1).getTitle(), "규정.md", "빈 제목도 없는 것으로 본다");
  }

  // ---------- DB 재료 ----------

  @Test(description = "의도가 요구하지 않으면 조회하지 않는다")
  public void skipsQueriesNotRequested() {
    QueryIntent intent = QueryIntent.builder().build();

    Map<String, Object> context = collector.fetchDbContext(SCOPE, intent);

    assertTrue(context.isEmpty(), "쓰지 않을 재료를 모으지 않는다");
    verify(dashboardService, never()).getProjectStatistics(anyString());
    verify(testResultRepository, never()).findRecentTestResultsByProject(anyString(), any());
  }

  @Test(description = "검색 키워드가 비면 케이스를 찾지 않는다")
  public void skipsSearchWhenNoKeyword() {
    QueryIntent intent =
        QueryIntent.builder().needsTestCaseSearch(true).searchKeywords(List.of()).build();

    Map<String, Object> context = collector.fetchDbContext(SCOPE, intent);

    assertFalse(context.containsKey("searchResults"), "키워드 없이 검색하지 않는다");
  }

  @Test(description = "조건 조회는 채팅을 연 프로젝트 하나만 넘긴다")
  public void queriesOnlyTheOpenProject() {
    when(ontologyQueryService.search(any(), any(), anyInt(), anyInt()))
        .thenReturn(new OntologyQueryResult(42, List.of(), false));
    TestCaseQuery query = TestCaseQuery.builder().tag("smoke").countOnly(true).build();

    Map<String, Object> context =
        collector.fetchDbContext(SCOPE, QueryIntent.builder().testCaseQuery(query).build());

    verify(ontologyQueryService)
        .search(query, List.of("p-1"), RagContextCollector.QUERY_ROW_LIMIT, 0);
    String text = (String) context.get("queryResult");
    assertTrue(text.contains("42건"), text);
    assertTrue(text.contains("태그 = smoke"), "적용한 조건을 함께 싣는다: " + text);
  }

  @Test(description = "조건 조회가 실패하면 실패했다는 사실을 싣는다")
  public void tellsModelWhenQueryFails() {
    // 비워 두면 모델이 숫자를 지어낸다.
    when(ontologyQueryService.search(any(), any(), anyInt(), anyInt()))
        .thenThrow(new RuntimeException("연결 끊김"));
    QueryIntent intent =
        QueryIntent.builder().testCaseQuery(TestCaseQuery.builder().build()).build();

    Map<String, Object> context = collector.fetchDbContext(SCOPE, intent);

    assertTrue(((String) context.get("queryResult")).contains("실패"));
  }

  // ---------- 프로젝트 격리 ----------

  @Test(description = "현재 프로젝트에 없는 케이스의 문서는 뺀다")
  public void dropsDocumentsOfMovedCases() {
    when(ragService.searchSimilar(any()))
        .thenReturn(
            searchResponse(
                result("testcase_here.txt", "남은 케이스", null),
                result("testcase_moved.txt", "옮겨 간 케이스", null),
                result("절차서.md", "문서", null)));
    when(testCaseRepository.findIdsInProject(anyString(), any())).thenReturn(Set.of("here"));

    List<RagChatContext> contexts = collector.searchRelevantContext(request("질문"));

    assertEquals(
        contexts.stream().map(RagChatContext::getFileName).toList(),
        List.of("testcase_here.txt", "절차서.md"));
  }

  @Test(description = "다른 프로젝트 문서는 빼고 공통 문서는 출처를 밝혀 남긴다")
  public void keepsCommonDocumentsAndDropsOtherProjects() {
    RagSearchResponse.SearchResult other = result("남의 문서.md", "비밀", null);
    other.setProjectId(UUID.randomUUID());
    RagSearchResponse.SearchResult common = result("공통 절차.md", "공통", null);
    common.setProjectId(RagService.GLOBAL_PROJECT_ID);
    when(ragService.searchSimilar(any())).thenReturn(searchResponse(other, common));

    List<RagChatContext> contexts = collector.searchRelevantContext(request("질문"));

    assertEquals(contexts.size(), 1);
    assertEquals(contexts.get(0).getTitle(), "[공통 문서] 공통 절차.md");
  }

  // ---------- 시험 재료 ----------

  private RagChatRequest request(String message) {
    RagChatRequest request = new RagChatRequest();
    request.setMessage(message);
    request.setProjectId(UUID.randomUUID());
    return request;
  }

  private RagSearchResponse emptySearchResponse() {
    return RagSearchResponse.builder().results(List.of()).build();
  }

  private RagSearchResponse searchResponse(RagSearchResponse.SearchResult... results) {
    return RagSearchResponse.builder().results(List.of(results)).build();
  }

  private RagSearchResponse.SearchResult result(
      String fileName, String chunkText, Map<String, Object> metadata) {
    return RagSearchResponse.SearchResult.builder()
        .documentId(UUID.randomUUID())
        .fileName(fileName)
        .chunkText(chunkText)
        .similarityScore(0.8)
        .chunkIndex(0)
        .chunkMetadata(metadata)
        .build();
  }
}
