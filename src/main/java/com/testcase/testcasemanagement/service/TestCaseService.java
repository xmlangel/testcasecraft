// src/main/java/com/testcase/testcasemanagement/service/TestCaseService.java

package com.testcase.testcasemanagement.service;

import com.google.api.services.sheets.v4.Sheets;
import com.testcase.testcasemanagement.dto.ImportValidationResultDto;
import com.testcase.testcasemanagement.dto.TestCaseDto;
import com.testcase.testcasemanagement.event.TestCaseVersionEvent;
import com.testcase.testcasemanagement.exception.ResourceNotValidException;
import com.testcase.testcasemanagement.mapper.TestCaseMapper;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.repository.TestCaseAttachmentRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import com.testcase.testcasemanagement.util.CsvMappingConfig;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class TestCaseService {
  /** 스레드 안전하므로 메서드마다 만들지 않고 하나를 재사용한다. 스프링 빈과 설정이 달라 빈으로 바꾸지 않는다. */
  private final TestCaseRepository testCaseRepository;

  private final TestCaseDisplayIdService displayIdService;
  private final ApplicationEventPublisher eventPublisher;
  private final RagService ragService;
  private final TestCaseAttachmentRepository testCaseAttachmentRepository;
  private final com.testcase.testcasemanagement.repository.DisplayIdHistoryRepository
      displayIdHistoryRepository;
  private final GoogleConfigService googleConfigService;
  private final ProjectRepository projectRepository;
  private final ProjectSecurityService projectSecurityService;
  private final TestCaseServiceSupport support;
  private final TestCaseImportService importService;
  private final TestCaseStandardImportService standardImportService;
  private final TestCaseRagIndexService ragIndexService;
  private final TestCaseBatchSaveService batchSaveService;
  private final TestCaseQueryService queryService;
  private final TestCaseExportService exportService;

  @PersistenceContext private EntityManager entityManager;

  public TestCaseService(
      TestCaseRepository testCaseRepository,
      TestCaseDisplayIdService displayIdService,
      ApplicationEventPublisher eventPublisher,
      RagService ragService,
      TestCaseAttachmentRepository testCaseAttachmentRepository,
      com.testcase.testcasemanagement.repository.DisplayIdHistoryRepository
          displayIdHistoryRepository,
      GoogleConfigService googleConfigService,
      ProjectRepository projectRepository,
      ProjectSecurityService projectSecurityService,
      TestCaseServiceSupport support,
      TestCaseImportService importService,
      TestCaseStandardImportService standardImportService,
      TestCaseRagIndexService ragIndexService,
      TestCaseBatchSaveService batchSaveService,
      TestCaseQueryService queryService,
      TestCaseExportService exportService) {
    this.testCaseRepository = testCaseRepository;
    this.displayIdService = displayIdService;
    this.eventPublisher = eventPublisher;
    this.ragService = ragService;
    this.testCaseAttachmentRepository = testCaseAttachmentRepository;
    this.displayIdHistoryRepository = displayIdHistoryRepository;
    this.googleConfigService = googleConfigService;
    this.projectRepository = projectRepository;
    this.projectSecurityService = projectSecurityService;
    this.support = support;
    this.importService = importService;
    this.standardImportService = standardImportService;
    this.ragIndexService = ragIndexService;
    this.batchSaveService = batchSaveService;
    this.queryService = queryService;
    this.exportService = exportService;
  }

  public List<TestCase> getAllTestCases() {
    return queryService.getAllTestCases();
  }

  public List<TestCase> getTestCasesByParentId(String parentId) {
    return queryService.getTestCasesByParentId(parentId);
  }

  public TestCase findById(String id) {
    return queryService.findById(id);
  }

  public Optional<TestCase> getTestCaseById(String id) {
    return queryService.getTestCaseById(id);
  }

  public List<TestCase> getTestCasesByProjectId(String projectId) {
    return queryService.getTestCasesByProjectId(projectId);
  }

  /** 프로젝트 내에서 사용된 모든 테스트케이스 태그를 알파벳 순으로 조회한다. */
  public Set<String> getProjectTags(String projectId) {
    return queryService.getProjectTags(projectId);
  }

  /** 시스템 전체 테스트케이스 조회 (프로젝트 스코프 없음) — 시스템 ADMIN만 허용 */
  public List<TestCaseDto> getAllTestCasesWithParentName() {
    return queryService.getAllTestCasesWithParentName();
  }

  /** 시스템 전체 테스트케이스 트리 조회 (프로젝트 스코프 없음) — 시스템 ADMIN만 허용 */
  public List<TestCase> getAllTestCasesForTree() {
    return queryService.getAllTestCasesForTree();
  }

  public TestCaseDto getTestCaseDtoById(String id) {
    return queryService.getTestCaseDtoById(id);
  }

  /**
   * DisplayID로 테스트 케이스 조회 (이전 DisplayID도 지원하는 리다이렉트 기능)
   *
   * @param displayId DisplayID (현재 또는 이전)
   * @param projectId 프로젝트 ID
   * @return 테스트 케이스 (Optional)
   */
  @Transactional(readOnly = true)
  public Optional<TestCase> findByDisplayIdWithRedirect(String displayId, String projectId) {
    return queryService.findByDisplayIdWithRedirect(displayId, projectId);
  }

  @Transactional
  public TestCase saveTestCase(TestCaseDto testCaseDto) {
    // 프로젝트 편집 권한 검사 (생성 권한)
    if (testCaseDto.getProjectId() != null && !testCaseDto.getProjectId().isEmpty()) {
      if (!projectSecurityService.canEditProject(testCaseDto.getProjectId())) {
        throw new AccessDeniedException(
            "No permission to edit the project: " + testCaseDto.getProjectId());
      }
    }

    Map<String, String> errors = new HashMap<>();

    if (testCaseDto.getName() == null || testCaseDto.getName().trim().isEmpty()) {
      errors.put("name", "Name is required");
    }
    if (testCaseDto.getProjectId() == null || testCaseDto.getProjectId().isEmpty()) {
      errors.put("projectId", "Project ID is required");
    }
    if (testCaseDto.getDescription() != null && testCaseDto.getDescription().length() > 10000) {
      errors.put("description", "Description must be 10,000 characters or less");
    }
    Project project =
        projectRepository
            .findById(testCaseDto.getProjectId())
            .orElseThrow(() -> new IllegalArgumentException("Invalid project ID"));

    // 프론트엔드의 가상 폴더 ID(고아 노드)인 경우 Import폴더로 매핑
    if (TestCaseConstants.ORPHANED_ITEMS_FOLDER_ID.equals(testCaseDto.getParentId())) {
      testCaseDto.setParentId(getOrCreateImportFolder(project));
    }

    // "null" 또는 "undefined" 문자열이 넘어온 경우 실제 null로 변환
    if ("null".equals(testCaseDto.getParentId()) || "undefined".equals(testCaseDto.getParentId())) {
      testCaseDto.setParentId(null);
    }

    if (testCaseDto.getParentId() != null && !testCaseDto.getParentId().isEmpty()) {
      boolean isParentValid =
          testCaseRepository
              .findById(testCaseDto.getParentId())
              .map(
                  parent -> {
                    if (!"folder".equals(parent.getType())) {
                      errors.put("parentId", "Parent must be a folder");
                      return false;
                    }
                    return true;
                  })
              .orElseGet(
                  () -> {
                    errors.put("parentId", "Parent folder not found.");
                    return false;
                  });

      // 유효하지 않은 부모 ID인 경우 즉시 에러 발생 (고아 노드 방지)
      if (!isParentValid) {
        throw new ResourceNotValidException("Validation failed", errors);
      }
    }

    if (!errors.isEmpty()) {
      throw new ResourceNotValidException("Validation failed", errors);
    }

    TestCase entity = TestCaseMapper.toEntity(testCaseDto);
    entity.setProject(project);
    entity.setCreatedAt(LocalDateTime.now());
    entity.setUpdatedAt(LocalDateTime.now());

    // 작성자 정보 설정
    String currentUser = getCurrentUsername();
    entity.setCreatedBy(currentUser);
    entity.setUpdatedBy(currentUser);

    if (entity.getDisplayOrder() == null) {
      Integer maxOrder = testCaseRepository.findMaxDisplayOrderByParentId(entity.getParentId());
      entity.setDisplayOrder(maxOrder == null ? 1 : maxOrder + 1);
    }

    // ICT-339: 순차 ID 자동 생성 (프로젝트별 순차 증가)
    if (entity.getSequentialId() == null) {
      // 동시에 만든 케이스가 같은 순번을 받지 않도록 커밋까지 프로젝트를 잠근다.
      projectRepository.findByIdForUpdate(project.getId());
      Integer maxSequentialId = testCaseRepository.findMaxSequentialIdByProjectId(project.getId());
      entity.setSequentialId(maxSequentialId == null ? 1 : maxSequentialId + 1);
    }

    // ICT-341: Display ID 자동 생성 (프로젝트코드-넘버 형식)
    if (entity.getDisplayId() == null || entity.getDisplayId().trim().isEmpty()) {
      String generatedDisplayId = displayIdService.generateDisplayId(entity);
      entity.setDisplayId(generatedDisplayId);
    }

    TestCase savedEntity = testCaseRepository.save(entity);

    // ICT-349: 새 테스트케이스 생성 시 초기 버전 생성 이벤트 발행
    try {
      TestCaseVersionEvent event =
          new TestCaseVersionEvent(this, savedEntity.getId(), "CREATE", "초기 테스트케이스 생성");
      eventPublisher.publishEvent(event);
    } catch (Exception e) {
      log.error("ICT-349: 테스트케이스 생성 이벤트 발행 실패: {}, error: {}", savedEntity.getId(), e.getMessage());
    }

    // ICT-388: TestCase를 RAG 시스템에 벡터화하여 등록
    vectorizeTestCaseToRAG(savedEntity);

    return savedEntity;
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
            deleteTestCaseFromRAG(id);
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

    for (String id : ids) {
      try {
        deleteTestCase(id);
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

  @Transactional
  public TestCase updateTestCase(String id, TestCaseDto testCaseDto) {
    // 프로젝트 편집 권한 검사 (수정 권한)
    if (testCaseDto.getProjectId() != null && !testCaseDto.getProjectId().isEmpty()) {
      if (!projectSecurityService.canEditProject(testCaseDto.getProjectId())) {
        throw new AccessDeniedException(
            "No permission to edit the project: " + testCaseDto.getProjectId());
      }
    }

    Map<String, String> errors = new HashMap<>();

    if (testCaseDto.getName() == null || testCaseDto.getName().trim().isEmpty()) {
      errors.put("name", "Name is required");
    }
    if (testCaseDto.getProjectId() == null || testCaseDto.getProjectId().isEmpty()) {
      errors.put("projectId", "Project ID is required");
    }
    if (testCaseDto.getDescription() != null && testCaseDto.getDescription().length() > 10000) {
      errors.put("description", "Description must be 10,000 characters or less");
    }
    Project project =
        projectRepository
            .findById(testCaseDto.getProjectId())
            .orElseThrow(() -> new IllegalArgumentException("Invalid project ID"));

    // 프론트엔드의 가상 폴더 ID(고아 노드)인 경우 Import폴더로 매핑
    if (TestCaseConstants.ORPHANED_ITEMS_FOLDER_ID.equals(testCaseDto.getParentId())) {
      testCaseDto.setParentId(getOrCreateImportFolder(project));
    }

    // "null" 또는 "undefined" 문자열이 넘어온 경우 실제 null로 변환
    if ("null".equals(testCaseDto.getParentId()) || "undefined".equals(testCaseDto.getParentId())) {
      testCaseDto.setParentId(null);
    }

    if (testCaseDto.getParentId() != null && !testCaseDto.getParentId().isEmpty()) {
      boolean isParentValid =
          testCaseRepository
              .findById(testCaseDto.getParentId())
              .map(
                  parent -> {
                    if (!"folder".equals(parent.getType())) {
                      errors.put("parentId", "Parent must be a folder");
                      return false;
                    }
                    return true;
                  })
              .orElseGet(
                  () -> {
                    errors.put("parentId", "Parent folder not found.");
                    return false;
                  });

      // 유효하지 않은 부모 ID인 경우 즉시 에러 발생 (고아 노드 방지)
      if (!isParentValid) {
        throw new ResourceNotValidException("Validation failed", errors);
      }
    }

    // 중복 이름 검증 (자기 자신 제외) - 빈 문자열도 NULL로 처리
    String normalizedParentId =
        (testCaseDto.getParentId() == null || testCaseDto.getParentId().trim().isEmpty())
            ? null
            : testCaseDto.getParentId().trim();
    String normalizedName = testCaseDto.getName() != null ? testCaseDto.getName().trim() : "";

    // 중복 검증 비활성화 - 스프레드시트 일괄 수정 시 순서 문제로 false positive 발생
    // 다른 폴더에 같은 이름 허용, 같은 폴더 내에서만 중복 체크하지만 일괄 수정 시 충돌 발생
    log.debug(
        "중복 검증 스킵 - projectId: {}, name: '{}', parentId: '{}', type: {}, excludeId: {}",
        testCaseDto.getProjectId(),
        normalizedName,
        normalizedParentId,
        testCaseDto.getType(),
        id);

    if (!errors.isEmpty()) {
      throw new ResourceNotValidException("Validation failed", errors);
    }

    TestCase entity =
        testCaseRepository
            .findById(id)
            .orElseThrow(() -> new RuntimeException("TestCase not found"));

    // ICT-446: 요청의 projectId 가 아니라 DB 에 저장된 케이스의 프로젝트로도 편집 권한을 검사한다.
    if (entity.getProject() == null
        || !projectSecurityService.canEditProject(entity.getProject().getId())) {
      throw new AccessDeniedException("No permission to edit the test case: " + id);
    }

    // 기존 tags 백업 (null check)
    List<String> oldTags =
        entity.getTags() != null ? new ArrayList<>(entity.getTags()) : new ArrayList<>();

    // 기존 parentId 저장
    String oldParentId = entity.getParentId();

    TestCaseMapper.updateEntityFromDto(testCaseDto, entity);
    entity.setProject(project);

    // 태그 전파 로직 (ICT-TagPropagation): 폴더인 경우, 추가된 태그를 하위 항목에 전파
    if ("folder".equals(entity.getType())) {
      List<String> newTags = entity.getTags() != null ? entity.getTags() : new ArrayList<>();
      List<String> addedTags =
          newTags.stream().filter(tag -> !oldTags.contains(tag)).collect(Collectors.toList());

      if (!addedTags.isEmpty()) {
        log.info("폴더 태그 전파 시작: folderId={}, addedTags={}", entity.getId(), addedTags);
        propagateTags(entity.getId(), addedTags);
        log.info("폴더 태그 전파 완료: folderId={}", entity.getId());
      }
    }

    // parentId가 변경되었으면 displayOrder 재조정
    String newParentId = entity.getParentId();
    boolean parentChanged = !Objects.equals(oldParentId, newParentId);

    if (parentChanged) {
      // 현재 테스트케이스를 제외한 최대 displayOrder 구하기
      Integer maxOrder =
          testCaseRepository.findByParentIdOrderByDisplayOrder(newParentId).stream()
              .filter(tc -> !tc.getId().equals(entity.getId())) // 현재 테스트케이스 제외
              .mapToInt(TestCase::getDisplayOrder)
              .max()
              .orElse(0);
      entity.setDisplayOrder(maxOrder + 1);
    } else if (testCaseDto.getDisplayOrder() == null) {
      // displayOrder가 null이면 기존 값 유지 (변경 없음)
      // 이미 entity에 기존 displayOrder가 있으므로 아무것도 하지 않음
    }

    entity.setUpdatedAt(LocalDateTime.now());

    // 수정자 정보 설정
    String currentUser = getCurrentUsername();
    entity.setUpdatedBy(currentUser);
    log.info("테스트케이스 수정자 정보 설정: id={}, updatedBy={}", entity.getId(), currentUser);

    // ICT-341: Display ID는 기존 테스트케이스 수정 시에는 변경하지 않음
    // (Display ID는 생성 시에만 할당되고 이후 변경되지 않음)

    // displayOrder 충돌 처리: 같은 parentId 내에서 중복 발생 시 자동 재조정
    TestCase updatedEntity;
    try {
      updatedEntity = testCaseRepository.save(entity);
    } catch (Exception e) {
      // displayOrder 충돌 발생 시 자동으로 최대값+1로 재할당
      // 예외 메시지 전체를 문자열로 변환하여 검사 (중첩된 예외 포함)
      String fullErrorMessage =
          e.toString() + (e.getCause() != null ? e.getCause().toString() : "");
      if (fullErrorMessage.contains(TestCaseConstants.DISPLAY_ORDER_UNIQUE_CONSTRAINT)
          || fullErrorMessage.contains("DISPLAY_ORDER")
          || fullErrorMessage.contains(TestCaseConstants.PG_UNIQUE_VIOLATION_SQLSTATE)) {
        log.warn(
            "displayOrder 충돌 발생, 자동 재조정: parentId={}, displayOrder={}, error={}",
            entity.getParentId(),
            entity.getDisplayOrder(),
            e.getMessage());
        Integer maxOrder =
            testCaseRepository.findByParentIdOrderByDisplayOrder(entity.getParentId()).stream()
                .filter(tc -> !tc.getId().equals(entity.getId()))
                .mapToInt(TestCase::getDisplayOrder)
                .max()
                .orElse(0);
        entity.setDisplayOrder(maxOrder + 1);
        log.info(
            "displayOrder 자동 재할당: {} -> {}",
            testCaseDto.getDisplayOrder(),
            entity.getDisplayOrder());
        updatedEntity = testCaseRepository.save(entity);
      } else {
        log.error("Update failed with non-displayOrder error: {}", fullErrorMessage);
        throw e; // 다른 예외는 그대로 던짐
      }
    }

    // 저장 후 수정자 정보 확인 로그
    log.info(
        "테스트케이스 업데이트 완료: id={}, name={}, updatedBy={}, createdBy={}",
        updatedEntity.getId(),
        updatedEntity.getName(),
        updatedEntity.getUpdatedBy(),
        updatedEntity.getCreatedBy());

    // ICT-349: 테스트케이스 수정 시 새 버전 생성 이벤트 발행
    try {
      String changeSummary = TestCaseServiceSupport.generateChangeSummary(testCaseDto);
      TestCaseVersionEvent event =
          new TestCaseVersionEvent(this, updatedEntity.getId(), "UPDATE", changeSummary);
      eventPublisher.publishEvent(event);
      log.info("ICT-349: 테스트케이스 수정 이벤트 발행: {}", updatedEntity.getId());
    } catch (Exception e) {
      log.error(
          "ICT-349: 테스트케이스 수정 이벤트 발행 실패: {}, error: {}", updatedEntity.getId(), e.getMessage());
    }

    // ICT-388: TestCase를 RAG 시스템에 벡터화하여 재등록 (내용 갱신)
    vectorizeTestCaseToRAG(updatedEntity);

    return updatedEntity;
  }

  /**
   * 태그 재귀 전파 메서드
   *
   * @param parentId 부모 폴더 ID
   * @param tagsToAdd 추가할 태그 목록
   */
  private void propagateTags(String parentId, List<String> tagsToAdd) {
    if (tagsToAdd == null || tagsToAdd.isEmpty()) return;

    List<TestCase> children = testCaseRepository.findByParentId(parentId);
    for (TestCase child : children) {
      // 자식 태그 업데이트
      List<String> childTags = child.getTags();
      if (childTags == null) {
        childTags = new ArrayList<>();
      }
      // 중복 없이 태그 추가
      boolean changed = false;
      for (String tag : tagsToAdd) {
        if (!childTags.contains(tag)) {
          childTags.add(tag);
          changed = true;
        }
      }

      if (changed) {
        child.setTags(childTags);
        child.setUpdatedAt(LocalDateTime.now());
        child.setUpdatedBy(getCurrentUsername()); // 시스템 또는 상위 수정자
        testCaseRepository.save(child);
        log.debug("태그 전파 적용: childId={}, tags={}", child.getId(), tagsToAdd);
      }

      // 자식이 폴더인 경우 재귀 호출
      if ("folder".equals(child.getType())) {
        propagateTags(child.getId(), tagsToAdd);
      }
    }
  }

  @Transactional
  public List<TestCase> importFromCsv(InputStream is, String projectId, CsvMappingConfig config) {
    return importService.importFromCsv(is, projectId, config);
  }

  @Transactional
  public List<TestCase> importFromExcel(InputStream is, String projectId, CsvMappingConfig config) {
    return importService.importFromExcel(is, projectId, config);
  }

  @Transactional
  public List<TestCase> importFromGoogleSheet(
      String spreadsheetId, String sheetName, String projectId, CsvMappingConfig config)
      throws IOException, GeneralSecurityException {
    return importService.importFromGoogleSheet(spreadsheetId, sheetName, projectId, config);
  }

  @Transactional
  public List<TestCase> importFromStandardCsv(InputStream is, String projectId) {
    return standardImportService.importFromStandardCsv(is, projectId);
  }

  @Transactional
  public List<TestCase> importFromStandardExcel(InputStream is, String projectId) {
    return standardImportService.importFromStandardExcel(is, projectId);
  }

  @Transactional
  public List<TestCase> importFromJson(InputStream is, String projectId) {
    return standardImportService.importFromJson(is, projectId);
  }

  public ImportValidationResultDto validateImport(InputStream is, String format, String projectId) {
    return standardImportService.validateImport(is, format, projectId);
  }

  /** Import 또는 미할당 테스트케이스 보관용 폴더를 조회하거나 새로 생성합니다. */
  private String getOrCreateImportFolder(Project project) {
    return support.getOrCreateImportFolder(project);
  }

  public static class CsvImportException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    @SuppressWarnings("serial")
    private final List<Map<String, Object>> errors;

    public CsvImportException(String message, List<Map<String, Object>> errors) {
      super(message);
      this.errors = errors;
    }

    public List<Map<String, Object>> getErrors() {
      return errors;
    }
  }

  /** 테스트케이스와 각 스텝을 구글 시트로 내보낸다. 스텝마다 한 행씩 만든다. */
  @Transactional
  public void exportTestCasesToGoogleSheet(String SPREADSHEET_ID, String SHEET_NAME)
      throws IOException, GeneralSecurityException {
    exportService.exportTestCasesToGoogleSheet(SPREADSHEET_ID, SHEET_NAME);
  }

  /** 샘플 CSV 바이트 생성 (BOM 포함 UTF-8) */
  public byte[] generateSampleCsv() throws IOException {
    return exportService.generateSampleCsv();
  }

  /** 샘플 Excel 바이트 생성 */
  public byte[] generateSampleExcel() throws IOException {
    return exportService.generateSampleExcel();
  }

  /** 샘플 JSON 문자열 생성 */
  public String generateSampleJson() {
    return exportService.generateSampleJson();
  }

  /** 프로젝트 테스트케이스 → importable CSV bytes */
  public byte[] exportToCsvBytes(String projectId) throws IOException {
    return exportService.exportToCsvBytes(projectId);
  }

  /** 프로젝트 테스트케이스 → importable Excel bytes */
  public byte[] exportToExcelBytes(String projectId) throws IOException {
    return exportService.exportToExcelBytes(projectId);
  }

  /** 프로젝트 테스트케이스 → importable JSON string */
  public String exportToJsonString(String projectId) {
    return exportService.exportToJsonString(projectId);
  }

  /** 프로젝트 테스트케이스 → Google Sheets export (표준 헤더) */
  @Transactional
  public void exportToGoogleSheetByProject(
      String projectId, String spreadsheetId, String sheetName, String userId) throws Exception {
    exportService.exportToGoogleSheetByProject(projectId, spreadsheetId, sheetName, userId);
  }

  /**
   * 배치 저장 메서드 ICT-373: 스프레드시트 일괄 저장 배치 처리 최적화
   *
   * @param testCaseDtos 저장할 테스트케이스 목록
   * @return 배치 저장 결과
   */
  @Transactional
  public com.testcase.testcasemanagement.dto.BatchSaveResult batchSaveTestCases(
      List<com.testcase.testcasemanagement.dto.TestCaseDto> testCaseDtos) {
    return batchSaveService.batchSaveTestCases(testCaseDtos);
  }

  private String getCurrentUsername() {
    return support.getCurrentUsername();
  }

  private Sheets getSheetsServiceForCurrentUser() throws IOException, GeneralSecurityException {
    return support.getSheetsServiceForCurrentUser();
  }

  private void vectorizeTestCaseToRAG(TestCase testCase) {
    ragIndexService.vectorizeTestCaseToRAG(testCase);
  }

  private void deleteTestCaseFromRAG(String testCaseId) {
    ragIndexService.deleteTestCaseFromRAG(testCaseId);
  }

  /** 사용자가 TestCase 폼에서 "RAG 등록" 버튼을 눌렀을 때 호출된다. */
  @Transactional(readOnly = true)
  public Map<String, Object> vectorizeSingleTestCase(String testCaseId) {
    return ragIndexService.vectorizeSingleTestCase(testCaseId);
  }

  /** 프로젝트(null 이면 전체)의 모든 TestCase 를 RAG 에 등록한다. */
  @Transactional(readOnly = true)
  public Map<String, Object> vectorizeAllTestCases(String projectId) {
    return ragIndexService.vectorizeAllTestCases(projectId);
  }

  // ==================== STANDARD FORMAT IMPORT / EXPORT ====================

  // -------- 표준 형식 CSV Import --------

  // -------- 표준 형식 Excel Import --------

  // -------- 표준 형식 JSON Import --------

  // -------- 공통 표준 Import 처리 --------

  // -------- 사전 검증 --------

  // -------- Export (importable 표준 형식) --------

}
