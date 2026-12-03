package com.testcase.testcasemanagement.service.report;

import com.testcase.testcasemanagement.dto.TestResultStatisticsDto;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.TestResultStatus;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.repository.TestExecutionRepository;
import com.testcase.testcasemanagement.repository.TestPlanRepository;
import com.testcase.testcasemanagement.repository.TestResultRepository;
import java.time.LocalDateTime;
import java.util.*;
import lombok.extern.slf4j.Slf4j;

/**
 * ICT-521: 테스트 결과 통계(전체 판정 수, (플랜:케이스)별 최신 판정 수, 미실행 수)를 계산한다. TestResultReportService 에서 옮겨 왔다.
 */
@Slf4j
public class TestResultStatisticsCalculator {

  private final TestExecutionRepository testExecutionRepository;
  private final TestPlanRepository testPlanRepository;
  private final TestResultRepository testResultRepository;
  private final TestCaseRepository testCaseRepository;

  public TestResultStatisticsCalculator(
      TestExecutionRepository testExecutionRepository,
      TestPlanRepository testPlanRepository,
      TestResultRepository testResultRepository,
      TestCaseRepository testCaseRepository) {
    this.testExecutionRepository = testExecutionRepository;
    this.testPlanRepository = testPlanRepository;
    this.testResultRepository = testResultRepository;
    this.testCaseRepository = testCaseRepository;
  }

  /** ICT-185: 테스트 결과 통계 조회 */
  @org.springframework.transaction.annotation.Transactional(readOnly = true)
  /** 통계 집계에서 (플랜:케이스)별로 붙들고 있는 최신 판정. 엔티티 대신 이 두 값만 남긴다. */
  private record LatestResult(String result, LocalDateTime executedAt) {}

  public TestResultStatisticsDto getTestResultStatistics(
      String projectId, List<String> testPlanIds, String testExecutionId) {
    TestResultStatisticsDto.TestResultStatisticsDtoBuilder builder =
        TestResultStatisticsDto.builder();

    // 필터 조건에 따른 결과 조회.
    // 엔티티가 아니라 집계에 쓰는 일곱 컬럼만 읽는다 — 결과가 수만 건이면 태그·첨부까지 딸려와 통계가 1초를 넘겼다.
    List<Object[]> statsRows;

    if (testExecutionId != null) {
      // 특정 테스트 실행 기준
      statsRows = testResultRepository.findStatsRowsByExecutionId(testExecutionId);
      builder.filterType("TEST_EXECUTION").filterId(testExecutionId);
    } else if (testPlanIds != null && !testPlanIds.isEmpty()) {
      // 테스트 플랜 기준 (다중 지원)
      statsRows = testResultRepository.findStatsRowsByTestPlanIds(testPlanIds);
      builder.filterType("TEST_PLAN").filterId(String.join(",", testPlanIds));
    } else if (projectId != null) {
      // 프로젝트 기준
      statsRows = testResultRepository.findStatsRowsByProjectId(projectId);
      builder.filterType("PROJECT").filterId(projectId);
    } else {
      // 전체
      statsRows = testResultRepository.findStatsRowsAll();
      builder.filterType("ALL").filterId("all");
    }

    // 통계 계산
    TestResultStatisticsDto statistics = builder.build();
    statistics.initializeCounts();

    Map<String, Long> jiraStatusDistribution = new HashMap<>();
    Map<String, Long> executorDistribution = new HashMap<>();

    // ICT-247/283/ICT-418/REPRODUCTION: 통계 정확도를 위해 전체 테스트 케이스 모집단 식별
    // planId + ":" + caseId 형식의 키를 사용하여 플랜별 독립적인 항목으로 관리
    Set<String> targetPlanCaseKeys = new HashSet<>();
    if (testExecutionId != null) {
      // 특정 실행이 지정된 경우 해당 실행의 플랜 케이스들을 모집단으로 설정
      testExecutionRepository
          .findById(testExecutionId)
          .ifPresent(
              exec -> {
                if (exec.getTestPlanId() != null) {
                  testPlanRepository
                      .findById(exec.getTestPlanId())
                      .ifPresent(
                          plan -> {
                            if (plan.getTestCaseIds() != null && !plan.getTestCaseIds().isEmpty()) {
                              List<TestCase> existingCases =
                                  testCaseRepository.findAllById(plan.getTestCaseIds());
                              for (TestCase tc : existingCases) {
                                // ICT-FOLDER-STATS: folder 타입 제외
                                if (tc.getType() == null
                                    || !"folder".equalsIgnoreCase(tc.getType())) {
                                  targetPlanCaseKeys.add(plan.getId() + ":" + tc.getId());
                                }
                              }
                            }
                          });
                }
              });
    } else if (testPlanIds != null && !testPlanIds.isEmpty()) {
      List<com.testcase.testcasemanagement.model.TestPlan> plans =
          testPlanRepository.findAllById(testPlanIds);
      for (com.testcase.testcasemanagement.model.TestPlan plan : plans) {
        if (plan.getTestCaseIds() != null && !plan.getTestCaseIds().isEmpty()) {
          // ICT-FOLDER-STATS: 실제 존재하는 케이스만 모집단에 포함하여 통계 불일치 해결
          List<TestCase> existingCases = testCaseRepository.findAllById(plan.getTestCaseIds());
          for (TestCase tc : existingCases) {
            // ICT-FOLDER-STATS: folder 타입 제외
            if (tc.getType() == null || !"folder".equalsIgnoreCase(tc.getType())) {
              targetPlanCaseKeys.add(plan.getId() + ":" + tc.getId());
            }
          }
        }
      }
    } else if (projectId != null) {
      // ICT-FOLDER-STATS: folder가 아닌 모든 항목(testcase, manual, automated 등)을 포함하여 일관성 유지
      testCaseRepository.findByProjectId(projectId).stream()
          .filter(tc -> tc.getType() == null || !"folder".equalsIgnoreCase(tc.getType()))
          .forEach(tc -> targetPlanCaseKeys.add("PROJ:" + tc.getId()));
    }

    // ICT-247/283: 플랜별 테스트케이스 최신 결과를 추적하기 위한 맵
    // 키 형식: planId + ":" + caseId (프로젝트 기준일 경우 "PROJ:" + caseId)
    // 값은 (판정, 수행시각) 두 개만 쓰므로 엔티티를 들고 있지 않는다
    Map<String, LatestResult> latestPlanCaseResultsMap = new HashMap<>();
    Set<String> jiraLinkedCaseKeys = new HashSet<>(); // ICT-JIRA-LINK: Jira 연동 케이스 추적용

    for (Object[] row : statsRows) {
      String rowCaseId = (String) row[0];
      LocalDateTime rowExecutedAt = (LocalDateTime) row[1];
      String rowResult = (String) row[2];
      String rowPlanId = (String) row[3];
      String rowJiraKey = (String) row[4];
      Object rowSyncStatus = row[5];
      String rowExecutor = (String) row[6];
      boolean rowHasJira = rowJiraKey != null && !rowJiraKey.trim().isEmpty();

      // 1. 전체 수행 이력 통계 (기본 카운트 증가)
      statistics.setTotalTests(statistics.getTotalTests() + 1);

      // null result 는 switch 에서 NPE → 정본 NOT_RUN 으로 정규화
      switch (rowResult != null ? rowResult : TestResultStatus.NOT_RUN.value()) {
        case "PASS":
          statistics.setPassCount(statistics.getPassCount() + 1);
          break;
        case "FAIL":
          statistics.setFailCount(statistics.getFailCount() + 1);
          break;
        case "NOT_RUN":
          statistics.setNotRunCount(statistics.getNotRunCount() + 1);
          break;
        case "BLOCKED":
          statistics.setBlockedCount(statistics.getBlockedCount() + 1);
          break;
        case "SKIPPED":
          statistics.setSkippedCount(statistics.getSkippedCount() + 1);
          break;
      }

      // 2. 최신 결과 추적
      if (rowCaseId != null) {
        String planId = rowPlanId != null ? rowPlanId : "PROJ";
        String key = planId + ":" + rowCaseId;

        LatestResult existing = latestPlanCaseResultsMap.get(key);
        if (existing == null
            || (rowExecutedAt != null
                && (existing.executedAt() == null
                    || rowExecutedAt.isAfter(existing.executedAt())))) {
          latestPlanCaseResultsMap.put(key, new LatestResult(rowResult, rowExecutedAt));
        }

        // ICT-JIRA-LINK: 해당 케이스가 한 번이라도 JIRA와 연결된 적이 있는지 추적
        if (rowHasJira) {
          jiraLinkedCaseKeys.add(key);
        }
      }

      // JIRA 관련 통계
      if (rowHasJira) {
        statistics.setJiraLinkedCount(statistics.getJiraLinkedCount() + 1);
        if (rowSyncStatus != null && "SYNCED".equals(rowSyncStatus.toString())) {
          statistics.setJiraSyncedCount(statistics.getJiraSyncedCount() + 1);
        }
      }

      // 실행자별 분포
      if (rowExecutor != null) {
        executorDistribution.put(
            rowExecutor, executorDistribution.getOrDefault(rowExecutor, 0L) + 1);
      }
    }

    // 3. 최신 결과 요약 통계 계산
    if (!targetPlanCaseKeys.isEmpty()) {
      statistics.setTotalCaseCount((long) targetPlanCaseKeys.size());

      // 결과가 있는 플랜:케이스 조합의 상태 합산
      for (Map.Entry<String, LatestResult> entry : latestPlanCaseResultsMap.entrySet()) {
        if (targetPlanCaseKeys.contains(entry.getKey())) {
          updateLatestStatusCount(statistics, entry.getValue().result());
        }
      }

      // 결과가 아예 없는 조합들은 NOT_RUN으로 간주
      long executedInPopulationCount =
          latestPlanCaseResultsMap.keySet().stream().filter(targetPlanCaseKeys::contains).count();
      long unexecutedCaseCount = targetPlanCaseKeys.size() - executedInPopulationCount;
      if (unexecutedCaseCount > 0) {
        statistics.setLatestNotRunCount(statistics.getLatestNotRunCount() + unexecutedCaseCount);
      }

      // ICT-JIRA-LINK: 모집단 내에서 JIRA와 연동된 케이스 수 계산
      long jiraLinkedCaseCount =
          jiraLinkedCaseKeys.stream().filter(targetPlanCaseKeys::contains).count();
      statistics.setLatestJiraLinkedCount(jiraLinkedCaseCount);
    } else {
      // 필터가 없어 모집단을 알 수 없는 경우 결과가 있는 조합들만 기준
      statistics.setTotalCaseCount((long) latestPlanCaseResultsMap.size());
      for (LatestResult latest : latestPlanCaseResultsMap.values()) {
        updateLatestStatusCount(statistics, latest.result());
      }

      // ICT-JIRA-LINK: 결과가 있는 것들 중 JIRA와 연동된 케이스 수
      statistics.setLatestJiraLinkedCount((long) jiraLinkedCaseKeys.size());
    }

    statistics.setJiraStatusDistribution(jiraStatusDistribution);
    statistics.setExecutorDistribution(executorDistribution);

    // 비율 계산
    statistics.calculateRates();

    return statistics;
  }

  private void updateLatestStatusCount(TestResultStatisticsDto statistics, String result) {
    if (result == null) {
      statistics.setLatestNotRunCount(statistics.getLatestNotRunCount() + 1);
      return;
    }
    switch (result) {
      case "PASS":
        statistics.setLatestPassCount(statistics.getLatestPassCount() + 1);
        break;
      case "FAIL":
        statistics.setLatestFailCount(statistics.getLatestFailCount() + 1);
        break;
      case "NOT_RUN":
        statistics.setLatestNotRunCount(statistics.getLatestNotRunCount() + 1);
        break;
      case "BLOCKED":
        statistics.setLatestBlockedCount(statistics.getLatestBlockedCount() + 1);
        break;
    }
  }
}
