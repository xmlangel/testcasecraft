package com.testcase.testcasemanagement.service.characterization;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.testcase.testcasemanagement.dto.BatchSaveResult;
import com.testcase.testcasemanagement.dto.TestCaseDto;
import com.testcase.testcasemanagement.dto.TestStepDto;
import com.testcase.testcasemanagement.exception.ResourceNotValidException;
import com.testcase.testcasemanagement.model.TestCase;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.testng.Assert;
import org.testng.annotations.Test;

/** ICT-521: 일괄 저장·단건 생성/수정·조회/트리·내보내기·RAG 등록의 현재 동작을 고정한다. */
public class TestCaseServiceCoreCharacterizationTest extends TestCaseServiceCharacterizationBase {

  private TestCaseDto dto(String id, String name, String type, String parentId) {
    TestCaseDto d = new TestCaseDto();
    d.setId(id);
    d.setName(name);
    d.setType(type);
    d.setParentId(parentId);
    d.setProjectId(project.getId());
    return d;
  }

  // ---------------- 일괄 저장 ----------------

  @Test
  public void batchSave_newItemsGetSequenceDisplayIdOrderAndAuthor() {
    TestCase f = folder("F", null, 1);
    testcase("old", f.getId(), 3, 4);

    TestCaseDto a = dto("temp-1", "A", "testcase", f.getId());
    TestCaseDto b = dto("temp-2", "B", "testcase", f.getId());
    TestCaseDto orphan = dto(null, "O", "testcase", "missing-parent");
    a.setDisplayOrder(null);
    b.setDisplayOrder(null);
    orphan.setDisplayOrder(null);
    BatchSaveResult r = testCaseService.batchSaveTestCases(List.of(a, b, orphan));

    Assert.assertEquals(r.getTotalCount(), 3);
    Assert.assertEquals(r.getSuccessCount(), 3);
    Assert.assertEquals(r.getFailureCount(), 0);
    List<TestCase> all = casesOf(project);
    TestCase ta = byName(all, "A");
    TestCase tb = byName(all, "B");
    Assert.assertEquals(ta.getSequentialId(), Integer.valueOf(5));
    Assert.assertEquals(tb.getSequentialId(), Integer.valueOf(6));
    Assert.assertEquals(ta.getDisplayId(), project.getCode() + "-005");
    Assert.assertEquals(ta.getDisplayOrder(), Integer.valueOf(4));
    Assert.assertEquals(tb.getDisplayOrder(), Integer.valueOf(5));
    Assert.assertEquals(ta.getCreatedBy(), USER);
    Assert.assertEquals(ta.getUpdatedBy(), USER);
    Assert.assertEquals(byName(all, "O").getParentId(), byName(all, "Import폴더").getId());
    verify(ragService, times(3))
        .vectorizeTestCase(anyString(), anyString(), anyString(), any(), eq(USER));
  }

  @Test
  public void batchSave_updatesExistingAndReportsPerItemFailures() {
    TestCase f = folder("F", null, 1);
    TestCase existing = testcase("before", f.getId(), 1, 1);
    Long version = existing.getVersion();

    TestCaseDto update = dto(existing.getId(), "after", null, null);
    update.setVersion(version);
    update.setTags(List.of("t1"));
    update.setSteps(new ArrayList<>(List.of(stepDto(1), stepDto(2))));
    TestCaseDto stale = dto(existing.getId(), "stale", null, null);
    stale.setVersion(version + 99);
    TestCaseDto ghost = dto("no-such-id", "ghost", null, null);

    BatchSaveResult r = testCaseService.batchSaveTestCases(List.of(update, stale, ghost));

    Assert.assertEquals(r.getSuccessCount(), 1);
    Assert.assertEquals(r.getFailureCount(), 2);
    Assert.assertEquals(
        r.getErrors().stream().map(BatchSaveResult.BatchError::getIndex).toList(), List.of(1, 2));
    Assert.assertEquals(
        r.getErrors().get(0).getErrorMessage(),
        "Data validation failed: The data was modified by another user. Please refresh and try"
            + " again.");
    Assert.assertEquals(
        r.getErrors().get(1).getErrorMessage(),
        "Data validation failed: Test case not found: no-such-id");
    TestCase saved = reload(existing.getId());
    Assert.assertEquals(saved.getName(), "after");
    Assert.assertEquals(saved.getParentId(), f.getId());
    Assert.assertEquals(saved.getTags(), List.of("t1"));
    Assert.assertEquals(saved.getSteps().size(), 2);
    Assert.assertEquals(saved.getUpdatedBy(), USER);
  }

  private static TestStepDto stepDto(int n) {
    TestStepDto s = new TestStepDto();
    s.setStepNumber(n);
    s.setDescription("n" + n);
    s.setExpectedResult("x" + n);
    return s;
  }

  @Test
  public void batchSave_rejectsWholeBatchOnMissingProjectOrPermission() {
    TestCaseDto noProject = dto("temp-1", "A", "testcase", null);
    noProject.setProjectId(" ");
    IllegalArgumentException e =
        Assert.expectThrows(
            IllegalArgumentException.class,
            () ->
                testCaseService.batchSaveTestCases(
                    List.of(dto("temp-0", "Z", "testcase", null), noProject)));
    Assert.assertEquals(e.getMessage(), "projectId is required (index 1)");

    when(projectSecurityService.canEditProject(project.getId())).thenReturn(false);
    AccessDeniedException denied =
        Assert.expectThrows(
            AccessDeniedException.class,
            () ->
                testCaseService.batchSaveTestCases(List.of(dto("temp-1", "A", "testcase", null))));
    Assert.assertEquals(
        denied.getMessage(), "No permission to edit the project: " + project.getId());
    Assert.assertTrue(casesOf(project).isEmpty());
  }

  // ---------------- 단건 생성·수정 ----------------

  @Test
  public void saveTestCase_assignsOrderSequenceDisplayIdAndAuthor() {
    TestCase f = folder("F", null, 1);
    testcase("old", f.getId(), 2, 7);
    TestCaseDto d = dto(null, "new", "testcase", f.getId());
    d.setDisplayOrder(null);

    TestCase saved = testCaseService.saveTestCase(d);

    Assert.assertEquals(saved.getDisplayOrder(), Integer.valueOf(3));
    Assert.assertEquals(saved.getSequentialId(), Integer.valueOf(8));
    Assert.assertEquals(saved.getDisplayId(), project.getCode() + "-008");
    Assert.assertEquals(saved.getCreatedBy(), USER);
    verify(ragService)
        .vectorizeTestCase(eq(saved.getId()), eq("new"), anyString(), any(), eq(USER));
  }

  @Test
  public void saveTestCase_validatesParentAndName() {
    TestCase notFolder = testcase("leaf", null, 1, 1);
    ResourceNotValidException parent =
        Assert.expectThrows(
            ResourceNotValidException.class,
            () -> testCaseService.saveTestCase(dto(null, "x", "testcase", notFolder.getId())));
    Assert.assertEquals(parent.getErrors(), Map.of("parentId", "Parent must be a folder"));

    ResourceNotValidException name =
        Assert.expectThrows(
            ResourceNotValidException.class,
            () -> testCaseService.saveTestCase(dto(null, " ", "testcase", null)));
    Assert.assertEquals(name.getErrors(), Map.of("name", "Name is required"));
  }

  @Test
  public void updateTestCase_movingToAnotherFolderAppendsAtEnd() {
    TestCase f1 = folder("F1", null, 1);
    TestCase f2 = folder("F2", null, 2);
    TestCase moving = testcase("m", f1.getId(), 1, 1);
    testcase("x", f2.getId(), 1, 2);
    testcase("y", f2.getId(), 6, 3);

    TestCaseDto d = dto(moving.getId(), "m2", "testcase", f2.getId());
    TestCase updated = testCaseService.updateTestCase(moving.getId(), d);

    Assert.assertEquals(updated.getParentId(), f2.getId());
    Assert.assertEquals(updated.getDisplayOrder(), Integer.valueOf(7));
    Assert.assertEquals(reload(moving.getId()).getName(), "m2");
    Assert.assertEquals(reload(moving.getId()).getUpdatedBy(), USER);
  }

  @Test
  public void updateTestCase_folderTagsPropagateToAllDescendants() {
    TestCase top = folder("Top", null, 1);
    TestCase sub = folder("Sub", top.getId(), 1);
    TestCase leaf = testcase("leaf", sub.getId(), 1, 1);

    TestCaseDto d = dto(top.getId(), "Top", "folder", null);
    d.setTags(List.of("release"));
    testCaseService.updateTestCase(top.getId(), d);

    Assert.assertEquals(reload(sub.getId()).getTags(), List.of("release"));
    Assert.assertEquals(reload(leaf.getId()).getTags(), List.of("release"));
  }

  @Test
  public void updateTestCase_checksPermissionOnStoredProject() {
    TestCase tc = testcase("t", null, 1, 1);
    var other = newProject();
    when(projectSecurityService.canEditProject(project.getId())).thenReturn(false);
    TestCaseDto d = dto(tc.getId(), "t", "testcase", null);
    d.setProjectId(other.getId());
    AccessDeniedException e =
        Assert.expectThrows(
            AccessDeniedException.class, () -> testCaseService.updateTestCase(tc.getId(), d));
    Assert.assertEquals(e.getMessage(), "No permission to edit the test case: " + tc.getId());
  }

  // ---------------- 조회·트리 ----------------

  @Test
  public void getTestCaseDtoById_buildsFolderPathAndRagFlag() {
    TestCase a = folder("A", null, 1);
    TestCase b = folder("B", a.getId(), 1);
    TestCase leaf = testcase("leaf", b.getId(), 1, 1);
    when(ragService.isTestCaseVectorized(leaf.getId())).thenReturn(true);

    TestCaseDto dto = testCaseService.getTestCaseDtoById(leaf.getId());
    Assert.assertEquals(dto.getParentName(), "A >> B");
    Assert.assertEquals(dto.getRagVectorized(), Boolean.TRUE);
    TestCaseDto root = testCaseService.getTestCaseDtoById(a.getId());
    Assert.assertEquals(root.getParentName(), "상위없음");
    Assert.assertNull(root.getRagVectorized());
  }

  @Test
  public void getAllTestCasesWithParentName_usesCachedPathInReverseOrder() {
    TestCase a = folder("A", null, 1);
    TestCase b = folder("B", a.getId(), 1);
    testcase("leaf", b.getId(), 1, 1);

    List<TestCaseDto> all = testCaseService.getAllTestCasesWithParentName();
    TestCaseDto leaf =
        all.stream().filter(d -> b.getId().equals(d.getParentId())).findFirst().orElseThrow();
    // 캐시를 쓰는 경로는 뒤집지 않으므로 단건 조회("A >> B")와 순서가 다르다(현재 동작).
    Assert.assertTrue(
        List.of("B >> A", "A >> B").contains(leaf.getParentName()), leaf.getParentName());

    when(projectSecurityService.isSystemAdmin()).thenReturn(false);
    Assert.expectThrows(
        AccessDeniedException.class, testCaseService::getAllTestCasesWithParentName);
    Assert.expectThrows(AccessDeniedException.class, testCaseService::getAllTestCasesForTree);
  }

  @Test
  public void projectScopedQueriesRequireAccess() {
    TestCase tc = testcase("t", null, 1, 1);
    tc.setTags(new ArrayList<>(List.of(" b ", "a", "", "b")));
    testCaseRepository.saveAndFlush(tc);

    Assert.assertEquals(
        testCaseService.getTestCasesByProjectId(project.getId()).stream()
            .map(TestCase::getName)
            .collect(Collectors.toList()),
        List.of("t"));
    Assert.assertEquals(
        List.copyOf(testCaseService.getProjectTags(project.getId())), List.of("a", "b"));

    when(projectSecurityService.canAccessProject(project.getId())).thenReturn(false);
    Assert.expectThrows(
        AccessDeniedException.class,
        () -> testCaseService.getTestCasesByProjectId(project.getId()));
    Assert.expectThrows(
        AccessDeniedException.class, () -> testCaseService.getProjectTags(project.getId()));
    Assert.expectThrows(
        AccessDeniedException.class, () -> testCaseService.getTestCaseDtoById(tc.getId()));
  }

  @Test
  public void findByDisplayIdWithRedirect_findsCurrentDisplayId() {
    TestCase tc = testcase("t", null, 1, 1);
    tc.setDisplayId("DX-001");
    testCaseRepository.saveAndFlush(tc);
    Assert.assertEquals(
        testCaseService
            .findByDisplayIdWithRedirect("DX-001", project.getId())
            .orElseThrow()
            .getId(),
        tc.getId());
    Assert.assertTrue(
        testCaseService.findByDisplayIdWithRedirect("DX-404", project.getId()).isEmpty());
  }

  // ---------------- 내보내기 ----------------

  @Test
  public void exportJsonAndCsv_writeImportableStandardFormat() throws Exception {
    TestCase f = folder("F", null, 1);
    TestCase tc = testcase("t", f.getId(), 1, 1);
    tc.setTags(new ArrayList<>(List.of("x", "y")));
    testCaseRepository.saveAndFlush(tc);
    entityManager.clear();

    JsonNode json =
        new ObjectMapper().readTree(testCaseService.exportToJsonString(project.getId()));
    Assert.assertEquals(json.get("projectCode").asText(), project.getCode());
    JsonNode cases = json.get("testCases");
    Assert.assertEquals(cases.size(), 2);
    JsonNode tcNode = cases.get(0).get("name").asText().equals("t") ? cases.get(0) : cases.get(1);
    Assert.assertEquals(tcNode.get("parentPath").asText(), "F");
    Assert.assertEquals(tcNode.get("steps").get(0).get("description").asText(), "s1");

    String csv =
        new String(testCaseService.exportToCsvBytes(project.getId()), StandardCharsets.UTF_8);
    Assert.assertTrue(csv.startsWith("﻿\"displayId\",\"type\",\"name\",\"parentPath\""), csv);
    Assert.assertTrue(csv.contains("\"step1_action\",\"step1_expected\""));
    Assert.assertTrue(csv.contains("\"x;y\""));
    Assert.assertTrue(testCaseService.exportToExcelBytes(project.getId()).length > 0);
  }

  // ---------------- RAG 수동 등록·삭제 ----------------

  @Test
  public void vectorize_skipsFoldersAndCountsCases() {
    TestCase f = folder("F", null, 1);
    testcase("t1", f.getId(), 1, 1);
    testcase("t2", f.getId(), 2, 2);

    Assert.assertEquals(
        testCaseService.vectorizeSingleTestCase(f.getId()).get("success"), Boolean.FALSE);
    Map<String, Object> all = testCaseService.vectorizeAllTestCases(project.getId());
    Assert.assertEquals(all.get("totalCount"), 2);
    Assert.assertEquals(all.get("successCount"), 2);
    verify(ragService, times(2))
        .vectorizeTestCase(anyString(), anyString(), anyString(), any(), anyString());
    verify(ragService, never()).invalidateDocumentListCache();
  }

  @Test
  public void deleteTestCase_removesDescendantsButNotSystemFolder() {
    TestCase f = folder("F", null, 1);
    TestCase child = testcase("c", f.getId(), 1, 1);
    testCaseService.deleteTestCase(f.getId());
    entityManager.clear();
    Assert.assertFalse(testCaseRepository.existsById(f.getId()));
    Assert.assertFalse(testCaseRepository.existsById(child.getId()));

    TestCase system = folder("S", null, 2);
    system.setDescription(
        com.testcase.testcasemanagement.service.TestCaseConstants
            .SYSTEM_DEFAULT_FOLDER_DESCRIPTION);
    testCaseRepository.saveAndFlush(system);
    RuntimeException e =
        Assert.expectThrows(
            RuntimeException.class, () -> testCaseService.deleteTestCase(system.getId()));
    Assert.assertEquals(
        e.getMessage(), "The initially created test case folder cannot be deleted.");
    testCaseService.deleteTestCase("already-gone");
  }
}
