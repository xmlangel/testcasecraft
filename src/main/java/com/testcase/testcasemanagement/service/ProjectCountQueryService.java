package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.repository.TestCaseRepository;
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

  public ProjectCountQueryService(TestCaseRepository testCaseRepository) {
    this.testCaseRepository = testCaseRepository;
  }

  /** 프로젝트의 테스트케이스 수. 폴더는 세지 않는다(ICT-512). */
  public long countTestCasesOnlyByProjectId(String projectId) {
    return testCaseRepository.countTestCasesOnlyByProjectId(projectId);
  }
}
