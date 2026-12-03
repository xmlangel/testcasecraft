// src/main/java/com/testcase/testcasemanagement/service/TestCaseService.java

package com.testcase.testcasemanagement.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.api.services.sheets.v4.Sheets;
import com.google.api.services.sheets.v4.model.ClearValuesRequest;
import com.google.api.services.sheets.v4.model.ValueRange;
import com.opencsv.CSVWriter;
import com.testcase.testcasemanagement.dto.ImportValidationResultDto;
import com.testcase.testcasemanagement.dto.TestCaseDto;
import com.testcase.testcasemanagement.event.TestCaseVersionEvent;
import com.testcase.testcasemanagement.exception.ResourceNotValidException;
import com.testcase.testcasemanagement.mapper.TestCaseMapper;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.TestStep;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.repository.TestCaseAttachmentRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import com.testcase.testcasemanagement.util.CsvMappingConfig;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class TestCaseService {
  /** 스레드 안전하므로 메서드마다 만들지 않고 하나를 재사용한다. 스프링 빈과 설정이 달라 빈으로 바꾸지 않는다. */
  private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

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
      TestCaseStandardImportService standardImportService) {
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
  }

  public List<TestCase> getAllTestCases() {
    List<TestCase> testCases = testCaseRepository.findAllWithSteps();

    // 1순위: projectId 오름차순, 2순위: displayOrder 오름차순 정렬
    testCases.sort(
        Comparator.comparing(
                (TestCase tc) ->
                    tc.getProject() != null && tc.getProject().getId() != null
                        ? tc.getProject().getId()
                        : "")
            .thenComparing(tc -> tc.getDisplayOrder() != null ? tc.getDisplayOrder() : 0));

    return testCases;
  }

  public List<TestCase> getTestCasesByParentId(String parentId) {
    return testCaseRepository.findByParentId(parentId);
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

  public TestCase findById(String id) {
    return testCaseRepository
        .findByIdWithSteps(id)
        .orElseThrow(() -> new RuntimeException("Test case not found: " + id));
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

  public Optional<TestCase> getTestCaseById(String id) {
    return testCaseRepository.findById(id);
  }

  public List<TestCase> getTestCasesByProjectId(String projectId) {
    if (!projectSecurityService.canAccessProject(projectId)) {
      throw new AccessDeniedException("No permission to access the project: " + projectId);
    }
    return testCaseRepository.findAllByProjectIdWithSteps(projectId);
  }

  /** 프로젝트 내에서 사용된 모든 테스트케이스 태그를 알파벳 순으로 조회한다. */
  public Set<String> getProjectTags(String projectId) {
    if (!projectSecurityService.canAccessProject(projectId)) {
      throw new AccessDeniedException("No permission to access the project: " + projectId);
    }
    List<TestCase> testCases = testCaseRepository.findByProjectId(projectId);
    return testCases.stream()
        .filter(tc -> tc.getTags() != null)
        .flatMap(tc -> tc.getTags().stream())
        .filter(tag -> tag != null && !tag.trim().isEmpty())
        .map(String::trim)
        .collect(Collectors.toCollection(TreeSet::new));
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
      String changeSummary = generateChangeSummary(testCaseDto);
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

  private TestCaseDto toDtoWithParentName(TestCase entity) {
    return toDtoWithParentName(entity, null);
  }

  private TestCaseDto toDtoWithParentName(TestCase entity, Map<String, String> pathCache) {
    TestCaseDto dto = TestCaseMapper.toDto(entity);
    if (entity.getParentId() == null) {
      dto.setParentName("상위없음");
    } else {
      // 전체 폴더 경로 구성 (캐시 활용)
      String fullPath = buildFullFolderPath(entity.getParentId(), pathCache);
      dto.setParentName(fullPath);
    }

    // ICT-388: RAG 벡터화 상태 설정 (folder는 제외)
    if (!"folder".equals(entity.getType())) {
      try {
        // TODO: RAG 서비스의 bulk 조회 기능이 필요함. 현재는 N+1 존재.
        boolean vectorized = ragService.isTestCaseVectorized(entity.getId());
        dto.setRagVectorized(vectorized);
      } catch (Exception e) {
        log.warn("RAG 벡터화 상태 확인 실패: testCaseId={}", entity.getId(), e);
        dto.setRagVectorized(false);
      }
    } else {
      dto.setRagVectorized(null); // folder는 벡터화 대상이 아님
    }

    return dto;
  }

  private String buildFullFolderPath(String parentId) {
    return buildFullFolderPath(parentId, null);
  }

  /** 테스트케이스의 전체 폴더 경로를 구성합니다. 예: "폴더A >> 하위폴더1 >> 하위폴더2" pathCache를 전달받아 중복 조회를 방지합니다. */
  private String buildFullFolderPath(String parentId, Map<String, String> pathCache) {
    if (parentId == null) {
      return "상위없음";
    }

    List<String> pathElements = new ArrayList<>();
    String currentId = parentId;

    // 루트까지 거슬러 올라가며 경로 구성
    while (currentId != null) {
      // 캐시 확인
      if (pathCache != null && pathCache.containsKey(currentId)) {
        pathElements.add(0, pathCache.get(currentId));
        break;
      }

      Optional<TestCase> parentOpt = testCaseRepository.findById(currentId);
      if (parentOpt.isPresent()) {
        TestCase parent = parentOpt.get();
        String name = parent.getName();
        pathElements.add(name);

        // 캐시에 저장 (이후 다른 테스트케이스에서 활용 가능)
        if (pathCache != null) {
          pathCache.put(currentId, name);
        }

        currentId = parent.getParentId();
      } else {
        break;
      }
    }

    // pathCache가 없을 때만 reverse 수행 (위에서 순서대로 넣었으므로)
    if (pathCache == null) {
      Collections.reverse(pathElements);
    }

    // ">>" 구분자로 연결
    return pathElements.isEmpty() ? "상위없음" : String.join(" >> ", pathElements);
  }

  /** 시스템 전체 테스트케이스 조회 (프로젝트 스코프 없음) — 시스템 ADMIN만 허용 */
  public List<TestCaseDto> getAllTestCasesWithParentName() {
    if (!projectSecurityService.isSystemAdmin()) {
      throw new AccessDeniedException("Only system administrators can retrieve all test cases.");
    }
    List<TestCase> entities = getAllTestCases();
    Map<String, String> pathCache = new HashMap<>();
    return entities.stream()
        .map(e -> toDtoWithParentName(e, pathCache))
        .collect(Collectors.toList());
  }

  /** 시스템 전체 테스트케이스 트리 조회 (프로젝트 스코프 없음) — 시스템 ADMIN만 허용 */
  public List<TestCase> getAllTestCasesForTree() {
    if (!projectSecurityService.isSystemAdmin()) {
      throw new AccessDeniedException("Only system administrators can retrieve all test cases.");
    }
    return getAllTestCases();
  }

  public TestCaseDto getTestCaseDtoById(String id) {
    TestCase entity = findById(id);
    if (entity.getProject() != null
        && !projectSecurityService.canAccessProject(entity.getProject().getId())) {
      throw new AccessDeniedException(
          "No permission to access the project: " + entity.getProject().getId());
    }
    return toDtoWithParentName(entity);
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

  /** 테스트케이스와 각 스텝을 구글 시트로 내보낸다. 각 테스트케이스의 스텝이 여러 개면, 동일한 테스트케이스 정보에 step 정보만 다르게 여러 행이 생성된다. */
  @Transactional
  public void exportTestCasesToGoogleSheet(String SPREADSHEET_ID, String SHEET_NAME)
      throws IOException, GeneralSecurityException {
    String RANGE = SHEET_NAME + "!A1";
    List<TestCase> testCases = getAllTestCases();

    List<List<Object>> values = new ArrayList<>();
    // 헤더 정의 (요구 순서)
    values.add(
        List.of(
            "ProjectID",
            "ID",
            "DisplayID",
            "프로젝트이름",
            "Type",
            "Displayorder",
            "Name",
            "Description",
            "Precondition",
            "Stepnumber",
            "StepDescription",
            "StepExpectedResult",
            "Expectresult"));

    for (TestCase tc : testCases) {
      String projectId = tc.getProject() != null ? tc.getProject().getId() : "";
      String projectName = tc.getProject() != null ? tc.getProject().getName() : "";
      String precondition = tc.getPreCondition() != null ? tc.getPreCondition() : "";
      String expectedResults = tc.getExpectedResults() != null ? tc.getExpectedResults() : "";

      // 줄바꿈(\n) 포함 값은 그대로 사용
      String description = tc.getDescription() != null ? tc.getDescription() : "";

      List<TestStep> steps = tc.getSteps();
      if (steps != null && !steps.isEmpty()) {
        for (TestStep step : steps) {
          String stepDescription = step.getDescription() != null ? step.getDescription() : "";
          String stepExpectedResult =
              step.getExpectedResult() != null ? step.getExpectedResult() : "";

          values.add(
              List.of(
                  projectId,
                  tc.getId(),
                  tc.getDisplayId() != null ? tc.getDisplayId() : "",
                  projectName,
                  tc.getType(),
                  tc.getDisplayOrder() != null ? tc.getDisplayOrder() : "",
                  tc.getName(),
                  description,
                  precondition,
                  step.getStepNumber(),
                  stepDescription,
                  stepExpectedResult,
                  expectedResults));
        }
      } else {
        // 스텝이 없는 경우 빈 값으로
        values.add(
            List.of(
                projectId,
                tc.getId(),
                tc.getDisplayId() != null ? tc.getDisplayId() : "",
                projectName,
                tc.getType(),
                tc.getDisplayOrder() != null ? tc.getDisplayOrder() : "",
                tc.getName(),
                description,
                precondition,
                "", // Stepnumber
                "", // StepDescription
                "", // StepExpectedResult
                expectedResults));
      }
    }

    Sheets sheetsService = getSheetsServiceForCurrentUser();
    // 기존 데이터 클리어
    sheetsService
        .spreadsheets()
        .values()
        .clear(SPREADSHEET_ID, SHEET_NAME, new ClearValuesRequest())
        .execute();

    // 데이터 작성
    ValueRange body = new ValueRange().setValues(values);
    sheetsService
        .spreadsheets()
        .values()
        .update(SPREADSHEET_ID, RANGE, body)
        .setValueInputOption("RAW")
        .execute();
  }

  /** ICT-349: 테스트케이스 변경 사항 요약 생성 */
  private String generateChangeSummary(TestCaseDto dto) {
    List<String> changes = new ArrayList<>();

    if (dto.getName() != null) {
      changes.add("testcase.version.summary.updated|field:testcase.version.field.name");
    }
    if (dto.getDescription() != null) {
      changes.add("testcase.version.summary.updated|field:testcase.version.field.description");
    }
    if (dto.getSteps() != null && !dto.getSteps().isEmpty()) {
      changes.add("testcase.version.summary.steps_updated|count:" + dto.getSteps().size());
    }
    if (dto.getExpectedResults() != null) {
      changes.add("testcase.version.summary.updated|field:testcase.version.field.expectedResults");
    }
    if (dto.getPreCondition() != null) {
      changes.add("testcase.version.summary.updated|field:testcase.version.field.preCondition");
    }
    if (dto.getPostCondition() != null) {
      changes.add("testcase.version.summary.updated|field:testcase.version.field.postCondition");
    }
    // Priority field is not available in TestCaseDto directly, but if it were:
    // if (dto.getPriority() != null) {
    // changes.add("testcase.version.summary.updated|field:testcase.version.field.priority"); }

    if (dto.getParentId() != null) {
      changes.add("testcase.version.field.folder");
    }

    if (changes.isEmpty()) {
      return "testcase.versionHistory.changeType.update";
    }

    return String.join("; ", changes);
  }

  /**
   * 배치 저장 메서드 ICT-373: 스프레드시트 일괄 저장 배치 처리 최적화
   *
   * <p>JPA의 saveAll()과 flush()를 사용하여 bulk insert/update 최적화
   *
   * @param testCaseDtos 저장할 테스트케이스 목록
   * @return 배치 저장 결과
   */
  @Transactional
  public com.testcase.testcasemanagement.dto.BatchSaveResult batchSaveTestCases(
      List<com.testcase.testcasemanagement.dto.TestCaseDto> testCaseDtos) {

    // 모든 항목의 프로젝트에 대한 편집 권한 검사 (ICT-446)
    // - projectId 가 빈 항목이 하나라도 있으면 검사를 건너뛰지 않고 배치 전체를 거부한다.
    // - 기존 케이스 수정은 요청 값이 아니라 DB 에 저장된 케이스의 프로젝트로도 검사한다.
    Set<String> projectIds = new HashSet<>();
    for (int i = 0; i < testCaseDtos.size(); i++) {
      com.testcase.testcasemanagement.dto.TestCaseDto dto = testCaseDtos.get(i);
      if (dto.getProjectId() == null || dto.getProjectId().trim().isEmpty()) {
        throw new IllegalArgumentException("projectId is required (index " + i + ")");
      }
      projectIds.add(dto.getProjectId());

      boolean isExisting = dto.getId() != null && !dto.getId().startsWith("temp-");
      if (isExisting) {
        // 없는 케이스는 아래 변환 단계에서 항목별 오류로 기록된다.
        Optional<TestCase> stored = testCaseRepository.findById(dto.getId());
        if (stored.isPresent()) {
          if (stored.get().getProject() == null) {
            throw new AccessDeniedException("No permission to edit the test case: " + dto.getId());
          }
          projectIds.add(stored.get().getProject().getId());
        }
      }
    }
    for (String projectId : projectIds) {
      if (!projectSecurityService.canEditProject(projectId)) {
        throw new AccessDeniedException("No permission to edit the project: " + projectId);
      }
    }

    com.testcase.testcasemanagement.dto.BatchSaveResult.BatchSaveResultBuilder resultBuilder =
        com.testcase.testcasemanagement.dto.BatchSaveResult.builder()
            .totalCount(testCaseDtos.size())
            .successCount(0)
            .failureCount(0);

    List<com.testcase.testcasemanagement.dto.TestCaseDto> savedTestCases = new ArrayList<>();
    List<com.testcase.testcasemanagement.dto.BatchSaveResult.BatchError> errors = new ArrayList<>();

    try {
      // 1단계: DTO를 Entity로 변환 (유효성 검사 포함)
      List<TestCase> testCaseEntities = new ArrayList<>();
      Map<Integer, com.testcase.testcasemanagement.dto.TestCaseDto> indexToDtoMap = new HashMap<>();

      // ICT-373 수정: 배치 내에서 sequentialId 및 displayOrder 추적 (프로젝트/부모별)
      Map<String, Integer> projectMaxSeqIdMap = new HashMap<>();
      Map<String, Integer> parentMaxOrderMap = new HashMap<>();

      for (int i = 0; i < testCaseDtos.size(); i++) {
        com.testcase.testcasemanagement.dto.TestCaseDto dto = testCaseDtos.get(i);
        try {
          // 현재 사용자 정보 (공통 사용)
          String currentUser = getCurrentUsername();

          // 기존 엔티티 찾기 또는 새 엔티티 생성
          TestCase entity;
          boolean isNewEntity = (dto.getId() == null || dto.getId().startsWith("temp-"));

          if (!isNewEntity) {
            // 기존 테스트케이스 업데이트
            entity =
                testCaseRepository
                    .findById(dto.getId())
                    .orElseThrow(
                        () -> new IllegalArgumentException("Test case not found: " + dto.getId()));

            // 기존 데이터 마이그레이션: version이 null이면 0으로 초기화 (네이티브 쿼리 사용)
            if (entity.getVersion() == null) {
              log.info("버전 정보가 없는 레코드 발견. 초기화 진행: {}", entity.getId());
              // 네이티브 쿼리로 직접 업데이트 (Hibernate 우회)
              testCaseRepository.initializeVersion(entity.getId());
              // 영속성 컨텍스트 초기화하여 DB에서 다시 로드하도록 유도
              entityManager.refresh(entity);
            }

            // 버전 체크 (낙관적 락)
            if (dto.getVersion() != null
                && entity.getVersion() != null
                && !dto.getVersion().equals(entity.getVersion())) {
              throw new RuntimeException(
                  "The data was modified by another user. Please refresh and try again.");
            }

            // 업데이트 로직 (updateEntityFromDto 호출)
            updateEntityFromDto(entity, dto);

            // 수정자 정보 설정
            entity.setUpdatedBy(currentUser);
            log.info(
                "배치 저장 - 기존 테스트케이스 수정자 정보 설정: id={}, name={}, updatedBy={}",
                entity.getId(),
                dto.getName(),
                currentUser);

          } else {
            // 새 테스트케이스 생성
            entity = com.testcase.testcasemanagement.mapper.TestCaseMapper.toEntity(dto);

            // 신규 엔티티 처리: ID를 null로 설정하여 Hibernate가 생성하게 함 (버전 관리 자동화)
            if (entity.getId() == null || entity.getId().startsWith("temp-")) {
              entity.setId(null);
            }

            // 프로젝트 설정
            if (dto.getProjectId() != null) {
              entity.setProject(
                  projectRepository
                      .findById(dto.getProjectId())
                      .orElseThrow(
                          () ->
                              new IllegalArgumentException(
                                  "Project not found: " + dto.getProjectId())));
            }

            // 부모 설정 및 고아 노드 방지 (방안 2)
            if (dto.getParentId() != null && !dto.getParentId().trim().isEmpty()) {
              String parentId = dto.getParentId().trim();
              // DB에 부모가 실제로 존재하는지, 폴더인지 확인
              boolean isParentValid =
                  testCaseRepository
                      .findById(parentId)
                      .map(parent -> "folder".equals(parent.getType()))
                      .orElse(false);

              if (isParentValid) {
                entity.setParentId(parentId);
              } else {
                log.warn("배치 저장 - 유효하지 않은 parentId 발견: {}. Import폴더로 이동 처리합니다.", parentId);
                // Import폴더 찾기 또는 생성
                String importFolderId = getOrCreateImportFolder(entity.getProject());
                entity.setParentId(importFolderId);
              }
            }

            // 기본값 설정
            entity.setCreatedAt(java.time.LocalDateTime.now());

            // 작성자 정보 설정 (신규 생성)
            entity.setCreatedBy(currentUser);
            entity.setUpdatedBy(currentUser);
            log.info(
                "배치 저장 - 신규 테스트케이스 작성자 정보 설정: name={}, createdBy={}, updatedBy={}",
                dto.getName(),
                currentUser,
                currentUser);

            // ICT-373 수정: 순차 ID 자동 생성 (배치 내에서 증가 추적)
            if (entity.getSequentialId() == null) {
              String projectId = entity.getProject().getId();

              // 프로젝트별로 최대 sequentialId 캐싱 (첫 번째 조회만 DB 접근)
              if (!projectMaxSeqIdMap.containsKey(projectId)) {
                // 다른 저장과 순번이 겹치지 않도록 커밋까지 프로젝트를 잠근다.
                projectRepository.findByIdForUpdate(projectId);
                Integer maxSequentialId =
                    testCaseRepository.findMaxSequentialIdByProjectId(projectId);
                projectMaxSeqIdMap.put(projectId, maxSequentialId == null ? 0 : maxSequentialId);
                log.info(
                    "배치 저장 - 프로젝트 {}의 현재 최대 순차 ID: {}",
                    projectId,
                    projectMaxSeqIdMap.get(projectId));
              }

              // 배치 내에서 순차적으로 증가
              Integer newSeqId = projectMaxSeqIdMap.get(projectId) + 1;
              projectMaxSeqIdMap.put(projectId, newSeqId);
              entity.setSequentialId(newSeqId);

              log.info(
                  "배치 저장 - 새 테스트케이스에 순차 ID 할당: {} (프로젝트: {}, 배치 내 {}번째)",
                  newSeqId,
                  projectId,
                  i + 1);
            }

            // Display ID 자동 생성 (프로젝트코드-넘버 형식)
            if (entity.getDisplayId() == null || entity.getDisplayId().trim().isEmpty()) {
              String generatedDisplayId = displayIdService.generateDisplayId(entity);
              entity.setDisplayId(generatedDisplayId);
              log.info(
                  "배치 저장 - 새 테스트케이스에 Display ID 할당: {} (프로젝트: {})",
                  generatedDisplayId,
                  entity.getProject().getId());
            }

            // ICT-OrderReset: 신규 엔티티의 순서 자동 할당 (null인 경우)
            if (entity.getDisplayOrder() == null) {
              String parentId = entity.getParentId();
              String parentKey = (parentId == null) ? "root" : parentId;

              if (!parentMaxOrderMap.containsKey(parentKey)) {
                Integer maxOrder = testCaseRepository.findMaxDisplayOrderByParentId(parentId);
                parentMaxOrderMap.put(parentKey, maxOrder == null ? 0 : maxOrder);
              }

              Integer newOrder = parentMaxOrderMap.get(parentKey) + 1;
              parentMaxOrderMap.put(parentKey, newOrder);
              entity.setDisplayOrder(newOrder);

              log.info("배치 저장 - 새 테스트케이스에 순서 할당: {} (부모: {})", newOrder, parentKey);
            }
          }

          // 모든 항목에 대해 업데이트 시간 설정
          entity.setUpdatedAt(java.time.LocalDateTime.now());
          testCaseEntities.add(entity);
          indexToDtoMap.put(i, dto);

        } catch (Exception e) {
          log.error(
              "DTO 변환 실패 [{}/{}]: {} - {}",
              i + 1,
              testCaseDtos.size(),
              dto.getName(),
              e.getMessage());

          errors.add(
              com.testcase.testcasemanagement.dto.BatchSaveResult.BatchError.builder()
                  .index(i)
                  .testCaseName(dto.getName())
                  .errorMessage("Data validation failed: " + e.getMessage())
                  .errorDetails(e.getClass().getSimpleName())
                  .build());
        }
      }

      // 2단계: JPA saveAll()로 bulk insert/update 실행
      if (!testCaseEntities.isEmpty()) {
        List<TestCase> savedEntities = testCaseRepository.saveAll(testCaseEntities);
        testCaseRepository.flush(); // 즉시 DB에 반영

        // 저장된 엔티티를 DTO로 변환 및 RAG 벡터화
        for (int i = 0; i < savedEntities.size(); i++) {
          TestCase savedEntity = savedEntities.get(i);
          savedTestCases.add(
              com.testcase.testcasemanagement.mapper.TestCaseMapper.toDto(savedEntity));

          // ICT-373: 배치 저장 시 버전 생성 이벤트 발행
          try {
            // 새 테스트케이스인지 확인 (temp- ID로 시작하거나, 저장 전 ID가 null이었던 경우)
            com.testcase.testcasemanagement.dto.TestCaseDto originalDto = indexToDtoMap.get(i);
            boolean isNew =
                (originalDto != null
                    && (originalDto.getId() == null || originalDto.getId().startsWith("temp-")));

            String versionType = isNew ? "CREATE" : "UPDATE";
            String changeSummary =
                isNew ? "testcase.version.summary.initial" : generateChangeSummary(originalDto);

            TestCaseVersionEvent event =
                new TestCaseVersionEvent(this, savedEntity.getId(), versionType, changeSummary);
            eventPublisher.publishEvent(event);

            log.debug(
                "ICT-373: 배치 저장 버전 이벤트 발행 - testCaseId={}, type={}",
                savedEntity.getId(),
                versionType);
          } catch (Exception e) {
            log.error(
                "ICT-373: 배치 저장 버전 이벤트 발행 실패: testCaseId={}, error={}",
                savedEntity.getId(),
                e.getMessage());
          }

          // ICT-388: 일괄 저장 시에도 RAG 벡터화 수행 (folder 제외)
          log.info(
              "ICT-373: 배치 저장 - RAG 벡터화 호출 시작: testCaseId={}, type={}, name={}",
              savedEntity.getId(),
              savedEntity.getType(),
              savedEntity.getName());
          vectorizeTestCaseToRAG(savedEntity);
          log.info("ICT-373: 배치 저장 - RAG 벡터화 호출 완료: testCaseId={}", savedEntity.getId());
        }

        // ICT-373 수정: 1차 캐시 클리어하여 후속 조회 시 최신 DB 상태 보장
        entityManager.clear();
        log.info("배치 저장 완료 및 영속성 컨텍스트 클리어: {}개 엔티티", savedEntities.size());
      }

    } catch (Exception e) {
      log.error("배치 저장 중 예외 발생", e);
      throw new RuntimeException("Batch save failed: " + e.getMessage(), e);
    }

    int successCount = savedTestCases.size();
    int failureCount = errors.size();

    return resultBuilder
        .successCount(successCount)
        .failureCount(failureCount)
        .savedTestCases(savedTestCases)
        .errors(errors)
        .build();
  }

  /** DTO에서 Entity로 업데이트 ICT-373: 배치 처리를 위한 헬퍼 메서드 */
  private void updateEntityFromDto(
      TestCase entity, com.testcase.testcasemanagement.dto.TestCaseDto dto) {
    if (dto.getName() != null) entity.setName(dto.getName());
    if (dto.getDescription() != null) entity.setDescription(dto.getDescription());
    if (dto.getPreCondition() != null) entity.setPreCondition(dto.getPreCondition());
    if (dto.getPostCondition() != null) entity.setPostCondition(dto.getPostCondition());
    if (dto.getIsAutomated() != null) entity.setIsAutomated(dto.getIsAutomated());
    if (dto.getExecutionType() != null) entity.setExecutionType(dto.getExecutionType());
    if (dto.getTestTechnique() != null) entity.setTestTechnique(dto.getTestTechnique());
    if (dto.getExpectedResults() != null) entity.setExpectedResults(dto.getExpectedResults());
    if (dto.getDisplayOrder() != null) entity.setDisplayOrder(dto.getDisplayOrder());
    if (dto.getType() != null) entity.setType(dto.getType());

    // 스텝 업데이트
    if (dto.getSteps() != null) {
      entity.getSteps().clear();
      entity
          .getSteps()
          .addAll(com.testcase.testcasemanagement.mapper.TestCaseMapper.toEntity(dto).getSteps());
    }

    // 부모 업데이트
    if (dto.getParentId() != null) {
      if (dto.getParentId().trim().isEmpty()) {
        entity.setParentId(null);
      } else {
        entity.setParentId(dto.getParentId());
      }
    }

    // 태그 목록 업데이트
    if (dto.getTags() != null) {
      entity.setTags(new ArrayList<>(dto.getTags()));
    }

    // 연결된 RAG 문서 ID 목록 업데이트
    if (dto.getLinkedDocumentIds() != null) {
      entity.setLinkedDocumentIds(new ArrayList<>(dto.getLinkedDocumentIds()));
    }
  }

  private String getCurrentUsername() {
    return support.getCurrentUsername();
  }

  private Sheets getSheetsServiceForCurrentUser() throws IOException, GeneralSecurityException {
    return support.getSheetsServiceForCurrentUser();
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
  private void vectorizeTestCaseToRAG(TestCase testCase) {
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
      String currentUser = getCurrentUsername();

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
  private void deleteTestCaseFromRAG(String testCaseId) {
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

  /**
   * DisplayID로 테스트 케이스 조회 (이전 DisplayID도 지원하는 리다이렉트 기능)
   *
   * @param displayId DisplayID (현재 또는 이전)
   * @param projectId 프로젝트 ID
   * @return 테스트 케이스 (Optional)
   */
  @Transactional(readOnly = true)
  public Optional<TestCase> findByDisplayIdWithRedirect(String displayId, String projectId) {
    if (!projectSecurityService.canAccessProject(projectId)) {
      throw new AccessDeniedException("No permission to access the project: " + projectId);
    }

    // 1. 현재 DisplayID로 조회 시도
    Optional<TestCase> testCase =
        testCaseRepository.findByProjectIdAndDisplayId(projectId, displayId);

    if (testCase.isPresent()) {
      return testCase;
    }

    // 2. 이전 DisplayID인지 확인 (히스토리에서 조회)
    Optional<com.testcase.testcasemanagement.model.DisplayIdHistory> history =
        displayIdHistoryRepository.findLatestByOldDisplayId(displayId);

    if (history.isPresent()) {
      log.info("🔀 DisplayID 리다이렉트: {} -> {}", displayId, history.get().getNewDisplayId());
      // 새 DisplayID로 재조회
      return Optional.of(history.get().getTestCase());
    }

    return Optional.empty();
  }

  // ==================== STANDARD FORMAT IMPORT / EXPORT ====================

  private static final String[] STANDARD_EXPORT_HEADERS = {
    "displayId",
    "type",
    "name",
    "parentPath",
    "description",
    "preCondition",
    "postCondition",
    "priority",
    "executionType",
    "isAutomated",
    "tags"
  };

  /** 샘플 CSV 바이트 생성 (BOM 포함 UTF-8) */
  public byte[] generateSampleCsv() throws IOException {
    ByteArrayOutputStream bos = new ByteArrayOutputStream();
    // UTF-8 BOM
    bos.write(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
    try (OutputStreamWriter osw = new OutputStreamWriter(bos, StandardCharsets.UTF_8);
        CSVWriter writer = new CSVWriter(osw)) {
      // header
      List<String> headers = new ArrayList<>(Arrays.asList(STANDARD_EXPORT_HEADERS));
      headers.addAll(List.of("step1_action", "step1_expected", "step2_action", "step2_expected"));
      writer.writeNext(headers.toArray(new String[0]));
      // sample rows
      for (String[] row : buildSampleDataRows()) {
        writer.writeNext(row);
      }
    }
    return bos.toByteArray();
  }

  /** 샘플 Excel 바이트 생성 */
  public byte[] generateSampleExcel() throws IOException {
    try (Workbook wb = new XSSFWorkbook()) {
      Sheet sheet = wb.createSheet("TestCases");
      List<String> headers = new ArrayList<>(Arrays.asList(STANDARD_EXPORT_HEADERS));
      headers.addAll(List.of("step1_action", "step1_expected", "step2_action", "step2_expected"));
      Row headerRow = sheet.createRow(0);
      for (int i = 0; i < headers.size(); i++) {
        Cell cell = headerRow.createCell(i);
        cell.setCellValue(headers.get(i));
        sheet.setColumnWidth(i, Math.min((headers.get(i).length() + 4) * 256, 10000));
      }
      List<String[]> dataRows = buildSampleDataRows();
      for (int r = 0; r < dataRows.size(); r++) {
        Row row = sheet.createRow(r + 1);
        String[] data = dataRows.get(r);
        for (int c = 0; c < data.length; c++) {
          row.createCell(c).setCellValue(data[c] != null ? data[c] : "");
        }
      }
      ByteArrayOutputStream bos = new ByteArrayOutputStream();
      wb.write(bos);
      return bos.toByteArray();
    }
  }

  /** 샘플 JSON 문자열 생성 */
  public String generateSampleJson() {
    ObjectMapper mapper = JSON_MAPPER;
    ObjectNode root = mapper.createObjectNode();
    root.put("version", "1.0");
    root.put("exportedAt", LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
    root.put("projectCode", "SAMPLE");
    ArrayNode testCases = mapper.createArrayNode();

    // folder
    ObjectNode folder = mapper.createObjectNode();
    folder.put("displayId", "");
    folder.put("type", "folder");
    folder.put("name", "로그인 테스트");
    folder.putNull("parentPath");
    folder.put("description", "");
    folder.put("priority", "MEDIUM");
    folder.put("executionType", "Manual");
    folder.put("isAutomated", false);
    folder.putArray("tags");
    folder.putArray("steps");
    testCases.add(folder);

    // testcase 1
    ObjectNode tc1 = mapper.createObjectNode();
    tc1.put("displayId", "");
    tc1.put("type", "testcase");
    tc1.put("name", "정상 로그인");
    tc1.put("parentPath", "로그인 테스트");
    tc1.put("description", "유효한 자격증명으로 로그인 시도");
    tc1.put("preCondition", "계정이 존재함");
    tc1.put("postCondition", "대시보드가 표시됨");
    tc1.put("priority", "HIGH");
    tc1.put("executionType", "Manual");
    tc1.put("isAutomated", false);
    ArrayNode tags1 = mapper.createArrayNode();
    tags1.add("smoke");
    tags1.add("login");
    tc1.set("tags", tags1);
    ArrayNode steps1 = mapper.createArrayNode();
    ObjectNode s1a = mapper.createObjectNode();
    s1a.put("stepNumber", 1);
    s1a.put("description", "ID/PW 입력");
    s1a.put("expectedResult", "입력 완료");
    ObjectNode s1b = mapper.createObjectNode();
    s1b.put("stepNumber", 2);
    s1b.put("description", "로그인 버튼 클릭");
    s1b.put("expectedResult", "대시보드 이동");
    steps1.add(s1a);
    steps1.add(s1b);
    tc1.set("steps", steps1);
    testCases.add(tc1);

    // testcase 2
    ObjectNode tc2 = mapper.createObjectNode();
    tc2.put("displayId", "");
    tc2.put("type", "testcase");
    tc2.put("name", "잘못된 비밀번호");
    tc2.put("parentPath", "로그인 테스트");
    tc2.put("description", "잘못된 비밀번호로 로그인 시도");
    tc2.put("preCondition", "계정이 존재함");
    tc2.put("postCondition", "오류 메시지가 표시됨");
    tc2.put("priority", "MEDIUM");
    tc2.put("executionType", "Manual");
    tc2.put("isAutomated", false);
    ArrayNode tags2 = mapper.createArrayNode();
    tags2.add("login");
    tags2.add("negative");
    tc2.set("tags", tags2);
    ArrayNode steps2 = mapper.createArrayNode();
    ObjectNode s2a = mapper.createObjectNode();
    s2a.put("stepNumber", 1);
    s2a.put("description", "ID 입력 후 잘못된 PW 입력");
    s2a.put("expectedResult", "입력 완료");
    ObjectNode s2b = mapper.createObjectNode();
    s2b.put("stepNumber", 2);
    s2b.put("description", "로그인 버튼 클릭");
    s2b.put("expectedResult", "오류 메시지 출력");
    steps2.add(s2a);
    steps2.add(s2b);
    tc2.set("steps", steps2);
    testCases.add(tc2);

    root.set("testCases", testCases);
    try {
      return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root);
    } catch (Exception e) {
      throw new RuntimeException("Failed to generate sample JSON", e);
    }
  }

  private List<String[]> buildSampleDataRows() {
    return Arrays.asList(
        new String[] {
          "", "folder", "로그인 테스트", "", "", "", "", "MEDIUM", "Manual", "false", "", "", "", "", ""
        },
        new String[] {
          "",
          "testcase",
          "정상 로그인",
          "로그인 테스트",
          "유효한 자격증명으로 로그인",
          "계정이 존재함",
          "대시보드 표시",
          "HIGH",
          "Manual",
          "false",
          "smoke;login",
          "ID/PW 입력",
          "입력 완료",
          "로그인 버튼 클릭",
          "대시보드 이동"
        },
        new String[] {
          "",
          "testcase",
          "잘못된 비밀번호",
          "로그인 테스트",
          "잘못된 PW로 로그인 시도",
          "계정이 존재함",
          "오류 메시지 표시",
          "MEDIUM",
          "Manual",
          "false",
          "login;negative",
          "ID 입력 후 잘못된 PW 입력",
          "입력 완료",
          "로그인 버튼 클릭",
          "오류 메시지 출력"
        });
  }

  // -------- 표준 형식 CSV Import --------

  // -------- 표준 형식 Excel Import --------

  // -------- 표준 형식 JSON Import --------

  // -------- 공통 표준 Import 처리 --------

  // -------- 사전 검증 --------

  // -------- Export (importable 표준 형식) --------

  /** 프로젝트 테스트케이스 → importable CSV bytes */
  public byte[] exportToCsvBytes(String projectId) throws IOException {
    List<TestCase> testCases = getTestCasesByProjectId(projectId);
    Map<String, String> idToName = buildIdToNameMap(testCases);
    int maxSteps =
        testCases.stream()
            .mapToInt(tc -> tc.getSteps() == null ? 0 : tc.getSteps().size())
            .max()
            .orElse(0);

    ByteArrayOutputStream bos = new ByteArrayOutputStream();
    bos.write(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
    try (OutputStreamWriter osw = new OutputStreamWriter(bos, StandardCharsets.UTF_8);
        CSVWriter writer = new CSVWriter(osw)) {
      List<String> headers = buildExportHeaders(maxSteps);
      writer.writeNext(headers.toArray(new String[0]));
      for (TestCase tc : testCases) {
        writer.writeNext(buildExportRow(tc, idToName, maxSteps));
      }
    }
    return bos.toByteArray();
  }

  /** 프로젝트 테스트케이스 → importable Excel bytes */
  public byte[] exportToExcelBytes(String projectId) throws IOException {
    List<TestCase> testCases = getTestCasesByProjectId(projectId);
    Map<String, String> idToName = buildIdToNameMap(testCases);
    int maxSteps =
        testCases.stream()
            .mapToInt(tc -> tc.getSteps() == null ? 0 : tc.getSteps().size())
            .max()
            .orElse(0);

    try (Workbook wb = new XSSFWorkbook()) {
      Sheet sheet = wb.createSheet("TestCases");
      List<String> headers = buildExportHeaders(maxSteps);
      Row headerRow = sheet.createRow(0);
      for (int i = 0; i < headers.size(); i++) {
        headerRow.createCell(i).setCellValue(headers.get(i));
        sheet.setColumnWidth(i, Math.min((headers.get(i).length() + 6) * 256, 15000));
      }
      for (int r = 0; r < testCases.size(); r++) {
        Row row = sheet.createRow(r + 1);
        String[] data = buildExportRow(testCases.get(r), idToName, maxSteps);
        for (int c = 0; c < data.length; c++) {
          row.createCell(c).setCellValue(data[c] != null ? data[c] : "");
        }
      }
      ByteArrayOutputStream bos = new ByteArrayOutputStream();
      wb.write(bos);
      return bos.toByteArray();
    }
  }

  /** 프로젝트 테스트케이스 → importable JSON string */
  public String exportToJsonString(String projectId) {
    List<TestCase> testCases = getTestCasesByProjectId(projectId);
    Map<String, String> idToName = buildIdToNameMap(testCases);
    Optional<Project> projectOpt = projectRepository.findById(projectId);

    ObjectMapper mapper = JSON_MAPPER;
    ObjectNode root = mapper.createObjectNode();
    root.put("version", "1.0");
    root.put("exportedAt", LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
    root.put(
        "projectCode",
        projectOpt.map(p -> p.getCode() != null ? p.getCode() : p.getName()).orElse("EXPORT"));

    ArrayNode arr = mapper.createArrayNode();
    for (TestCase tc : testCases) {
      ObjectNode node = mapper.createObjectNode();
      node.put("type", tc.getType() != null ? tc.getType() : "testcase");
      node.put("name", tc.getName());
      String parentPath =
          tc.getParentId() != null ? idToName.getOrDefault(tc.getParentId(), "") : "";
      if (parentPath.isEmpty()) node.putNull("parentPath");
      else node.put("parentPath", parentPath);
      node.put("description", tc.getDescription() != null ? tc.getDescription() : "");
      node.put("preCondition", tc.getPreCondition() != null ? tc.getPreCondition() : "");
      node.put("postCondition", tc.getPostCondition() != null ? tc.getPostCondition() : "");
      node.put("priority", tc.getPriority() != null ? tc.getPriority() : "MEDIUM");
      node.put("executionType", tc.getExecutionType() != null ? tc.getExecutionType() : "Manual");
      node.put("isAutomated", tc.getIsAutomated() != null && tc.getIsAutomated());
      ArrayNode tagsNode = mapper.createArrayNode();
      if (tc.getTags() != null) tc.getTags().forEach(tagsNode::add);
      node.set("tags", tagsNode);
      ArrayNode stepsNode = mapper.createArrayNode();
      if (tc.getSteps() != null) {
        for (TestStep s : tc.getSteps()) {
          ObjectNode sn = mapper.createObjectNode();
          sn.put("stepNumber", s.getStepNumber());
          sn.put("description", s.getDescription() != null ? s.getDescription() : "");
          sn.put("expectedResult", s.getExpectedResult() != null ? s.getExpectedResult() : "");
          stepsNode.add(sn);
        }
      }
      node.set("steps", stepsNode);
      arr.add(node);
    }
    root.set("testCases", arr);
    try {
      return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root);
    } catch (Exception e) {
      throw new RuntimeException("JSON export failed", e);
    }
  }

  /** 프로젝트 테스트케이스 → Google Sheets export (표준 헤더) */
  @Transactional
  public void exportToGoogleSheetByProject(
      String projectId, String spreadsheetId, String sheetName, String userId) throws Exception {
    List<TestCase> testCases = getTestCasesByProjectId(projectId);
    Map<String, String> idToName = buildIdToNameMap(testCases);
    int maxSteps =
        testCases.stream()
            .mapToInt(tc -> tc.getSteps() == null ? 0 : tc.getSteps().size())
            .max()
            .orElse(2);

    List<List<Object>> values = new ArrayList<>();
    values.add(new ArrayList<>(buildExportHeaders(maxSteps)));
    for (TestCase tc : testCases) {
      values.add(new ArrayList<>(Arrays.asList(buildExportRow(tc, idToName, maxSteps))));
    }

    Sheets sheetsService = getSheetsServiceForCurrentUser();

    sheetsService
        .spreadsheets()
        .values()
        .clear(spreadsheetId, sheetName, new ClearValuesRequest())
        .execute();
    ValueRange body = new ValueRange().setValues(values);
    sheetsService
        .spreadsheets()
        .values()
        .update(spreadsheetId, sheetName + "!A1", body)
        .setValueInputOption("RAW")
        .execute();
  }

  // Export 헬퍼
  private List<String> buildExportHeaders(int maxSteps) {
    List<String> h = new ArrayList<>(Arrays.asList(STANDARD_EXPORT_HEADERS));
    for (int i = 1; i <= maxSteps; i++) {
      h.add("step" + i + "_action");
      h.add("step" + i + "_expected");
    }
    return h;
  }

  private String[] buildExportRow(TestCase tc, Map<String, String> idToName, int maxSteps) {
    List<String> row = new ArrayList<>();
    row.add(tc.getDisplayId() != null ? tc.getDisplayId() : "");
    row.add(tc.getType() != null ? tc.getType() : "testcase");
    row.add(tc.getName() != null ? tc.getName() : "");
    row.add(tc.getParentId() != null ? idToName.getOrDefault(tc.getParentId(), "") : "");
    row.add(tc.getDescription() != null ? tc.getDescription() : "");
    row.add(tc.getPreCondition() != null ? tc.getPreCondition() : "");
    row.add(tc.getPostCondition() != null ? tc.getPostCondition() : "");
    row.add(tc.getPriority() != null ? tc.getPriority() : "MEDIUM");
    row.add(tc.getExecutionType() != null ? tc.getExecutionType() : "Manual");
    row.add(tc.getIsAutomated() != null ? String.valueOf(tc.getIsAutomated()) : "false");
    row.add(tc.getTags() != null ? String.join(";", tc.getTags()) : "");
    List<TestStep> steps = tc.getSteps() != null ? tc.getSteps() : Collections.emptyList();
    for (int i = 0; i < maxSteps; i++) {
      if (i < steps.size()) {
        row.add(steps.get(i).getDescription() != null ? steps.get(i).getDescription() : "");
        row.add(steps.get(i).getExpectedResult() != null ? steps.get(i).getExpectedResult() : "");
      } else {
        row.add("");
        row.add("");
      }
    }
    return row.toArray(new String[0]);
  }

  /** id → name 맵 (parentId 역변환용) */
  private Map<String, String> buildIdToNameMap(List<TestCase> testCases) {
    Map<String, String> map = new HashMap<>();
    for (TestCase tc : testCases) {
      map.put(tc.getId(), tc.getName());
    }
    return map;
  }
}
