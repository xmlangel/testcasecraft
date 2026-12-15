// src/main/java/com/testcase/testcasemanagement/repository/TestCaseRepository.java

package com.testcase.testcasemanagement.repository;

import com.testcase.testcasemanagement.model.TestCase;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TestCaseRepository extends JpaRepository<TestCase, String> {

  // parentId가 같은 테스트케이스를 displayOrder 오름차순으로 조회
  @Query("SELECT t FROM TestCase t WHERE t.parentId = :parentId ORDER BY t.displayOrder ASC")
  List<TestCase> findByParentIdOrderByDisplayOrder(@Param("parentId") String parentId);

  // 프로젝트 + 부모(널=루트) 스코프 형제를 displayOrder 오름차순으로 조회.
  // parentId=null(루트)은 모든 프로젝트의 루트 노드를 가로지르므로, 트리 이동/정렬 시 반드시
  // projectId 로 한정해야 한다. 또 JPQL 의 `t.parentId = :parentId` 는 :parentId 가 null 이면
  // UNKNOWN 이 되어 0건을 반환하므로 (:parentId IS NULL AND t.parentId IS NULL) 분기를 명시한다.
  @Query(
      "SELECT t FROM TestCase t WHERE t.project.id = :projectId "
          + "AND ((:parentId IS NULL AND t.parentId IS NULL) OR t.parentId = :parentId) "
          + "ORDER BY t.displayOrder ASC")
  List<TestCase> findByProjectIdAndParentIdOrderByDisplayOrder(
      @Param("projectId") String projectId, @Param("parentId") String parentId);

  // parentId가 같고 displayOrder가 startOrder 이상인 항목의 displayOrder를 +1 (정렬/삽입시 사용)
  @Modifying
  @Query(
      "UPDATE TestCase t SET t.displayOrder = t.displayOrder + 1 "
          + "WHERE t.parentId = :parentId AND t.displayOrder >= :startOrder")
  void incrementDisplayOrders(
      @Param("parentId") String parentId, @Param("startOrder") Integer startOrder);

  // parentId가 같은 모든 테스트케이스 조회 (정렬 없이)
  @Query("SELECT t FROM TestCase t WHERE t.parentId = :parentId")
  List<TestCase> findByParentId(@Param("parentId") String parentId);

  // 특정 프로젝트의 모든 테스트케이스를 계층/정렬 포함 조회
  @Query(
      "SELECT t FROM TestCase t WHERE t.project.id = :projectId ORDER BY t.parentId NULLS FIRST,"
          + " t.displayOrder")
  List<TestCase> findAllByProjectIdWithHierarchy(@Param("projectId") String projectId);

  /** ICT-531: RAG 문서 정리에 쓰는 케이스별 소속 프로젝트. */
  interface CaseProject {
    String getId();

    String getProjectId();
  }

  @Query(
      "SELECT t.id AS id, p.id AS projectId FROM TestCase t LEFT JOIN t.project p WHERE t.id IN"
          + " :ids")
  List<CaseProject> findCaseProjects(@Param("ids") Collection<String> ids);

  // 모든 테스트케이스를 steps와 함께 조회 (중복 제거)
  @Query("SELECT DISTINCT t FROM TestCase t LEFT JOIN FETCH t.steps")
  List<TestCase> findAllWithSteps();

  // parentId가 같은 테스트케이스 중 가장 큰 displayOrder 반환 (자동 할당용)
  @Query("SELECT MAX(t.displayOrder) FROM TestCase t WHERE t.parentId = :parentId")
  Integer findMaxDisplayOrderByParentId(@Param("parentId") String parentId);

  @Query(
      "SELECT t FROM TestCase t LEFT JOIN FETCH t.project LEFT JOIN FETCH t.steps WHERE t.id = :id")
  Optional<TestCase> findByIdWithSteps(@Param("id") String id);

  @Query(
      "SELECT DISTINCT t FROM TestCase t LEFT JOIN FETCH t.project LEFT JOIN FETCH t.steps WHERE"
          + " t.project.id = :projectId ORDER BY t.parentId NULLS FIRST, t.displayOrder")
  List<TestCase> findAllByProjectIdWithSteps(@Param("projectId") String projectId);

  long countByProjectId(String projectId);

  /** 주어진 ID 가운데 이 프로젝트에 지금 있는 것만 돌려준다. */
  @Query("SELECT t.id FROM TestCase t WHERE t.project.id = :projectId AND t.id IN :ids")
  Set<String> findIdsInProject(
      @Param("projectId") String projectId, @Param("ids") Collection<String> ids);

  // testcases 테이블에는 폴더 행이 함께 들어 있다(type = testcase | folder | systemFolder).
  // 케이스 수를 셀 때 폴더가 섞이면 총계가 부풀고, 미실행 집계에도 폴더가 잡힌다.
  // 통계·챗봇이 같은 기준을 쓰도록 이 두 메서드를 정본으로 둔다.
  @Query("SELECT COUNT(t) FROM TestCase t WHERE t.project.id = :projectId AND t.type = 'testcase'")
  long countTestCasesOnlyByProjectId(@Param("projectId") String projectId);

  @Query(
      "SELECT COUNT(t) FROM TestCase t WHERE t.project.id = :projectId"
          + " AND (t.type IS NULL OR t.type <> 'testcase')")
  long countFoldersByProjectId(@Param("projectId") String projectId);

  // 프로젝트 목록 카드의 「테스트케이스 수」. 폴더를 빼고 센다(ICT-512).
  // 예전에는 폴더 행까지 세어 카드에 834(케이스 775 + 폴더 59)가 나오고 사이드바 775 와 달랐다.
  @Query(
      "SELECT t.project.id, COUNT(t) FROM TestCase t WHERE t.project.id IN :projectIds"
          + " AND t.type = 'testcase' GROUP BY t.project.id")
  List<Object[]> countTestCasesOnlyByProjectIds(@Param("projectIds") List<String> projectIds);

  // 특정 프로젝트의 모든 테스트케이스 조회 (태그 목록 조회용)
  @Query("SELECT t FROM TestCase t WHERE t.project.id = :projectId")
  List<TestCase> findByProjectId(@Param("projectId") String projectId);

  /** 테스트케이스가 속한 프로젝트 ID (객체수준 인가용). */
  @Query("SELECT t.project.id FROM TestCase t WHERE t.id = :testCaseId")
  Optional<String> findProjectIdById(@Param("testCaseId") String testCaseId);

  @Query("SELECT t FROM TestCase t WHERE t.project.id = :projectId AND t.type = :type")
  List<TestCase> findByProjectIdAndType(String projectId, String type);

  Optional<TestCase> findByParentIdAndDisplayOrder(String parentId, Integer displayOrder);

  @Modifying
  @Query("DELETE FROM TestCase t WHERE t.project.id = :projectId")
  void deleteByProjectId(@Param("projectId") String projectId);

  //  프로젝트별 최대 순차 ID 조회 (자동 생성용)
  @Query("SELECT MAX(t.sequentialId) FROM TestCase t WHERE t.project.id = :projectId")
  Integer findMaxSequentialIdByProjectId(@Param("projectId") String projectId);

  //  Display ID 마이그레이션을 위한 메소드들
  List<TestCase> findByDisplayIdIsNull();

  // Display ID 를 실제로 부여할 수 있는 노드만 고른다.
  // 폴더는 순차 ID 를 받지 않아 Display ID 를 만들 수 없다(프로젝트 간 복사도 같은 기준을 쓴다).
  // 이 필터가 없으면 기동마다 같은 폴더를 다시 시도하며 "생성 실패" 경고만 쌓인다.
  @Query(
      "SELECT t FROM TestCase t WHERE t.displayId IS NULL"
          + " AND (t.type = 'testcase' OR t.sequentialId IS NOT NULL)")
  List<TestCase> findMigratableWithoutDisplayId();

  @Query(
      "SELECT t FROM TestCase t WHERE t.displayId IS NULL AND t.project.id = :projectId"
          + " AND (t.type = 'testcase' OR t.sequentialId IS NOT NULL)")
  List<TestCase> findMigratableWithoutDisplayIdByProjectId(@Param("projectId") String projectId);

  @Query(
      "SELECT COUNT(t) FROM TestCase t WHERE t.displayId IS NULL"
          + " AND (t.type = 'testcase' OR t.sequentialId IS NOT NULL)")
  long countMigratableWithoutDisplayId();

  List<TestCase> findByProjectIdAndDisplayIdIsNull(String projectId);

  long countByDisplayIdIsNull();

  // 중복 이름 검증: 같은 프로젝트, 같은 부모폴더에서 같은 이름과 타입이 존재하는지 확인 (자기 자신 제외)
  // parentId가 정확히 일치하는 경우만 중복으로 판단 (다른 폴더의 같은 이름은 허용)
  @Query(
      value =
          "SELECT COUNT(*) "
              + "FROM testcases t WHERE t.project_id = :projectId "
              + "AND TRIM(LOWER(t.name)) = TRIM(LOWER(:name)) "
              + "AND (t.parent_id = :parentId OR (t.parent_id IS NULL AND :parentId IS NULL)) "
              + "AND t.type = :type AND t.id <> :excludeId",
      nativeQuery = true)
  Long countByProjectIdAndNameAndParentIdAndTypeAndIdNot(
      @Param("projectId") String projectId,
      @Param("name") String name,
      @Param("parentId") String parentId,
      @Param("type") String type,
      @Param("excludeId") String excludeId);

  // 버전이 없는 레코드 초기화 (네이티브 쿼리 사용)
  @Modifying
  @Query(
      value = "UPDATE testcases SET version = 0 WHERE id = :id AND version IS NULL",
      nativeQuery = true)
  int initializeVersion(@Param("id") String id);

  // DisplayID로 테스트 케이스 조회 (리다이렉트 기능에 사용)
  @Query("SELECT t FROM TestCase t WHERE t.project.id = :projectId AND t.displayId = :displayId")
  Optional<TestCase> findByProjectIdAndDisplayId(
      @Param("projectId") String projectId, @Param("displayId") String displayId);

  // 키워드 검색 (이름·설명·사전조건·기법·태그까지 대상) — RAG 키워드 검색 경로에서 사용.
  // 태그는 별도 컬렉션 테이블이라 상관 서브쿼리(EXISTS)로 매칭한다.
  @Query(
      "SELECT DISTINCT t FROM TestCase t WHERE t.project.id = :projectId "
          + "AND (LOWER(t.name) LIKE LOWER(CONCAT('%', :keyword, '%')) "
          + "OR LOWER(t.description) LIKE LOWER(CONCAT('%', :keyword, '%')) "
          + "OR LOWER(t.preCondition) LIKE LOWER(CONCAT('%', :keyword, '%')) "
          + "OR LOWER(t.testTechnique) LIKE LOWER(CONCAT('%', :keyword, '%')) "
          + "OR EXISTS (SELECT 1 FROM t.tags tag "
          + "WHERE LOWER(tag) LIKE LOWER(CONCAT('%', :keyword, '%'))))")
  List<TestCase> searchByKeyword(
      @Param("projectId") String projectId, @Param("keyword") String keyword);

  /**
   * JUnit 결과 역조회: 해당 result에 속한 JUnit 케이스를 연결한 (testcase_id, junit_test_case_id) 쌍 목록. JUnit 결과
   * 페이지에서 "이 결과의 케이스를 연결한 테스트케이스"를 표시하기 위한 역방향 조회.
   */
  @Query(
      value =
          "SELECT l.testcase_id, l.junit_test_case_id FROM testcase_linked_junit_cases l "
              + "WHERE l.junit_test_case_id IN "
              + "(SELECT c.id FROM junit_test_cases c "
              + "JOIN junit_test_suites s ON c.junit_test_suite_id = s.id "
              + "WHERE s.junit_test_result_id = :resultId)",
      nativeQuery = true)
  List<Object[]> findTestCaseJunitLinksByResultId(@Param("resultId") String resultId);

  /**
   * 테스트케이스 삭제 시 연결된 테스트케이스 링크를 양방향으로 정리한다. 정방향(내가 건 링크, testcase_id) + 역방향(남이 나를 건 링크,
   * linked_test_case_id)을 모두 삭제해 dangling 참조를 남기지 않는다.
   */
  @Modifying
  @Query(
      value =
          "DELETE FROM testcase_linked_test_cases WHERE testcase_id = :id OR linked_test_case_id ="
              + " :id",
      nativeQuery = true)
  void deleteTestCaseLinkRefs(@Param("id") String id);

  /** 테스트케이스 삭제 시 이 TC가 건 JUnit 자동화 케이스 링크를 정리한다. */
  @Modifying
  @Query(
      value = "DELETE FROM testcase_linked_junit_cases WHERE testcase_id = :id",
      nativeQuery = true)
  void deleteJunitCaseLinksByTestCaseId(@Param("id") String id);
}
