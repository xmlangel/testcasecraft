// src/main/java/com/testcase/testcasemanagement/service/TestResultReportService.java

package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.dto.JiraStatusSummaryDto;
import com.testcase.testcasemanagement.dto.TestResultFilterDto;
import com.testcase.testcasemanagement.dto.TestResultReportDto;
import com.testcase.testcasemanagement.dto.TestResultStatisticsDto;
import com.testcase.testcasemanagement.model.TestExecution;
import com.testcase.testcasemanagement.model.TestResult;
import com.testcase.testcasemanagement.model.TestResultStatus;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.repository.TestExecutionRepository;
import com.testcase.testcasemanagement.repository.TestPlanRepository;
import com.testcase.testcasemanagement.repository.TestResultRepository;
import com.testcase.testcasemanagement.service.report.JiraStatusSummaryBuilder;
import com.testcase.testcasemanagement.service.report.ReportListOps;
import com.testcase.testcasemanagement.service.report.TestResultPopulationQuery;
import com.testcase.testcasemanagement.service.report.TestResultReportDtoConverter;
import com.testcase.testcasemanagement.service.report.TestResultStatisticsCalculator;
import com.testcase.testcasemanagement.service.report.TestResultSummaryAggregator;
import java.time.LocalDateTime;
import java.util.*;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class TestResultReportService {

  private final TestExecutionRepository testExecutionRepository;
  private final TestPlanRepository testPlanRepository;
  private final ProjectRepository projectRepository;
  private final TestResultRepository testResultRepository;
  private final TestCaseRepository testCaseRepository;
  private final ExportService exportService;
  private final TestResultReportDtoConverter testResultReportDtoConverter;
  private final TestResultSummaryAggregator testResultSummaryAggregator;
  private final TestResultStatisticsCalculator testResultStatisticsCalculator;
  private final JiraStatusSummaryBuilder jiraStatusSummaryBuilder;
  private final TestResultPopulationQuery testResultPopulationQuery;

  @Autowired
  public TestResultReportService(
      TestExecutionRepository testExecutionRepository,
      TestPlanRepository testPlanRepository,
      ProjectRepository projectRepository,
      TestResultRepository testResultRepository,
      TestCaseRepository testCaseRepository,
      ExportService exportService) {
    this.testExecutionRepository = testExecutionRepository;
    this.testPlanRepository = testPlanRepository;
    this.projectRepository = projectRepository;
    this.testResultRepository = testResultRepository;
    this.testCaseRepository = testCaseRepository;
    this.exportService = exportService;
    this.testResultReportDtoConverter =
        new TestResultReportDtoConverter(testCaseRepository, testPlanRepository);
    this.testResultSummaryAggregator = new TestResultSummaryAggregator(testExecutionRepository);
    this.testResultStatisticsCalculator =
        new TestResultStatisticsCalculator(
            testExecutionRepository, testPlanRepository, testResultRepository, testCaseRepository);
    this.jiraStatusSummaryBuilder =
        new JiraStatusSummaryBuilder(testExecutionRepository, testResultRepository);
    this.testResultPopulationQuery =
        new TestResultPopulationQuery(
            testExecutionRepository,
            testPlanRepository,
            testResultRepository,
            testCaseRepository,
            testResultReportDtoConverter);
  }

  // 1. 프로젝트별 테스트 결과
  public Map<String, Object> getTestResultsByProject(String projectId) {
    return testResultSummaryAggregator.getTestResultsByProject(projectId);
  }

  // 2. 프로젝트별 담당자 테스트 결과
  public List<Map<String, Object>> getTestResultsByProjectAndAssignee(String projectId) {
    return testResultSummaryAggregator.getTestResultsByProjectAndAssignee(projectId);
  }

  // 3. 테스트플랜별 테스트 결과
  public Map<String, Object> getTestResultsByTestPlan(String testPlanId) {
    return testResultSummaryAggregator.getTestResultsByTestPlan(testPlanId);
  }

  // 4. 테스트플랜별 담당자 테스트 결과
  public List<Map<String, Object>> getTestResultsByTestPlanAndAssignee(String testPlanId) {
    return testResultSummaryAggregator.getTestResultsByTestPlanAndAssignee(testPlanId);
  }

  // Helper: 담당자별 결과 집계 (Assignee 정보가 TestResult에 있다고 가정)
  private List<Map<String, Object>> aggregateTestResultsByAssignee(List<TestExecution> executions) {
    return testResultSummaryAggregator.aggregateTestResultsByAssignee(executions);
  }

  // ========== ICT-185: 새로운 테스트 결과 리포트 메서드들 ==========

  /**
   * ICT-185: 테스트 결과 통계 조회.
   *
   * <p>ICT-521: 이 메서드에는 트랜잭션이 없다. 분해 전 `@Transactional(readOnly = true)` 가 메서드가 아니라 바로 아래 record
   * 선언에 붙어 있었고, 리팩토링은 동작을 바꾸지 않으므로 그 상태를 그대로 옮겼다. 트랜잭션을 붙이는 수정은 따로 다룬다.
   */
  public TestResultStatisticsDto getTestResultStatistics(
      String projectId, List<String> testPlanIds, String testExecutionId) {
    return testResultStatisticsCalculator.getTestResultStatistics(
        projectId, testPlanIds, testExecutionId);
  }

  /** ICT-185: 상세 테스트 결과 리포트 조회 (페이징 지원) */
  @org.springframework.transaction.annotation.Transactional(readOnly = true)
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

  /** ICT-185: JIRA 상태 통합 리스트 조회 (다중 플랜 지원) */
  @org.springframework.transaction.annotation.Transactional(readOnly = true)
  public List<JiraStatusSummaryDto> getJiraStatusSummary(
      String projectId, List<String> testPlanIds, Boolean activeOnly, boolean refreshCache) {
    return jiraStatusSummaryBuilder.getJiraStatusSummary(
        projectId, testPlanIds, activeOnly, refreshCache);
  }

  /** ICT-190: 테스트 결과 내보내기 (Excel/PDF/CSV) 실제 라이브러리를 사용한 구현 */
  @org.springframework.transaction.annotation.Transactional(readOnly = true)
  public byte[] exportTestResultReport(TestResultFilterDto filter) {
    // 기본값 설정
    if (filter.getDisplayColumns() == null) {
      filter.setAllDisplayColumns(); // 내보내기 시에는 모든 컬럼을 기본으로 표시
    }
    if (filter.getIncludeStatistics() == null) {
      filter.setIncludeStatistics(true); // 통계 정보 포함
    }

    // 큰 데이터 처리를 위해 페이지 크기 조정
    if (filter.getSize() == null || filter.getSize() > 10000) {
      filter.setSize(10000); // 최대 10,000건으로 제한
    }
    if (filter.getPage() == null) {
      filter.setPage(0);
    }

    // 테스트 결과 데이터 조회
    Page<TestResultReportDto> reportData = getDetailedTestResultReport(filter);

    // 형식에 따른 내보내기
    String format = filter.getExportFormat();
    if (format == null) {
      format = "EXCEL"; // 기본값
    }

    try {
      switch (format.toUpperCase()) {
        case "EXCEL":
        case "XLSX":
          return exportService.exportToExcel(reportData, filter);

        case "PDF":
          return exportService.exportToPdf(reportData, filter);

        case "CSV":
          return exportService.exportToCsv(reportData, filter);

        default:
          throw new IllegalArgumentException("Unsupported export format: " + format);
      }
    } catch (IllegalArgumentException e) {
      throw e;
    } catch (Exception e) {
      throw new RuntimeException(
          "An error occurred while exporting the file: " + e.getMessage(), e);
    }
  }

  /** ICT-185: 사용자별 필터 프리셋 조회 */
  public List<TestResultFilterDto> getUserFilterPresets(String userId) {
    return new ArrayList<>();
  }

  /** ICT-185: 사용자별 필터 프리셋 저장 */
  public String saveUserFilterPreset(String userId, String presetName, TestResultFilterDto filter) {
    return "preset_" + userId + "_" + System.currentTimeMillis();
  }

  // ========== ICT-283: 계층적 상세 리포트 메서드들 ==========

  /** ICT-283: 계층적 테스트 결과 상세 리포트 조회 테스트플랜 > 실행 > 케이스 3단계 계층 구조로 반환 */
  @org.springframework.transaction.annotation.Transactional(readOnly = true)
  public Map<String, Object> getHierarchicalTestResultReport(TestResultFilterDto filter) {
    // 필터 검증
    if (filter.getProjectId() == null) {
      throw new IllegalArgumentException("Project ID is required for hierarchical report");
    }

    // 계층적 리포트 기본값 설정
    if (filter.getHierarchicalStructure() == null) {
      filter.setHierarchicalReportDefaults();
    }

    Map<String, Object> result = new HashMap<>();

    try {
      // 1. 프로젝트의 모든 테스트 플랜 조회
      List<Map<String, Object>> testPlans = getTestPlansWithHierarchy(filter);

      // 2. 계층적 데이터 구성
      result.put("projectId", filter.getProjectId());
      result.put("hierarchicalStructure", true);
      result.put("includeNotExecuted", filter.getIncludeNotExecuted());
      result.put("testPlans", testPlans);
      result.put("totalPlans", testPlans.size());

      // 3. 전체 통계 계산
      Map<String, Object> statistics = calculateHierarchicalStatistics(testPlans);
      result.put("statistics", statistics);

      // 4. 메타데이터
      result.put("generatedAt", LocalDateTime.now());
      result.put("displayColumns", filter.getDisplayColumns());

      return result;

    } catch (Exception e) {
      throw new RuntimeException(
          "An error occurred while retrieving the hierarchical report: " + e.getMessage(), e);
    }
  }

  /** ICT-283: 계층적 리포트 내보내기 */
  public byte[] exportHierarchicalTestResultReport(TestResultFilterDto filter) {
    // 계층적 리포트 데이터 조회
    Map<String, Object> hierarchicalReport = getHierarchicalTestResultReport(filter);

    // 형식에 따른 내보내기
    String format = filter.getExportFormat();
    if (format == null) {
      format = "EXCEL";
    }

    try {
      // For now, use existing export methods with flattened data
      List<TestResultReportDto> flattenedData = new ArrayList<>();
      // Extract all test result data from hierarchical structure
      // This is a simplified approach - in a real implementation, we'd want proper
      // hierarchical export
      switch (format.toUpperCase()) {
        case "EXCEL":
        case "XLSX":
          // Use existing export method with empty page for now
          return new byte[0]; // Placeholder - implement hierarchical Excel export

        case "PDF":
          // Use existing export method with empty page for now
          return new byte[0]; // Placeholder - implement hierarchical PDF export

        case "CSV":
          // Use existing export method with empty page for now
          return new byte[0]; // Placeholder - implement hierarchical CSV export

        default:
          throw new IllegalArgumentException("Unsupported export format: " + format);
      }
    } catch (Exception e) {
      throw new RuntimeException(
          "An error occurred while exporting the hierarchical report: " + e.getMessage(), e);
    }
  }

  /** ICT-283: 미실행 케이스 포함 완전한 테스트 케이스 목록 조회 */
  public Page<TestResultReportDto> getCompleteTestCasesList(
      String projectId,
      String testPlanId,
      String folderPath,
      int page,
      int size,
      String sortBy,
      String sortDirection) {

    Pageable pageable =
        PageRequest.of(page, size, Sort.Direction.fromString(sortDirection), sortBy);

    try {
      // LEFT JOIN을 통한 완전한 데이터 조회 (미실행 케이스 포함)
      List<TestResultReportDto> completeCases =
          getCompleteTestCasesWithResults(projectId, testPlanId, folderPath);

      // 정렬 적용
      completeCases = ReportListOps.applySorting(completeCases, sortBy, sortDirection);

      // 페이징 적용
      int start = page * size;
      int end = Math.min(start + size, completeCases.size());

      log.debug(
          "Complete cases paging: start={}, end={}, size={}", start, end, completeCases.size());

      List<TestResultReportDto> pagedCases;
      if (start >= completeCases.size() || start > end) {
        pagedCases = new ArrayList<>();
      } else {
        try {
          pagedCases = completeCases.subList(start, end);
        } catch (IndexOutOfBoundsException e) {
          log.warn("Failed to slice complete cases: {}", e.getMessage());
          pagedCases = new ArrayList<>();
        }
      }

      return new PageImpl<>(pagedCases, pageable, completeCases.size());

    } catch (Exception e) {
      throw new RuntimeException(
          "An error occurred while retrieving the complete test case list: " + e.getMessage(), e);
    }
  }

  // ========== ICT-283: 계층적 리포트 헬퍼 메서드들 ==========

  /** 테스트 플랜별 계층적 데이터 조회 */
  private List<Map<String, Object>> getTestPlansWithHierarchy(TestResultFilterDto filter) {
    List<Map<String, Object>> testPlans = new ArrayList<>();

    // 프로젝트의 테스트 플랜 조회 (필터 조건 적용)
    List<com.testcase.testcasemanagement.model.TestPlan> plans = getFilteredTestPlans(filter);

    for (com.testcase.testcasemanagement.model.TestPlan plan : plans) {
      Map<String, Object> planData = new HashMap<>();
      planData.put("id", plan.getId());
      planData.put("name", plan.getName());
      planData.put("description", plan.getDescription());
      planData.put("createdAt", plan.getCreatedAt());

      // 해당 플랜의 테스트 실행들 조회
      List<Map<String, Object>> executions = getTestExecutionsWithHierarchy(plan.getId(), filter);
      planData.put("executions", executions);
      planData.put("totalExecutions", executions.size());

      // 플랜 통계 계산
      Map<String, Object> planStatistics = calculatePlanStatistics(executions);
      planData.put("statistics", planStatistics);

      testPlans.add(planData);
    }

    return testPlans;
  }

  /** 테스트 실행별 계층적 데이터 조회 */
  private List<Map<String, Object>> getTestExecutionsWithHierarchy(
      String testPlanId, TestResultFilterDto filter) {
    List<Map<String, Object>> executions = new ArrayList<>();

    // 테스트 플랜의 실행들 조회
    List<TestExecution> testExecutions = getFilteredTestExecutions(testPlanId, filter);

    for (TestExecution execution : testExecutions) {
      Map<String, Object> executionData = new HashMap<>();
      executionData.put("id", execution.getId());
      executionData.put("name", execution.getName());
      executionData.put("description", execution.getDescription());
      executionData.put("executedAt", execution.getStartDate()); // Using startDate as executedAt
      executionData.put(
          "executedBy", "System"); // Default value since executedBy field doesn't exist

      // 해당 실행의 테스트 케이스 결과들 조회 (미실행 포함)
      List<TestResultReportDto> testCases = getTestCasesWithResults(execution.getId(), filter);
      executionData.put("testCases", testCases);
      executionData.put("totalTestCases", testCases.size());

      // 실행 통계 계산
      Map<String, Object> executionStatistics = calculateExecutionStatistics(testCases);
      executionData.put("statistics", executionStatistics);

      executions.add(executionData);
    }

    return executions;
  }

  /** ICT-283: 미실행 테스트 케이스와 결과를 포함한 목록 조회 (폴더 필터 지원) */
  private List<TestResultReportDto> getCompleteTestCasesWithResults(
      String projectId, String testPlanId, String folderPath) {

    TestResultFilterDto filter = new TestResultFilterDto();
    filter.setProjectId(projectId);
    if (testPlanId != null) {
      filter.setTestPlanIds(List.of(testPlanId));
    }
    filter.setIncludeNotExecuted(true);

    List<TestResultReportDto> results =
        testResultPopulationQuery.getCompletePopulationResults(filter);

    // 폴더 경로 필터링 추가
    if (folderPath != null && !folderPath.isEmpty()) {
      results =
          results.stream()
              .filter(
                  r ->
                      r.getFolderPath() != null
                          && (r.getFolderPath().equals(folderPath)
                              || r.getFolderPath().startsWith(folderPath + "/")))
              .collect(Collectors.toList());
    }

    return results;
  }

  /** 필터 조건에 맞는 테스트 플랜들 조회 */
  private List<com.testcase.testcasemanagement.model.TestPlan> getFilteredTestPlans(
      TestResultFilterDto filter) {
    if (filter.getTestPlanIds() != null && !filter.getTestPlanIds().isEmpty()) {
      return testPlanRepository.findAllById(filter.getTestPlanIds());
    } else {
      return testPlanRepository.findByProjectId(filter.getProjectId());
    }
  }

  /** 필터 조건에 맞는 테스트 실행들 조회 */
  private List<TestExecution> getFilteredTestExecutions(
      String testPlanId, TestResultFilterDto filter) {
    if (filter.getTestExecutionIds() != null && !filter.getTestExecutionIds().isEmpty()) {
      // Use findAllById and then filter by testPlanId as a workaround
      return testExecutionRepository.findAllById(filter.getTestExecutionIds()).stream()
          .filter(execution -> testPlanId.equals(execution.getTestPlanId()))
          .toList();
    } else {
      return testExecutionRepository.findByTestPlanId(testPlanId);
    }
  }

  /** 테스트 실행의 케이스 결과들 조회 (미실행 포함) */
  private List<TestResultReportDto> getTestCasesWithResults(
      String executionId, TestResultFilterDto filter) {
    // Use a different approach since findByTestExecutionId doesn't exist
    // Find the execution and then get its results
    TestExecution execution = testExecutionRepository.findById(executionId).orElse(null);
    if (execution != null && execution.getResults() != null) {
      return execution.getResults().stream()
          .map(testResultReportDtoConverter::convertToReportDto)
          .collect(Collectors.toList());
    }
    return new ArrayList<>();
  }

  /** 계층적 통계 계산 */
  private Map<String, Object> calculateHierarchicalStatistics(List<Map<String, Object>> testPlans) {
    Map<String, Object> stats = new HashMap<>();

    int totalPlans = testPlans.size();
    int totalExecutions = 0;
    int totalTestCases = 0;
    int totalPassed = 0;
    int totalFailed = 0;
    int totalBlocked = 0;
    int totalNotRun = 0;

    for (Map<String, Object> plan : testPlans) {
      @SuppressWarnings("unchecked")
      List<Map<String, Object>> executions = (List<Map<String, Object>>) plan.get("executions");
      totalExecutions += executions.size();

      for (Map<String, Object> execution : executions) {
        @SuppressWarnings("unchecked")
        List<TestResultReportDto> testCases =
            (List<TestResultReportDto>) execution.get("testCases");
        totalTestCases += testCases.size();

        for (TestResultReportDto testCase : testCases) {
          switch (testCase.getResult() != null
              ? testCase.getResult()
              : TestResultStatus.NOT_RUN.value()) {
            case "PASS":
              totalPassed++;
              break;
            case "FAIL":
              totalFailed++;
              break;
            case "BLOCKED":
              totalBlocked++;
              break;
            default:
              totalNotRun++;
              break;
          }
        }
      }
    }

    stats.put("totalPlans", totalPlans);
    stats.put("totalExecutions", totalExecutions);
    stats.put("totalTestCases", totalTestCases);
    stats.put("totalPassed", totalPassed);
    stats.put("totalFailed", totalFailed);
    stats.put("totalBlocked", totalBlocked);
    stats.put("totalNotRun", totalNotRun);

    // 비율 계산
    if (totalTestCases > 0) {
      stats.put(
          "passRate", Math.round((double) totalPassed / totalTestCases * 100.0 * 100.0) / 100.0);
      stats.put(
          "executionRate",
          Math.round((double) (totalTestCases - totalNotRun) / totalTestCases * 100.0 * 100.0)
              / 100.0);
    } else {
      stats.put("passRate", 0.0);
      stats.put("executionRate", 0.0);
    }

    return stats;
  }

  /** 플랜 통계 계산 */
  private Map<String, Object> calculatePlanStatistics(List<Map<String, Object>> executions) {
    // 플랜별 통계 계산 로직
    return new HashMap<>();
  }

  /** 실행 통계 계산 */
  private Map<String, Object> calculateExecutionStatistics(List<TestResultReportDto> testCases) {
    Map<String, Object> stats = new HashMap<>();

    int passed = 0, failed = 0, blocked = 0, notRun = 0;

    for (TestResultReportDto testCase : testCases) {
      switch (testCase.getResult() != null
          ? testCase.getResult()
          : TestResultStatus.NOT_RUN.value()) {
        case "PASS":
          passed++;
          break;
        case "FAIL":
          failed++;
          break;
        case "BLOCKED":
          blocked++;
          break;
        default:
          notRun++;
          break;
      }
    }

    stats.put("totalCases", testCases.size());
    stats.put("passed", passed);
    stats.put("failed", failed);
    stats.put("blocked", blocked);
    stats.put("notRun", notRun);

    if (testCases.size() > 0) {
      stats.put("passRate", Math.round((double) passed / testCases.size() * 100.0 * 100.0) / 100.0);
    } else {
      stats.put("passRate", 0.0);
    }

    return stats;
  }

  // ========== Helper Methods ==========

  /** JIRA 이슈에 대한 요약 정보 생성 */
  private JiraStatusSummaryDto createJiraStatusSummary(
      String jiraKey, List<TestResult> relatedResults) {
    return jiraStatusSummaryBuilder.createJiraStatusSummary(jiraKey, relatedResults);
  }

  /** ICT-208: 테스트 결과 상세 조회 (통합 API용) */
  public Object getTestResultDetail(String resultId) {
    // ICT-469: 비어 있던 구현을 채운다. 스텝별 결과(stepResults)를 함께 싣는다
    return testResultRepository
        .findById(resultId)
        .map(testResultReportDtoConverter::convertToReportDto)
        .orElse(null);
  }
}
