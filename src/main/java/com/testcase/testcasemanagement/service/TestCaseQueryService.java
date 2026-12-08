// src/main/java/com/testcase/testcasemanagement/service/TestCaseService.java

package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.dto.TestCaseDto;
import com.testcase.testcasemanagement.mapper.TestCaseMapper;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import java.util.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ICT-521: 테스트케이스 읽기 전용 조회(전체·프로젝트·부모별, 표시 ID 리다이렉트, 폴더 경로가 붙은 DTO, 프로젝트 태그). 접근 권한 검사를 함께 한다.
 * TestCaseService 의 같은 이름 공개 메서드가 이 서비스로 위임한다.
 */
@Slf4j
@Service
public class TestCaseQueryService {

  private final TestCaseRepository testCaseRepository;
  private final RagService ragService;
  private final ProjectSecurityService projectSecurityService;
  private final com.testcase.testcasemanagement.repository.DisplayIdHistoryRepository
      displayIdHistoryRepository;

  public TestCaseQueryService(
      TestCaseRepository testCaseRepository,
      RagService ragService,
      ProjectSecurityService projectSecurityService,
      com.testcase.testcasemanagement.repository.DisplayIdHistoryRepository
          displayIdHistoryRepository) {
    this.testCaseRepository = testCaseRepository;
    this.ragService = ragService;
    this.projectSecurityService = projectSecurityService;
    this.displayIdHistoryRepository = displayIdHistoryRepository;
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

  public TestCase findById(String id) {
    return testCaseRepository
        .findByIdWithSteps(id)
        .orElseThrow(() -> new RuntimeException("Test case not found: " + id));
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
}
