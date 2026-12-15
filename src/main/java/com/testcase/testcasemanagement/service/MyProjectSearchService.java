package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.dto.MyProjectDto;
import com.testcase.testcasemanagement.dto.MyProjectSearchRequest;
import com.testcase.testcasemanagement.dto.MyProjectSearchResponse;
import com.testcase.testcasemanagement.dto.MyProjectSearchResponse.Item;
import com.testcase.testcasemanagement.dto.MyProjectSearchResponse.ProjectCount;
import com.testcase.testcasemanagement.exception.AccessDeniedException;
import com.testcase.testcasemanagement.exception.ResourceNotValidException;
import com.testcase.testcasemanagement.service.ontology.OntologyQueryResult;
import com.testcase.testcasemanagement.service.ontology.OntologyQueryService;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;

/**
 * ICT-530: 로그인한 사용자가 볼 수 있는 프로젝트 전체에서 테스트케이스를 조건으로 찾는다.
 *
 * <p>검색 범위는 요청이 아니라 서버가 정한다. {@link MyProjectService#listAccessible} 로 고른 프로젝트만 {@link
 * OntologyQueryService} 에 넘기며, 요청에 그 밖의 프로젝트 ID 가 있으면 권한이 없는 것이든 없는 프로젝트든 같은 문구의 403 으로 거절한다. 어느
 * 쪽인지 알려 주면 볼 수 없는 프로젝트가 있다는 사실이 드러난다.
 *
 * <p>RAG 채팅과 대화 기록을 쓰지 않으므로 이 결과가 채팅 답변에 섞이지 않고, RAG 를 꺼도 동작한다.
 */
@Service
public class MyProjectSearchService {

  public static final int DEFAULT_SIZE = 50;
  static final String DENIED_MESSAGE = "You do not have access to one or more requested projects.";

  private final MyProjectService myProjectService;
  private final OntologyQueryService ontologyQueryService;

  public MyProjectSearchService(
      MyProjectService myProjectService, OntologyQueryService ontologyQueryService) {
    this.myProjectService = myProjectService;
    this.ontologyQueryService = ontologyQueryService;
  }

  public MyProjectSearchResponse search(MyProjectSearchRequest request) {
    int page = request.page() == null ? 0 : Math.max(0, request.page());
    int size =
        request.size() == null
            ? DEFAULT_SIZE
            : Math.max(1, Math.min(request.size(), OntologyQueryService.MAX_LIMIT));
    int offset;
    try {
      offset = Math.multiplyExact(page, size);
    } catch (ArithmeticException e) {
      throw new ResourceNotValidException(
          "page is too large.", Map.of("page", "page * size must fit in an int"));
    }
    if (request.createdFrom() != null
        && request.createdTo() != null
        && request.createdFrom().isAfter(request.createdTo())) {
      throw new ResourceNotValidException(
          "createdFrom must not be after createdTo.",
          Map.of("createdFrom", "must not be after createdTo"));
    }

    Map<String, MyProjectDto> scope = resolveScope(request);
    if (scope.isEmpty()) {
      return new MyProjectSearchResponse(0, List.of(), List.of(), page, size, false);
    }

    TestCaseQuery query = toQuery(request);
    Map<String, Long> counts = countByProject(query, scope);
    OntologyQueryResult listed = ontologyQueryService.search(query, scope.keySet(), size, offset);

    List<ProjectCount> byProject =
        scope.values().stream()
            .map(p -> new ProjectCount(p.id(), p.code(), p.name(), counts.getOrDefault(p.id(), 0L)))
            .sorted((a, b) -> Long.compare(b.count(), a.count()))
            .toList();
    List<Item> items = listed.rows().stream().map(row -> toItem(row, scope)).toList();
    return new MyProjectSearchResponse(
        listed.total(), byProject, items, page, size, listed.truncated());
  }

  /** 프로젝트별 건수. 묶음 조회는 한 번에 200행까지라 잘렸으면 이어서 읽는다. */
  private Map<String, Long> countByProject(TestCaseQuery query, Map<String, MyProjectDto> scope) {
    TestCaseQuery grouping = query.toBuilder().groupBy(TestCaseQuery.GroupBy.PROJECT).build();
    Map<String, Long> counts = new HashMap<>();
    int offset = 0;
    OntologyQueryResult grouped;
    do {
      grouped =
          ontologyQueryService.search(
              grouping, scope.keySet(), OntologyQueryService.MAX_LIMIT, offset);
      grouped
          .rows()
          .forEach(
              row ->
                  counts.put(
                      String.valueOf(row.get("group_key")),
                      ((Number) row.get("case_count")).longValue()));
      offset += OntologyQueryService.MAX_LIMIT;
    } while (grouped.truncated() && !grouped.rows().isEmpty());
    return counts;
  }

  /** 검색할 프로젝트. 키는 프로젝트 ID 이고 이름순을 유지한다. */
  private Map<String, MyProjectDto> resolveScope(MyProjectSearchRequest request) {
    List<MyProjectDto> accessible = myProjectService.listAccessible(false);
    Map<String, MyProjectDto> byId = new LinkedHashMap<>();
    accessible.stream()
        .sorted((a, b) -> a.name().compareToIgnoreCase(b.name()))
        .forEach(p -> byId.put(p.id(), p));

    List<String> requested =
        request.projectIds() == null
            ? List.of()
            : request.projectIds().stream().filter(Objects::nonNull).distinct().toList();
    if (!requested.isEmpty() && !byId.keySet().containsAll(requested)) {
      throw new AccessDeniedException(DENIED_MESSAGE);
    }

    Map<String, MyProjectDto> scope = new LinkedHashMap<>();
    byId.forEach(
        (id, p) -> {
          boolean picked = requested.isEmpty() || requested.contains(id);
          if (picked && (!request.memberOnly() || p.member())) {
            scope.put(id, p);
          }
        });
    return scope;
  }

  private static TestCaseQuery toQuery(MyProjectSearchRequest r) {
    return TestCaseQuery.builder()
        .keyword(blankToNull(r.keyword()))
        .createdFrom(r.createdFrom())
        .createdTo(r.createdTo())
        .author(blankToNull(r.author()))
        .tag(blankToNull(r.tag()))
        .build();
  }

  private static Item toItem(Map<String, Object> row, Map<String, MyProjectDto> scope) {
    String projectId = String.valueOf(row.get("project_id"));
    LocalDateTime createdAt = (LocalDateTime) row.get("created_at");
    MyProjectDto project = scope.get(projectId);
    return new Item(
        String.valueOf(row.get("id")),
        projectId,
        project != null ? project.code() : null,
        project != null ? project.name() : null,
        row.get("display_id") != null ? String.valueOf(row.get("display_id")) : null,
        row.get("name") != null ? String.valueOf(row.get("name")) : null,
        createdAt,
        createdAt != null ? createdAt.toLocalDate().toString() : null,
        row.get("created_by") != null ? String.valueOf(row.get("created_by")) : null);
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
