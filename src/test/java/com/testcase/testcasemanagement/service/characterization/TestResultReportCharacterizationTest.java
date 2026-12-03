package com.testcase.testcasemanagement.service.characterization;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.testcase.testcasemanagement.dto.TestResultFilterDto;
import com.testcase.testcasemanagement.dto.TestResultReportDto;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.TestExecution;
import com.testcase.testcasemanagement.model.TestPlan;
import com.testcase.testcasemanagement.model.TestResult;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.repository.TestExecutionRepository;
import com.testcase.testcasemanagement.repository.TestPlanRepository;
import com.testcase.testcasemanagement.repository.TestResultRepository;
import com.testcase.testcasemanagement.service.ExportService;
import com.testcase.testcasemanagement.service.TestResultReportService;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * ICT-521: TestResultReportService 분해 전, 기존 두 테스트(MockTest·NpeTest)가 부르지 않는 공개 메서드와 미실행 포함 모집단 조회의
 * 현재 동작을 고정한다.
 *
 * <p>저장소는 Mockito 목이다. 어떤 저장소 메서드를 어떤 인자로 부르는지, 결과를 어떤 모양으로 돌려주는지를 본다.
 */
public class TestResultReportCharacterizationTest {

  private static final String PROJECT = "project-1";
  private static final LocalDateTime T0 = LocalDateTime.of(2026, 1, 1, 9, 0);

  private TestExecutionRepository executions;
  private TestPlanRepository plans;
  private TestResultRepository results;
  private TestCaseRepository cases;
  private ExportService export;
  private TestResultReportService service;

  @BeforeMethod
  public void setUp() {
    executions = mock(TestExecutionRepository.class);
    plans = mock(TestPlanRepository.class);
    results = mock(TestResultRepository.class);
    cases = mock(TestCaseRepository.class);
    export = mock(ExportService.class);
    service =
        new TestResultReportService(
            executions, plans, mock(ProjectRepository.class), results, cases, export);
  }

  // ---------------- 도우미 ----------------

  private static User user(String id, String name) {
    User u = new User();
    u.setId(id);
    u.setUsername(name);
    return u;
  }

  private static TestCase testCase(String id, String name, String parentId, String type) {
    TestCase tc = new TestCase();
    tc.setId(id);
    tc.setName(name);
    tc.setParentId(parentId);
    tc.setType(type);
    return tc;
  }

  private static TestPlan plan(String id, String name, String... caseIds) {
    TestPlan p = new TestPlan();
    p.setId(id);
    p.setName(name);
    p.setTestCaseIds(new ArrayList<>(List.of(caseIds)));
    return p;
  }

  private static TestExecution execution(String id, String planId, TestResult... rs) {
    TestExecution e = new TestExecution();
    e.setId(id);
    e.setName("exec-" + id);
    e.setTestPlanId(planId);
    e.setStartDate(T0);
    List<TestResult> list = new ArrayList<>(List.of(rs));
    for (TestResult r : list) r.setTestExecution(e);
    e.setResults(list);
    return e;
  }

  private static TestResult result(String id, String caseId, String verdict, User by) {
    TestResult r = new TestResult();
    r.setId(id);
    r.setTestCaseId(caseId);
    r.setResult(verdict);
    r.setExecutedBy(by);
    r.setExecutedAt(T0);
    return r;
  }

  private static Object[] row(
      String id, String caseId, LocalDateTime at, String planId, String execId, String jira) {
    return new Object[] {id, caseId, at, planId, execId, jira};
  }

  /** findByIdsWithFetch 가 요청한 ID 의 결과만 돌려주게 한다. */
  private void fetchable(TestResult... rs) {
    when(results.findByIdsWithFetch(anyList()))
        .thenAnswer(
            inv -> {
              Collection<String> ids = inv.getArgument(0);
              return List.of(rs).stream()
                  .filter(r -> ids.contains(r.getId()))
                  .collect(Collectors.toList());
            });
  }

  // ---------------- 프로젝트·플랜별 단순 집계 ----------------

  @Test
  public void byProject_countsVerdictsWithFixedBucketsAndNullAsNotRun() {
    User kim = user("u1", "kim");
    when(executions.findByProjectId(PROJECT))
        .thenReturn(
            List.of(
                execution(
                    "e1",
                    "p1",
                    result("r1", "c1", "PASS", kim),
                    result("r2", "c2", null, kim),
                    result("r3", "c3", "RETEST", null))));

    Map<String, Object> out = service.getTestResultsByProject(PROJECT);

    Assert.assertEquals(out.get("totalCases"), 3);
    @SuppressWarnings("unchecked")
    Map<String, Integer> counts = (Map<String, Integer>) out.get("statusCount");
    Assert.assertEquals(
        counts,
        Map.of("PASS", 1, "FAIL", 0, "BLOCKED", 0, "SKIPPED", 0, "NOT_RUN", 1, "RETEST", 1));
  }

  @Test
  public void byPlan_usesPlanQuery() {
    when(executions.findByTestPlanId("p1"))
        .thenReturn(List.of(execution("e1", "p1", result("r1", "c1", "FAIL", null))));

    Map<String, Object> out = service.getTestResultsByTestPlan("p1");

    Assert.assertEquals(out.get("totalCases"), 1);
    verify(executions, never()).findByProjectId(any());
  }

  @Test
  public void byAssignee_groupsByExecutorObjectAndUnassigned() {
    User kim = user("u1", "kim");
    when(executions.findByProjectId(PROJECT))
        .thenReturn(
            List.of(
                execution(
                    "e1",
                    "p1",
                    result("r1", "c1", "PASS", kim),
                    result("r2", "c2", "PASS", kim),
                    result("r3", "c3", "FAIL", null))));
    when(executions.findByTestPlanId("p1"))
        .thenReturn(List.of(execution("e2", "p1", result("r4", "c1", "BLOCKED", null))));

    List<Map<String, Object>> byProject = service.getTestResultsByProjectAndAssignee(PROJECT);
    List<Map<String, Object>> byPlan = service.getTestResultsByTestPlanAndAssignee("p1");

    Map<Object, Map<String, Object>> rows =
        byProject.stream().collect(Collectors.toMap(m -> m.get("assignee"), m -> m));
    Assert.assertEquals(rows.size(), 2);
    Assert.assertEquals(rows.get("<not assigned>").get("FAIL"), 1);
    // 담당자 이름은 User 객체를 문자열로 바꾼 값이다(현재 동작).
    String kimKey = String.valueOf(kim);
    Assert.assertEquals(rows.get(kimKey).get("PASS"), 2);
    Assert.assertEquals(byPlan, List.of(Map.of("assignee", "<not assigned>", "BLOCKED", 1)));
  }

  // ---------------- 필터 프리셋 ----------------

  @Test
  public void presets_areStubs() {
    Assert.assertEquals(service.getUserFilterPresets("u1"), List.of());
    String id = service.saveUserFilterPreset("u1", "mine", new TestResultFilterDto());
    Assert.assertTrue(id.matches("preset_u1_\\d+"), id);
  }

  // ---------------- 결과 상세 ----------------

  @Test
  public void resultDetail_convertsWithFolderPathAndPlanName() {
    TestResult r = result("r1", "c3", "PASS", user("u1", "kim"));
    execution("e1", "p1", r);
    r.setNotes("note");
    when(results.findById("r1")).thenReturn(Optional.of(r));
    when(results.findById("none")).thenReturn(Optional.empty());
    when(cases.findById("c3")).thenReturn(Optional.of(testCase("c3", "로그인", "c2", "testcase")));
    when(cases.findById("c2")).thenReturn(Optional.of(testCase("c2", "하위", "c1", "folder")));
    when(cases.findById("c1")).thenReturn(Optional.of(testCase("c1", "상위", null, "folder")));
    when(plans.findById("p1")).thenReturn(Optional.of(plan("p1", "플랜1")));

    TestResultReportDto dto = (TestResultReportDto) service.getTestResultDetail("r1");

    Assert.assertEquals(dto.getTestCaseName(), "로그인");
    Assert.assertEquals(dto.getFolderPath(), "상위/하위");
    Assert.assertEquals(dto.getTestPlanName(), "플랜1");
    Assert.assertEquals(dto.getTestPlanId(), "p1");
    Assert.assertEquals(dto.getTestExecutionName(), "exec-e1");
    Assert.assertEquals(dto.getExecutorName(), "kim");
    Assert.assertEquals(dto.getNotes(), "note");
    Assert.assertTrue(dto.getStepResults().isEmpty());
    Assert.assertNull(service.getTestResultDetail("none"));
  }

  @Test
  public void resultDetail_unknownCaseFallsBackToPlaceholders() {
    TestResult r = result("r1", "gone", "FAIL", null);
    when(results.findById("r1")).thenReturn(Optional.of(r));
    when(cases.findById("gone")).thenReturn(Optional.empty());

    TestResultReportDto dto = (TestResultReportDto) service.getTestResultDetail("r1");

    Assert.assertEquals(dto.getTestCaseName(), "알 수 없는 테스트케이스");
    Assert.assertEquals(dto.getFolderPath(), "루트");
    Assert.assertNull(dto.getTestPlanName());
  }

  // ---------------- 계층 리포트 ----------------

  @Test
  public void hierarchical_requiresProject() {
    Assert.expectThrows(
        IllegalArgumentException.class,
        () -> service.getHierarchicalTestResultReport(new TestResultFilterDto()));
  }

  @Test
  public void hierarchical_buildsPlanExecutionCaseTreeAndTotals() {
    TestResult pass = result("r1", "c1", "PASS", null);
    TestResult fail = result("r2", "c2", "FAIL", null);
    TestResult blocked = result("r3", "c3", "BLOCKED", null);
    TestResult none = result("r4", "c4", null, null);
    TestExecution e1 = execution("e1", "p1", pass, fail, blocked, none);
    when(plans.findByProjectId(PROJECT)).thenReturn(List.of(plan("p1", "플랜1")));
    when(executions.findByTestPlanId("p1")).thenReturn(List.of(e1));
    when(executions.findById("e1")).thenReturn(Optional.of(e1));
    when(cases.findById(any())).thenReturn(Optional.empty());

    TestResultFilterDto filter = new TestResultFilterDto();
    filter.setProjectId(PROJECT);
    Map<String, Object> out = service.getHierarchicalTestResultReport(filter);

    Assert.assertEquals(out.get("projectId"), PROJECT);
    Assert.assertEquals(out.get("totalPlans"), 1);
    Assert.assertEquals(out.get("includeNotExecuted"), Boolean.TRUE);
    Assert.assertTrue(filter.getHierarchicalStructure());
    @SuppressWarnings("unchecked")
    Map<String, Object> stats = (Map<String, Object>) out.get("statistics");
    Assert.assertEquals(stats.get("totalExecutions"), 1);
    Assert.assertEquals(stats.get("totalTestCases"), 4);
    Assert.assertEquals(stats.get("totalPassed"), 1);
    Assert.assertEquals(stats.get("totalFailed"), 1);
    Assert.assertEquals(stats.get("totalBlocked"), 1);
    Assert.assertEquals(stats.get("totalNotRun"), 1);
    Assert.assertEquals(stats.get("passRate"), 25.0);
    Assert.assertEquals(stats.get("executionRate"), 75.0);

    @SuppressWarnings("unchecked")
    Map<String, Object> planRow = ((List<Map<String, Object>>) out.get("testPlans")).get(0);
    Assert.assertEquals(planRow.get("statistics"), Map.of());
    @SuppressWarnings("unchecked")
    Map<String, Object> execRow = ((List<Map<String, Object>>) planRow.get("executions")).get(0);
    Assert.assertEquals(execRow.get("executedBy"), "System");
    Assert.assertEquals(execRow.get("executedAt"), T0);
    @SuppressWarnings("unchecked")
    Map<String, Object> execStats = (Map<String, Object>) execRow.get("statistics");
    Assert.assertEquals(
        execStats,
        Map.of(
            "totalCases",
            4,
            "passed",
            1,
            "failed",
            1,
            "blocked",
            1,
            "notRun",
            1,
            "passRate",
            25.0));
  }

  @Test
  public void hierarchical_executionFilterKeepsOnlyThatPlansExecutions() {
    TestExecution e1 = execution("e1", "p1");
    TestExecution other = execution("e9", "p2");
    when(plans.findAllById(List.of("p1"))).thenReturn(List.of(plan("p1", "플랜1")));
    when(executions.findAllById(List.of("e1", "e9"))).thenReturn(List.of(e1, other));
    when(executions.findById("e1")).thenReturn(Optional.of(e1));

    TestResultFilterDto filter = new TestResultFilterDto();
    filter.setProjectId(PROJECT);
    filter.setTestPlanIds(List.of("p1"));
    filter.setTestExecutionIds(List.of("e1", "e9"));
    Map<String, Object> out = service.getHierarchicalTestResultReport(filter);

    @SuppressWarnings("unchecked")
    Map<String, Object> stats = (Map<String, Object>) out.get("statistics");
    Assert.assertEquals(stats.get("totalExecutions"), 1);
    Assert.assertEquals(stats.get("passRate"), 0.0);
    Assert.assertEquals(stats.get("executionRate"), 0.0);
  }

  @Test
  public void hierarchical_repositoryErrorsAreWrapped() {
    when(plans.findByProjectId(PROJECT)).thenThrow(new IllegalStateException("db down"));
    TestResultFilterDto filter = new TestResultFilterDto();
    filter.setProjectId(PROJECT);

    RuntimeException e =
        Assert.expectThrows(
            RuntimeException.class, () -> service.getHierarchicalTestResultReport(filter));
    Assert.assertEquals(
        e.getMessage(), "An error occurred while retrieving the hierarchical report: db down");
  }

  @Test
  public void hierarchicalExport_returnsEmptyBytesAndWrapsUnknownFormat() {
    when(plans.findByProjectId(PROJECT)).thenReturn(List.of());
    for (String format : new String[] {null, "excel", "XLSX", "PDF", "csv"}) {
      TestResultFilterDto filter = new TestResultFilterDto();
      filter.setProjectId(PROJECT);
      filter.setExportFormat(format);
      Assert.assertEquals(service.exportHierarchicalTestResultReport(filter), new byte[0]);
    }

    TestResultFilterDto bad = new TestResultFilterDto();
    bad.setProjectId(PROJECT);
    bad.setExportFormat("DOCX");
    RuntimeException e =
        Assert.expectThrows(
            RuntimeException.class, () -> service.exportHierarchicalTestResultReport(bad));
    Assert.assertEquals(
        e.getMessage(),
        "An error occurred while exporting the hierarchical report: Unsupported export format:"
            + " DOCX");
    verify(export, never()).exportToExcel(any(), any());
  }

  // ---------------- 전체 케이스 목록(미실행 포함) ----------------

  /** 프로젝트에 케이스 c1(실행 두 번), c2(미실행), 폴더 f 가 있고 c1·c2 는 f 아래에 있다. */
  private void projectWithTwoCases() {
    TestCase folder = testCase("f", "기능", null, "folder");
    TestCase c1 = testCase("c1", "가", "f", "testcase");
    TestCase c2 = testCase("c2", "나", "f", null);
    c2.setPriority("HIGH");
    c2.setDisplayId("TC-2");
    when(cases.findByProjectId(PROJECT)).thenReturn(List.of(folder, c1, c2));
    when(cases.findAllById(any())).thenReturn(List.of(c1, c2));
    TestResult older = result("r1", "c1", "FAIL", null);
    older.setExecutedAt(T0);
    TestResult newer = result("r2", "c1", "PASS", null);
    newer.setExecutedAt(T0.plusHours(1));
    execution("e1", "p1", older, newer);
    when(results.findPopulationRowsByProject(PROJECT))
        .thenReturn(
            List.of(
                row("r1", "c1", T0, "p1", "e1", "BUG-1"),
                row("r2", "c1", T0.plusHours(1), "p1", "e1", null),
                row("rx", null, T0, "p1", "e1", null)));
    older.setJiraIssueKey("BUG-1");
    fetchable(older, newer);
    when(plans.findAllById(any())).thenReturn(List.of(plan("p1", "플랜1")));
  }

  @Test
  public void completeList_projectPopulationPicksLatestAndKeepsJiraFromOlderRun() {
    projectWithTwoCases();

    Page<TestResultReportDto> page =
        service.getCompleteTestCasesList(PROJECT, null, null, 0, 10, "testCaseName", "asc");

    Assert.assertEquals(page.getTotalElements(), 2);
    TestResultReportDto c1 = page.getContent().get(0);
    Assert.assertEquals(c1.getTestCaseId(), "c1");
    Assert.assertEquals(c1.getResult(), "PASS");
    Assert.assertEquals(c1.getExecutionCount(), Integer.valueOf(2));
    Assert.assertEquals(c1.getJiraIssueKey(), "BUG-1");
    Assert.assertEquals(c1.getFolderPath(), "기능");
    Assert.assertEquals(c1.getTestPlanName(), "플랜1");
    TestResultReportDto c2 = page.getContent().get(1);
    Assert.assertEquals(c2.getResult(), "NOT_RUN");
    Assert.assertEquals(c2.getExecutionCount(), Integer.valueOf(0));
    Assert.assertEquals(c2.getPriority(), "HIGH");
    Assert.assertEquals(c2.getDisplayId(), "TC-2");
    Assert.assertNull(c2.getTestPlanId());
  }

  @Test
  public void completeList_sortsPagesAndFiltersFolder() {
    projectWithTwoCases();

    Page<TestResultReportDto> desc =
        service.getCompleteTestCasesList(PROJECT, null, null, 0, 1, "testCaseName", "desc");
    Assert.assertEquals(desc.getContent().get(0).getTestCaseId(), "c2");
    Assert.assertEquals(desc.getTotalElements(), 2);

    Assert.assertTrue(
        service
            .getCompleteTestCasesList(PROJECT, null, null, 5, 10, "result", "asc")
            .getContent()
            .isEmpty());
    Assert.assertEquals(
        service
            .getCompleteTestCasesList(PROJECT, null, "기능", 0, 10, "executedAt", "asc")
            .getTotalElements(),
        2);
    Assert.assertEquals(
        service
            .getCompleteTestCasesList(PROJECT, null, "다른", 0, 10, "testCaseName", "asc")
            .getTotalElements(),
        0);
  }

  @Test
  public void completeList_planFilterKeysByPlanAndNamesUnexecutedRows() {
    TestCase c1 = testCase("c1", "가", null, "testcase");
    TestCase c2 = testCase("c2", "나", null, "testcase");
    TestCase folder = testCase("f", "폴더", null, "FOLDER");
    when(plans.findAllById(any())).thenReturn(List.of(plan("p1", "플랜1", "c1", "c2", "f")));
    when(cases.findAllById(any())).thenReturn(List.of(c1, c2, folder));
    when(cases.findByProjectId(PROJECT)).thenReturn(List.of(c1, c2, folder));
    TestResult other = result("r1", "c1", "PASS", null);
    execution("e1", "p2", other);
    // 다른 플랜(p2)의 실행 결과는 p1 목록에 들어오지 않는다.
    when(results.findPopulationRowsByProject(PROJECT))
        .thenReturn(List.<Object[]>of(row("r1", "c1", T0, "p2", "e1", null)));
    fetchable(other);

    Page<TestResultReportDto> page =
        service.getCompleteTestCasesList(PROJECT, "p1", null, 0, 10, "testCaseName", "asc");

    Assert.assertEquals(page.getTotalElements(), 2);
    for (TestResultReportDto dto : page.getContent()) {
      Assert.assertEquals(dto.getResult(), "NOT_RUN");
      Assert.assertEquals(dto.getTestPlanId(), "p1");
      Assert.assertEquals(dto.getTestPlanName(), "플랜1");
    }
  }

  @Test
  public void completeList_badSortDirectionThrowsUnwrapped() {
    Assert.expectThrows(
        IllegalArgumentException.class,
        () -> service.getCompleteTestCasesList(PROJECT, null, null, 0, 10, "x", "sideways"));
  }

  // ---------------- 상세 리포트의 미실행 포함·실행 필터 경로 ----------------

  @Test
  public void detailedReport_executionFilteredPopulationCountsOnlyThatExecution() {
    TestCase c1 = testCase("c1", "가", null, "testcase");
    TestExecution e1 = new TestExecution();
    e1.setId("e1");
    e1.setTestPlanId("p1");
    when(executions.findAllById(List.of("e1"))).thenReturn(List.of(e1));
    when(plans.findById("p1")).thenReturn(Optional.of(plan("p1", "플랜1", "c1")));
    when(cases.findAllById(any())).thenReturn(List.of(c1));
    when(cases.findByProjectId(PROJECT)).thenReturn(List.of(c1));
    TestResult inE1 = result("r1", "c1", "FAIL", null);
    execution("e1", "p1", inE1);
    TestResult inE2 = result("r2", "c1", "PASS", null);
    inE2.setExecutedAt(T0.plusDays(1));
    execution("e2", "p1", inE2);
    when(results.findPopulationRowsByProject(PROJECT))
        .thenReturn(
            List.of(
                row("r1", "c1", T0, "p1", "e1", null),
                row("r2", "c1", T0.plusDays(1), "p1", "e2", null)));
    fetchable(inE1, inE2);
    when(plans.findAllById(any())).thenReturn(List.of(plan("p1", "플랜1")));

    TestResultFilterDto filter = new TestResultFilterDto();
    filter.setProjectId(PROJECT);
    filter.setTestExecutionIds(List.of("e1"));
    filter.setIncludeNotExecuted(true);
    filter.setPage(0);
    filter.setSize(10);
    Page<TestResultReportDto> page = service.getDetailedTestResultReport(filter);

    Assert.assertEquals(page.getTotalElements(), 1);
    Assert.assertEquals(page.getContent().get(0).getResult(), "FAIL");
    Assert.assertEquals(page.getContent().get(0).getExecutionCount(), Integer.valueOf(1));
  }

  @Test
  public void detailedReport_latestOnlyDropsNotRunAndResultFilterAppliesToNotRun() {
    projectWithTwoCases();

    TestResultFilterDto latest = new TestResultFilterDto();
    latest.setProjectId(PROJECT);
    latest.setLatestOnly(true);
    Page<TestResultReportDto> onlyRun = service.getDetailedTestResultReport(latest);
    Assert.assertEquals(
        onlyRun.getContent().stream().map(TestResultReportDto::getTestCaseId).toList(),
        List.of("c1"));

    TestResultFilterDto notRun = new TestResultFilterDto();
    notRun.setProjectId(PROJECT);
    notRun.setIncludeNotExecuted(true);
    notRun.setResults(List.of("NOT_RUN"));
    Page<TestResultReportDto> unexecuted = service.getDetailedTestResultReport(notRun);
    Assert.assertEquals(
        unexecuted.getContent().stream().map(TestResultReportDto::getTestCaseId).toList(),
        List.of("c2"));
  }
}
