package com.testcase.testcasemanagement.controller.characterization;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.isA;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testcase.testcasemanagement.dto.rag.RagDocumentListResponse;
import com.testcase.testcasemanagement.dto.rag.RagDocumentResponse;
import com.testcase.testcasemanagement.model.Organization;
import com.testcase.testcasemanagement.model.OrganizationUser;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.ProjectUser;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.service.RagService;
import java.util.List;
import java.util.UUID;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testng.annotations.Test;

/**
 * ICT-521 4-4: 프로젝트 데이터(테스트케이스·플랜·실행·멤버 수, 감사 로그, Jira 동기화 결과)를 컨트롤러가 리포지토리로 직접 읽던 경로의 특성화 테스트.
 *
 * <p>RAG 서버는 테스트 환경에 없으므로 RagService 만 목으로 바꾼다. 나머지 빈은 실제 빈이다.
 */
public class ProjectDataControllerCharacterizationTest
    extends ControllerRepositoryCharacterizationBase {

  @MockitoBean private RagService ragService;

  // ---------- ProjectController / OrganizationController ----------

  @Test
  public void projectList_countsCasesPlansAndMembersPerProject() throws Exception {
    User admin = newUser("pladm", "ADMIN");
    Project project = newProject(null);
    testCase(project, "c1", "testcase");
    testCase(project, "c2", "testcase");
    testCase(project, "f1", "folder");
    testPlan(project, "plan" + tag);
    projectMember(project, admin, ProjectUser.ProjectRole.PROJECT_MANAGER);

    String byId = "$[?(@.id == '" + project.getId() + "')]";
    mvc.perform(get("/api/projects").with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath(byId + ".testCaseCount", contains(2)))
        .andExpect(jsonPath(byId + ".testPlanCount", contains(1)))
        .andExpect(jsonPath(byId + ".testExecutionCount", contains(0)))
        .andExpect(jsonPath(byId + ".memberCount", contains(1)));
  }

  @Test
  public void projectList_organizationProjectUsesOrganizationMemberCount() throws Exception {
    User admin = newUser("poadm", "ADMIN");
    Organization org = newOrganization();
    organizationMember(org, admin, OrganizationUser.OrganizationRole.OWNER);
    organizationMember(org, newUser("pom", "USER"), OrganizationUser.OrganizationRole.MEMBER);
    Project project = newProject(org);
    testCase(project, "c1", "testcase");

    String byId = "$[?(@.id == '" + project.getId() + "')]";
    mvc.perform(get("/api/projects").with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath(byId + ".testCaseCount", contains(1)))
        .andExpect(jsonPath(byId + ".memberCount", contains(2)));

    mvc.perform(get("/api/projects/organization/" + org.getId()).with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(1)))
        .andExpect(jsonPath("$[0].id").value(project.getId()))
        .andExpect(jsonPath("$[0].testCaseCount").value(1));

    mvc.perform(get("/api/organizations/" + org.getId() + "/projects").with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(1)))
        .andExpect(jsonPath("$[0].id").value(project.getId()))
        .andExpect(jsonPath("$[0].testCaseCount").value(1));
  }

  // ---------- TestCaseController ----------

  @Test
  public void deleteTestCase_returnsDeletedDtoOrNotFound() throws Exception {
    User admin = newUser("tcadm", "ADMIN");
    Project project = newProject(null);
    projectMember(project, admin, ProjectUser.ProjectRole.PROJECT_MANAGER);
    TestCase tc = testCase(project, "del" + tag, "testcase");

    mvc.perform(delete("/api/testcases/" + tc.getId()).with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(tc.getId()))
        .andExpect(jsonPath("$.name").value("del" + tag));

    mvc.perform(delete("/api/testcases/none-" + tag).with(asAdmin(admin)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
  }

  // ---------- RagAdminController ----------

  @Test
  public void ragCleanup_dryRun_reportsDocumentsWhoseTestCaseIsGone() throws Exception {
    User admin = newUser("ragadm", "ADMIN");
    Project project = newProject(null);
    TestCase alive = testCase(project, "alive", "testcase");
    RagDocumentResponse kept =
        RagDocumentResponse.builder()
            .id(UUID.randomUUID())
            .fileName("testcase_" + alive.getId() + ".txt")
            .build();
    RagDocumentResponse orphan =
        RagDocumentResponse.builder()
            .id(UUID.randomUUID())
            .fileName("testcase_gone-" + tag + ".txt")
            .build();
    RagDocumentResponse other =
        RagDocumentResponse.builder().id(UUID.randomUUID()).fileName("manual.pdf").build();
    when(ragService.listDocuments(any(), eq(1), eq(1000)))
        .thenReturn(
            RagDocumentListResponse.builder().documents(List.of(kept, orphan, other)).build());

    mvc.perform(
            post("/api/admin/rag/cleanup-orphaned-documents")
                .param("dryRun", "true")
                .with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalRagDocuments").value(3))
        .andExpect(jsonPath("$.orphanedDocumentsFound").value(1))
        .andExpect(jsonPath("$.orphanedFileNames[0]").value("testcase_gone-" + tag + ".txt"))
        .andExpect(jsonPath("$.deletedCount").value(0))
        .andExpect(jsonPath("$.dryRun").value(true));
    verify(ragService, never()).deleteDocument(any());
  }

  // ---------- DashboardController ----------

  @Test
  public void dashboardTestPlans_listsAllPlansAsDto() throws Exception {
    User admin = newUser("dbadm", "ADMIN");
    Project project = newProject(null);
    testPlan(project, "plan" + tag);

    mvc.perform(get("/api/dashboard/test-plans").with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$[?(@.name == 'plan" + tag + "')].projectId", contains(project.getId())));
  }

  // ---------- AuditLogController ----------

  @Test
  public void auditLogs_adminQueriesReturnLists() throws Exception {
    User admin = newUser("aladm", "ADMIN");
    Project project = newProject(null);

    for (String path :
        List.of(
            "/api/audit-logs/recent",
            "/api/audit-logs/user/" + admin.getId(),
            "/api/audit-logs/statistics/actions",
            "/api/audit-logs/statistics/entity-types",
            "/api/audit-logs/statistics/user-activities",
            "/api/audit-logs/project/" + project.getId(),
            "/api/audit-logs/entity/PROJECT/" + project.getId())) {
      mvc.perform(get(path).with(asAdmin(admin)))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$", isA(List.class)));
    }

    mvc.perform(get("/api/audit-logs/search").param("keyword", "zz" + tag).with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));
    mvc.perform(
            get("/api/audit-logs/period")
                .param("startDate", "2000-01-01T00:00:00")
                .param("endDate", "2000-01-02T00:00:00")
                .with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));
    mvc.perform(
            get("/api/audit-logs/period")
                .param("startDate", "not-a-date")
                .param("endDate", "2000-01-02T00:00:00")
                .with(asAdmin(admin)))
        .andExpect(status().isBadRequest());
  }

  @Test
  public void auditLogs_myActivities_newUserHasNone() throws Exception {
    User u = newUser("almy", "USER");

    mvc.perform(get("/api/audit-logs/my-activities").with(asUser(u)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));
  }

  // ---------- JiraIntegrationController ----------

  @Test
  public void jiraSyncQueries_freshProjectHasNoResults() throws Exception {
    User admin = newUser("jiadm", "ADMIN");
    Project project = newProject(null);

    mvc.perform(
            get("/api/jira-integration/sync-status-statistics")
                .param("projectId", project.getId())
                .with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));
    mvc.perform(
            get("/api/jira-integration/pending-sync-results")
                .param("projectId", project.getId())
                .with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));
    mvc.perform(
            get("/api/jira-integration/test-results-by-issue")
                .param("jiraIssueKey", "ZZQ-" + (int) (Math.random() * 90000 + 10000))
                .with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));
    mvc.perform(
            get("/api/jira-integration/all-test-results-by-issue")
                .param("jiraIssueKey", "ZZQ-" + (int) (Math.random() * 90000 + 10000))
                .with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));
  }

  @Test
  public void jiraSyncMaintenance_adminEndpointsReportSuccess() throws Exception {
    User admin = newUser("jmadm", "ADMIN");

    mvc.perform(post("/api/jira-integration/retry-failed-syncs").with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true));
    mvc.perform(post("/api/jira-integration/cleanup-timed-out-syncs").with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true));
  }
}
