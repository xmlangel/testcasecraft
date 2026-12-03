package com.testcase.testcasemanagement.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.testcase.testcasemanagement.dto.TestCaseBulkOperationDto;
import com.testcase.testcasemanagement.model.JiraSyncStatus;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.TestStep;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import com.testcase.testcasemanagement.util.CsvMappingConfig;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * ICT-527 P0 결함 3건의 회귀 테스트.
 *
 * <p>컨트롤러가 서비스를 부르는 실제 상황처럼 바깥 트랜잭션 없이 호출해야 결함이 드러난다. 그래서 트랜잭션 테스트 기반을 쓰지 않고, 만든 데이터는 각 테스트가 직접
 * 지운다.
 */
@SpringBootTest
@ActiveProfiles("test")
public class Ict527P0DefectTest extends AbstractTestNGSpringContextTests {

  @Autowired private TestCaseService testCaseService;
  @Autowired private JiraTestResultSyncService jiraTestResultSyncService;
  @Autowired private TestCaseRepository testCaseRepository;
  @Autowired private ProjectRepository projectRepository;

  @MockitoBean private ProjectSecurityService projectSecurityService;
  @MockitoBean private RagService ragService;
  @MockitoBean private GoogleConfigService googleConfigService;

  private Project project;

  @BeforeMethod
  public void setUp() {
    when(projectSecurityService.canEditProject(anyString())).thenReturn(true);
    when(projectSecurityService.canAccessProject(anyString())).thenReturn(true);
    when(googleConfigService.getCurrentUserConfig()).thenReturn(Optional.empty());
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(
                "ict527_user", "n/a", List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    String code = "P" + UUID.randomUUID().toString().replace("-", "").substring(0, 7).toUpperCase();
    Project p = new Project();
    p.setCode(code);
    p.setName("ICT-527 " + code);
    project = projectRepository.save(p);
  }

  @AfterMethod(alwaysRun = true)
  public void tearDown() {
    when(projectSecurityService.canEditProject(anyString())).thenReturn(true);
    for (TestCase tc : testCaseRepository.findByProjectId(project.getId())) {
      try {
        testCaseService.deleteTestCase(tc.getId());
      } catch (Exception ignored) {
        // 이미 지워졌거나 상위와 함께 지워진 항목
      }
    }
    try {
      projectRepository.deleteById(project.getId());
    } catch (Exception ignored) {
      // 다른 테스트 데이터와 엮인 경우 남겨 둔다. 이름에 무작위 코드가 있어 다음 실행과 겹치지 않는다.
    }
    SecurityContextHolder.clearContext();
  }

  private TestCase newTestCase(String name) {
    TestCase tc = new TestCase();
    tc.setProject(project);
    tc.setName(name);
    tc.setType("testcase");
    tc.setDisplayOrder(1);
    tc.setSteps(new ArrayList<>(List.of(new TestStep(1, "s1", "e1"))));
    return testCaseRepository.saveAndFlush(tc);
  }

  private static InputStream text(String s) {
    return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
  }

  private static CsvMappingConfig titleMapping() {
    CsvMappingConfig config = new CsvMappingConfig();
    config.setFieldMappings(Map.of("Title", "name"));
    return config;
  }

  @Test
  public void batchDelete_outsideTransaction_actuallyDeletesAndReportsSuccess() {
    TestCase a = newTestCase("삭제 대상 A");
    TestCase b = newTestCase("삭제 대상 B");

    TestCaseBulkOperationDto result =
        testCaseService.batchDeleteTestCases(List.of(a.getId(), b.getId()));

    assertThat(result.isSuccess()).isTrue();
    assertThat(result.getAffectedCount()).isEqualTo(2);
    assertThat(testCaseRepository.existsById(a.getId())).isFalse();
    assertThat(testCaseRepository.existsById(b.getId())).isFalse();
  }

  @Test
  public void batchDelete_withoutPermission_reportsFailureAndKeepsCase() {
    TestCase a = newTestCase("권한 없는 삭제");
    when(projectSecurityService.canEditProject(anyString())).thenReturn(false);

    TestCaseBulkOperationDto result = testCaseService.batchDeleteTestCases(List.of(a.getId()));

    assertThat(result.isSuccess()).isFalse();
    assertThat(result.getAffectedCount()).isZero();
    assertThat(result.getErrors()).hasSize(1);
    assertThat(testCaseRepository.existsById(a.getId())).isTrue();
  }

  @Test
  public void imports_withoutEditPermission_areRejectedAndCreateNothing() {
    when(projectSecurityService.canEditProject(anyString())).thenReturn(false);
    String pid = project.getId();

    assertThatThrownBy(() -> testCaseService.importFromCsv(text("Title\nA\n"), pid, titleMapping()))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(
            () ->
                testCaseService.importFromExcel(
                    new ByteArrayInputStream(testCaseService.generateSampleExcel()),
                    pid,
                    titleMapping()))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(
            () -> testCaseService.importFromGoogleSheet("sheet", "Sheet1", pid, titleMapping()))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(
            () ->
                testCaseService.importFromStandardCsv(
                    text(new String(testCaseService.generateSampleCsv(), StandardCharsets.UTF_8)),
                    pid))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(
            () ->
                testCaseService.importFromStandardExcel(
                    new ByteArrayInputStream(testCaseService.generateSampleExcel()), pid))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(
            () -> testCaseService.importFromJson(text(testCaseService.generateSampleJson()), pid))
        .isInstanceOf(AccessDeniedException.class);

    assertThat(testCaseRepository.findByProjectId(pid)).isEmpty();
  }

  @Test
  public void jiraSyncStatusUpdate_outsideTransaction_doesNotFail() {
    assertThatCode(
            () ->
                jiraTestResultSyncService.updateJiraSyncStatus(
                    List.of("ict527-no-such-result"), JiraSyncStatus.FAILED, "ict527"))
        .doesNotThrowAnyException();
  }
}
