// src/main/java/com/testcase/testcasemanagement/service/TestCaseService.java

package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.TestStep;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import java.util.*;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ICT-521: 테스트케이스를 RAG 문서로 등록·삭제한다. 생성·수정·일괄 저장 뒤의 자동 등록과 사용자가 누르는 수동 등록이 모두 이 서비스를 거친다. RAG 연동 실패는
 * 로그만 남기고 호출한 CRUD 작업에는 영향을 주지 않는다.
 */
@Slf4j
@Service
public class TestCaseRagIndexService {

  private final TestCaseRepository testCaseRepository;
  private final RagService ragService;
  private final TestCaseServiceSupport support;

  public TestCaseRagIndexService(
      TestCaseRepository testCaseRepository,
      RagService ragService,
      TestCaseServiceSupport support) {
    this.testCaseRepository = testCaseRepository;
    this.ragService = ragService;
    this.support = support;
  }

  /**
   * ICT-388: TestCase를 검색 가능한 텍스트 내용으로 변환 RAG 시스템에 벡터화하기 위해 TestCase의 모든 정보를 하나의 텍스트로 결합
   *
   * @param testCase 변환할 TestCase
   * @return 검색 가능한 텍스트 내용
   */
  private String formatTestCaseForRAG(TestCase testCase) {
    StringBuilder content = new StringBuilder();

    // 테스트케이스명
    content.append("테스트케이스명: ").append(testCase.getName()).append("\n\n");

    // 설명
    if (testCase.getDescription() != null && !testCase.getDescription().isEmpty()) {
      content.append("설명: ").append(testCase.getDescription()).append("\n\n");
    }

    // 사전조건
    if (testCase.getPreCondition() != null && !testCase.getPreCondition().isEmpty()) {
      content.append("사전조건: ").append(testCase.getPreCondition()).append("\n\n");
    }

    if (testCase.getPostCondition() != null && !testCase.getPostCondition().isEmpty()) {
      content.append("사후조건: ").append(testCase.getPostCondition()).append("\n\n");
    }

    if (testCase.getExecutionType() != null && !testCase.getExecutionType().isEmpty()) {
      content.append("수행 유형: ").append(testCase.getExecutionType()).append("\n\n");
    }

    if (testCase.getIsAutomated() != null) {
      content
          .append("자동화 여부: ")
          .append(Boolean.TRUE.equals(testCase.getIsAutomated()) ? "Y" : "N")
          .append("\n\n");
    }

    if (testCase.getTestTechnique() != null && !testCase.getTestTechnique().isEmpty()) {
      content.append("테스트 기법: ").append(testCase.getTestTechnique()).append("\n\n");
    }

    // 테스트 스텝
    if (testCase.getSteps() != null && !testCase.getSteps().isEmpty()) {
      content.append("테스트 스텝:\n");
      for (TestStep step : testCase.getSteps()) {
        content
            .append("  단계 ")
            .append(step.getStepNumber())
            .append(": ")
            .append(step.getDescription())
            .append("\n");
        if (step.getExpectedResult() != null && !step.getExpectedResult().isEmpty()) {
          content.append("  예상결과: ").append(step.getExpectedResult()).append("\n");
        }
      }
      content.append("\n");
    }

    // 전체 예상결과
    if (testCase.getExpectedResults() != null && !testCase.getExpectedResults().isEmpty()) {
      content.append("전체 예상결과: ").append(testCase.getExpectedResults()).append("\n\n");
    }

    // 태그 (있는 경우)
    if (testCase.getTags() != null && !testCase.getTags().isEmpty()) {
      content.append("태그: ").append(String.join(", ", testCase.getTags())).append("\n\n");
    }

    return content.toString().trim();
  }

  /**
   * ICT-388: TestCase를 RAG 시스템에 벡터화하여 등록 비동기적으로 처리하여 CRUD 작업에 영향을 주지 않음
   *
   * @param testCase 등록할 TestCase
   */
  public void vectorizeTestCaseToRAG(TestCase testCase) {
    log.info(
        "vectorizeTestCaseToRAG 호출됨: testCaseId={}, type={}, name={}",
        testCase.getId(),
        testCase.getType(),
        testCase.getName());

    // folder 타입은 RAG에 등록하지 않음
    if ("folder".equals(testCase.getType())) {
      log.info("Folder 타입이므로 RAG 벡터화 스킵: testCaseId={}", testCase.getId());
      return;
    }

    try {
      String testCaseContent = formatTestCaseForRAG(testCase);
      UUID projectId =
          testCase.getProject() != null ? UUID.fromString(testCase.getProject().getId()) : null;
      String currentUser = support.getCurrentUsername();

      log.info(
          "RAG 벡터화 준비 완료: testCaseId={}, projectId={}, contentLength={}, user={}",
          testCase.getId(),
          projectId,
          testCaseContent.length(),
          currentUser);

      // ICT-388: @Async로 비동기 실행되므로 즉시 반환됨 (백그라운드에서 처리)
      ragService.vectorizeTestCase(
          testCase.getId(), testCase.getName(), testCaseContent, projectId, currentUser);

      log.info(
          "ICT-388: TestCase RAG 벡터화 시작 (백그라운드 처리): testCaseId={}, name={}",
          testCase.getId(),
          testCase.getName());

    } catch (Exception e) {
      // RAG 연동 실패는 로그만 남기고 CRUD 작업에는 영향을 주지 않음
      log.error(
          "ICT-388: TestCase RAG 벡터화 시작 실패: testCaseId={}, error={}",
          testCase.getId(),
          e.getMessage(),
          e);
    }
  }

  /**
   * ICT-388: RAG 시스템에서 TestCase 삭제 비동기적으로 처리하여 CRUD 작업에 영향을 주지 않음
   *
   * @param testCaseId 삭제할 TestCase ID
   */
  public void deleteTestCaseFromRAG(String testCaseId) {
    try {
      ragService.deleteTestCaseFromRAG(testCaseId);
      log.info("ICT-388: TestCase RAG 삭제 완료: testCaseId={}", testCaseId);
    } catch (Exception e) {
      // RAG 연동 실패는 로그만 남기고 CRUD 작업에는 영향을 주지 않음
      log.error(
          "ICT-388: TestCase RAG 삭제 실패: testCaseId={}, error={}", testCaseId, e.getMessage(), e);
    }
  }

  /**
   * 단일 TestCase를 수동으로 RAG 시스템에 벡터화 등록합니다.
   *
   * <p>사용자가 TestCase 폼에서 "RAG 등록" 버튼을 눌렀을 때 호출됩니다.
   *
   * @param testCaseId 벡터화할 TestCase ID
   * @return 벡터화 결과 맵 (success, message, ragVectorized)
   */
  @Transactional(readOnly = true)
  public Map<String, Object> vectorizeSingleTestCase(String testCaseId) {
    log.info("단일 TestCase RAG 수동 벡터화 시작: testCaseId={}", testCaseId);

    TestCase testCase =
        testCaseRepository
            .findById(testCaseId)
            .orElseThrow(() -> new RuntimeException("TestCase not found: " + testCaseId));

    if ("folder".equals(testCase.getType())) {
      return Map.of(
          "success", false,
          "message", "Folders cannot be registered to RAG.",
          "ragVectorized", false);
    }

    try {
      vectorizeTestCaseToRAG(testCase);

      // 비동기 벡터화 요청 후 캐시를 즉시 무효화
      // (실제 완료는 비동기이지만, 다음 isTestCaseVectorized 호출 시 최신 목록 재조회)
      ragService.invalidateDocumentListCache();

      log.info("단일 TestCase RAG 수동 벡터화 시작 (비동기 처리 중): testCaseId={}", testCaseId);
      return Map.of(
          "success", true,
          "message", "RAG 등록 요청이 완료되었습니다. 백그라운드에서 처리됩니다.",
          "ragVectorized", true);
    } catch (Exception e) {
      log.error(
          "단일 TestCase RAG 수동 벡터화 실패: testCaseId={}, error={}", testCaseId, e.getMessage(), e);
      return Map.of(
          "success", false,
          "message", "An error occurred during RAG registration: " + e.getMessage(),
          "ragVectorized", false);
    }
  }

  /**
   * ICT-388: 기존 TestCase 일괄 벡터화 전체 또는 특정 프로젝트의 모든 TestCase를 RAG 시스템에 벡터화하여 등록
   *
   * @param projectId 프로젝트 ID (null이면 전체 TestCase)
   * @return 벡터화 결과 맵 (성공/실패 개수 및 실패 목록)
   */
  @Transactional(readOnly = true)
  public Map<String, Object> vectorizeAllTestCases(String projectId) {
    log.info("ICT-388: 기존 TestCase 일괄 벡터화 시작 - projectId={}", projectId);

    List<TestCase> testCases;
    if (projectId != null && !projectId.isEmpty()) {
      testCases = testCaseRepository.findAllByProjectIdWithSteps(projectId);
      log.info("특정 프로젝트 TestCase 조회 완료: projectId={}, count={}", projectId, testCases.size());
    } else {
      testCases = testCaseRepository.findAllWithSteps();
      log.info("전체 TestCase 조회 완료: count={}", testCases.size());
    }

    // folder 타입 제외
    testCases =
        testCases.stream()
            .filter(tc -> !"folder".equals(tc.getType()))
            .collect(Collectors.toList());

    log.info("벡터화 대상 TestCase 수 (folder 제외): {}", testCases.size());

    int successCount = 0;
    int failureCount = 0;
    List<Map<String, String>> failures = new ArrayList<>();

    for (TestCase testCase : testCases) {
      try {
        vectorizeTestCaseToRAG(testCase);
        successCount++;

        // 100개마다 진행 상황 로그
        if ((successCount + failureCount) % 100 == 0) {
          log.info(
              "일괄 벡터화 진행 중: {}/{} 처리 완료 (성공: {}, 실패: {})",
              successCount + failureCount,
              testCases.size(),
              successCount,
              failureCount);
        }
      } catch (Exception e) {
        failureCount++;
        Map<String, String> failure = new HashMap<>();
        failure.put("testCaseId", testCase.getId());
        failure.put("testCaseName", testCase.getName());
        failure.put("error", e.getMessage());
        failures.add(failure);

        log.error(
            "TestCase 벡터화 실패: id={}, name={}, error={}",
            testCase.getId(),
            testCase.getName(),
            e.getMessage());
      }
    }

    log.info(
        "ICT-388: 기존 TestCase 일괄 벡터화 완료 - 총: {}, 성공: {}, 실패: {}",
        testCases.size(),
        successCount,
        failureCount);

    Map<String, Object> result = new HashMap<>();
    result.put("totalCount", testCases.size());
    result.put("successCount", successCount);
    result.put("failureCount", failureCount);
    result.put("failures", failures);

    return result;
  }
}
