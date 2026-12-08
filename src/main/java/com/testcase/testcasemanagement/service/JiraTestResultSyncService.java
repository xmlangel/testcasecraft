package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.model.JiraSyncStatus;
import com.testcase.testcasemanagement.model.TestResult;
import com.testcase.testcasemanagement.repository.TestResultRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ICT-521: 테스트 결과의 Jira 연결·동기화 상태를 읽고 쓰는 호출. JiraIntegrationController 가 리포지토리를 직접 쓰던 호출을 받는다.
 *
 * <p>JiraIntegrationService 는 Jira API 를 부르는 쪽이라 결과 행 관리는 여기로 나눈다. 컨트롤러에 트랜잭션이 없었으므로 이 서비스에도 붙이지
 * 않는다. 각 호출은 옮기기 전과 같이 리포지토리 기본 트랜잭션을 따른다.
 */
@Service
public class JiraTestResultSyncService {

  private final TestResultRepository testResultRepository;

  public JiraTestResultSyncService(TestResultRepository testResultRepository) {
    this.testResultRepository = testResultRepository;
  }

  public Optional<TestResult> findById(String testResultId) {
    return testResultRepository.findById(testResultId);
  }

  public TestResult save(TestResult testResult) {
    return testResultRepository.save(testResult);
  }

  public List<TestResult> findRecentResultsByJiraIssue(String jiraIssueKey, Pageable pageable) {
    return testResultRepository.findRecentResultsByJiraIssue(jiraIssueKey, pageable);
  }

  public List<TestResult> findByJiraIssueKeyOrderByExecutedAtDesc(String jiraIssueKey) {
    return testResultRepository.findByJiraIssueKeyOrderByExecutedAtDesc(jiraIssueKey);
  }

  public List<TestResult> findByProjectAndSyncStatusIn(
      String projectId, List<JiraSyncStatus> syncStatuses) {
    return testResultRepository.findByProjectAndSyncStatusIn(projectId, syncStatuses);
  }

  public List<TestResult> findBySyncStatusIn(List<JiraSyncStatus> syncStatuses, Pageable pageable) {
    return testResultRepository.findBySyncStatusIn(syncStatuses, pageable);
  }

  /** 동기화 상태별 건수. projectId 가 null 이면 전 프로젝트를 센다. */
  public List<Map<String, Object>> findJiraSyncStatusStatistics(String projectId) {
    return testResultRepository.findJiraSyncStatusStatistics(projectId);
  }

  public List<TestResult> findFailedSyncsForRetry(LocalDateTime retryAfter, Pageable pageable) {
    return testResultRepository.findFailedSyncsForRetry(retryAfter, pageable);
  }

  public List<TestResult> findTimedOutInProgressSyncs(LocalDateTime timeoutTime) {
    return testResultRepository.findTimedOutInProgressSyncs(timeoutTime);
  }

  /** ICT-527: 갱신 쿼리(@Modifying)는 트랜잭션이 있어야 실행된다. 컨트롤러에서 바로 부르는 경로라 여기서 연다. */
  @Transactional
  public void updateJiraSyncStatus(List<String> ids, JiraSyncStatus status, String errorMessage) {
    testResultRepository.updateJiraSyncStatus(ids, status, errorMessage);
  }
}
