package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.repository.UserRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

/**
 * ICT-521: 컨트롤러가 사용자 리포지토리를 직접 쓰던 호출을 받는 서비스.
 *
 * <p>트랜잭션 애너테이션을 붙이지 않는다. 옮기기 전 컨트롤러 호출에는 트랜잭션이 없었으므로 리포지토리 기본 트랜잭션과 호출하는 쪽 트랜잭션을 그대로 따른다.
 * UserManagementService 는 클래스 전체에 트랜잭션이 걸려 있어 이 호출들을 그쪽으로 옮기면 경계가 바뀐다.
 */
@Service
public class UserAccountService {

  private final UserRepository userRepository;

  public UserAccountService(UserRepository userRepository) {
    this.userRepository = userRepository;
  }

  /** 사용자명으로 사용자를 찾는다. */
  public Optional<User> findByUsername(String username) {
    return userRepository.findByUsername(username);
  }

  /** 사용자명으로 사용자를 찾으면서 PESSIMISTIC_WRITE 락을 건다. 락은 호출하는 쪽 트랜잭션이 끝날 때 풀리므로 반드시 트랜잭션 안에서 불러야 한다. */
  public Optional<User> findByUsernameForUpdate(String username) {
    return userRepository.findByUsernameForUpdate(username);
  }

  public boolean existsByUsername(String username) {
    return userRepository.existsByUsername(username);
  }

  public boolean existsByEmail(String email) {
    return userRepository.existsByEmail(email);
  }

  public User save(User user) {
    return userRepository.save(user);
  }

  /** 프로젝트에 아직 없는 활성 사용자 가운데 검색어와 맞는 사람. */
  public List<User> searchProjectMemberCandidates(
      String projectId, String keyword, Pageable pageable) {
    return userRepository.searchProjectMemberCandidates(projectId, keyword, pageable);
  }

  /** 조직에 아직 없는 활성 사용자 가운데 검색어와 맞는 사람. */
  public List<User> searchOrganizationMemberCandidates(
      String organizationId, String keyword, Pageable pageable) {
    return userRepository.searchOrganizationMemberCandidates(organizationId, keyword, pageable);
  }
}
