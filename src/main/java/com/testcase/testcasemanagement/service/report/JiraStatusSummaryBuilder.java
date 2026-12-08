package com.testcase.testcasemanagement.service.report;

import com.testcase.testcasemanagement.dto.JiraStatusSummaryDto;
import com.testcase.testcasemanagement.model.TestExecution;
import com.testcase.testcasemanagement.model.TestResult;
import com.testcase.testcasemanagement.model.TestResultStatus;
import com.testcase.testcasemanagement.repository.TestExecutionRepository;
import com.testcase.testcasemanagement.repository.TestResultRepository;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;

/**
 * ICT-521: 테스트 결과에 연결된 Jira 이슈별로 연결 테스트 수·판정 분포·최신 실행을 모은 요약을 만든다. TestResultReportService 에서 옮겨
 * 왔다. 트랜잭션은 이 클래스를 부르는 서비스 메서드가 연다.
 */
@Slf4j
public class JiraStatusSummaryBuilder {

  private final TestExecutionRepository testExecutionRepository;
  private final TestResultRepository testResultRepository;

  public JiraStatusSummaryBuilder(
      TestExecutionRepository testExecutionRepository, TestResultRepository testResultRepository) {
    this.testExecutionRepository = testExecutionRepository;
    this.testResultRepository = testResultRepository;
  }

  /** ICT-185: JIRA 상태 통합 리스트 조회 (다중 플랜 지원) */
  public List<JiraStatusSummaryDto> getJiraStatusSummary(
      String projectId, List<String> testPlanIds, Boolean activeOnly, boolean refreshCache) {
    // JIRA 이슈가 연결된 테스트 결과들 조회
    List<TestResult> resultsWithJira;

    if (testPlanIds != null && !testPlanIds.isEmpty()) {
      List<TestExecution> executions = testExecutionRepository.findAllByTestPlanIdIn(testPlanIds);
      resultsWithJira =
          executions.stream()
              .flatMap(exec -> exec.getResults().stream())
              .filter(TestResult::hasJiraIssue)
              .collect(Collectors.toList());
    } else if (projectId != null) {
      List<TestExecution> executions = testExecutionRepository.findByProjectId(projectId);
      resultsWithJira =
          executions.stream()
              .flatMap(exec -> exec.getResults().stream())
              .filter(TestResult::hasJiraIssue)
              .collect(Collectors.toList());
    } else {
      resultsWithJira =
          testResultRepository.findAll().stream()
              .filter(TestResult::hasJiraIssue)
              .collect(Collectors.toList());
    }

    // JIRA 이슈 키별로 그룹핑하여 중복 제거
    Map<String, List<TestResult>> groupedByJiraKey =
        resultsWithJira.stream().collect(Collectors.groupingBy(TestResult::getJiraIssueKey));

    List<JiraStatusSummaryDto> summaries = new ArrayList<>();

    for (Map.Entry<String, List<TestResult>> entry : groupedByJiraKey.entrySet()) {
      String jiraKey = entry.getKey();
      List<TestResult> relatedResults = entry.getValue();

      // 각 JIRA 이슈에 대한 요약 생성
      JiraStatusSummaryDto summary = createJiraStatusSummary(jiraKey, relatedResults);

      // activeOnly 필터 적용
      if (activeOnly == null || !activeOnly || summary.isActiveIssue()) {
        summaries.add(summary);
      }
    }

    // 최근 테스트 일시 기준으로 정렬
    summaries.sort(
        (a, b) -> {
          if (a.getLatestTestDate() == null && b.getLatestTestDate() == null) return 0;
          if (a.getLatestTestDate() == null) return 1;
          if (b.getLatestTestDate() == null) return -1;
          return b.getLatestTestDate().compareTo(a.getLatestTestDate());
        });

    return summaries;
  }

  /** JIRA 이슈에 대한 요약 정보 생성 */
  public JiraStatusSummaryDto createJiraStatusSummary(
      String jiraKey, List<TestResult> relatedResults) {
    JiraStatusSummaryDto.JiraStatusSummaryDtoBuilder builder =
        JiraStatusSummaryDto.builder()
            .jiraIssueKey(jiraKey)
            .linkedTestCount((long) relatedResults.size());

    // 테스트 결과 분포 계산 — null result 는 groupingBy 키로 NPE(requireNonNull) → NOT_RUN 정규화
    Map<String, Long> testResultDistribution =
        relatedResults.stream()
            .collect(
                Collectors.groupingBy(
                    r -> r.getResult() != null ? r.getResult() : TestResultStatus.NOT_RUN.value(),
                    Collectors.counting()));
    builder.testResultDistribution(testResultDistribution);

    // 최신 테스트 정보 — null executedAt 은 비교 시 NPE → nullsFirst(가장 오래된 것으로 취급)
    TestResult latestResult =
        relatedResults.stream()
            .max(
                Comparator.comparing(
                    TestResult::getExecutedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
            .orElse(null);

    if (latestResult != null) {
      builder
          .latestTestResult(latestResult.getResult())
          .latestTestDate(latestResult.getExecutedAt())
          .latestExecutor(
              latestResult.getExecutedBy() != null
                  ? latestResult.getExecutedBy().getUsername()
                  : null)
          .syncStatus(
              latestResult.getJiraSyncStatus() != null
                  ? latestResult.getJiraSyncStatus().toString()
                  : null)
          .lastSyncAt(latestResult.getLastJiraSyncAt())
          .syncError(latestResult.getJiraSyncError())
          .jiraIssueUrl(latestResult.getJiraIssueUrl());
    }

    builder
        .currentStatus("Open") // Mock data
        .issueType("Bug") // Mock data
        .priority("Medium") // Mock data
        .summary("Mock JIRA Issue Summary"); // Mock data

    builder.createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now());

    return builder.build();
  }
}
