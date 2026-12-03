package com.testcase.testcasemanagement.service.report;

import com.testcase.testcasemanagement.dto.TestResultFilterDto;
import com.testcase.testcasemanagement.dto.TestResultReportDto;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.TestExecution;
import com.testcase.testcasemanagement.model.TestResult;
import com.testcase.testcasemanagement.model.TestResultStatus;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.repository.TestExecutionRepository;
import com.testcase.testcasemanagement.repository.TestPlanRepository;
import com.testcase.testcasemanagement.repository.TestResultRepository;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;

/**
 * ICT-521: 미실행 케이스까지 포함한 리포트 모집단을 만든다. 대상 (플랜:케이스) 키를 정하고, 키마다 최신 결과와 최신 Jira 연결 결과, 수행 횟수를 골라 DTO
 * 로 바꾼다. TestResultReportService 에서 옮겨 왔다.
 */
@Slf4j
public class TestResultPopulationQuery {

  private final TestExecutionRepository testExecutionRepository;
  private final TestPlanRepository testPlanRepository;
  private final TestResultRepository testResultRepository;
  private final TestCaseRepository testCaseRepository;
  private final TestResultReportDtoConverter testResultReportDtoConverter;

  public TestResultPopulationQuery(
      TestExecutionRepository testExecutionRepository,
      TestPlanRepository testPlanRepository,
      TestResultRepository testResultRepository,
      TestCaseRepository testCaseRepository,
      TestResultReportDtoConverter testResultReportDtoConverter) {
    this.testExecutionRepository = testExecutionRepository;
    this.testPlanRepository = testPlanRepository;
    this.testResultRepository = testResultRepository;
    this.testCaseRepository = testCaseRepository;
    this.testResultReportDtoConverter = testResultReportDtoConverter;
  }

  /**
   * 필터 조건에 기반한 전체 테스트케이스 인구(Population) 및 최신 결과 조회 ICT-283: 미실행 케이스를 포함하여 리포트를 생성하기 위한 핵심 로직 다중 플랜
   * 지원: 동일 케이스가 여러 플랜에 속할 경우 각각 독립적인 항목으로 관리
   */
  public List<TestResultReportDto> getCompletePopulationResults(TestResultFilterDto filter) {
    String projectId = filter.getProjectId();
    List<String> testPlanIds = filter.getTestPlanIds();
    List<String> testExecutionIds = filter.getTestExecutionIds();

    // 1. 대상 (플랜:케이스) 키 목록 확정 (인구 조사)
    // 키 형식: planId + ":" + caseId
    Set<String> targetPlanCaseKeys = new LinkedHashSet<>(); // 순서 유지를 위해 LinkedHashSet 사용
    Map<String, TestCase> testCaseMap = new HashMap<>();

    if (testExecutionIds != null && !testExecutionIds.isEmpty()) {
      // 특정 실행들에 포함된 케이스들
      List<TestExecution> executions = testExecutionRepository.findAllById(testExecutionIds);
      for (TestExecution exec : executions) {
        if (exec.getTestPlanId() != null) {
          testPlanRepository
              .findById(exec.getTestPlanId())
              .ifPresent(
                  plan -> {
                    if (plan.getTestCaseIds() != null) {
                      List<TestCase> existingCases =
                          testCaseRepository.findAllById(plan.getTestCaseIds());
                      for (TestCase tc : existingCases) {
                        // ICT-FOLDER-STATS: folder 타입 제외
                        if (tc.getType() == null || !"folder".equalsIgnoreCase(tc.getType())) {
                          targetPlanCaseKeys.add(plan.getId() + ":" + tc.getId());
                        }
                      }
                    }
                  });
        }
      }
    } else if (testPlanIds != null && !testPlanIds.isEmpty()) {
      // 특정 플랜들에 포함된 케이스들
      List<com.testcase.testcasemanagement.model.TestPlan> plans =
          testPlanRepository.findAllById(testPlanIds);
      for (com.testcase.testcasemanagement.model.TestPlan plan : plans) {
        if (plan.getTestCaseIds() != null) {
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
      // 프로젝트 전체 케이스
      List<TestCase> cases = testCaseRepository.findByProjectId(projectId);
      for (TestCase tc : cases) {
        // ICT-FOLDER-STATS: folder가 아닌 모든 항목(testcase, manual, automated 등)을 포함
        if (tc.getType() == null || !"folder".equalsIgnoreCase(tc.getType())) {
          targetPlanCaseKeys.add("PROJ:" + tc.getId());
          testCaseMap.put(tc.getId(), tc);
        }
      }
    }

    // TestCase 정보 로드 (상세 정보를 위해)
    Set<String> allCaseIds =
        targetPlanCaseKeys.stream().map(key -> key.split(":")[1]).collect(Collectors.toSet());

    if (!allCaseIds.isEmpty()) {
      List<TestCase> cases = testCaseRepository.findAllById(allCaseIds);
      for (TestCase tc : cases) {
        // ICT-FOLDER-STATS: folder가 아닌 모든 항목을 포함
        if (tc.getType() == null || !"folder".equalsIgnoreCase(tc.getType())) {
          testCaseMap.put(tc.getId(), tc);
        }
      }
    }

    // 2. 결과를 경량 행으로 훑어 (플랜:케이스)별 승자를 가린다.
    //    엔티티로 받으면 결과 한 건마다 태그·첨부·실행자가 딸려와 결과 수만 명이면 리포트가 수 초 걸린다.
    //    행: [0] 결과 ID · [1] 케이스 ID · [2] 수행시각 · [3] 플랜 ID · [4] 실행 ID · [5] JIRA 키
    List<Object[]> populationRows =
        projectId != null
            ? testResultRepository.findPopulationRowsByProject(projectId)
            : List.of(); // 프로젝트가 없으면 집계할 결과도 없다(기존 동작과 같음)

    Map<String, String> latestResultIdByPlanCase = new HashMap<>();
    Map<String, LocalDateTime> latestExecutedAtByPlanCase = new HashMap<>();
    Map<String, Integer> executionCountByPlanCase = new HashMap<>();
    // ICT-JIRA-LATEST: 과거 이력의 JIRA 정보 추적용
    Map<String, String> latestJiraResultIdByPlanCase = new HashMap<>();
    Map<String, LocalDateTime> latestJiraExecutedAtByPlanCase = new HashMap<>();

    boolean planFiltered = testPlanIds != null && !testPlanIds.isEmpty();
    boolean executionFiltered = testExecutionIds != null && !testExecutionIds.isEmpty();

    for (Object[] row : populationRows) {
      String tcId = (String) row[1];
      if (tcId == null) continue;

      String resultId = (String) row[0];
      LocalDateTime executedAt = (LocalDateTime) row[2];
      String resultPlanId = row[3] != null ? (String) row[3] : "PROJ";
      String executionId = (String) row[4];
      String jiraIssueKey = (String) row[5];

      // 플랜·실행 필터가 있으면 그 플랜의 결과만, 프로젝트 전체 보기면 'PROJ:케이스' 로 모아 센다
      String key = (planFiltered || executionFiltered) ? resultPlanId + ":" + tcId : "PROJ:" + tcId;
      if (!targetPlanCaseKeys.contains(key)) continue;

      // 실행 필터 적용
      if (executionFiltered && (executionId == null || !testExecutionIds.contains(executionId))) {
        continue;
      }

      // 수행 횟수 증가
      executionCountByPlanCase.merge(key, 1, Integer::sum);

      // 가장 최신 결과 하나만 유지 (executedAt 기준)
      LocalDateTime latestAt = latestExecutedAtByPlanCase.get(key);
      if (!latestResultIdByPlanCase.containsKey(key)
          || (executedAt != null && (latestAt == null || executedAt.isAfter(latestAt)))) {
        latestResultIdByPlanCase.put(key, resultId);
        latestExecutedAtByPlanCase.put(key, executedAt);
      }

      // JIRA 정보 추적: 현재 결과에 JIRA 정보가 있다면 최신 정보로 갱신
      if (jiraIssueKey != null && !jiraIssueKey.trim().isEmpty()) {
        LocalDateTime latestJiraAt = latestJiraExecutedAtByPlanCase.get(key);
        if (!latestJiraResultIdByPlanCase.containsKey(key)
            || (executedAt != null && (latestJiraAt == null || executedAt.isAfter(latestJiraAt)))) {
          latestJiraResultIdByPlanCase.put(key, resultId);
          latestJiraExecutedAtByPlanCase.put(key, executedAt);
        }
      }
    }

    // 승자로 뽑힌 행만 엔티티로 읽는다 — 전체 결과가 아니라 (플랜:케이스) 개수만큼
    Set<String> winnerIds = new LinkedHashSet<>(latestResultIdByPlanCase.values());
    winnerIds.addAll(latestJiraResultIdByPlanCase.values());
    Map<String, TestResult> resultById = loadResultsByIds(winnerIds);

    // 행마다 findById 하지 않도록 폴더 경로용 케이스(폴더 포함)와 플랜 이름을 미리 적재
    Map<String, TestCase> caseLookup = new HashMap<>();
    if (projectId != null) {
      for (TestCase tc : testCaseRepository.findByProjectId(projectId)) {
        caseLookup.put(tc.getId(), tc);
      }
    }
    testCaseMap.forEach(caseLookup::putIfAbsent);
    // 플랜 이름은 대상 키의 플랜과 승자 결과가 속한 플랜을 함께 본다.
    // 프로젝트 전체 보기의 키는 'PROJ:케이스' 라서 키만 보면 플랜 이름이 비어 버린다.
    Set<String> planIdsToName = new LinkedHashSet<>(planIdsOf(targetPlanCaseKeys));
    for (TestResult winner : resultById.values()) {
      if (winner.getTestExecution() != null && winner.getTestExecution().getTestPlanId() != null) {
        planIdsToName.add(winner.getTestExecution().getTestPlanId());
      }
    }
    Map<String, String> planNameById = loadPlanNames(planIdsToName);
    Map<String, String> folderPathCache = new HashMap<>();

    // 3. (플랜:케이스) 목록을 순회하며 DTO 생성
    List<TestResultReportDto> reportDtos = new ArrayList<>();
    for (String key : targetPlanCaseKeys) {
      String[] parts = key.split(":");
      String planId = parts[0];
      String tcId = parts[1];

      TestCase tc = testCaseMap.get(tcId);
      if (tc == null) continue;

      TestResult tr = resultById.get(latestResultIdByPlanCase.get(key));
      // ICT-JIRA-LATEST: 과거 이력이더라도 가장 최신 JIRA 정보 사용
      TestResult jiraTr = resultById.get(latestJiraResultIdByPlanCase.get(key));
      Integer execCount = executionCountByPlanCase.getOrDefault(key, 0);

      TestResultReportDto dto;
      if (tr != null) {
        dto =
            testResultReportDtoConverter.convertToReportDtoWithCache(
                tr, caseLookup, planNameById, folderPathCache);

        // ICT-JIRA-LATEST: 최신 결과에 JIRA 정보가 없으나 과거 이력에 있는 경우 JIRA 정보 합성
        if (!tr.hasJiraIssue() && jiraTr != null) {
          dto.setJiraIssueKey(jiraTr.getJiraIssueKey());
          dto.setJiraIssueUrl(jiraTr.getJiraIssueUrl());
          dto.setJiraStatus(jiraTr.getJiraStatus());
          dto.setJiraSyncStatus(
              jiraTr.getJiraSyncStatus() != null ? jiraTr.getJiraSyncStatus().toString() : null);
        }

        dto.setExecutionCount(execCount); // 집계된 수행 횟수 설정
      } else {
        dto = new TestResultReportDto();
        dto.setTestCaseId(tc.getId());
        dto.setTestCaseName(tc.getName());
        dto.setFolderPath(
            testResultReportDtoConverter.buildFolderPathFromCache(tc, caseLookup, folderPathCache));
        dto.setResult(TestResultStatus.NOT_RUN.value());

        // ICT-JIRA-LATEST: 결과가 없더라도(미실행) 과거 이력에 JIRA가 있으면 표시
        if (jiraTr != null) {
          dto.setJiraIssueKey(jiraTr.getJiraIssueKey());
          dto.setJiraIssueUrl(jiraTr.getJiraIssueUrl());
          dto.setJiraStatus(jiraTr.getJiraStatus());
          dto.setJiraSyncStatus(
              jiraTr.getJiraSyncStatus() != null ? jiraTr.getJiraSyncStatus().toString() : null);
        }

        dto.setPriority(tc.getPriority());
        dto.setCategory(tc.getType());
        dto.setExecutionCount(0); // 미실행 시 0
        TestResultReportDtoConverter.applyTestCaseDetails(dto, tc);

        // 플랜 정보 추가 (미실행 케이스라도 플랜 필터가 있으면 플랜 정보를 명시)
        if (!"PROJ".equals(planId) && planNameById.containsKey(planId)) {
          dto.setTestPlanId(planId);
          dto.setTestPlanName(planNameById.get(planId));
        }
      }
      reportDtos.add(dto);
    }

    return reportDtos;
  }

  /** 결과 ID 목록을 엔티티로 읽어 ID 로 찾을 수 있게 담는다. IN 절이 지나치게 길어지지 않게 1000개씩 끊는다(드라이버·DB 한계 회피). */
  private Map<String, TestResult> loadResultsByIds(Collection<String> ids) {
    Map<String, TestResult> byId = new HashMap<>();
    if (ids == null || ids.isEmpty()) return byId;

    List<String> pending = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
    for (int from = 0; from < pending.size(); from += 1000) {
      List<String> chunk = pending.subList(from, Math.min(from + 1000, pending.size()));
      for (TestResult tr : testResultRepository.findByIdsWithFetch(chunk)) {
        byId.put(tr.getId(), tr);
      }
    }
    return byId;
  }

  /** (플랜:케이스) 키에서 플랜 ID 만 뽑는다 ('PROJ' 는 플랜이 아니라 프로젝트 전체 보기 표식). */
  private Set<String> planIdsOf(Collection<String> planCaseKeys) {
    Set<String> planIds = new LinkedHashSet<>();
    for (String key : planCaseKeys) {
      String planId = key.substring(0, key.indexOf(':'));
      if (!"PROJ".equals(planId)) planIds.add(planId);
    }
    return planIds;
  }

  /** 플랜 이름을 한 번에 읽는다. 행마다 findById 하면 케이스 수만큼 쿼리가 나간다. */
  private Map<String, String> loadPlanNames(Collection<String> planIds) {
    if (planIds == null || planIds.isEmpty()) return Map.of();

    Map<String, String> names = new HashMap<>();
    for (com.testcase.testcasemanagement.model.TestPlan plan :
        testPlanRepository.findAllById(planIds)) {
      names.put(plan.getId(), plan.getName());
    }
    return names;
  }
}
