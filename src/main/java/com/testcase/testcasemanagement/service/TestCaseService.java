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
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import com.testcase.testcasemanagement.util.CsvMappingConfig;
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
  private final TestCaseRepository testCaseRepository;
  private final TestCaseDisplayIdService displayIdService;
  private final ApplicationEventPublisher eventPublisher;
  private final ProjectRepository projectRepository;
  private final ProjectSecurityService projectSecurityService;
  private final TestCaseServiceSupport support;
  private final TestCaseImportService importService;
  private final TestCaseStandardImportService standardImportService;
  private final TestCaseRagIndexService ragIndexService;
  private final TestCaseBatchSaveService batchSaveService;
  private final TestCaseQueryService queryService;
  private final TestCaseExportService exportService;
  private final TestCaseDeleteService deleteService;

  public TestCaseService(
      TestCaseRepository testCaseRepository,
      TestCaseDisplayIdService displayIdService,
      ApplicationEventPublisher eventPublisher,
      ProjectRepository projectRepository,
      ProjectSecurityService projectSecurityService,
      TestCaseServiceSupport support,
      TestCaseImportService importService,
      TestCaseStandardImportService standardImportService,
      TestCaseRagIndexService ragIndexService,
      TestCaseBatchSaveService batchSaveService,
      TestCaseQueryService queryService,
      TestCaseExportService exportService,
      TestCaseDeleteService deleteService) {
    this.testCaseRepository = testCaseRepository;
    this.displayIdService = displayIdService;
    this.eventPublisher = eventPublisher;
    this.projectRepository = projectRepository;
    this.projectSecurityService = projectSecurityService;
    this.support = support;
    this.importService = importService;
    this.standardImportService = standardImportService;
    this.ragIndexService = ragIndexService;
    this.batchSaveService = batchSaveService;
    this.queryService = queryService;
    this.exportService = exportService;
    this.deleteService = deleteService;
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

  /** 테스트케이스가 있는지만 본다. 권한 검사와 트랜잭션 없이 리포지토리를 그대로 부른다. */
  public boolean existsById(String id) {
    return testCaseRepository.existsById(id);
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

  /** 테스트케이스 삭제 (하위 항목 포함). */
  @Transactional
  public void deleteTestCase(String id) {
    deleteService.deleteTestCase(id);
  }

  /** 단일 테스트케이스를 삭제합니다 (자식 처리 없음). 첨부파일 및 RAG 데이터 정리 포함. */
  @Transactional
  public void deleteSingleTestCase(String id) {
    deleteService.deleteSingleTestCase(id);
  }

  /**
   * 테스트케이스 일괄 삭제
   *
   * @param ids 삭제할 테스트케이스 ID 목록
   * @return 삭제 결과
   */
  public com.testcase.testcasemanagement.dto.TestCaseBulkOperationDto batchDeleteTestCases(
      List<String> ids) {
    return deleteService.batchDeleteTestCases(ids);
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
