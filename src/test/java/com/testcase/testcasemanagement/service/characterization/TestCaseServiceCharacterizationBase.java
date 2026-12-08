package com.testcase.testcasemanagement.service.characterization;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.model.TestStep;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.security.ProjectSecurityService;
import com.testcase.testcasemanagement.service.GoogleConfigService;
import com.testcase.testcasemanagement.service.RagService;
import com.testcase.testcasemanagement.service.TestCaseService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;

/**
 * ICT-521: TestCaseService 를 나누기 전에 현재 동작을 고정하는 특성화 테스트의 공통 기반.
 *
 * <p>실제 스프링 빈과 테스트 DB 를 쓰므로 서비스 내부 구성(생성자·위임 대상)이 바뀌어도 테스트를 고치지 않는다. 권한·RAG·구글 설정은 외부 경계라 목으로 대체한다.
 * 각 테스트는 트랜잭션 안에서 돌고 끝나면 롤백된다.
 */
@SpringBootTest
@ActiveProfiles("test")
public abstract class TestCaseServiceCharacterizationBase
    extends AbstractTransactionalTestNGSpringContextTests {

  protected static final String USER = "char_user";

  @Autowired protected TestCaseService testCaseService;
  @Autowired protected TestCaseRepository testCaseRepository;
  @Autowired protected ProjectRepository projectRepository;
  @PersistenceContext protected EntityManager entityManager;

  @MockitoBean protected ProjectSecurityService projectSecurityService;
  @MockitoBean protected RagService ragService;
  @MockitoBean protected GoogleConfigService googleConfigService;

  protected Project project;

  @BeforeMethod
  public void setUpCharacterization() {
    when(projectSecurityService.canEditProject(anyString())).thenReturn(true);
    when(projectSecurityService.canAccessProject(anyString())).thenReturn(true);
    when(projectSecurityService.isSystemAdmin()).thenReturn(true);
    when(googleConfigService.getCurrentUserConfig()).thenReturn(Optional.empty());
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(
                USER, "n/a", List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    project = newProject();
  }

  @AfterMethod(alwaysRun = true)
  public void clearSecurity() {
    SecurityContextHolder.clearContext();
  }

  protected Project newProject() {
    String code = "C" + UUID.randomUUID().toString().replace("-", "").substring(0, 7).toUpperCase();
    Project p = new Project();
    p.setCode(code);
    p.setName("Char " + code);
    return projectRepository.save(p);
  }

  protected TestCase folder(String name, String parentId, int order) {
    return persist(name, "folder", parentId, order, null);
  }

  protected TestCase testcase(String name, String parentId, int order, Integer seq) {
    return persist(name, "testcase", parentId, order, seq);
  }

  protected TestCase persist(String name, String type, String parentId, int order, Integer seq) {
    TestCase tc = new TestCase();
    tc.setProject(project);
    tc.setName(name);
    tc.setType(type);
    tc.setParentId(parentId);
    tc.setDisplayOrder(order);
    tc.setSequentialId(seq);
    tc.setSteps(new ArrayList<>(List.of(new TestStep(1, "s1", "e1"))));
    return testCaseRepository.saveAndFlush(tc);
  }

  /** 1차 캐시를 비우고 DB 에 실제로 반영된 값을 다시 읽는다. */
  protected TestCase reload(String id) {
    entityManager.flush();
    entityManager.clear();
    return testCaseRepository.findByIdWithSteps(id).orElseThrow();
  }

  protected List<TestCase> casesOf(Project p) {
    entityManager.flush();
    entityManager.clear();
    return testCaseRepository.findByProjectId(p.getId());
  }

  protected TestCase byName(List<TestCase> cases, String name) {
    return cases.stream().filter(tc -> name.equals(tc.getName())).findFirst().orElseThrow();
  }
}
