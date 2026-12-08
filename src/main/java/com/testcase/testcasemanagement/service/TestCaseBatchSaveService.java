// src/main/java/com/testcase/testcasemanagement/service/TestCaseService.java

package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.event.TestCaseVersionEvent;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.*;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ICT-521: 스프레드시트 화면의 일괄 저장(ICT-373). 신규·수정 항목을 한 번에 검증하고 saveAll 로 저장한 뒤 버전 이벤트와 RAG 등록을 건다.
 * TestCaseService.batchSaveTestCases 가 이 서비스로 위임한다.
 */
@Slf4j
@Service
public class TestCaseBatchSaveService {

  private final TestCaseRepository testCaseRepository;
  private final ProjectRepository projectRepository;
  private final ProjectSecurityService projectSecurityService;
  private final TestCaseDisplayIdService displayIdService;
  private final ApplicationEventPublisher eventPublisher;
  private final TestCaseServiceSupport support;
  private final TestCaseRagIndexService ragIndexService;

  @PersistenceContext private EntityManager entityManager;

  public TestCaseBatchSaveService(
      TestCaseRepository testCaseRepository,
      ProjectRepository projectRepository,
      ProjectSecurityService projectSecurityService,
      TestCaseDisplayIdService displayIdService,
      ApplicationEventPublisher eventPublisher,
      TestCaseServiceSupport support,
      TestCaseRagIndexService ragIndexService) {
    this.testCaseRepository = testCaseRepository;
    this.projectRepository = projectRepository;
    this.projectSecurityService = projectSecurityService;
    this.displayIdService = displayIdService;
    this.eventPublisher = eventPublisher;
    this.support = support;
    this.ragIndexService = ragIndexService;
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
          String currentUser = support.getCurrentUsername();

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
                String importFolderId = support.getOrCreateImportFolder(entity.getProject());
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
                isNew
                    ? "testcase.version.summary.initial"
                    : TestCaseServiceSupport.generateChangeSummary(originalDto);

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
          ragIndexService.vectorizeTestCaseToRAG(savedEntity);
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
}
