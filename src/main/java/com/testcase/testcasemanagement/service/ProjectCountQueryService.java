package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.repository.OrganizationUserRepository;
import com.testcase.testcasemanagement.repository.ProjectUserRepository;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.repository.TestExecutionRepository;
import com.testcase.testcasemanagement.repository.TestPlanRepository;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * ICT-521: 프로젝트 목록 화면에 붙는 건수(테스트케이스·플랜·실행·멤버) 조회. ProjectController 와 OrganizationController 가
 * 리포지토리를 직접 쓰던 호출을 받는다.
 *
 * <p>ProjectService 와 OrganizationService 는 클래스 전체에 트랜잭션이 걸려 있어, 트랜잭션 없이 돌던 이 조회들을 그쪽으로 옮기면 경계가
 * 바뀐다. 그래서 트랜잭션 없는 서비스를 따로 둔다.
 */
@Service
public class ProjectCountQueryService {

  private final TestCaseRepository testCaseRepository;
  private final TestPlanRepository testPlanRepository;
  private final TestExecutionRepository testExecutionRepository;
  private final ProjectUserRepository projectUserRepository;
  private final OrganizationUserRepository organizationUserRepository;

  public ProjectCountQueryService(
      TestCaseRepository testCaseRepository,
      TestPlanRepository testPlanRepository,
      TestExecutionRepository testExecutionRepository,
      ProjectUserRepository projectUserRepository,
      OrganizationUserRepository organizationUserRepository) {
    this.testCaseRepository = testCaseRepository;
    this.testPlanRepository = testPlanRepository;
    this.testExecutionRepository = testExecutionRepository;
    this.projectUserRepository = projectUserRepository;
    this.organizationUserRepository = organizationUserRepository;
  }

  /** 프로젝트의 테스트케이스 수. 폴더는 세지 않는다(ICT-512). */
  public long countTestCasesOnlyByProjectId(String projectId) {
    return testCaseRepository.countTestCasesOnlyByProjectId(projectId);
  }

  // 아래 일괄 조회는 각 행이 [프로젝트 또는 조직 ID, 건수] 배열이다. 행이 없는 ID 는 0 으로 보면 된다.

  /** 프로젝트별 테스트케이스 수. 폴더는 세지 않는다. */
  public List<Object[]> countTestCasesOnlyByProjectIds(List<String> projectIds) {
    return testCaseRepository.countTestCasesOnlyByProjectIds(projectIds);
  }

  public List<Object[]> countTestPlansByProjectIds(List<String> projectIds) {
    return testPlanRepository.countByProjectIds(projectIds);
  }

  public List<Object[]> countTestExecutionsByProjectIds(List<String> projectIds) {
    return testExecutionRepository.countByProjectIds(projectIds);
  }

  public List<Object[]> countProjectMembersByProjectIds(List<String> projectIds) {
    return projectUserRepository.countByProjectIds(projectIds);
  }

  public List<Object[]> countOrganizationMembersByOrganizationIds(List<String> organizationIds) {
    return organizationUserRepository.countByOrganizationIds(organizationIds);
  }
}
