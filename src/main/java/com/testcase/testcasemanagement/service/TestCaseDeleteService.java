// src/main/java/com/testcase/testcasemanagement/service/TestCaseService.java

package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.*;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ICT-521: 테스트케이스 삭제(하위 항목 포함)와 일괄 삭제. 세 메서드가 서로를 같은 객체 안에서 부르는 구조를 그대로 옮겼으므로 트랜잭션 경계도
 * TestCaseService 에 있을 때와 같다. TestCaseService 의 같은 이름 공개 메서드가 이 서비스로 위임한다.
 */
@Slf4j
@Service
public class TestCaseDeleteService {

  private final TestCaseRepository testCaseRepository;
  private final ProjectSecurityService projectSecurityService;
  private final TestCaseRagIndexService ragIndexService;
  private final TransactionTemplate transactionTemplate;

  @PersistenceContext private EntityManager entityManager;

  public TestCaseDeleteService(
      TestCaseRepository testCaseRepository,
      ProjectSecurityService projectSecurityService,
      TestCaseRagIndexService ragIndexService,
      PlatformTransactionManager transactionManager) {
    this.testCaseRepository = testCaseRepository;
    this.projectSecurityService = projectSecurityService;
    this.ragIndexService = ragIndexService;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
  }

  /**
   * 테스트케이스 삭제 (하위 항목 포함) 재귀 호출을 사용하지 않고 후손 ID를 먼저 수집하여 역순으로 삭제합니다. 각 삭제는 독립된 트랜잭션에서 실행되므로
   * TransientObjectException이 발생하지 않습니다.
   */
  @Transactional
  public void deleteTestCase(String id) {
    if (!testCaseRepository.existsById(id)) {
      log.warn("테스트케이스가 이미 삭제되었거나 존재하지 않습니다: testCaseId={}", id);
      return;
    }

    TestCase testCase =
        testCaseRepository
            .findById(id)
            .orElseThrow(() -> new RuntimeException("TestCase not found"));

    // 프로젝트 편집 권한 검사
    if (!projectSecurityService.canEditProject(testCase.getProject().getId())) {
      throw new AccessDeniedException(
          "No permission to edit the project: " + testCase.getProject().getId());
    }

    if (TestCaseConstants.TYPE_FOLDER.equals(testCase.getType())
        && TestCaseConstants.SYSTEM_DEFAULT_FOLDER_DESCRIPTION.equals(testCase.getDescription())) {
      throw new RuntimeException("The initially created test case folder cannot be deleted.");
    }

    // 1. 모든 후손 ID를 DB에서 미리 수집 (재귀 없이)
    List<String> allIds = new ArrayList<>();
    collectDescendantIds(id, allIds);
    allIds.add(id); // 자신을 마지막에 추가 (자식 먼저 삭제)

    log.info("삭제 대상 테스트케이스 총 {}개: {}", allIds.size(), allIds);

    // 2. 각 ID를 단일 트랜잭션 내에서 순차 삭제 (자식 → 부모 순서)
    for (String targetId : allIds) {
      try {
        deleteSingleTestCase(targetId);
      } catch (Exception e) {
        log.error("테스트케이스 삭제 실패 (계속 진행): targetId={}, error={}", targetId, e.getMessage());
      }
    }
  }

  /** 후손 ID를 BFS 방식으로 수집합니다 (재귀 없음). 자식이 먼저 삭제되도록 BFS 역순으로 반환합니다. */
  private void collectDescendantIds(String parentId, List<String> result) {
    List<String> queue = new ArrayList<>();
    queue.add(parentId);
    List<String> levelOrder = new ArrayList<>();

    int i = 0;
    while (i < queue.size()) {
      String current = queue.get(i++);
      List<String> childIds =
          testCaseRepository.findByParentId(current).stream()
              .map(TestCase::getId)
              .collect(Collectors.toList());
      levelOrder.addAll(childIds);
      queue.addAll(childIds);
    }

    // 역순으로 추가 (leaf 먼저 삭제)
    Collections.reverse(levelOrder);
    result.addAll(levelOrder);
  }

  /** 단일 테스트케이스를 삭제합니다 (자식 처리 없음). 첨부파일 및 RAG 데이터 정리 포함. */
  @Transactional
  public void deleteSingleTestCase(String id) {
    if (!testCaseRepository.existsById(id)) {
      log.warn("이미 삭제된 테스트케이스: testCaseId={}", id);
      return;
    }

    TestCase testCase = testCaseRepository.findById(id).orElse(null);
    if (testCase == null) return;

    // RAG 삭제 (비동기)
    java.util.concurrent.CompletableFuture.runAsync(
        () -> {
          try {
            ragIndexService.deleteTestCaseFromRAG(id);
          } catch (Exception e) {
            log.warn("RAG 삭제 실패 (비동기): testCaseId={}, error={}", id, e.getMessage());
          }
        });

    // 첨부는 파일도 기록도 지우지 않는다. 아래에서 소유(test_case_id)만 비운다.
    // 케이스와 달리 실행 결과는 그대로 남으므로, 그 노트가 참조하는 이미지를 여기서 지우면
    // 살아 있는 결과의 화면이 조용히 빈다. 삭제는 사용자가 첨부 목록에서 직접 지를 때만 한다.

    // 엔티티 삭제: 네이티브 쿼리로 직접 삭제 (JPA 세션 캐시/cascade 문제 완전 회피)
    // FK 제약 순서: 자식 테이블 → 본 테이블 순으로 삭제
    entityManager
        .createNativeQuery("DELETE FROM testcasesteps WHERE testcase_id = :id")
        .setParameter("id", id)
        .executeUpdate();
    entityManager
        .createNativeQuery("DELETE FROM testcase_tags WHERE testcase_id = :id")
        .setParameter("id", id)
        .executeUpdate();
    entityManager
        .createNativeQuery("DELETE FROM testcase_linked_documents WHERE testcase_id = :id")
        .setParameter("id", id)
        .executeUpdate();
    // 연결된 테스트케이스 링크 (신규 @ElementCollection 테이블): 정방향(내가 건 링크) + 역방향(남이 나를 건 링크)을
    // 함께 정리해 dangling 을 방지한다. native SQL 은 리포지토리로 위임(테스트 가능·컬럼명 드리프트 방어).
    testCaseRepository.deleteTestCaseLinkRefs(id);
    // 연결된 JUnit 자동화 케이스 링크 (내가 건 링크)
    testCaseRepository.deleteJunitCaseLinksByTestCaseId(id);
    // test_case_attachments: 기록을 지우지 않고 소유만 비운다.
    // 결과 노트가 참조하는 이미지는 공개 토큰으로 내려가고 그 경로는 소유를 보지 않으므로,
    // 기록이 남아 있으면 케이스를 지워도 결과 화면의 이미지가 그대로 보인다.
    int detached =
        entityManager
            .createNativeQuery(
                "UPDATE test_case_attachments SET test_case_id = NULL WHERE test_case_id = :id")
            .setParameter("id", id)
            .executeUpdate();
    if (detached > 0) {
      log.info("테스트케이스 삭제 — 첨부 {}건의 소유를 비우고 기록·파일을 남긴다: testCaseId={}", detached, id);
    }
    // display_id_history, testcase_versions 도 FK 참조
    entityManager
        .createNativeQuery("DELETE FROM display_id_history WHERE test_case_id = :id")
        .setParameter("id", id)
        .executeUpdate();
    entityManager
        .createNativeQuery("DELETE FROM testcase_versions WHERE testcase_id = :id")
        .setParameter("id", id)
        .executeUpdate();
    // bookmark_items: 케이스 삭제 시 북마크 항목 정리 (FR-6.1, 고아 항목 금지)
    entityManager
        .createNativeQuery("DELETE FROM bookmark_items WHERE testcase_id = :id")
        .setParameter("id", id)
        .executeUpdate();
    entityManager
        .createNativeQuery("DELETE FROM testcases WHERE id = :id")
        .setParameter("id", id)
        .executeUpdate();
    log.info("테스트케이스 삭제 완료: testCaseId={}", id);
  }

  /**
   * 테스트케이스 일괄 삭제
   *
   * @param ids 삭제할 테스트케이스 ID 목록
   * @return 삭제 결과
   */
  public com.testcase.testcasemanagement.dto.TestCaseBulkOperationDto batchDeleteTestCases(
      List<String> ids) {
    com.testcase.testcasemanagement.dto.TestCaseBulkOperationDto result =
        new com.testcase.testcasemanagement.dto.TestCaseBulkOperationDto();

    result.setOperationType(
        com.testcase.testcasemanagement.dto.TestCaseBulkOperationDto.OperationType.DELETE);
    result.setTestCaseIds(ids);

    int successCount = 0;
    List<String> errors = new ArrayList<>();

    // ICT-527: 같은 객체 안에서 deleteTestCase 를 부르면 @Transactional 이 걸리지 않아 네이티브 DELETE 가
    // 실패하고, 그 실패를 deleteTestCase 가 삼켜 성공으로 셌다. 항목마다 트랜잭션을 따로 열어 한 건이 실패해도
    // 나머지는 지우고, 실패한 건은 롤백돼 errors 에 남는다.
    for (String id : ids) {
      try {
        transactionTemplate.executeWithoutResult(status -> deleteTestCase(id));
        successCount++;
      } catch (Exception e) {
        String errorMsg = String.format("Failed to delete ID %s: %s", id, e.getMessage());
        log.error(errorMsg, e);
        errors.add(errorMsg);
      }
    }

    result.setAffectedCount(successCount);
    result.setErrors(errors);
    result.setSuccess(errors.isEmpty());

    return result;
  }
}
