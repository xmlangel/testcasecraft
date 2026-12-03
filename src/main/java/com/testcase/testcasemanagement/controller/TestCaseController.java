// src/main/java/com/testcase/testcasemanagement/controller/TestCaseController.java

package com.testcase.testcasemanagement.controller;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.testcase.testcasemanagement.dto.BatchSaveResult;
import com.testcase.testcasemanagement.dto.CrossProjectTransferRequest;
import com.testcase.testcasemanagement.dto.CrossProjectTransferResultDto;
import com.testcase.testcasemanagement.dto.ErrorResponse;
import com.testcase.testcasemanagement.dto.ExportRequestDto;
import com.testcase.testcasemanagement.dto.ImportValidationResultDto;
import com.testcase.testcasemanagement.dto.TestCaseBulkOperationDto;
import com.testcase.testcasemanagement.dto.TestCaseDto;
import com.testcase.testcasemanagement.dto.TestCaseLatestResultDto;
import com.testcase.testcasemanagement.dto.TestCaseMoveBatchRequest;
import com.testcase.testcasemanagement.dto.TestCaseMoveRequest;
import com.testcase.testcasemanagement.dto.TestCaseMoveResultDto;
import com.testcase.testcasemanagement.exception.ResourceNotFoundException;
import com.testcase.testcasemanagement.mapper.TestCaseMapper;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.service.TestCaseAiGenerationService;
import com.testcase.testcasemanagement.service.TestCaseCrossProjectService;
import com.testcase.testcasemanagement.service.TestCaseLatestResultService;
import com.testcase.testcasemanagement.service.TestCaseService;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService.CrossProjectMoveException;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService.MoveForbiddenException;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService.MoveNotFoundException;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService.MoveValidationException;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService.SystemFolderProtectedException;
import com.testcase.testcasemanagement.service.llm.LlmCallRateLimiter;
import com.testcase.testcasemanagement.util.CsvMappingConfig;
import com.testcase.testcasemanagement.util.SecurityContextUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Tag(name = "Test Case - Management", description = "테스트케이스 관리 API")
@Slf4j
@CrossOrigin(origins = "*")
@RestController
@RequestMapping("/api/testcases")
public class TestCaseController {
  @Autowired private TestCaseRepository testCaseRepository;
  @Autowired private LlmCallRateLimiter llmCallRateLimiter;

  private final TestCaseService testCaseService;
  private final ObjectMapper objectMapper;
  private final TestCaseAiGenerationService testCaseAiGenerationService;
  private final TestCaseTreeMoveService testCaseTreeMoveService;
  private final TestCaseCrossProjectService testCaseCrossProjectService;
  @Autowired private TestCaseLatestResultService testCaseLatestResultService;

  public TestCaseController(
      TestCaseService testCaseService,
      ObjectMapper objectMapper,
      TestCaseAiGenerationService testCaseAiGenerationService,
      TestCaseTreeMoveService testCaseTreeMoveService,
      TestCaseCrossProjectService testCaseCrossProjectService) {
    this.testCaseService = testCaseService;
    this.objectMapper = objectMapper;
    this.testCaseAiGenerationService = testCaseAiGenerationService;
    this.testCaseTreeMoveService = testCaseTreeMoveService;
    this.testCaseCrossProjectService = testCaseCrossProjectService;
  }

  // ==================== Tree Drag-and-Drop Move APIs ====================
  // 설계: docs/plan/TREE_DND_REORGANIZE_PLAN.md
  // 기존 PUT /api/testcases/{id} 의 parentId 변경 경로는 그대로 유지되며,
  // 이 두 엔드포인트는 트리 DnD 전용 진입점으로 audit log를 남긴다.
  // 이동·복사 예외는 이 클래스 아래쪽의 @ExceptionHandler 가 상태 코드로 바꾼다(ICT-520).

  @Operation(
      summary = "테스트케이스 단건 이동 (DnD)",
      description =
          "트리 드래그앤드롭으로 폴더/케이스를 다른 부모로 이동하거나 같은 부모 내 순서를 변경합니다. beforeId/afterId 중 하나만 지정 가능. 모두"
              + " null이면 자식 끝에 추가.")
  @PostMapping("/{id}/move")
  public ResponseEntity<TestCaseMoveResultDto> moveTestCase(
      @PathVariable String id, @RequestBody TestCaseMoveRequest request) {
    return ResponseEntity.ok(testCaseTreeMoveService.move(id, request));
  }

  @Operation(
      summary = "테스트케이스 배치 이동 (DnD)",
      description =
          "다중 선택한 노드를 한 번의 트랜잭션으로 같은 부모로 이동합니다. ids 순서대로 displayOrder를 부여하며, 하나라도 실패하면 전체 롤백됩니다.")
  @PostMapping("/move-batch")
  public ResponseEntity<TestCaseMoveResultDto> moveBatchTestCases(
      @RequestBody TestCaseMoveBatchRequest request) {
    return ResponseEntity.ok(testCaseTreeMoveService.moveBatch(request));
  }

  // ==================== Cross-Project Move / Copy APIs ====================
  // 다른 프로젝트로 테스트케이스를 이동(결과 미러링 포함)하거나 복사(케이스만)한다.
  // 같은-프로젝트 DnD 이동(위의 /move, /move-batch)과는 별개 경로다.

  @Operation(
      summary = "테스트케이스 다른 프로젝트로 이동 (결과 포함)",
      description =
          "선택한 케이스(폴더면 하위 전체)를 대상 프로젝트로 이동하고, 연결된 테스트 결과를 미러 실행으로 함께 옮긴다. 출발/대상 프로젝트 모두 편집 권한이"
              + " 필요하다.")
  @PostMapping("/cross-project/move")
  public ResponseEntity<CrossProjectTransferResultDto> moveToProject(
      @Valid @RequestBody CrossProjectTransferRequest request) {
    return ResponseEntity.ok(testCaseCrossProjectService.moveToProject(request));
  }

  @Operation(
      summary = "테스트케이스 다른 프로젝트로 복사 (케이스만)",
      description =
          "선택한 케이스(폴더면 하위 전체)를 대상 프로젝트로 복제한다. 테스트 결과는 가져오지 않으며 출발 데이터는 변경되지 않는다. 출발 조회 권한 + 대상 편집"
              + " 권한이 필요하다.")
  @PostMapping("/cross-project/copy")
  public ResponseEntity<CrossProjectTransferResultDto> copyToProject(
      @Valid @RequestBody CrossProjectTransferRequest request) {
    return ResponseEntity.ok(testCaseCrossProjectService.copyToProject(request));
  }

  @Operation(summary = "모든 테스트케이스 조회", description = "시스템의 모든 테스트케이스를 조회합니다.")
  @GetMapping
  public List<TestCaseDto> getAllTestCases() {
    return testCaseService.getAllTestCasesWithParentName();
  }

  @Operation(summary = "테스트케이스 트리 조회", description = "테스트케이스를 트리 구조로 조회합니다.")
  @GetMapping("/tree")
  public List<TestCaseDto> getTestCaseTree() {
    return TestCaseMapper.toTreeDtoList(testCaseService.getAllTestCasesForTree());
  }

  @Operation(summary = "테스트케이스 생성", description = "새로운 테스트케이스를 생성합니다.")
  @PostMapping
  public ResponseEntity<TestCaseDto> createTestCase(@Valid @RequestBody TestCaseDto testCaseDto) {
    try {
      TestCase savedEntity = testCaseService.saveTestCase(testCaseDto);
      return ResponseEntity.status(HttpStatus.CREATED).body(TestCaseMapper.toDto(savedEntity));
    } catch (IllegalArgumentException e) {
      // 요청 값 오류는 400 이다. 그 밖의 예외는 전역 처리기가 상태 코드를 정한다.
      throw badRequest(e.getMessage());
    }
  }

  // 테스트 케이스 수정
  @Operation(summary = "테스트케이스 수정", description = "기존 테스트케이스 정보를 수정합니다.")
  @PutMapping("/{id}")
  public ResponseEntity<TestCaseDto> updateTestCase(
      @PathVariable String id, @Valid @RequestBody TestCaseDto testCaseDto) {
    try {
      // 서비스에서 검증 및 업데이트 처리
      TestCase updatedEntity = testCaseService.updateTestCase(id, testCaseDto);
      return ResponseEntity.ok(TestCaseMapper.toDto(updatedEntity));
    } catch (IllegalArgumentException e) {
      log.warn("updateTestCase IllegalArgumentException: {}", e.getMessage());
      throw badRequest(e.getMessage());
    }
  }

  @Operation(summary = "테스트케이스 삭제", description = "특정 테스트케이스를 삭제합니다.")
  @DeleteMapping("/{id}")
  public ResponseEntity<TestCaseDto> deleteTestCase(@PathVariable String id) {
    TestCase deleted =
        testCaseRepository
            .findById(id)
            .orElseThrow(() -> new ResourceNotFoundException("TestCase not found: " + id));
    TestCaseDto dto = TestCaseMapper.toDto(deleted); // 세션 내에서 DTO 변환
    testCaseService.deleteTestCase(id);

    return ResponseEntity.ok(dto); // 미리 변환된 DTO 반환
  }

  /**
   * 테스트케이스 일괄 삭제 API
   *
   * @param ids 삭제할 테스트케이스 ID 목록
   * @return 삭제 결과 (성공/실패 수)
   */
  @Operation(summary = "테스트케이스 일괄 삭제", description = "여러 테스트케이스를 한번에 삭제합니다.")
  @PostMapping("/batch/delete")
  public ResponseEntity<TestCaseBulkOperationDto> batchDeleteTestCases(
      @RequestBody List<String> ids) {
    if (ids == null || ids.isEmpty()) {
      throw badRequest("The list of IDs to delete is empty.");
    }
    log.info("일괄 삭제 요청: {}개 항목", ids.size());
    return ResponseEntity.ok(testCaseService.batchDeleteTestCases(ids));
  }

  // 테스트 케이스 ID로 단건 조회
  @Operation(summary = "테스트케이스 단건 조회", description = "ID로 특정 테스트케이스를 조회합니다.")
  @GetMapping("/{id}")
  public ResponseEntity<TestCaseDto> getTestCaseById(@PathVariable String id) {
    try {
      return ResponseEntity.ok(testCaseService.getTestCaseDtoById(id));
    } catch (org.springframework.security.access.AccessDeniedException e) {
      throw e;
    } catch (Exception e) {
      // 조회 실패는 원인과 상관없이 404 로 돌려주던 동작을 유지한다.
      throw new ResourceNotFoundException("TestCase not found: " + id, e);
    }
  }

  // 프로젝트 ID로 테스트 케이스 전체 조회
  @Operation(summary = "프로젝트별 테스트케이스 조회", description = "특정 프로젝트에 속한 모든 테스트케이스를 조회합니다.")
  @GetMapping("/project/{projectId}")
  public List<TestCaseDto> getTestCasesByProjectId(@PathVariable String projectId) {
    List<TestCase> entities = testCaseService.getTestCasesByProjectId(projectId);
    return TestCaseMapper.toDtoList(entities);
  }

  /**
   * 배치 저장 API ICT-373: 스프레드시트 일괄 저장 배치 처리 최적화
   *
   * @param testCaseDtos 저장할 테스트케이스 목록
   * @return 배치 저장 결과
   */
  @Operation(summary = "테스트케이스 일괄 저장", description = "여러 테스트케이스를 한번에 생성하거나 수정합니다.")
  @PostMapping("/batch")
  public ResponseEntity<BatchSaveResult> batchSaveTestCases(
      @Valid @RequestBody List<TestCaseDto> testCaseDtos) {
    log.info("ICT-373: 배치 저장 요청 - {}개 테스트케이스", testCaseDtos.size());

    // 입력 검증
    if (testCaseDtos == null || testCaseDtos.isEmpty()) {
      throw badRequest("The test case list is empty.");
    }

    BatchSaveResult result;
    try {
      result = testCaseService.batchSaveTestCases(testCaseDtos);
    } catch (IllegalArgumentException e) {
      // ICT-446: projectId 누락 등 요청 오류는 400 으로 거부한다
      log.warn("ICT-373: 배치 저장 요청 거부: {}", e.getMessage());
      throw badRequest(e.getMessage());
    }

    // 결과에 따라 적절한 HTTP 상태 코드 반환
    if (result.isSuccess()) {
      log.info("ICT-373: 배치 저장 성공 - {} / {}", result.getSuccessCount(), result.getTotalCount());
      return ResponseEntity.ok(result);
    }
    log.warn(
        "ICT-373: 배치 저장 부분 실패 - 성공: {}, 실패: {}",
        result.getSuccessCount(),
        result.getFailureCount());
    return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT).body(result);
  }

  @Operation(summary = "CSV 가져오기", description = "CSV 파일에서 테스트케이스를 가져옵니다.")
  @PreAuthorize("@projectSecurityService.canEditProject(#projectId)")
  @PostMapping("/import/csv")
  public ResponseEntity<List<TestCaseDto>> importTestCases(
      @RequestParam("file") MultipartFile file,
      @RequestParam("projectId") String projectId,
      @RequestParam(value = "mapping", required = false) String mappingJson)
      throws IOException {
    log.warn("FileSize--------------------------->>>>" + String.valueOf(file.getSize()));
    if (file.getSize() > 2 * 1024 * 1024) {
      throw badRequest("File size exceeds 2MB limit");
    }
    try {
      CsvMappingConfig config = parseMappingJson(mappingJson);
      List<TestCase> imported =
          testCaseService.importFromCsv(file.getInputStream(), projectId, config);
      return ResponseEntity.ok(toDtos(imported));
    } catch (IllegalArgumentException e) {
      // 요청 값 오류는 400 이다. CsvImportException 은 아래 @ExceptionHandler 가 400 으로 바꾼다.
      throw badRequest(e.getMessage());
    }
  }

  // ===== Excel Import API 추가 =====
  @Operation(summary = "Excel 가져오기", description = "Excel 파일에서 테스트케이스를 가져옵니다.")
  @PreAuthorize("@projectSecurityService.canEditProject(#projectId)")
  @PostMapping("/import/excel")
  public ResponseEntity<List<TestCaseDto>> importTestCasesFromExcel(
      @RequestParam("file") MultipartFile file,
      @RequestParam("projectId") String projectId,
      @RequestParam(value = "mapping", required = false) String mappingJson)
      throws IOException {

    if (file.getSize() > 10 * 1024 * 1024) {
      throw badRequest("File size exceeds 10MB limit");
    }

    CsvMappingConfig config = parseMappingJson(mappingJson);
    // Excel import는 서비스에서 구현되어야 함. (importFromExcel)
    List<TestCase> imported =
        testCaseService.importFromExcel(file.getInputStream(), projectId, config);
    return ResponseEntity.ok(toDtos(imported));
  }

  @Operation(summary = "Google Sheet 가져오기", description = "Google Sheet에서 테스트케이스를 가져옵니다.")
  @PreAuthorize("@projectSecurityService.canEditProject(#projectId)")
  @PostMapping("/import/google-sheet")
  public List<TestCase> importFromGoogleSheet(
      @RequestParam String spreadsheetId,
      @RequestParam String sheetName,
      @RequestParam String projectId,
      @RequestBody CsvMappingConfig mapping)
      throws Exception {
    return testCaseService.importFromGoogleSheet(spreadsheetId, sheetName, projectId, mapping);
  }

  private CsvMappingConfig parseMappingJson(String mappingJson) {
    if (mappingJson == null || mappingJson.isBlank()) {
      return new CsvMappingConfig();
    }

    ObjectMapper mapper =
        new ObjectMapper()
            .enable(JsonParser.Feature.INCLUDE_SOURCE_IN_LOCATION)
            .disable(JsonParser.Feature.ALLOW_SINGLE_QUOTES)
            .disable(JsonParser.Feature.ALLOW_UNQUOTED_FIELD_NAMES);

    try {
      JsonNode root = mapper.readTree(mappingJson);
      validateMappingJson(root);
      return mapper.treeToValue(root, CsvMappingConfig.class);
    } catch (JsonProcessingException e) {
      throw new InvalidMappingException("JSON parsing error: " + e.getOriginalMessage());
    }
  }

  private void validateMappingJson(JsonNode root) {
    // 필수 필드 검증
    if (!root.has("fieldMappings")) {
      throw new IllegalArgumentException("The fieldMappings field does not exist");
    }

    JsonNode mappings = root.get("fieldMappings");
    if (mappings.isEmpty()) {
      throw new IllegalArgumentException("At least one field mapping is required");
    }

    // 변환기 타입 검증
    if (root.has("converters")) {
      for (JsonNode converter : root.get("converters")) {
        if (!converter.has("csvColumn")
            || !converter.has("targetField")
            || !converter.has("targetType")) {
          throw new IllegalArgumentException("The converter field format is invalid");
        }
      }
    }
  }

  public class InvalidMappingException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public InvalidMappingException(String message) {
      super(message);
    }
  }

  /**
   * 프로젝트의 모든 테스트케이스에서 사용된 태그 목록 조회
   *
   * @param projectId 프로젝트 ID
   * @return 중복 제거된 태그 목록 (알파벳 순)
   */
  @Operation(summary = "프로젝트 태그 조회", description = "프로젝트 내에서 사용된 모든 테스트케이스 태그를 조회합니다.")
  @GetMapping("/projects/{projectId}/tags")
  public ResponseEntity<Set<String>> getProjectTags(@PathVariable String projectId) {
    return ResponseEntity.ok(testCaseService.getProjectTags(projectId));
  }

  /**
   * 프로젝트의 케이스별 가장 최근 실행 결과 조회 (ICT-491)
   *
   * @param projectId 프로젝트 ID
   * @return 테스트케이스 ID → 최근 결과(result, executedAt). 실행된 적 없는 케이스는 빠진다.
   */
  @Operation(
      summary = "케이스별 최근 실행 결과 조회",
      description = "프로젝트의 테스트케이스마다 가장 최근에 실행된 결과를 한 번에 조회합니다. 실행된 적 없는 케이스는 응답에 없습니다.")
  @GetMapping("/projects/{projectId}/latest-results")
  public ResponseEntity<Map<String, TestCaseLatestResultDto>> getLatestResults(
      @PathVariable String projectId) {
    return ResponseEntity.ok(testCaseLatestResultService.getLatestResults(projectId));
  }

  /**
   * DisplayID로 테스트 케이스 조회 (리다이렉트 지원)
   *
   * <p>이전 프로젝트 코드로 생성된 DisplayID로도 조회 가능하며, 리다이렉트된 경우 응답 헤더에 표시됩니다.
   *
   * @param projectId 프로젝트 ID
   * @param displayId DisplayID (현재 또는 이전)
   * @return 테스트 케이스 DTO
   */
  @Operation(
      summary = "DisplayID로 조회",
      description = "DisplayID(예: PROJ-123)로 테스트케이스를 조회합니다. 리다이렉트를 지원합니다.")
  @GetMapping("/projects/{projectId}/by-display-id/{displayId}")
  public ResponseEntity<TestCaseDto> getTestCaseByDisplayId(
      @PathVariable String projectId, @PathVariable String displayId) {

    Optional<TestCase> testCaseOpt =
        testCaseService.findByDisplayIdWithRedirect(displayId, projectId);

    if (testCaseOpt.isPresent()) {
      TestCase testCase = testCaseOpt.get();
      TestCaseDto dto = TestCaseMapper.toDto(testCase);

      // 리다이렉트된 경우 헤더에 표시
      if (!testCase.getDisplayId().equals(displayId)) {
        return ResponseEntity.ok()
            .header("X-Redirected-From", displayId)
            .header("X-Redirected-To", testCase.getDisplayId())
            .body(dto);
      }

      return ResponseEntity.ok(dto);
    }

    return ResponseEntity.notFound().build();
  }

  // ==================== 샘플 파일 다운로드 ====================

  @Operation(summary = "샘플 CSV 다운로드", description = "테스트케이스 import용 샘플 CSV 파일을 다운로드합니다.")
  @GetMapping("/sample/csv")
  public ResponseEntity<byte[]> downloadSampleCsv() throws IOException {
    byte[] data = testCaseService.generateSampleCsv();
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.parseMediaType("text/csv; charset=UTF-8"));
    headers.setContentDispositionFormData("attachment", "sample_testcases.csv");
    return ResponseEntity.ok().headers(headers).body(data);
  }

  @Operation(summary = "샘플 Excel 다운로드", description = "테스트케이스 import용 샘플 Excel 파일을 다운로드합니다.")
  @GetMapping("/sample/excel")
  public ResponseEntity<byte[]> downloadSampleExcel() throws IOException {
    byte[] data = testCaseService.generateSampleExcel();
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(
        MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
    headers.setContentDispositionFormData("attachment", "sample_testcases.xlsx");
    return ResponseEntity.ok().headers(headers).body(data);
  }

  @Operation(summary = "샘플 JSON 다운로드", description = "테스트케이스 import용 샘플 JSON 파일을 다운로드합니다.")
  @GetMapping("/sample/json")
  public ResponseEntity<byte[]> downloadSampleJson() {
    String json = testCaseService.generateSampleJson();
    byte[] data = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setContentDispositionFormData("attachment", "sample_testcases.json");
    return ResponseEntity.ok().headers(headers).body(data);
  }

  // ==================== 표준 형식 Import ====================

  @Operation(summary = "CSV 표준 가져오기", description = "표준 형식 CSV 파일에서 테스트케이스를 가져옵니다 (샘플 파일과 동일 형식).")
  @PreAuthorize("@projectSecurityService.canEditProject(#projectId)")
  @PostMapping("/import/csv-standard")
  public ResponseEntity<ImportResultResponse> importTestCasesStandardCsv(
      @RequestParam("file") MultipartFile file, @RequestParam("projectId") String projectId)
      throws IOException {
    if (file.getSize() > 5 * 1024 * 1024) {
      throw badRequest("File size exceeds 5MB");
    }
    List<TestCase> imported =
        testCaseService.importFromStandardCsv(file.getInputStream(), projectId);
    List<TestCaseDto> dtos =
        imported.stream().map(TestCaseMapper::toDto).collect(Collectors.toList());
    return ResponseEntity.ok(new ImportResultResponse(dtos.size(), dtos));
  }

  @Operation(
      summary = "Excel 표준 가져오기",
      description = "표준 형식 Excel 파일에서 테스트케이스를 가져옵니다 (샘플 파일과 동일 형식).")
  @PreAuthorize("@projectSecurityService.canEditProject(#projectId)")
  @PostMapping("/import/excel-standard")
  public ResponseEntity<ImportResultResponse> importTestCasesStandardExcel(
      @RequestParam("file") MultipartFile file, @RequestParam("projectId") String projectId)
      throws IOException {
    if (file.getSize() > 10 * 1024 * 1024) {
      throw badRequest("File size exceeds 10MB");
    }
    List<TestCase> imported =
        testCaseService.importFromStandardExcel(file.getInputStream(), projectId);
    List<TestCaseDto> dtos =
        imported.stream().map(TestCaseMapper::toDto).collect(Collectors.toList());
    return ResponseEntity.ok(new ImportResultResponse(dtos.size(), dtos));
  }

  @Operation(summary = "JSON 가져오기", description = "표준 형식 JSON 파일에서 테스트케이스를 가져옵니다.")
  @PreAuthorize("@projectSecurityService.canEditProject(#projectId)")
  @PostMapping("/import/json")
  public ResponseEntity<ImportResultResponse> importTestCasesJson(
      @RequestParam("file") MultipartFile file, @RequestParam("projectId") String projectId)
      throws IOException {
    if (file.getSize() > 5 * 1024 * 1024) {
      throw badRequest("File size exceeds 5MB");
    }
    List<TestCase> imported = testCaseService.importFromJson(file.getInputStream(), projectId);
    List<TestCaseDto> dtos =
        imported.stream().map(TestCaseMapper::toDto).collect(Collectors.toList());
    return ResponseEntity.ok(new ImportResultResponse(dtos.size(), dtos));
  }

  @Operation(summary = "Import 사전 검증", description = "파일을 저장하지 않고 데이터 유효성만 검사합니다.")
  @PostMapping("/import/validate")
  public ResponseEntity<ImportValidationResultDto> validateImportFile(
      @RequestParam("file") MultipartFile file,
      @RequestParam("format") String format,
      @RequestParam("projectId") String projectId)
      throws IOException {
    return ResponseEntity.ok(
        testCaseService.validateImport(file.getInputStream(), format, projectId));
  }

  // ==================== Export (importable 표준 형식) ====================

  @Operation(summary = "CSV 내보내기", description = "프로젝트 테스트케이스를 importable CSV 형식으로 내보냅니다.")
  @GetMapping("/export/csv")
  public ResponseEntity<byte[]> exportTestCasesCsv(@RequestParam String projectId)
      throws IOException {
    byte[] data = testCaseService.exportToCsvBytes(projectId);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.parseMediaType("text/csv; charset=UTF-8"));
    headers.setContentDispositionFormData("attachment", "testcases_export.csv");
    return ResponseEntity.ok().headers(headers).body(data);
  }

  @Operation(summary = "Excel 내보내기", description = "프로젝트 테스트케이스를 importable Excel 형식으로 내보냅니다.")
  @GetMapping("/export/excel")
  public ResponseEntity<byte[]> exportTestCasesExcel(@RequestParam String projectId)
      throws IOException {
    byte[] data = testCaseService.exportToExcelBytes(projectId);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(
        MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
    headers.setContentDispositionFormData("attachment", "testcases_export.xlsx");
    return ResponseEntity.ok().headers(headers).body(data);
  }

  @Operation(summary = "JSON 내보내기", description = "프로젝트 테스트케이스를 importable JSON 형식으로 내보냅니다.")
  @GetMapping("/export/json")
  public ResponseEntity<byte[]> exportTestCasesJson(@RequestParam String projectId) {
    String json = testCaseService.exportToJsonString(projectId);
    byte[] data = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setContentDispositionFormData("attachment", "testcases_export.json");
    return ResponseEntity.ok().headers(headers).body(data);
  }

  @Operation(summary = "Google Sheets 내보내기", description = "프로젝트 테스트케이스를 Google Sheets로 내보냅니다.")
  @PostMapping("/export/google-sheet")
  public ResponseEntity<GoogleSheetExportResponse> exportTestCasesToGoogleSheet(
      @RequestBody ExportRequestDto request, Authentication authentication) {
    try {
      String userId = authentication.getName();
      testCaseService.exportToGoogleSheetByProject(
          request.getProjectId(), request.getGoogleSheetId(), request.getSheetName(), userId);
      return ResponseEntity.ok(
          new GoogleSheetExportResponse("Google Sheets export 완료", request.getGoogleSheetId()));
    } catch (Exception e) {
      // 외부 호출(Google Sheets API) 실패다. 전역 처리기에 맡기면 Google 오류 코드에 따라 404·400 으로
      // 바뀌므로 원래대로 500 을 유지하고, 화면에 보이던 원인 메시지도 그대로 싣는다(ICT-520).
      log.error("Google Sheets export 실패: projectId={}", request.getProjectId(), e);
      throw new ResponseStatusException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          e.getMessage() != null ? e.getMessage() : "Google Sheets export failed",
          e);
    }
  }

  // ==================== AI 메타 생성 ====================

  /**
   * AI를 이용한 테스트케이스 Name/Description 자동 생성
   *
   * <p>Step, ExpectedResult, PreCondition 정보를 받아 LLM으로 적절한 이름과 설명을 생성합니다.
   *
   * <p>ICT-444: LLM 비용이 드는 호출이라 본문의 projectId 에 대해 편집 권한을 요구하고, 사용자별 호출 빈도를 제한한다. 이 기능은 테스트케이스 편집
   * 화면에서만 쓰므로 프로젝트 없는 호출은 받지 않는다.
   *
   * @param requestBody { projectId, steps: [{description, expectedResult}], preCondition,
   *     description }
   * @return { name, description }
   */
  @Operation(
      summary = "AI 메타 자동 생성",
      description = "Step/Expected/PreCondition 정보로 테스트케이스 Name과 Description을 AI가 자동 생성합니다.")
  @PostMapping("/ai/generate-meta")
  @PreAuthorize(
      "#requestBody['projectId'] != null"
          + " and @projectSecurityService.canEditProject(#requestBody['projectId'])")
  public ResponseEntity<?> generateMetaWithAi(@RequestBody Map<String, Object> requestBody) {
    // 아래 catch(Exception) 이 429 를 500 으로 바꾸지 않도록 try 밖에서 허가받는다.
    llmCallRateLimiter.acquire("generate-meta", SecurityContextUtil.getCurrentUsernameStatic());
    try {
      @SuppressWarnings("unchecked")
      List<Map<String, String>> steps =
          (List<Map<String, String>>) requestBody.getOrDefault("steps", List.of());
      String preCondition = (String) requestBody.getOrDefault("preCondition", "");
      String existingDescription = (String) requestBody.getOrDefault("description", "");

      if (steps.isEmpty()) {
        return ResponseEntity.badRequest()
            .body(Map.of("error", "No step information provided. Enter at least one step."));
      }

      Map<String, String> result =
          testCaseAiGenerationService.generateMeta(steps, preCondition, existingDescription);

      log.info("✅ AI 메타 생성 성공: name='{}'", result.get("name"));
      return ResponseEntity.ok(result);

    } catch (IllegalStateException e) {
      // LLM 설정 없음
      log.warn("⚠️ AI 메타 생성 실패 - LLM 설정 없음: {}", e.getMessage());
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("error", e.getMessage()));
    } catch (Exception e) {
      log.error("❌ AI 메타 생성 중 오류 발생", e);
      return ResponseEntity.internalServerError()
          .body(
              Map.of(
                  "error", "An error occurred during AI generation.", "message", e.getMessage()));
    }
  }

  // ==================== 오류 응답 (ICT-520) ====================

  private static ResponseStatusException badRequest(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }

  private static List<TestCaseDto> toDtos(List<TestCase> testCases) {
    return testCases.stream().map(TestCaseMapper::toDto).collect(Collectors.toList());
  }

  private static ResponseEntity<ErrorResponse> error(
      HttpStatus status, String code, String message) {
    return ResponseEntity.status(status)
        .body(new ErrorResponse(code, message, LocalDateTime.now(), null));
  }

  @ExceptionHandler(MoveValidationException.class)
  public ResponseEntity<ErrorResponse> handleMoveValidation(MoveValidationException e) {
    log.warn("이동 검증 실패: {}", e.getMessage());
    return error(HttpStatus.BAD_REQUEST, "MOVE_VALIDATION_FAILED", e.getMessage());
  }

  @ExceptionHandler(MoveNotFoundException.class)
  public ResponseEntity<ErrorResponse> handleMoveNotFound(MoveNotFoundException e) {
    log.warn("이동 대상 없음: {}", e.getMessage());
    return error(HttpStatus.NOT_FOUND, "MOVE_TARGET_NOT_FOUND", e.getMessage());
  }

  @ExceptionHandler(MoveForbiddenException.class)
  public ResponseEntity<ErrorResponse> handleMoveForbidden(MoveForbiddenException e) {
    log.warn("이동 권한 없음: {}", e.getMessage());
    return error(HttpStatus.FORBIDDEN, "MOVE_FORBIDDEN", e.getMessage());
  }

  @ExceptionHandler({CrossProjectMoveException.class, SystemFolderProtectedException.class})
  public ResponseEntity<ErrorResponse> handleMoveConflict(RuntimeException e) {
    log.warn("이동 충돌: {}", e.getMessage());
    return error(HttpStatus.CONFLICT, "MOVE_CONFLICT", e.getMessage());
  }

  /**
   * 가져오기 행별 오류는 목록(List)이라 ErrorResponse.details(Map&lt;String,String&gt;)에 담을 수 없다. 가져오기 화면이 행별
   * 오류를 그대로 보여 주므로 원래 본문 {error, details} 를 유지한다(ICT-520).
   */
  @ExceptionHandler(TestCaseService.CsvImportException.class)
  public ResponseEntity<Map<String, Object>> handleCsvImport(TestCaseService.CsvImportException e) {
    return ResponseEntity.badRequest()
        .body(Map.of("error", e.getMessage(), "details", e.getErrors()));
  }

  /** 표준 형식 CSV·Excel·JSON 가져오기의 성공 응답. */
  public record ImportResultResponse(int importedCount, List<TestCaseDto> items) {}

  /** Google Sheets 내보내기의 성공 응답. */
  public record GoogleSheetExportResponse(String message, String spreadsheetId) {}
}
