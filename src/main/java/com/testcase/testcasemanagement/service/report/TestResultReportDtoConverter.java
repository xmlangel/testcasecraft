package com.testcase.testcasemanagement.service.report;

import com.testcase.testcasemanagement.dto.TestResultReportDto;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.TestResult;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.repository.TestPlanRepository;
import java.util.*;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;

/**
 * ICT-521: 테스트 결과 엔티티를 리포트 DTO 로 바꾼다. 케이스 이름·폴더 경로·플랜 이름·스텝 결과·케이스 상세를 채운다. TestResultReportService
 * 에서 옮겨 왔다.
 *
 * <p>목록 변환은 케이스·플랜을 한 번에 읽고 폴더 경로를 캐시해 DB 왕복을 줄인다. 단건 변환은 행마다 저장소를 읽는다.
 */
@Slf4j
public class TestResultReportDtoConverter {

  private final TestCaseRepository testCaseRepository;
  private final TestPlanRepository testPlanRepository;

  public TestResultReportDtoConverter(
      TestCaseRepository testCaseRepository, TestPlanRepository testPlanRepository) {
    this.testCaseRepository = testCaseRepository;
    this.testPlanRepository = testPlanRepository;
  }

  /**
   * 배치로 TestResult 목록을 TestResultReportDto 목록으로 변환 (N+1 방지) testCase, testPlan을 한 번에 로딩하고 폴더 경로를
   * 캐싱하여 DB 왕복을 최소화
   */
  public List<TestResultReportDto> batchConvertToReportDtos(List<TestResult> results) {
    if (results.isEmpty()) return new ArrayList<>();

    // 1. 고유 testCaseId 수집
    Set<String> testCaseIds =
        results.stream()
            .map(TestResult::getTestCaseId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());

    // 2. testCase 계층 전체 배치 로딩 (폴더 경로 재귀에 필요한 조상 포함)
    Map<String, TestCase> testCaseMap = new HashMap<>();
    Set<String> toLoad = new HashSet<>(testCaseIds);
    while (!toLoad.isEmpty()) {
      List<TestCase> loaded = testCaseRepository.findAllById(toLoad);
      toLoad = new HashSet<>();
      for (TestCase tc : loaded) {
        testCaseMap.put(tc.getId(), tc);
        if (tc.getParentId() != null && !testCaseMap.containsKey(tc.getParentId())) {
          toLoad.add(tc.getParentId());
        }
      }
    }

    // 3. 고유 testPlanId 배치 로딩
    Set<String> testPlanIds =
        results.stream()
            .filter(r -> r.getTestExecution() != null)
            .map(r -> r.getTestExecution().getTestPlanId())
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    Map<String, String> testPlanNameMap =
        testPlanRepository.findAllById(testPlanIds).stream()
            .collect(
                Collectors.toMap(
                    com.testcase.testcasemanagement.model.TestPlan::getId,
                    com.testcase.testcasemanagement.model.TestPlan::getName));

    // 4. 폴더 경로 캐시
    Map<String, String> folderPathCache = new HashMap<>();

    return results.stream()
        .map(r -> convertToReportDtoWithCache(r, testCaseMap, testPlanNameMap, folderPathCache))
        .collect(Collectors.toList());
  }

  /** 캐시를 활용한 단건 변환 */
  public TestResultReportDto convertToReportDtoWithCache(
      TestResult result,
      Map<String, TestCase> testCaseMap,
      Map<String, String> testPlanNameMap,
      Map<String, String> folderPathCache) {

    TestCase testCase =
        result.getTestCaseId() != null ? testCaseMap.get(result.getTestCaseId()) : null;
    String testCaseName = testCase != null ? testCase.getName() : "알 수 없는 테스트케이스";
    String folderPath =
        testCase != null ? buildFolderPathFromCache(testCase, testCaseMap, folderPathCache) : "루트";

    String testPlanId =
        result.getTestExecution() != null ? result.getTestExecution().getTestPlanId() : null;
    String testPlanName = testPlanId != null ? testPlanNameMap.get(testPlanId) : null;

    TestResultReportDto dto =
        TestResultReportDto.builder()
            .testCaseId(result.getTestCaseId())
            .testCaseName(testCaseName)
            .folderPath(folderPath)
            .testPlanName(testPlanName)
            .result(result.getResult())
            .executedAt(result.getExecutedAt())
            .executedBy(result.getExecutedBy() != null ? result.getExecutedBy().getId() : null)
            .executorName(
                result.getExecutedBy() != null ? result.getExecutedBy().getUsername() : null)
            .notes(result.getNotes())
            .tags(ReportListOps.toSortedTagList(result.getTags())) // ICT-427
            .jiraIssueKey(result.getJiraIssueKey())
            .jiraIssueUrl(result.getJiraIssueUrl())
            .jiraStatus(result.getJiraStatus())
            .jiraSyncStatus(
                result.getJiraSyncStatus() != null ? result.getJiraSyncStatus().toString() : null)
            .testExecutionId(
                result.getTestExecution() != null ? result.getTestExecution().getId() : null)
            .testExecutionName(
                result.getTestExecution() != null ? result.getTestExecution().getName() : null)
            .testPlanId(testPlanId)
            .preCondition(testCase != null ? testCase.getPreCondition() : null)
            .expectedResults(testCase != null ? testCase.getExpectedResults() : null)
            .steps(testCase != null ? testCase.getSteps() : null)
            .stepResults(toStepResultDtos(result)) // ICT-469
            .attachmentCount(result.getActiveAttachmentCount())
            .build();
    applyTestCaseDetails(dto, testCase);
    return dto;
  }

  /** ICT-472: 서버 내보내기 열(Display ID·설명·사후 조건·자동화·실행 타입·기법·연결 문서)용 케이스 정보 */
  public static void applyTestCaseDetails(TestResultReportDto dto, TestCase testCase) {
    if (testCase == null) return;
    dto.setDisplayId(testCase.getDisplayId());
    dto.setDescription(testCase.getDescription());
    dto.setPostCondition(testCase.getPostCondition());
    dto.setIsAutomated(testCase.getIsAutomated());
    dto.setExecutionType(testCase.getExecutionType());
    dto.setTestTechnique(testCase.getTestTechnique());
    dto.setLinkedDocumentIds(
        testCase.getLinkedDocumentIds() != null
            ? new ArrayList<>(testCase.getLinkedDocumentIds())
            : null);
  }

  /** 폴더 경로 캐시를 사용한 재귀 경로 생성 (DB 왕복 없음) */
  public String buildFolderPathFromCache(
      TestCase testCase, Map<String, TestCase> allCases, Map<String, String> cache) {
    String cached = cache.get(testCase.getId());
    if (cached != null) return cached;

    if (testCase.getParentId() == null) {
      cache.put(testCase.getId(), "루트");
      return "루트";
    }
    TestCase parent = allCases.get(testCase.getParentId());
    if (parent == null) {
      cache.put(testCase.getId(), "루트");
      return "루트";
    }
    String parentPath = buildFolderPathFromCache(parent, allCases, cache);
    String path = "루트".equals(parentPath) ? parent.getName() : parentPath + "/" + parent.getName();
    cache.put(testCase.getId(), path);
    return path;
  }

  /** TestResult를 TestResultReportDto로 변환 */
  public TestResultReportDto convertToReportDto(TestResult result) {
    // 테스트 케이스 정보 조회
    TestCase testCase = null;
    String testCaseName = null;
    String folderPath = null;

    if (result.getTestCaseId() != null) {
      Optional<TestCase> testCaseOpt = testCaseRepository.findById(result.getTestCaseId());
      if (testCaseOpt.isPresent()) {
        testCase = testCaseOpt.get();
        testCaseName = testCase.getName();

        // 폴더 경로 생성 (상위 폴더들을 재귀적으로 찾아서 경로 생성)
        folderPath = buildFolderPath(testCase);
      }
    }

    // 테스트 플랜 정보 조회
    String testPlanName = null;
    if (result.getTestExecution() != null && result.getTestExecution().getTestPlanId() != null) {
      Optional<com.testcase.testcasemanagement.model.TestPlan> testPlanOpt =
          testPlanRepository.findById(result.getTestExecution().getTestPlanId());
      if (testPlanOpt.isPresent()) {
        testPlanName = testPlanOpt.get().getName();
      }
    }

    TestResultReportDto dto =
        TestResultReportDto.builder()
            .testCaseId(result.getTestCaseId())
            .testCaseName(testCaseName != null ? testCaseName : "알 수 없는 테스트케이스")
            .folderPath(folderPath != null ? folderPath : "루트")
            .testPlanName(testPlanName)
            .result(result.getResult())
            .executedAt(result.getExecutedAt())
            .executedBy(result.getExecutedBy() != null ? result.getExecutedBy().getId() : null)
            .executorName(
                result.getExecutedBy() != null ? result.getExecutedBy().getUsername() : null)
            .notes(result.getNotes())
            .tags(ReportListOps.toSortedTagList(result.getTags())) // ICT-427
            .jiraIssueKey(result.getJiraIssueKey())
            .jiraIssueUrl(result.getJiraIssueUrl())
            .jiraStatus(result.getJiraStatus())
            .jiraSyncStatus(
                result.getJiraSyncStatus() != null ? result.getJiraSyncStatus().toString() : null)
            .testExecutionId(
                result.getTestExecution() != null ? result.getTestExecution().getId() : null)
            .testExecutionName(
                result.getTestExecution() != null ? result.getTestExecution().getName() : null)
            .testPlanId(
                result.getTestExecution() != null
                    ? result.getTestExecution().getTestPlanId()
                    : null)
            // ICT-277: 새로운 필드들 추가 - TestCase에서 가져오기
            .preCondition(testCase != null ? testCase.getPreCondition() : null)
            .expectedResults(testCase != null ? testCase.getExpectedResults() : null)
            .steps(testCase != null ? testCase.getSteps() : null)
            .stepResults(toStepResultDtos(result)) // ICT-469
            .attachmentCount(result.getActiveAttachmentCount())
            .build();
    applyTestCaseDetails(dto, testCase);
    return dto;
  }

  /** 테스트 케이스의 폴더 경로를 재귀적으로 생성 */
  private String buildFolderPath(TestCase testCase) {
    if (testCase.getParentId() == null) {
      return "루트";
    }

    Optional<TestCase> parentOpt = testCaseRepository.findById(testCase.getParentId());
    if (parentOpt.isPresent()) {
      TestCase parent = parentOpt.get();
      String parentPath = buildFolderPath(parent);
      if ("루트".equals(parentPath)) {
        return parent.getName();
      } else {
        return parentPath + "/" + parent.getName();
      }
    }

    return "루트";
  }

  /** ICT-469: 결과의 스텝별 결과를 응답용으로 바꾼다. */
  private static List<com.testcase.testcasemanagement.dto.TestResultStepDto> toStepResultDtos(
      TestResult result) {
    if (result.getSteps() == null || result.getSteps().isEmpty()) {
      return new ArrayList<>();
    }
    return result.getSteps().stream()
        .map(com.testcase.testcasemanagement.dto.TestResultStepDto::fromEntity)
        .collect(Collectors.toList());
  }
}
