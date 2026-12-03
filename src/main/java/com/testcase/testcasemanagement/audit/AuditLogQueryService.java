package com.testcase.testcasemanagement.audit;

import com.testcase.testcasemanagement.model.AuditLog;
import com.testcase.testcasemanagement.repository.AuditLogRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

/**
 * ICT-521: 감사 로그 읽기 전용 조회. AuditLogController 가 리포지토리를 직접 쓰던 호출을 받는다.
 *
 * <p>AuditService 는 로그를 남기는 쪽이고 메서드마다 REQUIRES_NEW 트랜잭션을 쓴다. 읽기 호출을 그쪽에 섞지 않고 따로 둔다. 컨트롤러에 트랜잭션이
 * 없었으므로 이 서비스에도 붙이지 않는다.
 */
@Service
public class AuditLogQueryService {

  private final AuditLogRepository auditLogRepository;

  public AuditLogQueryService(AuditLogRepository auditLogRepository) {
    this.auditLogRepository = auditLogRepository;
  }

  public List<AuditLog> findRecentLogs(Pageable pageable) {
    return auditLogRepository.findRecentLogs(pageable);
  }

  public List<AuditLog> findRecentLogsByEntity(
      String entityType, String entityId, Pageable pageable) {
    return auditLogRepository.findRecentLogsByEntity(entityType, entityId, pageable);
  }

  public List<AuditLog> findRecentLogsByUser(String userId, Pageable pageable) {
    return auditLogRepository.findRecentLogsByUser(userId, pageable);
  }

  public List<AuditLog> findOrganizationLogs(String organizationId) {
    return auditLogRepository.findOrganizationLogs(organizationId);
  }

  public List<AuditLog> findProjectLogs(String projectId) {
    return auditLogRepository.findProjectLogs(projectId);
  }

  public List<AuditLog> findGroupLogs(String groupId) {
    return auditLogRepository.findGroupLogs(groupId);
  }

  /** 행동별 건수. 각 행은 [행동, 건수] 배열이다. */
  public List<Object[]> getActionStatistics() {
    return auditLogRepository.getActionStatistics();
  }

  /** 엔티티 유형별 건수. 각 행은 [유형, 건수] 배열이다. */
  public List<Object[]> getEntityTypeStatistics() {
    return auditLogRepository.getEntityTypeStatistics();
  }

  /** 사용자별 활동 건수. 행 모양은 리포지토리 쿼리가 정한다. */
  public List<Object[]> getUserActivityStatistics() {
    return auditLogRepository.getUserActivityStatistics();
  }

  public List<AuditLog> searchByKeyword(String keyword) {
    return auditLogRepository.searchByKeyword(keyword);
  }

  public List<AuditLog> findByTimestampBetween(LocalDateTime start, LocalDateTime end) {
    return auditLogRepository.findByTimestampBetween(start, end);
  }
}
