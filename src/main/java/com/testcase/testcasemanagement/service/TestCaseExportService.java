// src/main/java/com/testcase/testcasemanagement/service/TestCaseService.java

package com.testcase.testcasemanagement.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.api.services.sheets.v4.Sheets;
import com.google.api.services.sheets.v4.model.ClearValuesRequest;
import com.google.api.services.sheets.v4.model.ValueRange;
import com.opencsv.CSVWriter;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.TestStep;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ICT-521: 테스트케이스 내보내기(표준 형식 CSV·Excel·JSON·Google Sheets, 구형 전체 시트 내보내기)와 가져오기용 샘플 파일 생성.
 * TestCaseService 의 같은 이름 공개 메서드가 이 서비스로 위임한다.
 */
@Slf4j
@Service
public class TestCaseExportService {
  /** 스레드 안전하므로 메서드마다 만들지 않고 하나를 재사용한다. 스프링 빈과 설정이 달라 빈으로 바꾸지 않는다. */
  private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

  private final ProjectRepository projectRepository;
  private final TestCaseQueryService queryService;
  private final TestCaseServiceSupport support;

  public TestCaseExportService(
      ProjectRepository projectRepository,
      TestCaseQueryService queryService,
      TestCaseServiceSupport support) {
    this.projectRepository = projectRepository;
    this.queryService = queryService;
    this.support = support;
  }

  /** 테스트케이스와 각 스텝을 구글 시트로 내보낸다. 각 테스트케이스의 스텝이 여러 개면, 동일한 테스트케이스 정보에 step 정보만 다르게 여러 행이 생성된다. */
  @Transactional
  public void exportTestCasesToGoogleSheet(String SPREADSHEET_ID, String SHEET_NAME)
      throws IOException, GeneralSecurityException {
    String RANGE = SHEET_NAME + "!A1";
    List<TestCase> testCases = queryService.getAllTestCases();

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

    Sheets sheetsService = support.getSheetsServiceForCurrentUser();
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

  /** 프로젝트 테스트케이스 → importable CSV bytes */
  public byte[] exportToCsvBytes(String projectId) throws IOException {
    List<TestCase> testCases = queryService.getTestCasesByProjectId(projectId);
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
    List<TestCase> testCases = queryService.getTestCasesByProjectId(projectId);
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
    List<TestCase> testCases = queryService.getTestCasesByProjectId(projectId);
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
    List<TestCase> testCases = queryService.getTestCasesByProjectId(projectId);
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

    Sheets sheetsService = support.getSheetsServiceForCurrentUser();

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
