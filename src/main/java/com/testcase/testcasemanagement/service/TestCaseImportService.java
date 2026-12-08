package com.testcase.testcasemanagement.service;

import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.api.services.sheets.v4.Sheets;
import com.google.api.services.sheets.v4.model.Spreadsheet;
import com.google.api.services.sheets.v4.model.ValueRange;
import com.testcase.testcasemanagement.exception.ResourceNotValidException;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import com.testcase.testcasemanagement.util.CsvMappingConfig;
import com.testcase.testcasemanagement.util.CsvUtils;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ICT-521: 열 매핑으로 읽는 테스트케이스 가져오기(CSV·Excel·Google Sheets). TestCaseService 의 같은 이름 공개 메서드가 이 서비스로
 * 위임한다. 표준 형식 가져오기는 {@link TestCaseStandardImportService} 가 맡는다.
 */
@Slf4j
@Service
public class TestCaseImportService {
  private final TestCaseRepository testCaseRepository;
  private final ProjectRepository projectRepository;
  private final TestCaseServiceSupport support;
  private final ProjectSecurityService projectSecurityService;

  public TestCaseImportService(
      TestCaseRepository testCaseRepository,
      ProjectRepository projectRepository,
      TestCaseServiceSupport support,
      ProjectSecurityService projectSecurityService) {
    this.testCaseRepository = testCaseRepository;
    this.projectRepository = projectRepository;
    this.support = support;
    this.projectSecurityService = projectSecurityService;
  }

  /**
   * ICT-527: 단건 생성·수정·일괄 저장처럼 서비스에서도 프로젝트 편집 권한을 확인한다. HTTP 경로는 컨트롤러의 @PreAuthorize 가 이미 막지만, 다른 호출
   * 경로가 생겨도 권한 없이 쓰지 못하게 한다.
   */
  private void requireEditPermission(String projectId) {
    if (!projectSecurityService.canEditProject(projectId)) {
      throw new AccessDeniedException("No permission to edit the project: " + projectId);
    }
  }

  /** CSV 임포트 시, 상위 폴더가 없을 경우 "Import폴더"를 자동 생성하여 그 하위에 테스트케이스를 임포트합니다. */
  @Transactional
  public List<TestCase> importFromCsv(InputStream is, String projectId, CsvMappingConfig config) {
    Optional<Project> projectOpt = projectRepository.findById(projectId);
    if (config.getFieldMappings() == null || config.getFieldMappings().isEmpty())
      throw new TestCaseService.CsvImportException(
          "No field mappings", Collections.singletonList(Map.of("error", "No field mappings")));
    if (!projectOpt.isPresent())
      throw new IllegalArgumentException("Invalid project ID: " + projectId);

    Project project = projectOpt.get();
    requireEditPermission(projectId);
    List<Map<String, String>> rows = CsvUtils.parseCsv(is, config);
    List<TestCase> testCases = new ArrayList<>();
    List<Map<String, Object>> errors = new ArrayList<>();

    // Import폴더 자동 생성 또는 재사용 (공통 메서드 활용)
    String importFolderId = support.getOrCreateImportFolder(project);

    // parentId별 displayOrder 관리
    Map<String, Integer> parentMaxOrderMap = new HashMap<>();

    for (int i = 0; i < rows.size(); i++) {
      Map<String, String> row = rows.get(i);
      try {
        // parentId 추출
        String parentId = row.getOrDefault("parentId", null);

        // parentId가 없거나, DB에 존재하지 않으면 Import폴더로 지정
        boolean parentExists = false;
        if (parentId != null && !parentId.isEmpty()) {
          parentExists = testCaseRepository.findById(parentId).isPresent();
        }
        if (parentId == null || parentId.isEmpty() || !parentExists) {
          parentId = importFolderId;
        }

        // displayOrder 계산
        if (!parentMaxOrderMap.containsKey(parentId)) {
          Integer maxOrder = testCaseRepository.findMaxDisplayOrderByParentId(parentId);
          parentMaxOrderMap.put(parentId, maxOrder == null ? 0 : maxOrder);
        }
        int nextOrder = parentMaxOrderMap.get(parentId) + 1;
        parentMaxOrderMap.put(parentId, nextOrder);

        // buildTestCase에서 parentId를 지정
        TestCase tc = buildTestCase(row, project, config);
        tc.setParentId(parentId);
        tc.setCreatedAt(LocalDateTime.now());
        tc.setUpdatedAt(LocalDateTime.now());
        tc.setDisplayOrder(nextOrder);

        testCaseRepository.save(tc);
        testCases.add(tc);
      } catch (Exception e) {
        errors.add(Map.of("row", i + 1, "data", row, "message", e.getMessage()));
      }
    }
    if (!errors.isEmpty())
      throw new TestCaseService.CsvImportException("CSV import failed", errors);

    return testCases;
  }

  /** Excel 파일을 통한 테스트케이스 일괄 Import (중복 displayOrder 방지 및 상세 오류 반환) */
  @Transactional
  public List<TestCase> importFromExcel(InputStream is, String projectId, CsvMappingConfig config) {
    Optional<Project> projectOpt = projectRepository.findById(projectId);

    if (config.getFieldMappings() == null || config.getFieldMappings().isEmpty()) {
      throw new TestCaseService.CsvImportException(
          "Field mapping information is required",
          Collections.singletonList(Map.of("error", "No field mappings")));
    }

    if (!projectOpt.isPresent()) {
      throw new IllegalArgumentException("Invalid project ID: " + projectId);
    }

    Project project = projectOpt.get();
    requireEditPermission(projectId);
    List<Map<String, String>> rows = parseExcel(is, config);
    List<TestCase> testCases = new ArrayList<>();
    List<Map<String, Object>> errors = new ArrayList<>();

    // parentId + displayOrder 중복 방지용 Map
    Set<String> parentOrderSet = new HashSet<>();

    for (int i = 0; i < rows.size(); i++) {
      Map<String, String> row = rows.get(i);
      try {
        TestCase tc = buildTestCase(row, project, config);

        // parentId, displayOrder 중복 체크 (Excel 내에서)
        String parentId = tc.getParentId();
        if (parentId == null || parentId.isEmpty()) parentId = null;
        Integer displayOrder = tc.getDisplayOrder();
        String key = parentId + "_" + (displayOrder != null ? displayOrder : "null");

        if (displayOrder != null) {
          if (!parentOrderSet.add(key)) {
            errors.add(
                Map.of(
                    "row", i + 1,
                    "data", row,
                    "message", "Duplicate parentId + displayOrder in Excel: " + key));
            continue;
          }
        }

        tc.setCreatedAt(LocalDateTime.now());
        tc.setUpdatedAt(LocalDateTime.now());
        // displayOrder 자동 할당 (null일 때만)
        if (tc.getDisplayOrder() == null) {
          Integer maxOrder = testCaseRepository.findMaxDisplayOrderByParentId(tc.getParentId());
          tc.setDisplayOrder(maxOrder == null ? 1 : maxOrder + 1);
        }
        // DB에 이미 동일 parentId/displayOrder가 있으면 에러로 처리
        Optional<TestCase> orderDup =
            testCaseRepository.findByParentIdAndDisplayOrder(
                tc.getParentId(), tc.getDisplayOrder());
        if (orderDup.isPresent()) {
          errors.add(
              Map.of(
                  "row", i + 1,
                  "data", row,
                  "message", "parentId + displayOrder already exists in the DB: " + key));
          continue;
        }
        testCaseRepository.save(tc);
        testCases.add(tc);
      } catch (Exception e) {
        errors.add(Map.of("row", i + 1, "data", row, "message", e.getMessage()));
      }
    }
    if (!errors.isEmpty()) {
      throw new TestCaseService.CsvImportException("Excel import failed", errors);
    }

    return testCases;
  }

  @Transactional
  public List<TestCase> importFromGoogleSheet(
      String spreadsheetId, String sheetName, String projectId, CsvMappingConfig config)
      throws IOException, GeneralSecurityException {

    Optional<Project> projectOpt = projectRepository.findById(projectId);
    if (!projectOpt.isPresent())
      throw new IllegalArgumentException("Invalid project ID: " + projectId);
    Project project = projectOpt.get();
    requireEditPermission(projectId);

    if (config.getFieldMappings() == null || config.getFieldMappings().isEmpty()) {
      throw new ResourceNotValidException(
          "No field mappings", Map.of("fieldMappings", "No field mappings"));
    }

    Sheets sheetsService = support.getSheetsServiceForCurrentUser();

    // 1. Spreadsheet(문서) 존재 확인
    Spreadsheet spreadsheet;
    try {
      spreadsheet = sheetsService.spreadsheets().get(spreadsheetId).execute();
    } catch (GoogleJsonResponseException e) {
      if (e.getStatusCode() == 404) {
        throw new ResourceNotValidException(
            "Google Sheets document (spreadsheetId) does not exist: " + spreadsheetId,
            Map.of("entity", "spreadsheet", "spreadsheetId", spreadsheetId));
      }
      throw e;
    }

    // 2. Sheet(탭) 존재 확인
    boolean sheetFound =
        spreadsheet.getSheets().stream()
            .anyMatch(sheet -> sheetName.equals(sheet.getProperties().getTitle()));
    if (!sheetFound) {
      throw new ResourceNotValidException(
          "Google Sheets sheet name (sheetName) does not exist: " + sheetName,
          Map.of("entity", "sheet", "sheetName", sheetName));
    }

    // 3. 데이터 읽기
    String range = sheetName + "!A1:Z1000"; // 필요에 따라 컬럼 범위 조정
    ValueRange response;
    try {
      response = sheetsService.spreadsheets().values().get(spreadsheetId, range).execute();
    } catch (GoogleJsonResponseException e) {
      throw new ResourceNotValidException(
          "Failed to retrieve Google Sheets data: " + e.getDetails().getMessage(),
          Map.of("entity", "sheet", "sheetName", sheetName));
    }
    List<List<Object>> sheetValues = response.getValues();

    if (sheetValues == null || sheetValues.isEmpty()) {
      throw new ResourceNotValidException(
          "Google Sheet is empty", Map.of("entity", "sheet", "sheetName", sheetName));
    }

    // 헤더 추출
    List<String> headers = new ArrayList<>();
    for (Object cell : sheetValues.get(0)) {
      headers.add(cell.toString().trim());
    }

    // 데이터 파싱
    List<Map<String, String>> rows = new ArrayList<>();
    for (int i = 1; i < sheetValues.size(); i++) {
      List<Object> row = sheetValues.get(i);
      Map<String, String> rowMap = new HashMap<>();
      for (int j = 0; j < headers.size(); j++) {
        String value = (j < row.size()) ? row.get(j).toString() : "";
        rowMap.put(headers.get(j), value);
      }
      rows.add(rowMap);
    }

    List<TestCase> testCases = new ArrayList<>();
    List<Map<String, Object>> errors = new ArrayList<>();
    // Import 폴더 처리 (기존 import와 동일)
    String importFolderId = support.getOrCreateImportFolder(project);

    Map<String, Integer> parentMaxOrderMap = new HashMap<>();
    List<TestCase> preparedTestCases = new ArrayList<>();
    for (int i = 0; i < rows.size(); i++) {
      Map<String, String> row = rows.get(i);
      try {
        String parentId = row.getOrDefault("parentId", null);
        if (parentId == null || parentId.isEmpty()) parentId = importFolderId;

        if (!parentMaxOrderMap.containsKey(parentId)) {
          Integer maxOrder = testCaseRepository.findMaxDisplayOrderByParentId(parentId);
          parentMaxOrderMap.put(parentId, maxOrder == null ? 0 : maxOrder);
        }
        int nextOrder = parentMaxOrderMap.get(parentId) + 1;
        parentMaxOrderMap.put(parentId, nextOrder);

        // 1. DisplayID 기반 기존 데이터 조회 (중복 방지 및 업데이트)
        String displayIdValue = null;
        for (Map.Entry<String, String> entry : config.getFieldMappings().entrySet()) {
          if ("displayId".equals(entry.getValue())) {
            displayIdValue = row.get(entry.getKey());
            break;
          }
        }
        if (displayIdValue == null || displayIdValue.isEmpty()) {
          displayIdValue = row.getOrDefault("DisplayID", row.getOrDefault("displayId", null));
        }

        TestCase existingTc = null;
        if (displayIdValue != null && !displayIdValue.trim().isEmpty()) {
          existingTc =
              testCaseRepository
                  .findByProjectIdAndDisplayId(projectId, displayIdValue.trim())
                  .orElse(null);
        }

        // 2. 기존 엔티티가 있으면 업데이트, 없으면 신규 생성 시 중복 체크
        TestCase tc = buildTestCase(row, project, config, existingTc);

        // 신규 항목인 경우 이름 중복 체크 로직 추가
        if (tc.getId() == null) {
          Long nameDuplicateCount =
              testCaseRepository.countByProjectIdAndNameAndParentIdAndTypeAndIdNot(
                  projectId, tc.getName(), parentId, tc.getType(), "NEW_ID");

          if (nameDuplicateCount > 0) {
            String msg =
                String.format(
                    "Row %d: '%s' already exists in the folder. (Duplicate name)",
                    i + 1, tc.getName());
            errors.add(
                Map.of(
                    "row",
                    i + 1,
                    "type",
                    "DUPLICATE_NAME",
                    "message",
                    msg,
                    "guide",
                    "To modify an existing item, enter its 'DisplayID' or rename the item in the"
                        + " sheet."));
            continue; // 중복 시 해당 행 스킵
          }

          tc.setParentId(parentId);
          tc.setCreatedAt(LocalDateTime.now());
          tc.setDisplayOrder(nextOrder);
          String currentUser = support.getCurrentUsername();
          if (tc.getCreatedBy() == null) tc.setCreatedBy(currentUser);
        }

        tc.setUpdatedAt(LocalDateTime.now());
        tc.setUpdatedBy(support.getCurrentUsername());

        preparedTestCases.add(tc);
      } catch (Exception e) {
        errors.add(
            Map.of(
                "row",
                i + 1,
                "type",
                "SYSTEM_ERROR",
                "message",
                e.getMessage(),
                "data",
                row.toString()));
      }
    }

    // [중간 단계: 오류 발생 시 즉시 중단 및 롤백]
    // 하나라도 오류가 발견되면 전체 저장을 수행하지 않습니다.
    if (!errors.isEmpty()) {
      StringBuilder fullMessage =
          new StringBuilder(
              "Errors were found while importing from Google Sheets, so the entire operation was"
                  + " aborted.\n");
      fullMessage.append("- If there is any error, no data is saved.\n");
      fullMessage.append("- Duplicate names are not allowed.\n");
      fullMessage.append("- To update existing items, keep the 'DisplayID' column values.\n\n");
      fullMessage.append("Error details:\n");
      for (Map<String, Object> err : errors) {
        fullMessage.append(String.format("[Row %s] %s\n", err.get("row"), err.get("message")));
      }

      throw new ResourceNotValidException(
          fullMessage.toString(),
          Map.of("errors", errors.toString(), "count", String.valueOf(errors.size())));
    }

    // [2단계: 일괄 저장 루프] - 모든 검증이 완료된 후에만 실제 DB 저장 수행
    List<TestCase> savedTestCases = new ArrayList<>();
    for (TestCase tc : preparedTestCases) {
      savedTestCases.add(testCaseRepository.save(tc));
    }

    return savedTestCases;
  }

  private List<Map<String, String>> parseExcel(InputStream is, CsvMappingConfig config) {
    List<Map<String, String>> rows = new ArrayList<>();
    try (Workbook workbook = new XSSFWorkbook(is)) {
      Sheet sheet = workbook.getSheetAt(0);
      Iterator<Row> rowIterator = sheet.iterator();

      if (!rowIterator.hasNext()) return Collections.emptyList();
      Row headerRow = rowIterator.next();
      List<String> headers = new ArrayList<>();
      for (Cell cell : headerRow) {
        headers.add(cell.getStringCellValue().trim());
      }
      while (rowIterator.hasNext()) {
        Row row = rowIterator.next();
        Map<String, String> rowMap = new HashMap<>();
        for (int i = 0; i < headers.size(); i++) {
          Cell cell = row.getCell(i, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK);
          String value = TestCaseServiceSupport.getCellValueAsString(cell);
          rowMap.put(headers.get(i), value);
        }
        rows.add(rowMap);
      }
    } catch (Exception e) {
      throw new TestCaseService.CsvImportException(
          "Excel parsing error: " + e.getMessage(),
          Collections.singletonList(Map.of("error", e.getMessage())));
    }
    return rows;
  }

  @Transactional
  private TestCase buildTestCase(
      Map<String, String> row, Project project, CsvMappingConfig config, TestCase existingTc) {
    TestCase testCase = existingTc != null ? existingTc : new TestCase();
    testCase.setProject(project);

    // 업데이트 시 기존 스텝 초기화 (시트의 데이터로 덮어쓰기 위함)
    if (existingTc != null && testCase.getSteps() != null) {
      testCase.getSteps().clear();
    }

    for (Map.Entry<String, String> entry : config.getFieldMappings().entrySet()) {
      String csvColumn = entry.getKey();
      String modelField = entry.getValue();
      String rawValue = row.getOrDefault(csvColumn, "");
      Object value = convertValue(rawValue, getTargetType(modelField, config));

      if (modelField.startsWith("steps")) {
        if (testCase.getSteps() == null) {
          testCase.setSteps(new ArrayList<>());
        }
      }

      CsvUtils.setNestedField(testCase, modelField, value);
    }

    if (testCase.getSteps() != null) {
      for (int i = 0; i < testCase.getSteps().size(); i++) {
        testCase.getSteps().get(i).setStepNumber(i + 1);
      }
    }

    return testCase;
  }

  /** 하위 호환성을 위한 오버로딩 */
  private TestCase buildTestCase(
      Map<String, String> row, Project project, CsvMappingConfig config) {
    return buildTestCase(row, project, config, null);
  }

  @Transactional
  private Class<?> getTargetType(String modelField, CsvMappingConfig config) {
    for (CsvMappingConfig.FieldConverter fc : config.getConverters()) {
      if (fc.getTargetField().equals(modelField)) {
        return fc.getTargetType();
      }
    }
    return String.class;
  }

  @Transactional
  private Object convertValue(String value, Class<?> targetType) {
    if (value == null || value.isEmpty()) return null;
    try {
      if (targetType == Integer.class) {
        if (value.contains(".")) {
          double d = Double.parseDouble(value);
          return (int) d;
        }
        return Integer.parseInt(value);
      } else if (targetType == LocalDateTime.class) {
        return LocalDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"));
      } else if (targetType == String.class) {
        return value;
      }
    } catch (Exception e) {
      log.error("값 변환 중 오류", e);
      return null;
    }
    return null;
  }
}
