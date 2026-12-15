package com.testcase.testcasemanagement.service;

import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;
import static org.testng.Assert.*;

import com.testcase.testcasemanagement.dto.MyProjectDto;
import com.testcase.testcasemanagement.exception.AccessDeniedException;
import com.testcase.testcasemanagement.model.Organization;
import com.testcase.testcasemanagement.model.OrganizationUser;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.ProjectUser;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.repository.OrganizationUserRepository;
import com.testcase.testcasemanagement.repository.ProjectUserRepository;
import com.testcase.testcasemanagement.repository.UserRepository;
import com.testcase.testcasemanagement.util.SecurityContextUtil;
import java.util.List;
import java.util.Optional;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/** ICT-530: 프로필 「내 프로젝트」 목록. */
public class MyProjectServiceTest {

  @Mock private ProjectService projectService;
  @Mock private ProjectCountQueryService projectCountQueryService;
  @Mock private ProjectUserRepository projectUserRepository;
  @Mock private OrganizationUserRepository organizationUserRepository;
  @Mock private UserRepository userRepository;
  @Mock private SecurityContextUtil securityContextUtil;

  // 테스트 메서드마다 목을 새로 만들므로 서비스도 새로 만든다. @InjectMocks 는 final 필드를 다시 채우지 못한다.
  private MyProjectService service;

  private User user;
  private Organization org;
  private Project direct;
  private Project viaOrg;
  private Project adminOnly;

  @BeforeMethod
  void setUp() {
    MockitoAnnotations.openMocks(this);
    service =
        new MyProjectService(
            projectService,
            projectCountQueryService,
            projectUserRepository,
            organizationUserRepository,
            userRepository,
            securityContextUtil);
    user = new User();
    user.setId("u1");
    user.setUsername("alice");
    when(securityContextUtil.getCurrentUsername()).thenReturn("alice");
    when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user));

    org = new Organization();
    org.setId("o1");
    org.setName("QA팀");

    direct = project("p1", "Beta", null);
    viaOrg = project("p2", "alpha", org);
    adminOnly = project("p3", "Gamma", null);

    ProjectUser pu = new ProjectUser();
    pu.setProject(direct);
    pu.setUser(user);
    pu.setRoleInProject(ProjectUser.ProjectRole.TESTER);
    when(projectUserRepository.findByUserId("u1")).thenReturn(List.of(pu));

    OrganizationUser ou = new OrganizationUser();
    ou.setOrganization(org);
    ou.setUser(user);
    ou.setRoleInOrganization(OrganizationUser.OrganizationRole.MEMBER);
    when(organizationUserRepository.findByUserId("u1")).thenReturn(List.of(ou));

    when(projectService.getAccessibleProjects()).thenReturn(List.of(direct, viaOrg, adminOnly));
    when(projectCountQueryService.countTestCasesOnlyByProjectIds(anyList()))
        .thenReturn(List.of(new Object[] {"p1", 7L}, new Object[] {"p3", 2L}));
  }

  private static Project project(String id, String name, Organization org) {
    Project p = new Project();
    p.setId(id);
    p.setName(name);
    p.setCode(name.toUpperCase());
    p.setOrganization(org);
    return p;
  }

  @Test
  void returnsAccessibleProjectsWithRolesAndCountsSortedByName() {
    List<MyProjectDto> rows = service.getMyProjects(false);

    assertEquals(rows.stream().map(MyProjectDto::id).toList(), List.of("p2", "p1", "p3"));
    MyProjectDto p2 = rows.get(0);
    assertNull(p2.projectRole());
    assertEquals(p2.organizationRole(), "MEMBER");
    assertEquals(p2.organizationName(), "QA팀");
    assertTrue(p2.member());
    assertEquals(p2.testCaseCount(), 0L);

    MyProjectDto p1 = rows.get(1);
    assertEquals(p1.projectRole(), "TESTER");
    assertTrue(p1.member());
    assertEquals(p1.testCaseCount(), 7L);

    MyProjectDto p3 = rows.get(2);
    assertFalse(p3.member());
    assertNull(p3.projectRole());
    assertNull(p3.organizationRole());
  }

  @Test
  void memberOnlyDropsProjectsSeenOnlyThroughAdminRights() {
    List<MyProjectDto> rows = service.getMyProjects(true);

    assertEquals(rows.stream().map(MyProjectDto::id).toList(), List.of("p2", "p1"));
  }

  @Test
  void usesSameAccessRuleAsProjectList() {
    service.getMyProjects(false);

    verify(projectService).getAccessibleProjects();
  }

  @Test
  void emptyWhenNoAccessibleProjects() {
    when(projectService.getAccessibleProjects()).thenReturn(List.of());

    assertTrue(service.getMyProjects(false).isEmpty());
    verifyNoInteractions(projectCountQueryService);
  }

  @Test(expectedExceptions = AccessDeniedException.class)
  void rejectsAnonymous() {
    when(securityContextUtil.getCurrentUsername()).thenReturn(null);

    service.getMyProjects(false);
  }
}
