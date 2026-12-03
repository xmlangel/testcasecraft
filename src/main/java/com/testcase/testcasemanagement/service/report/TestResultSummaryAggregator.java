package com.testcase.testcasemanagement.service.report;

import com.testcase.testcasemanagement.model.TestExecution;
import com.testcase.testcasemanagement.model.TestResult;
import com.testcase.testcasemanagement.model.TestResultStatus;
import com.testcase.testcasemanagement.repository.TestExecutionRepository;
import java.util.*;
import lombok.extern.slf4j.Slf4j;

/** ICT-521: 프로젝트·테스트플랜 단위로 실행 결과를 판정별로 세고, 실행자별로도 나눠 센다. TestResultReportService 에서 옮겨 왔다. */
@Slf4j
public class TestResultSummaryAggregator {

  private final TestExecutionRepository testExecutionRepository;

  public TestResultSummaryAggregator(TestExecutionRepository testExecutionRepository) {
    this.testExecutionRepository = testExecutionRepository;
  }

  // 1. 프로젝트별 테스트 결과
  public Map<String, Object> getTestResultsByProject(String projectId) {
    List<TestExecution> executions = testExecutionRepository.findByProjectId(projectId);
    return aggregateTestResults(executions);
  }

  // 2. 프로젝트별 담당자 테스트 결과
  public List<Map<String, Object>> getTestResultsByProjectAndAssignee(String projectId) {
    List<TestExecution> executions = testExecutionRepository.findByProjectId(projectId);
    return aggregateTestResultsByAssignee(executions);
  }

  // 3. 테스트플랜별 테스트 결과
  public Map<String, Object> getTestResultsByTestPlan(String testPlanId) {
    List<TestExecution> executions = testExecutionRepository.findByTestPlanId(testPlanId);
    return aggregateTestResults(executions);
  }

  // 4. 테스트플랜별 담당자 테스트 결과
  public List<Map<String, Object>> getTestResultsByTestPlanAndAssignee(String testPlanId) {
    List<TestExecution> executions = testExecutionRepository.findByTestPlanId(testPlanId);
    return aggregateTestResultsByAssignee(executions);
  }

  // Helper: 전체 결과 집계
  private Map<String, Object> aggregateTestResults(List<TestExecution> executions) {
    Map<String, Integer> statusCount = new HashMap<>();
    statusCount.put(TestResultStatus.PASS.value(), 0);
    statusCount.put(TestResultStatus.FAIL.value(), 0);
    statusCount.put(TestResultStatus.BLOCKED.value(), 0);
    statusCount.put(TestResultStatus.SKIPPED.value(), 0);
    // 저장 정본은 "NOT_RUN"(언더스코어) — "NOTRUN" init 키는 저장값과 불일치해 고아 버킷이었다.
    statusCount.put(TestResultStatus.NOT_RUN.value(), 0);

    for (TestExecution execution : executions) {
      for (TestResult result : execution.getResults()) {
        // null result 는 null 맵 키를 만들어 소비 측 오류를 유발 — NOT_RUN 으로 정규화
        String status =
            result.getResult() != null ? result.getResult() : TestResultStatus.NOT_RUN.value();
        statusCount.put(status, statusCount.getOrDefault(status, 0) + 1);
      }
    }
    Map<String, Object> result = new HashMap<>();
    result.put("totalCases", statusCount.values().stream().mapToInt(Integer::intValue).sum());
    result.put("statusCount", statusCount);
    return result;
  }

  // Helper: 담당자별 결과 집계 (Assignee 정보가 TestResult에 있다고 가정)
  public List<Map<String, Object>> aggregateTestResultsByAssignee(List<TestExecution> executions) {
    Map<String, Map<String, Integer>> assigneeMap = new HashMap<>();
    for (TestExecution execution : executions) {
      for (TestResult result : execution.getResults()) {
        String assignee =
            result.getExecutedBy() != null
                ? String.valueOf(result.getExecutedBy())
                : "<not assigned>";
        assigneeMap.putIfAbsent(assignee, new HashMap<>());
        Map<String, Integer> statusCount = assigneeMap.get(assignee);
        // null result 는 null 맵 키 버킷을 만들어 소비 측 혼선 → NOT_RUN 으로 정규화
        String status =
            result.getResult() != null ? result.getResult() : TestResultStatus.NOT_RUN.value();
        statusCount.put(status, statusCount.getOrDefault(status, 0) + 1);
      }
    }
    List<Map<String, Object>> list = new ArrayList<>();
    for (Map.Entry<String, Map<String, Integer>> entry : assigneeMap.entrySet()) {
      Map<String, Object> map = new HashMap<>();
      map.put("assignee", entry.getKey());
      map.putAll(entry.getValue());
      list.add(map);
    }
    return list;
  }
}
