package com.testcase.testcasemanagement.service.ontology;

import com.testcase.testcasemanagement.service.ontology.OntologySqlBuilder.BuiltQuery;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 온톨로지로 테스트 케이스를 조회한다.
 *
 * <p>이 서비스는 권한을 판단하지 않는다. <b>조회해도 되는 프로젝트만 골라 넘기는 것은 호출하는 쪽의 책임</b>이다. 프로젝트 RAG 채팅은 열려 있는 프로젝트 하나만
 * 넘기고, 여러 프로젝트 검색은 로그인한 사용자가 볼 수 있는 프로젝트를 넘긴다.
 */
@Service
@RequiredArgsConstructor
public class OntologyQueryService {

  public static final int MAX_LIMIT = 200;

  private final OntologySqlBuilder sqlBuilder;
  private final NamedParameterJdbcTemplate jdbcTemplate;

  @Transactional(readOnly = true)
  public OntologyQueryResult search(
      TestCaseQuery query, Collection<String> projectIds, int limit, int offset) {
    int boundedLimit = Math.max(1, Math.min(limit, MAX_LIMIT));
    int boundedOffset = Math.max(0, offset);
    BuiltQuery built = sqlBuilder.build(query, projectIds, boundedLimit + 1, boundedOffset);

    Long total = jdbcTemplate.queryForObject(built.count(), built.params(), Long.class);
    if (built.rows() == null) {
      return new OntologyQueryResult(total == null ? 0 : total, List.of(), false);
    }
    // 상한보다 한 행 더 읽어 뒤에 더 있는지 안다.
    List<Map<String, Object>> rows = jdbcTemplate.queryForList(built.rows(), built.params());
    boolean truncated = rows.size() > boundedLimit;
    List<Map<String, Object>> page = truncated ? rows.subList(0, boundedLimit) : rows;
    page.forEach(
        row -> row.computeIfPresent("created_at", (key, value) -> toKst((Timestamp) value)));
    return new OntologyQueryResult(total == null ? 0 : total, List.copyOf(page), truncated);
  }

  private static LocalDateTime toKst(Timestamp stored) {
    return stored
        .toLocalDateTime()
        .atZone(ZoneId.systemDefault())
        .withZoneSameInstant(OntologySqlBuilder.KST)
        .toLocalDateTime();
  }
}
