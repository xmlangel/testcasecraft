package com.testcase.testcasemanagement.controller.characterization;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import com.testcase.testcasemanagement.model.Organization;
import com.testcase.testcasemanagement.model.OrganizationUser;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.ProjectUser;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.TestPlan;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.repository.OrganizationRepository;
import com.testcase.testcasemanagement.repository.OrganizationUserRepository;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.repository.ProjectUserRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.repository.TestPlanRepository;
import com.testcase.testcasemanagement.repository.UserRepository;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testng.annotations.BeforeMethod;

/**
 * ICT-521 4-4: 컨트롤러가 리포지토리를 직접 쓰던 경로의 응답(상태 코드·본문)을 고정하는 특성화 테스트의 공통 기반.
 *
 * <p>전체 컨텍스트와 테스트 DB 로 요청을 보낸다. 컨트롤러가 리포지토리를 받든 서비스를 받든 같은 테스트가 돌아야 하므로 빈을 목으로 바꾸지 않는다. 테스트마다 만든
 * 데이터는 롤백된다. 공유 DB 에 다른 테스트가 남긴 데이터가 있으므로 본문 단언은 이 테스트가 만든 행으로 좁힌다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class ControllerRepositoryCharacterizationBase
    extends AbstractTransactionalTestNGSpringContextTests {

  @Autowired protected WebApplicationContext context;
  @Autowired protected UserRepository userRepository;
  @Autowired protected ProjectRepository projectRepository;
  @Autowired protected OrganizationRepository organizationRepository;
  @Autowired protected ProjectUserRepository projectUserRepository;
  @Autowired protected OrganizationUserRepository organizationUserRepository;
  @Autowired protected TestCaseRepository testCaseRepository;
  @Autowired protected TestPlanRepository testPlanRepository;

  protected MockMvc mvc;

  /** 테스트마다 바뀌는 접미사. 공유 DB 의 다른 행과 이름이 겹치지 않게 한다. */
  protected String tag;

  @BeforeMethod
  public void setUpMockMvc() {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    tag = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
  }

  protected User newUser(String prefix, String role) {
    User u = new User();
    u.setUsername(prefix + tag);
    u.setEmail(prefix + tag + "@char.test");
    u.setName("Char " + prefix);
    u.setPassword("{noop}unused");
    u.setRole(role);
    u.setIsActive(true);
    return userRepository.saveAndFlush(u);
  }

  protected Organization newOrganization() {
    Organization o = new Organization();
    o.setName("CharOrg " + tag);
    o.setDescription("characterization");
    return organizationRepository.saveAndFlush(o);
  }

  protected Project newProject(Organization organization) {
    String code = "C" + tag.substring(0, 7).toUpperCase() + (int) (Math.random() * 90 + 10);
    Project p = new Project();
    p.setCode(code);
    p.setName("Char " + code);
    p.setOrganization(organization);
    return projectRepository.saveAndFlush(p);
  }

  protected ProjectUser projectMember(Project project, User user, ProjectUser.ProjectRole role) {
    ProjectUser pu = new ProjectUser();
    pu.setProject(project);
    pu.setUser(user);
    pu.setRoleInProject(role);
    return projectUserRepository.saveAndFlush(pu);
  }

  protected OrganizationUser organizationMember(
      Organization organization, User user, OrganizationUser.OrganizationRole role) {
    OrganizationUser ou = new OrganizationUser();
    ou.setOrganization(organization);
    ou.setUser(user);
    ou.setRoleInOrganization(role);
    return organizationUserRepository.saveAndFlush(ou);
  }

  protected TestCase testCase(Project project, String name, String type) {
    TestCase tc = new TestCase();
    tc.setProject(project);
    tc.setName(name);
    tc.setType(type);
    tc.setDisplayOrder(1);
    return testCaseRepository.saveAndFlush(tc);
  }

  protected TestPlan testPlan(Project project, String name) {
    TestPlan plan = new TestPlan();
    plan.setProject(project);
    plan.setName(name);
    return testPlanRepository.saveAndFlush(plan);
  }

  protected RequestPostProcessor asAdmin(User u) {
    return user(u.getUsername()).roles("ADMIN", "USER");
  }

  protected RequestPostProcessor asUser(User u) {
    return user(u.getUsername()).roles("USER");
  }
}
