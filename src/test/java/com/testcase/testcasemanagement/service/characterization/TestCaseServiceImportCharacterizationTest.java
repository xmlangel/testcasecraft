package com.testcase.testcasemanagement.service.characterization;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.google.api.services.sheets.v4.Sheets;
import com.google.api.services.sheets.v4.model.Sheet;
import com.google.api.services.sheets.v4.model.SheetProperties;
import com.google.api.services.sheets.v4.model.Spreadsheet;
import com.google.api.services.sheets.v4.model.ValueRange;
import com.testcase.testcasemanagement.dto.ImportValidationResultDto;
import com.testcase.testcasemanagement.exception.ResourceNotValidException;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.service.TestCaseService;
import com.testcase.testcasemanagement.util.CsvMappingConfig;
import com.testcase.testcasemanagement.util.SheetsServiceUtil;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.mockito.MockedStatic;
import org.testng.Assert;
import org.testng.annotations.Test;

/** ICT-521: 가져오기(CSV·Excel·Google Sheets·표준 형식)와 사전 검증의 현재 동작을 고정한다. */
public class TestCaseServiceImportCharacterizationTest extends TestCaseServiceCharacterizationBase {

  private static InputStream text(String s) {
    return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
  }

  private static CsvMappingConfig mapping(String... pairs) {
    CsvMappingConfig config = new CsvMappingConfig();
    Map<String, String> m = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
    config.setFieldMappings(m);
    return config;
  }

  private static InputStream excel(String[]... rows) throws Exception {
    try (Workbook wb = new XSSFWorkbook()) {
      org.apache.poi.ss.usermodel.Sheet sheet = wb.createSheet("s");
      for (int r = 0; r < rows.length; r++) {
        Row row = sheet.createRow(r);
        for (int c = 0; c < rows[r].length; c++) row.createCell(c).setCellValue(rows[r][c]);
      }
      ByteArrayOutputStream bos = new ByteArrayOutputStream();
      wb.write(bos);
      return new ByteArrayInputStream(bos.toByteArray());
    }
  }

  // ---------------- CSV (매핑 방식) ----------------

  @Test
  public void csvImport_putsRowsUnderAutoCreatedImportFolderInOrder() {
    List<TestCase> result =
        testCaseService.importFromCsv(
            text("Title,Desc\nA,da\nB,db\n"),
            project.getId(),
            mapping("Title", "name", "Desc", "description"));

    Assert.assertEquals(result.size(), 2);
    List<TestCase> all = casesOf(project);
    TestCase importFolder = byName(all, "Import폴더");
    Assert.assertEquals(importFolder.getType(), "folder");
    Assert.assertEquals(importFolder.getDisplayOrder(), Integer.valueOf(1));
    Assert.assertEquals(importFolder.getDescription(), "시스템 자동 생성 폴더 (Import 및 미할당 항목)");
    TestCase a = byName(all, "A");
    TestCase b = byName(all, "B");
    Assert.assertEquals(a.getParentId(), importFolder.getId());
    Assert.assertEquals(a.getDescription(), "da");
    Assert.assertEquals(a.getDisplayOrder(), Integer.valueOf(1));
    Assert.assertEquals(b.getDisplayOrder(), Integer.valueOf(2));
    // 매핑 가져오기는 순번·표시 ID·작성자를 채우지 않는다.
    Assert.assertNull(a.getSequentialId());
    Assert.assertNull(a.getDisplayId());
    Assert.assertNull(a.getCreatedBy());
  }

  @Test
  public void csvImport_reusesImportFolderAndContinuesOrder() {
    CsvMappingConfig config = mapping("Title", "name");
    testCaseService.importFromCsv(text("Title\nA\n"), project.getId(), config);
    testCaseService.importFromCsv(text("Title\nB\n"), project.getId(), config);

    List<TestCase> all = casesOf(project);
    Assert.assertEquals(all.stream().filter(tc -> "Import폴더".equals(tc.getName())).count(), 1);
    Assert.assertEquals(byName(all, "B").getDisplayOrder(), Integer.valueOf(2));
  }

  @Test
  public void csvImport_existingParentIdIsKept() {
    TestCase f = folder("F", null, 1);
    testcase("old", f.getId(), 4, null);
    testCaseService.importFromCsv(
        text("Title,parentId\nA," + f.getId() + "\n"),
        project.getId(),
        mapping("Title", "name", "parentId", "parentId"));

    TestCase a = byName(casesOf(project), "A");
    Assert.assertEquals(a.getParentId(), f.getId());
    Assert.assertEquals(a.getDisplayOrder(), Integer.valueOf(5));
  }

  @Test
  public void csvImport_rejectsMissingMappingAndUnknownProject() {
    TestCaseService.CsvImportException noMapping =
        Assert.expectThrows(
            TestCaseService.CsvImportException.class,
            () ->
                testCaseService.importFromCsv(
                    text("Title\nA\n"), project.getId(), new CsvMappingConfig()));
    Assert.assertEquals(noMapping.getMessage(), "No field mappings");

    IllegalArgumentException badProject =
        Assert.expectThrows(
            IllegalArgumentException.class,
            () -> testCaseService.importFromCsv(text("Title\nA\n"), "nope", mapping("T", "name")));
    Assert.assertEquals(badProject.getMessage(), "Invalid project ID: nope");
  }

  // ---------------- Excel (매핑 방식) ----------------

  @Test
  public void excelImport_appendsWithoutImportFolder() throws Exception {
    TestCase f = folder("F", null, 1);
    testcase("old", f.getId(), 2, null);
    List<TestCase> result =
        testCaseService.importFromExcel(
            excel(new String[] {"Title", "Parent"}, new String[] {"X", f.getId()}),
            project.getId(),
            mapping("Title", "name", "Parent", "parentId"));

    Assert.assertEquals(result.size(), 1);
    TestCase x = byName(casesOf(project), "X");
    Assert.assertEquals(x.getParentId(), f.getId());
    // 엔티티 기본값이 1 이라 "비어 있으면 맨 뒤로" 분기가 돌지 않고 1 로 저장된다(현재 동작).
    Assert.assertEquals(x.getDisplayOrder(), Integer.valueOf(1));
    Assert.assertTrue(
        casesOf(project).stream().noneMatch(tc -> "Import폴더".equals(tc.getName())),
        "Excel 매핑 가져오기는 Import폴더를 만들지 않는다");
  }

  @Test
  public void excelImport_duplicateOrderInFileOrDbFailsWholeImport() throws Exception {
    TestCase f = folder("F", null, 1);
    testcase("old", f.getId(), 7, null);
    CsvMappingConfig config =
        mapping("Title", "name", "Parent", "parentId", "Order", "displayOrder");
    config.getConverters().add(converter("Order", "displayOrder", Integer.class));

    TestCaseService.CsvImportException e =
        Assert.expectThrows(
            TestCaseService.CsvImportException.class,
            () ->
                testCaseService.importFromExcel(
                    excel(
                        new String[] {"Title", "Parent", "Order"},
                        new String[] {"A", f.getId(), "5"},
                        new String[] {"B", f.getId(), "5"},
                        new String[] {"C", f.getId(), "7"}),
                    project.getId(),
                    config));
    Assert.assertEquals(e.getMessage(), "Excel import failed");
    List<String> messages =
        e.getErrors().stream().map(m -> (String) m.get("message")).collect(Collectors.toList());
    Assert.assertEquals(
        messages,
        List.of(
            "Duplicate parentId + displayOrder in Excel: " + f.getId() + "_5",
            "parentId + displayOrder already exists in the DB: " + f.getId() + "_7"));
    Assert.assertEquals(e.getErrors().get(0).get("row"), 2);
  }

  private static CsvMappingConfig.FieldConverter converter(String col, String field, Class<?> t) {
    CsvMappingConfig.FieldConverter fc = new CsvMappingConfig.FieldConverter();
    fc.setCsvColumn(col);
    fc.setTargetField(field);
    fc.setTargetType(t);
    return fc;
  }

  // ---------------- Google Sheets ----------------

  private Sheets sheetsWith(String tab, List<List<Object>> values) throws Exception {
    Sheets sheets = mock(Sheets.class, RETURNS_DEEP_STUBS);
    Spreadsheet doc =
        new Spreadsheet()
            .setSheets(List.of(new Sheet().setProperties(new SheetProperties().setTitle(tab))));
    when(sheets.spreadsheets().get(anyString()).execute()).thenReturn(doc);
    when(sheets.spreadsheets().values().get(anyString(), anyString()).execute())
        .thenReturn(new ValueRange().setValues(values));
    return sheets;
  }

  @Test
  public void sheetImport_createsNewRowsAndUpdatesByDisplayId() throws Exception {
    TestCase existing = testcase("before", null, 1, 1);
    existing.setDisplayId("KEEP-001");
    testCaseRepository.saveAndFlush(existing);

    List<List<Object>> values = new ArrayList<>();
    values.add(List.of("DisplayID", "Title", "Desc"));
    values.add(List.of("KEEP-001", "after", "updated"));
    values.add(List.of("", "brand new", "n"));
    Sheets sheets = sheetsWith("Tab", values);

    try (MockedStatic<SheetsServiceUtil> util = mockStatic(SheetsServiceUtil.class)) {
      util.when(SheetsServiceUtil::getSheetsService).thenReturn(sheets);
      List<TestCase> saved =
          testCaseService.importFromGoogleSheet(
              "doc",
              "Tab",
              project.getId(),
              mapping("DisplayID", "displayId", "Title", "name", "Desc", "description"));
      Assert.assertEquals(saved.size(), 2);
    }

    List<TestCase> all = casesOf(project);
    TestCase updated = reload(existing.getId());
    Assert.assertEquals(updated.getName(), "after");
    Assert.assertEquals(updated.getDescription(), "updated");
    Assert.assertEquals(updated.getUpdatedBy(), USER);
    Assert.assertEquals(updated.getParentId(), null, "기존 행은 부모를 바꾸지 않는다");
    TestCase created = byName(all, "brand new");
    Assert.assertEquals(created.getParentId(), byName(all, "Import폴더").getId());
    Assert.assertEquals(created.getCreatedBy(), USER);
    Assert.assertEquals(created.getDisplayOrder(), Integer.valueOf(2));
  }

  @Test
  public void sheetImport_duplicateNameAbortsWithoutSaving() throws Exception {
    List<List<Object>> values = new ArrayList<>();
    // 중복 이름 검사는 type 이 같을 때만 걸리므로 Type 열을 함께 넘긴다.
    values.add(List.of("Title", "Type"));
    values.add(List.of("dup", "testcase"));
    values.add(List.of("fresh", "testcase"));
    Sheets sheets = sheetsWith("Tab", values);
    // 같은 폴더(Import폴더)에 이미 같은 이름이 있다.
    String importFolderId = folder("Import폴더", null, 1).getId();
    testcase("dup", importFolderId, 1, null);

    try (MockedStatic<SheetsServiceUtil> util = mockStatic(SheetsServiceUtil.class)) {
      util.when(SheetsServiceUtil::getSheetsService).thenReturn(sheets);
      ResourceNotValidException e =
          Assert.expectThrows(
              ResourceNotValidException.class,
              () ->
                  testCaseService.importFromGoogleSheet(
                      "doc", "Tab", project.getId(), mapping("Title", "name", "Type", "type")));
      Assert.assertTrue(e.getMessage().contains("[Row 1] Row 1: 'dup' already exists"));
    }
    Assert.assertTrue(casesOf(project).stream().noneMatch(tc -> "fresh".equals(tc.getName())));
  }

  @Test
  public void sheetImport_nameWithoutTypeSkipsDuplicateCheck() throws Exception {
    String importFolderId = folder("Import폴더", null, 1).getId();
    testcase("dup", importFolderId, 1, null);
    Sheets sheets = sheetsWith("Tab", List.of(List.of("Title"), List.of("dup")));
    try (MockedStatic<SheetsServiceUtil> util = mockStatic(SheetsServiceUtil.class)) {
      util.when(SheetsServiceUtil::getSheetsService).thenReturn(sheets);
      List<TestCase> saved =
          testCaseService.importFromGoogleSheet(
              "doc", "Tab", project.getId(), mapping("Title", "name"));
      Assert.assertEquals(saved.size(), 1);
      Assert.assertNull(saved.get(0).getType());
    }
  }

  @Test
  public void sheetImport_missingTabOrMappingIsRejected() throws Exception {
    Sheets sheets = sheetsWith("Other", List.of(List.of("Title")));
    try (MockedStatic<SheetsServiceUtil> util = mockStatic(SheetsServiceUtil.class)) {
      util.when(SheetsServiceUtil::getSheetsService).thenReturn(sheets);
      ResourceNotValidException tab =
          Assert.expectThrows(
              ResourceNotValidException.class,
              () ->
                  testCaseService.importFromGoogleSheet(
                      "doc", "Tab", project.getId(), mapping("Title", "name")));
      Assert.assertEquals(
          tab.getMessage(), "Google Sheets sheet name (sheetName) does not exist: Tab");
      ResourceNotValidException noMapping =
          Assert.expectThrows(
              ResourceNotValidException.class,
              () ->
                  testCaseService.importFromGoogleSheet(
                      "doc", "Tab", project.getId(), new CsvMappingConfig()));
      Assert.assertEquals(noMapping.getMessage(), "No field mappings");
    }
  }

  // ---------------- 표준 형식 ----------------

  @Test
  public void standardCsv_createsFoldersThenCasesWithStepsTagsAndPriority() {
    String csv =
        "﻿type,name,parentPath,priority,tags,isAutomated,step1_action,step1_expected,"
            + "step2_action,step2_expected\n"
            + "folder,Login,,,,,,,,\n"
            + "testcase,ok,Login,high,smoke;login,TRUE,a1,e1,a2,e2\n"
            + "testcase,weird,Login,bogus,,,,,,\n"
            + "testcase,lost,NoSuchFolder,,,,,,,\n";
    List<TestCase> saved = testCaseService.importFromStandardCsv(text(csv), project.getId());
    Assert.assertEquals(
        saved.stream().map(TestCase::getName).collect(Collectors.toList()),
        List.of("Login", "ok", "weird", "lost"));

    List<TestCase> all = casesOf(project);
    TestCase login = byName(all, "Login");
    TestCase ok = reload(byName(all, "ok").getId());
    Assert.assertNull(login.getParentId());
    Assert.assertEquals(ok.getParentId(), login.getId());
    Assert.assertEquals(ok.getPriority(), "HIGH");
    Assert.assertEquals(ok.getIsAutomated(), Boolean.TRUE);
    Assert.assertEquals(ok.getTags(), List.of("smoke", "login"));
    Assert.assertEquals(ok.getSteps().size(), 2);
    Assert.assertEquals(ok.getSteps().get(1).getStepNumber(), 2);
    Assert.assertEquals(ok.getSteps().get(1).getExpectedResult(), "e2");
    Assert.assertEquals(ok.getDisplayOrder(), Integer.valueOf(1));
    Assert.assertEquals(byName(all, "weird").getPriority(), "MEDIUM");
    Assert.assertEquals(byName(all, "weird").getDisplayOrder(), Integer.valueOf(2));
    Assert.assertEquals(byName(all, "lost").getParentId(), byName(all, "Import폴더").getId());
  }

  @Test
  public void standardCsv_emptyNameReportsSpreadsheetRowNumber() {
    TestCaseService.CsvImportException e =
        Assert.expectThrows(
            TestCaseService.CsvImportException.class,
            () ->
                testCaseService.importFromStandardCsv(
                    text("type,name\nfolder,\ntestcase,\n"), project.getId()));
    Assert.assertEquals(e.getMessage(), "Error occurred during import (2 errors)");
    Assert.assertEquals(
        e.getErrors(),
        List.of(
            Map.of("row", 2, "message", "Folder name is empty"),
            Map.of("row", 3, "message", "Name is empty")));
  }

  @Test
  public void standardExcelAndJson_importTheirOwnSamples() throws Exception {
    List<TestCase> fromExcel =
        testCaseService.importFromStandardExcel(
            new ByteArrayInputStream(testCaseService.generateSampleExcel()), project.getId());
    Assert.assertEquals(
        fromExcel.stream().map(TestCase::getName).collect(Collectors.toList()),
        List.of("로그인 테스트", "정상 로그인", "잘못된 비밀번호"));

    // 같은 이름의 폴더가 이미 있으므로 JSON 은 폴더를 새로 만들지 않고 케이스만 더한다.
    List<TestCase> fromJson =
        testCaseService.importFromJson(text(testCaseService.generateSampleJson()), project.getId());
    Assert.assertEquals(
        fromJson.stream().map(TestCase::getName).collect(Collectors.toList()),
        List.of("정상 로그인", "잘못된 비밀번호"));

    List<TestCase> all = casesOf(project);
    String folderId = byName(all, "로그인 테스트").getId();
    List<Integer> orders =
        all.stream()
            .filter(tc -> folderId.equals(tc.getParentId()))
            .map(TestCase::getDisplayOrder)
            .sorted(Comparator.naturalOrder())
            .collect(Collectors.toList());
    Assert.assertEquals(orders, List.of(1, 2, 3, 4));
  }

  @Test
  public void json_withoutTestCasesArrayIsRejected() {
    TestCaseService.CsvImportException e =
        Assert.expectThrows(
            TestCaseService.CsvImportException.class,
            () -> testCaseService.importFromJson(text("{\"x\":1}"), project.getId()));
    Assert.assertEquals(e.getMessage(), "Invalid JSON format: testCases array is missing");
  }

  // ---------------- 사전 검증 ----------------

  @Test
  public void validateImport_countsAndPreviewsRows() {
    String csv =
        "type,name,priority,step1_action,step2_action\n"
            + "testcase,ok,HIGH,a,b\n"
            + "box,,urgent,,\n";
    ImportValidationResultDto r = testCaseService.validateImport(text(csv), "csv", project.getId());
    Assert.assertEquals(r.getTotalRows(), 2);
    Assert.assertEquals(r.getValidRows(), 1);
    Assert.assertEquals(r.getInvalidRows(), 1);
    Assert.assertEquals(
        r.getErrors().stream().map(ImportValidationResultDto.ValidationError::getField).toList(),
        List.of("name", "type", "priority"));
    Assert.assertEquals(r.getPreviewData().get(0).getStepsCount(), 2);
    Assert.assertFalse(r.getPreviewData().get(1).isValid());
  }

  @Test
  public void validateImport_unsupportedFormatThrowsButBrokenFileIsReported() {
    Assert.expectThrows(
        IllegalArgumentException.class,
        () -> testCaseService.validateImport(text("x"), "xml", project.getId()));
    ImportValidationResultDto r =
        testCaseService.validateImport(text("not json"), "json", project.getId());
    Assert.assertEquals(r.getTotalRows(), 0);
    Assert.assertEquals(r.getErrors().get(0).getField(), "file");
  }
}
