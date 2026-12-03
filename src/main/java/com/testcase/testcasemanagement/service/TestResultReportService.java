// src/main/java/com/testcase/testcasemanagement/service/TestResultReportService.java

package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.dto.JiraStatusSummaryDto;
import com.testcase.testcasemanagement.dto.TestResultFilterDto;
import com.testcase.testcasemanagement.dto.TestResultReportDto;
import com.testcase.testcasemanagement.dto.TestResultStatisticsDto;
import com.testcase.testcasemanagement.model.TestExecution;
import com.testcase.testcasemanagement.model.TestResult;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.repository.TestExecutionRepository;
import com.testcase.testcasemanagement.repository.TestPlanRepository;
import com.testcase.testcasemanagement.repository.TestResultRepository;
import com.testcase.testcasemanagement.service.report.DetailedReportQuery;
import com.testcase.testcasemanagement.service.report.HierarchicalReportBuilder;
import com.testcase.testcasemanagement.service.report.JiraStatusSummaryBuilder;
import com.testcase.testcasemanagement.service.report.TestResultPopulationQuery;
import com.testcase.testcasemanagement.service.report.TestResultReportDtoConverter;
import com.testcase.testcasemanagement.service.report.TestResultStatisticsCalculator;
import com.testcase.testcasemanagement.service.report.TestResultSummaryAggregator;
import java.util.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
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
  private final HierarchicalReportBuilder hierarchicalReportBuilder;
  private final DetailedReportQuery detailedReportQuery;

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
    this.hierarchicalReportBuilder =
        new HierarchicalReportBuilder(
            testExecutionRepository,
            testPlanRepository,
            testResultReportDtoConverter,
            testResultPopulationQuery);
    this.detailedReportQuery =
        new DetailedReportQuery(
            testResultRepository, testResultReportDtoConverter, testResultPopulationQuery);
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
    return detailedReportQuery.getDetailedTestResultReport(filter);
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
    return hierarchicalReportBuilder.getHierarchicalTestResultReport(filter);
  }

  /** ICT-283: 계층적 리포트 내보내기 */
  public byte[] exportHierarchicalTestResultReport(TestResultFilterDto filter) {
    return hierarchicalReportBuilder.exportHierarchicalTestResultReport(filter);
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
    return hierarchicalReportBuilder.getCompleteTestCasesList(
        projectId, testPlanId, folderPath, page, size, sortBy, sortDirection);
  }

  // ========== ICT-283: 계층적 리포트 헬퍼 메서드들 ==========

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
