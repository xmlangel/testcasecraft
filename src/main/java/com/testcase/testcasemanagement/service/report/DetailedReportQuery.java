package com.testcase.testcasemanagement.service.report;

import com.testcase.testcasemanagement.dto.TestResultFilterDto;
import com.testcase.testcasemanagement.dto.TestResultReportDto;
import com.testcase.testcasemanagement.model.TestResult;
import com.testcase.testcasemanagement.model.TestResultStatus;
import com.testcase.testcasemanagement.repository.TestResultRepository;
import java.util.*;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * ICT-521: 필터(프로젝트·플랜·실행·태그·Jira 키·판정)에 맞는 상세 리포트 한 쪽을 만든다. TestResultReportService 에서 옮겨 왔다.
 *
 * <p>미실행 포함·최신만 보기는 모집단 조회를 거치고, 그 밖에는 DB 에서 중복을 걷어낸 결과 ID 를 쪽 단위로 읽는다. 트랜잭션은 이 클래스를 부르는 서비스 메서드가
 * 연다.
 */
@Slf4j
public class DetailedReportQuery {

  private final TestResultRepository testResultRepository;
  private final TestResultReportDtoConverter testResultReportDtoConverter;
  private final TestResultPopulationQuery testResultPopulationQuery;

  public DetailedReportQuery(
      TestResultRepository testResultRepository,
      TestResultReportDtoConverter testResultReportDtoConverter,
      TestResultPopulationQuery testResultPopulationQuery) {
    this.testResultRepository = testResultRepository;
    this.testResultReportDtoConverter = testResultReportDtoConverter;
    this.testResultPopulationQuery = testResultPopulationQuery;
  }

  /** ICT-185: 상세 테스트 결과 리포트 조회 (페이징 지원) */
  public Page<TestResultReportDto> getDetailedTestResultReport(TestResultFilterDto filter) {
    // 기본값 설정
    if (filter.getPage() == null) filter.setDefaultPaging();
    if (filter.getSortBy() == null) filter.setDefaultSort();
    if (filter.getDisplayColumns() == null) filter.setDefaultDisplayColumns();

    // 페이징 설정
    Sort sort =
        Sort.by(
            "DESC".equals(filter.getSortDirection()) ? Sort.Direction.DESC : Sort.Direction.ASC,
            filter.getSortBy());
    Pageable pageable = PageRequest.of(filter.getPage(), filter.getSize(), sort);

    // ICT-263: '최신 결과만 보기' 또는 '미실행 케이스 포함' 옵션이 켜진 경우
    if (Boolean.TRUE.equals(filter.getLatestOnly())
        || Boolean.TRUE.equals(filter.getIncludeNotExecuted())) {
      // 모든 케이스(또는 실존 케이스)에 대한 최신 결과 목록 추출 (246 -> 208 달성의 근본 해결)
      List<TestResultReportDto> allCases =
          testResultPopulationQuery.getCompletePopulationResults(filter);

      // 최신 결과만 보기인 경우: 미실행(NOT_RUN) 상태는 제외하고 결과가 존재하는 것 중 최신만 남김
      if (Boolean.TRUE.equals(filter.getLatestOnly())) {
        allCases =
            allCases.stream()
                .filter(
                    dto ->
                        dto.getResult() != null
                            && !TestResultStatus.NOT_RUN.value().equalsIgnoreCase(dto.getResult()))
                .collect(Collectors.toList());
      }

      // ICT-JIRA-LATEST: 결과 필터가 있는 경우 모집단의 최신 결과 기준으로 필터링 (통계와의 일관성 유지)
      if (filter.getResults() != null && !filter.getResults().isEmpty()) {
        allCases =
            allCases.stream()
                .filter(
                    dto -> {
                      String res = dto.getResult();
                      // 미실행 또는 명시적 NOT_RUN 처리
                      if (res == null || TestResultStatus.NOT_RUN.value().equalsIgnoreCase(res)) {
                        return filter.getResults().contains(TestResultStatus.NOT_RUN.value());
                      }
                      return filter.getResults().contains(res);
                    })
                .collect(Collectors.toList());
      }

      // ICT-427: 결과 태그 필터 (최신 결과 기준). 미실행 케이스는 결과 태그가 없어 자연히 제외된다
      allCases = ReportListOps.applyTagFilterToDtos(allCases, filter.getTags());

      // 수동 정렬
      allCases =
          ReportListOps.applySorting(allCases, filter.getSortBy(), filter.getSortDirection());

      // 수동 페이징
      int start = (int) pageable.getOffset();
      int end = Math.min((start + pageable.getPageSize()), allCases.size());

      List<TestResultReportDto> pageContent;
      if (start >= allCases.size() || start > end) {
        pageContent = new ArrayList<>();
      } else {
        pageContent = allCases.subList(start, end);
      }

      return new PageImpl<>(pageContent, pageable, allCases.size());
    }

    // 프로젝트 ID 필터링이 있는 경우 해당 프로젝트의 테스트 결과만 조회
    if (filter.getProjectId() != null) {

      // ICT-178: JIRA 이슈 키 필터는 DB 레벨 지원이 없으므로 기존 방식 유지
      if (filter.getJiraIssueKeys() != null && !filter.getJiraIssueKeys().isEmpty()) {
        return getDetailedTestResultReportWithJiraFilter(filter, pageable);
      }

      // 최적화: DB 레벨 DISTINCT ON 중복 제거 → ID만 가져온 후 JOIN FETCH 로 엔티티 로드
      // (extra column 매핑 오류 방지 + testExecution/executedBy N+1 방지)
      Pageable idPageable = PageRequest.of(filter.getPage(), filter.getSize()); // unsorted
      List<String> ids;
      long total;

      // ICT-427: 결과 태그 필터가 있으면 태그 조건을 DB 레벨에서 함께 건다
      List<String> tagFilter = ReportListOps.normalizeTagFilter(filter.getTags());
      boolean hasTagFilter = !tagFilter.isEmpty();

      if (filter.getTestExecutionIds() != null && !filter.getTestExecutionIds().isEmpty()) {
        ids =
            hasTagFilter
                ? testResultRepository.findDedupedIdsByExecutionsAndTags(
                    filter.getTestExecutionIds(), tagFilter, idPageable)
                : testResultRepository.findDedupedIdsByExecutions(
                    filter.getTestExecutionIds(), idPageable);
        total =
            hasTagFilter
                ? testResultRepository.countDedupedByExecutionsAndTags(
                    filter.getTestExecutionIds(), tagFilter)
                : testResultRepository.countDedupedByExecutions(filter.getTestExecutionIds());
      } else if (filter.getTestPlanIds() != null && !filter.getTestPlanIds().isEmpty()) {
        ids =
            hasTagFilter
                ? testResultRepository.findDedupedIdsByProjectAndPlansAndTags(
                    filter.getProjectId(), filter.getTestPlanIds(), tagFilter, idPageable)
                : testResultRepository.findDedupedIdsByProjectAndPlans(
                    filter.getProjectId(), filter.getTestPlanIds(), idPageable);
        total =
            hasTagFilter
                ? testResultRepository.countDedupedByProjectAndPlansAndTags(
                    filter.getProjectId(), filter.getTestPlanIds(), tagFilter)
                : testResultRepository.countDedupedByProjectAndPlans(
                    filter.getProjectId(), filter.getTestPlanIds());
      } else {
        ids =
            hasTagFilter
                ? testResultRepository.findDedupedIdsByProjectAndTags(
                    filter.getProjectId(), tagFilter, idPageable)
                : testResultRepository.findDedupedIdsByProject(filter.getProjectId(), idPageable);
        total =
            hasTagFilter
                ? testResultRepository.countDedupedByProjectAndTags(
                    filter.getProjectId(), tagFilter)
                : testResultRepository.countDedupedByProject(filter.getProjectId());
      }

      List<TestResult> results =
          ids.isEmpty() ? new ArrayList<>() : testResultRepository.findByIdsWithFetch(ids);

      // 쿼리 반환 순서(executed_at DESC)를 보존
      Map<String, TestResult> resultMap =
          results.stream().collect(Collectors.toMap(TestResult::getId, r -> r));
      List<TestResult> orderedResults =
          ids.stream().map(resultMap::get).filter(Objects::nonNull).collect(Collectors.toList());

      List<TestResultReportDto> dtos =
          testResultReportDtoConverter.batchConvertToReportDtos(orderedResults);
      return new PageImpl<>(dtos, pageable, total);
    }

    // 전체 조회
    Page<TestResult> resultPage = testResultRepository.findAll(pageable);
    List<TestResultReportDto> dtos =
        testResultReportDtoConverter.batchConvertToReportDtos(resultPage.getContent());
    return new PageImpl<>(dtos, pageable, resultPage.getTotalElements());
  }

  /** JIRA 이슈 키 필터가 있는 경우 기존 방식으로 처리 (전체 로드 후 Java 필터링) */
  private Page<TestResultReportDto> getDetailedTestResultReportWithJiraFilter(
      TestResultFilterDto filter, Pageable pageable) {
    List<TestResult> allResults =
        testResultRepository.findRecentTestResultsByProject(
            filter.getProjectId(), PageRequest.of(0, Integer.MAX_VALUE));

    List<TestResult> filteredResults = allResults;

    if (filter.getTestPlanIds() != null && !filter.getTestPlanIds().isEmpty()) {
      filteredResults =
          filteredResults.stream()
              .filter(
                  result ->
                      result.getTestExecution() != null
                          && filter
                              .getTestPlanIds()
                              .contains(result.getTestExecution().getTestPlanId()))
              .collect(Collectors.toList());
    }
    if (filter.getTestExecutionIds() != null && !filter.getTestExecutionIds().isEmpty()) {
      filteredResults =
          filteredResults.stream()
              .filter(
                  result ->
                      result.getTestExecution() != null
                          && filter
                              .getTestExecutionIds()
                              .contains(result.getTestExecution().getId()))
              .collect(Collectors.toList());
    }
    filteredResults =
        filteredResults.stream()
            .filter(
                result -> {
                  if (result.getJiraIssueKey() == null) return false;
                  List<String> keys = Arrays.asList(result.getJiraIssueKey().split(","));
                  return keys.stream().anyMatch(k -> filter.getJiraIssueKeys().contains(k.trim()));
                })
            .collect(Collectors.toList());

    // ICT-427: 결과 태그 필터 (JIRA 필터 경로는 Java 레벨 처리)
    List<String> tagFilter = ReportListOps.normalizeTagFilter(filter.getTags());
    if (!tagFilter.isEmpty()) {
      filteredResults =
          filteredResults.stream()
              .filter(result -> ReportListOps.matchesTagFilter(result.getTags(), tagFilter))
              .collect(Collectors.toList());
    }

    // 중복 제거 (execution+testCase 기준 최신)
    Map<String, TestResult> latestMap =
        filteredResults.stream()
            .collect(
                Collectors.toMap(
                    r -> r.getTestExecution().getId() + "|" + r.getTestCaseId(),
                    r -> r,
                    (a, b) -> {
                      if (b.getExecutedAt() != null && a.getExecutedAt() != null)
                        return b.getExecutedAt().isAfter(a.getExecutedAt()) ? b : a;
                      return b.getExecutedAt() != null ? b : a;
                    }));
    filteredResults = new ArrayList<>(latestMap.values());

    int start = (int) pageable.getOffset();
    int end = Math.min(start + pageable.getPageSize(), filteredResults.size());
    List<TestResult> pageContent =
        (start >= filteredResults.size()) ? new ArrayList<>() : filteredResults.subList(start, end);

    List<TestResultReportDto> dtos =
        testResultReportDtoConverter.batchConvertToReportDtos(pageContent);
    return new PageImpl<>(dtos, pageable, filteredResults.size());
  }
}
