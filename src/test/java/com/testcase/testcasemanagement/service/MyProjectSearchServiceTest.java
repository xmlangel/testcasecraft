package com.testcase.testcasemanagement.service;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.testng.Assert.*;

import com.testcase.testcasemanagement.dto.MyProjectDto;
import com.testcase.testcasemanagement.dto.MyProjectSearchRequest;
import com.testcase.testcasemanagement.dto.MyProjectSearchResponse;
import com.testcase.testcasemanagement.exception.AccessDeniedException;
import com.testcase.testcasemanagement.exception.ResourceNotValidException;
import com.testcase.testcasemanagement.service.ontology.OntologyQueryResult;
import com.testcase.testcasemanagement.service.ontology.OntologyQueryService;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/** ICT-530: 여러 프로젝트 검색의 범위와 거절. */
public class MyProjectSearchServiceTest {

  @Mock private MyProjectService myProjectService;
  @Mock private OntologyQueryService ontologyQueryService;

  private MyProjectSearchService service;

  @BeforeMethod
  void setUp() {
    MockitoAnnotations.openMocks(this);
    service = new MyProjectSearchService(myProjectService, ontologyQueryService);
    when(myProjectService.listAccessible(false))
        .thenReturn(
            List.of(
                row("p1", "MOBILE", "모바일", true),
                row("p2", "WEB", "웹", true),
                row("p3", "PAY", "결제", false)));
    when(ontologyQueryService.search(
            argThat(q -> q != null && q.groupBy() == TestCaseQuery.GroupBy.PROJECT),
            anyCollection(),
            anyInt(),
            anyInt()))
        .thenReturn(
            new OntologyQueryResult(
                5,
                List.of(
                    Map.of("group_key", "p1", "case_count", 3L),
                    Map.of("group_key", "p3", "case_count", 2L)),
                false));
    when(ontologyQueryService.search(
            argThat(q -> q != null && q.groupBy() == null), anyCollection(), anyInt(), anyInt()))
        .thenReturn(
            new OntologyQueryResult(
                5,
                List.of(
                    Map.of(
                        "id", "c1",
                        "project_id", "p1",
                        "display_id", "MOBILE-1",
                        "name", "로그인",
                        "created_at", LocalDateTime.of(2026, 12, 15, 9, 0),
                        "created_by", "alice")),
                true));
  }

  private static MyProjectDto row(String id, String code, String name, boolean member) {
    return new MyProjectDto(id, code, name, null, null, member ? "TESTER" : null, null, member, 0L);
  }

  private static MyProjectSearchRequest request(List<String> projectIds, boolean memberOnly) {
    return new MyProjectSearchRequest("로그인", null, null, null, null, projectIds, memberOnly, 0, 1);
  }

  @SuppressWarnings("unchecked")
  private Collection<String> listedScope() {
    ArgumentCaptor<Collection<String>> ids = ArgumentCaptor.forClass(Collection.class);
    verify(ontologyQueryService)
        .search(argThat(q -> q != null && q.groupBy() == null), ids.capture(), anyInt(), anyInt());
    return ids.getValue();
  }

  @Test
  void searchesAllAccessibleProjectsWhenNoneSelected() {
    MyProjectSearchResponse res = service.search(request(null, false));

    assertEquals(Set.copyOf(listedScope()), Set.of("p1", "p2", "p3"));
    assertEquals(res.total(), 5);
    assertEquals(
        res.byProject().stream().mapToLong(MyProjectSearchResponse.ProjectCount::count).sum(), 5);
    assertEquals(res.byProject().size(), 3, "0 건인 프로젝트도 건수 목록에 넣는다");
    assertTrue(res.hasMore());
    MyProjectSearchResponse.Item item = res.items().get(0);
    assertEquals(item.projectCode(), "MOBILE");
    assertEquals(item.displayId(), "MOBILE-1");
    assertEquals(item.createdDate(), "2026-12-15", "화면이 시간대 변환 없이 쓰는 KST 날짜");
  }

  @Test
  void memberOnlyDropsProjectsSeenOnlyThroughAdminRights() {
    service.search(request(null, true));

    assertEquals(Set.copyOf(listedScope()), Set.of("p1", "p2"));
  }

  @Test
  void searchesOnlySelectedProjects() {
    service.search(request(List.of("p2"), false));

    assertEquals(List.copyOf(listedScope()), List.of("p2"));
  }

  @Test
  void rejectsInaccessibleAndUnknownProjectsWithSameMessage() {
    String inaccessible = null;
    String unknown = null;
    when(myProjectService.listAccessible(false))
        .thenReturn(List.of(row("p1", "MOBILE", "모바일", true)));
    try {
      service.search(request(List.of("p1", "p3"), false));
      fail("expected 403");
    } catch (AccessDeniedException e) {
      inaccessible = e.getMessage();
    }
    try {
      service.search(request(List.of("no-such-project"), false));
      fail("expected 403");
    } catch (AccessDeniedException e) {
      unknown = e.getMessage();
    }
    assertEquals(inaccessible, unknown);
    verifyNoInteractions(ontologyQueryService);
  }

  @Test
  void emptyScopeReturnsEmptyResultWithoutQuerying() {
    when(myProjectService.listAccessible(false)).thenReturn(List.of());

    MyProjectSearchResponse res = service.search(request(null, false));

    assertEquals(res.total(), 0);
    assertTrue(res.items().isEmpty());
    verifyNoInteractions(ontologyQueryService);
  }

  @Test(expectedExceptions = ResourceNotValidException.class)
  void rejectsReversedDateRange() {
    service.search(
        new MyProjectSearchRequest(
            null,
            LocalDate.of(2026, 12, 2),
            LocalDate.of(2026, 12, 1),
            null,
            null,
            null,
            false,
            0,
            10));
  }

  @Test
  void capsPageSizeAtOntologyLimit() {
    service.search(new MyProjectSearchRequest(null, null, null, null, null, null, false, 2, 999));

    verify(ontologyQueryService)
        .search(
            argThat(q -> q != null && q.groupBy() == null),
            anyCollection(),
            eq(OntologyQueryService.MAX_LIMIT),
            eq(2 * OntologyQueryService.MAX_LIMIT));
  }

  @Test
  void readsAllProjectCountPagesWhenGroupedResultIsTruncated() {
    when(ontologyQueryService.search(
            argThat(q -> q != null && q.groupBy() == TestCaseQuery.GroupBy.PROJECT),
            anyCollection(),
            anyInt(),
            eq(0)))
        .thenReturn(
            new OntologyQueryResult(5, List.of(Map.of("group_key", "p1", "case_count", 3L)), true));
    when(ontologyQueryService.search(
            argThat(q -> q != null && q.groupBy() == TestCaseQuery.GroupBy.PROJECT),
            anyCollection(),
            anyInt(),
            eq(OntologyQueryService.MAX_LIMIT)))
        .thenReturn(
            new OntologyQueryResult(
                5, List.of(Map.of("group_key", "p3", "case_count", 2L)), false));

    MyProjectSearchResponse res = service.search(request(null, false));

    assertEquals(
        res.byProject().stream().mapToLong(MyProjectSearchResponse.ProjectCount::count).sum(),
        res.total());
  }

  @Test
  void rejectsPageThatOverflowsOffset() {
    try {
      service.search(
          new MyProjectSearchRequest(
              null, null, null, null, null, null, false, Integer.MAX_VALUE, 200));
      fail("expected 400");
    } catch (ResourceNotValidException expected) {
      verifyNoInteractions(ontologyQueryService);
    }
  }
}
