package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.dto.MyProjectDto;
import com.testcase.testcasemanagement.exception.AccessDeniedException;
import com.testcase.testcasemanagement.exception.ResourceNotFoundException;
import com.testcase.testcasemanagement.model.Organization;
import com.testcase.testcasemanagement.model.OrganizationUser;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.ProjectUser;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.repository.OrganizationUserRepository;
import com.testcase.testcasemanagement.repository.ProjectUserRepository;
import com.testcase.testcasemanagement.repository.UserRepository;
import com.testcase.testcasemanagement.util.SecurityContextUtil;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ICT-530: 로그인한 사용자가 볼 수 있는 프로젝트와 그 안에서의 역할을 돌려준다.
 *
 * <p>대상 프로젝트는 프로젝트 목록 화면과 같은 규칙({@link ProjectService#getAccessibleProjects()})으로 정한다. 시스템 관리자는 모든
 * 프로젝트를 보고, 나머지는 프로젝트 구성원이거나 프로젝트가 속한 조직의 구성원인 프로젝트만 본다. RAG 설정과 무관하게 동작한다.
 */
@Service
public class MyProjectService {

  private final ProjectService projectService;
  private final ProjectCountQueryService projectCountQueryService;
  private final ProjectUserRepository projectUserRepository;
  private final OrganizationUserRepository organizationUserRepository;
  private final UserRepository userRepository;
  private final SecurityContextUtil securityContextUtil;

  public MyProjectService(
      ProjectService projectService,
      ProjectCountQueryService projectCountQueryService,
      ProjectUserRepository projectUserRepository,
      OrganizationUserRepository organizationUserRepository,
      UserRepository userRepository,
      SecurityContextUtil securityContextUtil) {
    this.projectService = projectService;
    this.projectCountQueryService = projectCountQueryService;
    this.projectUserRepository = projectUserRepository;
    this.organizationUserRepository = organizationUserRepository;
    this.userRepository = userRepository;
    this.securityContextUtil = securityContextUtil;
  }

  /**
   * @param memberOnly true 면 프로젝트나 그 조직의 구성원으로 등록된 프로젝트만 돌려준다. 시스템 관리자가 구성원이 아닌 프로젝트를 가릴 때 쓴다.
   */
  @Transactional(readOnly = true)
  public List<MyProjectDto> getMyProjects(boolean memberOnly) {
    List<MyProjectDto> rows = listAccessible(memberOnly);
    if (rows.isEmpty()) {
      return List.of();
    }

    Map<String, Long> counts = new HashMap<>();
    for (Object[] r :
        projectCountQueryService.countTestCasesOnlyByProjectIds(
            rows.stream().map(MyProjectDto::id).toList())) {
      counts.put((String) r[0], (Long) r[1]);
    }

    return rows.stream()
        .map(
            row ->
                new MyProjectDto(
                    row.id(),
                    row.code(),
                    row.name(),
                    row.organizationId(),
                    row.organizationName(),
                    row.projectRole(),
                    row.organizationRole(),
                    row.member(),
                    counts.getOrDefault(row.id(), 0L)))
        .sorted(Comparator.comparing(MyProjectDto::name, String.CASE_INSENSITIVE_ORDER))
        .toList();
  }

  /**
   * 볼 수 있는 프로젝트와 내 역할. 테스트케이스 수는 세지 않아 0 이다. 여러 프로젝트 검색이 검색 범위를 정할 때 쓴다.
   *
   * @param memberOnly true 면 프로젝트나 그 조직의 구성원으로 등록된 프로젝트만
   */
  @Transactional(readOnly = true)
  public List<MyProjectDto> listAccessible(boolean memberOnly) {
    User user = currentUser();
    List<Project> projects = projectService.getAccessibleProjects();
    if (projects.isEmpty()) {
      return List.of();
    }

    Map<String, String> projectRoles = new HashMap<>();
    for (ProjectUser pu : projectUserRepository.findByUserId(user.getId())) {
      if (pu.getProject() != null && pu.getRoleInProject() != null) {
        projectRoles.put(pu.getProject().getId(), pu.getRoleInProject().name());
      }
    }
    Map<String, String> organizationRoles = new HashMap<>();
    for (OrganizationUser ou : organizationUserRepository.findByUserId(user.getId())) {
      if (ou.getOrganization() != null && ou.getRoleInOrganization() != null) {
        organizationRoles.put(ou.getOrganization().getId(), ou.getRoleInOrganization().name());
      }
    }

    return projects.stream()
        .map(p -> toRow(p, projectRoles, organizationRoles))
        .filter(row -> !memberOnly || row.member())
        .toList();
  }

  private MyProjectDto toRow(
      Project project, Map<String, String> projectRoles, Map<String, String> organizationRoles) {
    Organization org = project.getOrganization();
    String orgId = org != null ? org.getId() : null;
    String projectRole = projectRoles.get(project.getId());
    String orgRole = orgId != null ? organizationRoles.get(orgId) : null;
    return new MyProjectDto(
        project.getId(),
        project.getCode(),
        project.getName() != null ? project.getName() : "",
        orgId,
        org != null ? org.getName() : null,
        projectRole,
        orgRole,
        projectRole != null || orgRole != null,
        0L);
  }

  private User currentUser() {
    String username = securityContextUtil.getCurrentUsername();
    if (username == null) {
      throw new AccessDeniedException("Authentication required.");
    }
    return userRepository
        .findByUsername(username)
        .orElseThrow(() -> new ResourceNotFoundException("User not found."));
  }
}
