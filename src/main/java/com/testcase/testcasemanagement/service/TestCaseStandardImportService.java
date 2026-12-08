package com.testcase.testcasemanagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencsv.CSVReader;
import com.testcase.testcasemanagement.dto.ImportValidationResultDto;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.TestStep;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import com.testcase.testcasemanagement.util.CsvMappingConfig;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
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
 * ICT-521: 표준 형식(내보내기와 같은 열 구성) CSV·Excel·JSON 가져오기와 가져오기 전 사전 검증. TestCaseService 의 같은 이름 공개 메서드가
 * 이 서비스로 위임한다.
 */
@Slf4j
@Service
public class TestCaseStandardImportService {
  /** 스레드 안전하므로 메서드마다 만들지 않고 하나를 재사용한다. 스프링 빈과 설정이 달라 빈으로 바꾸지 않는다. */
  private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

  private final TestCaseRepository testCaseRepository;
  private final ProjectRepository projectRepository;
  private final TestCaseServiceSupport support;
  private final ProjectSecurityService projectSecurityService;

  public TestCaseStandardImportService(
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

  private static final Set<String> VALID_TYPES = Set.of("testcase", "folder");
  private static final Set<String> VALID_PRIORITIES = Set.of("HIGH", "MEDIUM", "LOW");

  @Transactional
  public List<TestCase> importFromStandardCsv(InputStream is, String projectId) {
    Project project =
        projectRepository
            .findById(projectId)
            .orElseThrow(() -> new IllegalArgumentException("Invalid project ID: " + projectId));
    requireEditPermission(projectId);
    List<Map<String, String>> rows = parseStandardCsv(is);
    return processStandardRows(rows, project);
  }

  private List<Map<String, String>> parseStandardCsv(InputStream is) {
    List<Map<String, String>> rows = new ArrayList<>();
    try (CSVReader reader = new CSVReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
      String[] headers = reader.readNext();
      if (headers == null) return rows;
      // BOM 제거
      if (headers.length > 0 && headers[0].startsWith("\uFEFF")) {
        headers[0] = headers[0].substring(1);
      }
      String[] values;
      while ((values = reader.readNext()) != null) {
        Map<String, String> row = new LinkedHashMap<>();
        for (int i = 0; i < headers.length; i++) {
          row.put(headers[i].trim(), i < values.length ? values[i] : "");
        }
        rows.add(row);
      }
    } catch (Exception e) {
      throw new TestCaseService.CsvImportException(
          "CSV parsing error: " + e.getMessage(),
          Collections.singletonList(Map.of("error", e.getMessage())));
    }
    return rows;
  }

  @Transactional
  public List<TestCase> importFromStandardExcel(InputStream is, String projectId) {
    Project project =
        projectRepository
            .findById(projectId)
            .orElseThrow(() -> new IllegalArgumentException("Invalid project ID: " + projectId));
    requireEditPermission(projectId);
    // 기존 parseExcel 재사용 (빈 CsvMappingConfig 사용)
    CsvMappingConfig dummyConfig = new CsvMappingConfig();
    List<Map<String, String>> rows = parseExcelRaw(is);
    return processStandardRows(rows, project);
  }

  /** Excel → List<Map<header,value>> (CsvMappingConfig 없이 raw 파싱) */
  private List<Map<String, String>> parseExcelRaw(InputStream is) {
    List<Map<String, String>> rows = new ArrayList<>();
    try (Workbook workbook = new XSSFWorkbook(is)) {
      Sheet sheet = workbook.getSheetAt(0);
      Iterator<Row> rowIterator = sheet.iterator();
      if (!rowIterator.hasNext()) return rows;
      Row headerRow = rowIterator.next();
      List<String> headers = new ArrayList<>();
      for (Cell cell : headerRow) {
        headers.add(TestCaseServiceSupport.getCellValueAsString(cell).trim());
      }
      while (rowIterator.hasNext()) {
        Row row = rowIterator.next();
        Map<String, String> rowMap = new LinkedHashMap<>();
        for (int i = 0; i < headers.size(); i++) {
          Cell cell = row.getCell(i, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK);
          rowMap.put(headers.get(i), TestCaseServiceSupport.getCellValueAsString(cell));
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
  public List<TestCase> importFromJson(InputStream is, String projectId) {
    Project project =
        projectRepository
            .findById(projectId)
            .orElseThrow(() -> new IllegalArgumentException("Invalid project ID: " + projectId));
    requireEditPermission(projectId);
    try {
      ObjectMapper mapper = JSON_MAPPER;
      JsonNode root = mapper.readTree(is);
      JsonNode testCasesNode = root.get("testCases");
      if (testCasesNode == null || !testCasesNode.isArray()) {
        throw new TestCaseService.CsvImportException(
            "Invalid JSON format: testCases array is missing",
            Collections.singletonList(Map.of("error", "testCases array missing")));
      }
      // JSON → List<Map<String,String>> 변환
      List<Map<String, String>> rows = new ArrayList<>();
      for (JsonNode node : testCasesNode) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("type", getJsonText(node, "type", "testcase"));
        row.put("name", getJsonText(node, "name", ""));
        row.put("parentPath", getJsonText(node, "parentPath", ""));
        row.put("description", getJsonText(node, "description", ""));
        row.put("preCondition", getJsonText(node, "preCondition", ""));
        row.put("postCondition", getJsonText(node, "postCondition", ""));
        row.put("priority", getJsonText(node, "priority", "MEDIUM"));
        row.put("executionType", getJsonText(node, "executionType", "Manual"));
        row.put("isAutomated", getJsonText(node, "isAutomated", "false"));
        // tags: array → semicolon string
        JsonNode tagsNode = node.get("tags");
        if (tagsNode != null && tagsNode.isArray()) {
          List<String> tagList = new ArrayList<>();
          for (JsonNode t : tagsNode) tagList.add(t.asText());
          row.put("tags", String.join(";", tagList));
        }
        // steps: array → step1_action, step1_expected, ...
        JsonNode stepsNode = node.get("steps");
        if (stepsNode != null && stepsNode.isArray()) {
          int sn = 1;
          for (JsonNode step : stepsNode) {
            row.put("step" + sn + "_action", getJsonText(step, "description", ""));
            row.put("step" + sn + "_expected", getJsonText(step, "expectedResult", ""));
            sn++;
          }
        }
        rows.add(row);
      }
      return processStandardRows(rows, project);
    } catch (TestCaseService.CsvImportException e) {
      throw e;
    } catch (Exception e) {
      throw new TestCaseService.CsvImportException(
          "JSON processing error: " + e.getMessage(),
          Collections.singletonList(Map.of("error", e.getMessage())));
    }
  }

  private String getJsonText(JsonNode node, String field, String defaultVal) {
    JsonNode v = node.get(field);
    if (v == null || v.isNull()) return defaultVal;
    return v.asText();
  }

  @Transactional
  private List<TestCase> processStandardRows(List<Map<String, String>> rows, Project project) {
    List<Map<String, Object>> errors = new ArrayList<>();
    List<TestCase> saved = new ArrayList<>();
    String projectId = project.getId();

    // 1단계: 프로젝트 내 기존 폴더 목록 조회 (name → id 맵)
    Map<String, String> folderNameToId = new LinkedHashMap<>();
    testCaseRepository
        .findByProjectIdAndType(projectId, "folder")
        .forEach(f -> folderNameToId.put(f.getName(), f.getId()));

    // 2단계: 파일 내 folder 항목 먼저 처리
    Map<String, Integer> parentMaxOrderMap = new HashMap<>();
    for (int i = 0; i < rows.size(); i++) {
      Map<String, String> row = rows.get(i);
      String type = row.getOrDefault("type", "testcase").trim().toLowerCase();
      if (!"folder".equals(type)) continue;
      try {
        String name = row.getOrDefault("name", "").trim();
        if (name.isEmpty()) {
          errors.add(Map.of("row", i + 2, "message", "Folder name is empty"));
          continue;
        }
        if (folderNameToId.containsKey(name)) continue; // 이미 존재

        TestCase folder = new TestCase();
        folder.setProject(project);
        folder.setName(name);
        folder.setType("folder");
        folder.setDescription(row.getOrDefault("description", ""));
        folder.setCreatedAt(LocalDateTime.now());
        folder.setUpdatedAt(LocalDateTime.now());
        // displayOrder
        String parentPath = row.getOrDefault("parentPath", "").trim();
        String parentFolderId = parentPath.isEmpty() ? null : folderNameToId.get(parentPath);
        folder.setParentId(parentFolderId);
        int nextOrder = getNextDisplayOrder(parentFolderId, parentMaxOrderMap);
        folder.setDisplayOrder(nextOrder);
        folder = testCaseRepository.save(folder);
        folderNameToId.put(name, folder.getId());
        saved.add(folder);
      } catch (Exception e) {
        errors.add(Map.of("row", i + 2, "message", "Failed to create folder: " + e.getMessage()));
      }
    }

    // 3단계: testcase 항목 처리
    String importFolderId = null; // 지연 초기화 (실제로 필요할 때만 생성)
    for (int i = 0; i < rows.size(); i++) {
      Map<String, String> row = rows.get(i);
      String type = row.getOrDefault("type", "testcase").trim().toLowerCase();
      if ("folder".equals(type)) continue;
      try {
        String name = row.getOrDefault("name", "").trim();
        if (name.isEmpty()) {
          errors.add(Map.of("row", i + 2, "message", "Name is empty"));
          continue;
        }

        String parentPath = row.getOrDefault("parentPath", "").trim();
        String parentId = null;
        if (!parentPath.isEmpty()) {
          parentId = folderNameToId.get(parentPath);
          if (parentId == null) {
            // 폴더가 없으면 Import 폴더 사용
            if (importFolderId == null) importFolderId = support.getOrCreateImportFolder(project);
            parentId = importFolderId;
          }
        }

        TestCase tc = new TestCase();
        tc.setProject(project);
        tc.setName(name);
        tc.setType("testcase");
        tc.setParentId(parentId);
        tc.setDescription(row.getOrDefault("description", ""));
        tc.setPreCondition(row.getOrDefault("preCondition", ""));
        tc.setPostCondition(row.getOrDefault("postCondition", ""));
        tc.setExpectedResults(row.getOrDefault("expectedResults", ""));

        String priority = row.getOrDefault("priority", "MEDIUM").trim().toUpperCase();
        tc.setPriority(VALID_PRIORITIES.contains(priority) ? priority : "MEDIUM");
        tc.setExecutionType(row.getOrDefault("executionType", "Manual").trim());
        String isAuto = row.getOrDefault("isAutomated", "false").trim().toLowerCase();
        tc.setIsAutomated("true".equals(isAuto));

        // tags
        String tagsRaw = row.getOrDefault("tags", "").trim();
        if (!tagsRaw.isEmpty()) {
          tc.setTags(new ArrayList<>(Arrays.asList(tagsRaw.split(";"))));
        }

        // steps
        List<TestStep> steps = parseStepsFromRow(row);
        tc.setSteps(steps);

        tc.setCreatedAt(LocalDateTime.now());
        tc.setUpdatedAt(LocalDateTime.now());
        int nextOrder = getNextDisplayOrder(parentId, parentMaxOrderMap);
        tc.setDisplayOrder(nextOrder);

        testCaseRepository.save(tc);
        saved.add(tc);
      } catch (Exception e) {
        errors.add(
            Map.of("row", i + 2, "message", "Failed to create test case: " + e.getMessage()));
      }
    }

    if (!errors.isEmpty()) {
      throw new TestCaseService.CsvImportException(
          "Error occurred during import (" + errors.size() + " errors)", errors);
    }
    return saved;
  }

  private int getNextDisplayOrder(String parentId, Map<String, Integer> parentMaxOrderMap) {
    String key = parentId == null ? "__root__" : parentId;
    if (!parentMaxOrderMap.containsKey(key)) {
      Integer maxOrder = testCaseRepository.findMaxDisplayOrderByParentId(parentId);
      parentMaxOrderMap.put(key, maxOrder == null ? 0 : maxOrder);
    }
    int next = parentMaxOrderMap.get(key) + 1;
    parentMaxOrderMap.put(key, next);
    return next;
  }

  private List<TestStep> parseStepsFromRow(Map<String, String> row) {
    List<TestStep> steps = new ArrayList<>();
    for (int sn = 1; sn <= 50; sn++) {
      String action = row.getOrDefault("step" + sn + "_action", "").trim();
      String expected = row.getOrDefault("step" + sn + "_expected", "").trim();
      if (action.isEmpty() && expected.isEmpty()) break;
      TestStep step = new TestStep();
      step.setStepNumber(sn);
      step.setDescription(action);
      step.setExpectedResult(expected);
      steps.add(step);
    }
    return steps;
  }

  public ImportValidationResultDto validateImport(InputStream is, String format, String projectId) {
    List<Map<String, String>> rows;
    try {
      switch (format.toLowerCase()) {
        case "csv":
          rows = parseStandardCsv(is);
          break;
        case "excel":
          rows = parseExcelRaw(is);
          break;
        case "json":
          rows = parseJsonToRowMaps(is);
          break;
        default:
          throw new IllegalArgumentException("Unsupported format: " + format);
      }
    } catch (TestCaseService.CsvImportException e) {
      ImportValidationResultDto result = new ImportValidationResultDto();
      result.setTotalRows(0);
      result.setValidRows(0);
      result.setInvalidRows(0);
      result.setErrors(
          Collections.singletonList(
              new ImportValidationResultDto.ValidationError(0, "file", e.getMessage(), "")));
      result.setPreviewData(Collections.emptyList());
      return result;
    }

    List<ImportValidationResultDto.ValidationError> errors = new ArrayList<>();
    List<ImportValidationResultDto.PreviewRow> preview = new ArrayList<>();
    int validCount = 0;

    for (int i = 0; i < rows.size(); i++) {
      Map<String, String> row = rows.get(i);
      int rowNum = i + 2; // header = 1
      boolean rowValid = true;

      String name = row.getOrDefault("name", "").trim();
      String type = row.getOrDefault("type", "testcase").trim().toLowerCase();
      String priority = row.getOrDefault("priority", "").trim().toUpperCase();

      if (name.isEmpty()) {
        errors.add(
            new ImportValidationResultDto.ValidationError(
                rowNum, "name", "Name is required", name));
        rowValid = false;
      }
      if (!type.isEmpty() && !VALID_TYPES.contains(type)) {
        errors.add(
            new ImportValidationResultDto.ValidationError(
                rowNum, "type", "Invalid type (folder or testcase)", type));
        rowValid = false;
      }
      if (!priority.isEmpty() && !VALID_PRIORITIES.contains(priority)) {
        errors.add(
            new ImportValidationResultDto.ValidationError(
                rowNum, "priority", "Invalid priority (HIGH, MEDIUM, LOW)", priority));
        rowValid = false;
      }

      if (rowValid) validCount++;

      if (preview.size() < 20) {
        ImportValidationResultDto.PreviewRow pr = new ImportValidationResultDto.PreviewRow();
        pr.setName(name);
        pr.setType(type.isEmpty() ? "testcase" : type);
        pr.setParentPath(row.getOrDefault("parentPath", ""));
        pr.setPriority(row.getOrDefault("priority", ""));
        pr.setTags(row.getOrDefault("tags", ""));
        pr.setStepsCount(countStepsInRow(row));
        pr.setValid(rowValid);
        preview.add(pr);
      }
    }

    ImportValidationResultDto result = new ImportValidationResultDto();
    result.setTotalRows(rows.size());
    result.setValidRows(validCount);
    result.setInvalidRows(rows.size() - validCount);
    result.setErrors(errors);
    result.setPreviewData(preview);
    return result;
  }

  private int countStepsInRow(Map<String, String> row) {
    int count = 0;
    for (int sn = 1; sn <= 50; sn++) {
      if (!row.getOrDefault("step" + sn + "_action", "").isEmpty()) count++;
      else break;
    }
    return count;
  }

  private List<Map<String, String>> parseJsonToRowMaps(InputStream is) {
    List<Map<String, String>> rows = new ArrayList<>();
    try {
      ObjectMapper mapper = JSON_MAPPER;
      JsonNode root = mapper.readTree(is);
      JsonNode arr = root.get("testCases");
      if (arr == null || !arr.isArray()) return rows;
      for (JsonNode node : arr) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("type", getJsonText(node, "type", "testcase"));
        row.put("name", getJsonText(node, "name", ""));
        row.put("parentPath", getJsonText(node, "parentPath", ""));
        row.put("priority", getJsonText(node, "priority", ""));
        JsonNode tagsNode = node.get("tags");
        if (tagsNode != null && tagsNode.isArray()) {
          List<String> tl = new ArrayList<>();
          for (JsonNode t : tagsNode) tl.add(t.asText());
          row.put("tags", String.join(";", tl));
        }
        JsonNode stepsNode = node.get("steps");
        if (stepsNode != null && stepsNode.isArray()) {
          int sn = 1;
          for (JsonNode step : stepsNode) {
            row.put("step" + sn + "_action", getJsonText(step, "description", ""));
            row.put("step" + sn + "_expected", getJsonText(step, "expectedResult", ""));
            sn++;
          }
        }
        rows.add(row);
      }
    } catch (Exception e) {
      throw new TestCaseService.CsvImportException(
          "JSON parsing error: " + e.getMessage(),
          Collections.singletonList(Map.of("error", e.getMessage())));
    }
    return rows;
  }
}
