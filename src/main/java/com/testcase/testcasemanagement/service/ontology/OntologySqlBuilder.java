package com.testcase.testcasemanagement.service.ontology;

import com.testcase.testcasemanagement.service.ontology.OntologyCatalog.Join;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery.GroupBy;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Component;

/**
 * 조회 조건을 SQL 로 조립한다.
 *
 * <p>테이블과 열 이름은 모두 {@link OntologyCatalog} 에서 가져오고, 값은 바인딩 변수로만 넘긴다. 사용자나 LLM 이 낸 문자열이 SQL 본문에 들어가는
 * 경로는 없다. 프로젝트 조건은 모든 SQL 에 붙으며 생략할 방법이 없다.
 */
@Component
@RequiredArgsConstructor
class OntologySqlBuilder {

  static final ZoneId KST = ZoneId.of("Asia/Seoul");

  private static final String REL_TAG_CASE = "fk2xru2oeqn8g1jq3s6olbrx00r";
  private static final String REL_STEP_CASE = "fk67wqclxhns7skxd83l2i2youi";
  private static final String REL_RESULT_EXECUTION = "fk6ibell46h2e7iou10f8y8m1i6";
  private static final String REL_RESULT_CASE = "AUG01_TST_RSLT_TST_CS";
  private static final String REL_CASE_FOLDER = "AUG02_TST_CS_PARENT";

  private final OntologyCatalog catalog;

  /** 조립한 SQL. {@code rows} 는 건수만 묻는 질문이면 null 이다. */
  record BuiltQuery(String count, String rows, MapSqlParameterSource params) {}

  BuiltQuery build(TestCaseQuery q, Collection<String> projectIds, int limit, int offset) {
    if (projectIds == null || projectIds.isEmpty()) {
      throw new IllegalArgumentException("At least one project is required.");
    }
    MapSqlParameterSource params = new MapSqlParameterSource("projectIds", List.copyOf(projectIds));
    List<String> ctes = new ArrayList<>();
    List<String> joins = new ArrayList<>();
    List<String> where = new ArrayList<>();
    where.add(tc("PRJCT_ID") + " IN (:projectIds)");
    where.add(tc("TYPE_CD") + " = 'testcase'");

    addCreatedDate(q, where, params);
    if (q.author() != null) {
      where.add(tc("CRT_PRSN_NM") + " = :author");
      params.addValue("author", q.author());
    }
    if (q.tag() != null) {
      Join tag = catalog.join(REL_TAG_CASE);
      where.add(
          "EXISTS (SELECT 1 FROM %s gt WHERE gt.%s = c.%s AND lower(gt.%s) = lower(:tag))"
              .formatted(
                  tag.table(),
                  tag.column(),
                  tag.refColumn(),
                  catalog.column("TST_CS_TAG", "TAG_NM")));
      params.addValue("tag", q.tag());
    }
    if (q.folder() != null) {
      addFolder(q.folder(), ctes, where, params);
    }
    if (q.keyword() != null) {
      addKeyword(q.keyword(), where, params);
    }
    boolean needsResult =
        q.result() != null || q.latestExecution() || q.groupBy() == GroupBy.RESULT;
    if (needsResult) {
      addLastResult(q, ctes, joins, where, params);
    }

    String countBody = body(joins, where);
    String with = ctes.isEmpty() ? "" : "WITH RECURSIVE " + String.join(",\n", ctes) + "\n";
    String count = with + "SELECT count(DISTINCT " + tc("TST_CS_ID") + ")\n" + countBody;
    if (q.groupBy() == null && q.countOnly()) {
      return new BuiltQuery(count, null, params);
    }

    params.addValue("limit", limit).addValue("offset", offset);
    String rows =
        with
            + (q.groupBy() != null
                ? groupedRows(q.groupBy(), joins, where, params)
                : listRows(needsResult, countBody))
            + "\nLIMIT :limit OFFSET :offset";
    return new BuiltQuery(count, rows, params);
  }

  private void addCreatedDate(TestCaseQuery q, List<String> where, MapSqlParameterSource params) {
    // 저장 시각은 서버 시간대의 LocalDateTime 이다. KST 하루의 경계를 그 시간대로 바꿔 견준다.
    if (q.createdFrom() != null) {
      where.add(tc("CRT_DT") + " >= :createdFrom");
      params.addValue("createdFrom", toStored(q.createdFrom().atStartOfDay()));
    }
    if (q.createdTo() != null) {
      where.add(tc("CRT_DT") + " < :createdBefore");
      params.addValue("createdBefore", toStored(q.createdTo().plusDays(1).atStartOfDay()));
    }
  }

  private void addFolder(
      String folder, List<String> ctes, List<String> where, MapSqlParameterSource params) {
    Join parent = catalog.join(REL_CASE_FOLDER);
    // UNION 은 부모 관계가 고리를 이뤄도 멈춘다. UNION ALL 이면 끝나지 않는다.
    ctes.add(
        """
        folder_tree AS (
          SELECT t.%1$s FROM %2$s t
          WHERE t.%3$s IN (:projectIds) AND t.%4$s <> 'testcase' AND %5$s = :folder
          UNION
          SELECT t.%1$s FROM %2$s t JOIN folder_tree ft ON t.%6$s = ft.%1$s
          WHERE t.%3$s IN (:projectIds) AND t.%4$s <> 'testcase')"""
            .formatted(
                parent.refColumn(),
                parent.refTable(),
                catalog.column("TST_CS", "PRJCT_ID"),
                catalog.column("TST_CS", "TYPE_CD"),
                squeezed("t." + catalog.column("TST_CS", "TST_CS_NM")),
                parent.column()));
    where.add(
        "c.%s IN (SELECT %s FROM folder_tree)".formatted(parent.column(), parent.refColumn()));
    params.addValue("folder", squeeze(folder));
  }

  private void addKeyword(String keyword, List<String> where, MapSqlParameterSource params) {
    Join step = catalog.join(REL_STEP_CASE);
    String inCase =
        OntologyCatalog.CASE_TEXT_ATTRIBUTES.stream()
            .map(a -> contains("c." + catalog.column("TST_CS", a)))
            .collect(Collectors.joining(" OR "));
    String inStep =
        OntologyCatalog.STEP_TEXT_ATTRIBUTES.stream()
            .map(a -> contains("s." + catalog.column("TST_STP", a)))
            .collect(Collectors.joining(" OR "));
    where.add(
        "(%s OR EXISTS (SELECT 1 FROM %s s WHERE s.%s = c.%s AND (%s)))"
            .formatted(inCase, step.table(), step.column(), step.refColumn(), inStep));
    params.addValue("keyword", "%" + escapeLike(squeeze(keyword)) + "%");
  }

  /** 케이스별 마지막 결과를 붙인다. 실행도 같은 프로젝트의 것만 본다. */
  private void addLastResult(
      TestCaseQuery q,
      List<String> ctes,
      List<String> joins,
      List<String> where,
      MapSqlParameterSource params) {
    Join toCase = catalog.join(REL_RESULT_CASE);
    Join toExecution = catalog.join(REL_RESULT_EXECUTION);
    String executionProject = catalog.column("TST_EXCN", "PRJCT_ID");
    String scope = "";
    if (q.latestExecution()) {
      ctes.add(
          """
          latest_execution AS (
            SELECT DISTINCT ON (e.%1$s) e.%2$s FROM %3$s e
            WHERE e.%1$s IN (:projectIds)
              AND EXISTS (SELECT 1 FROM %4$s r WHERE r.%5$s = e.%2$s)
            ORDER BY e.%1$s, e.%6$s DESC)"""
              .formatted(
                  executionProject,
                  toExecution.refColumn(),
                  toExecution.refTable(),
                  toExecution.table(),
                  toExecution.column(),
                  catalog.column("TST_EXCN", "CRT_DT")));
      scope = " AND e.%s IN (SELECT %1$s FROM latest_execution)".formatted(toExecution.refColumn());
    }
    ctes.add(
        """
        last_result AS (
          SELECT DISTINCT ON (r.%1$s) r.%1$s AS case_id, e.%2$s AS project_id,
                 r.%3$s AS result, e.%4$s AS execution_name
          FROM %5$s r JOIN %6$s e ON e.%7$s = r.%8$s
          WHERE e.%2$s IN (:projectIds)%9$s
          ORDER BY r.%1$s, r.%10$s DESC NULLS LAST, r.%11$s DESC)"""
            .formatted(
                toCase.column(),
                executionProject,
                catalog.column("TST_RSLT", "TST_RSLT_STTS"),
                catalog.column("TST_EXCN", "EXCN_NM"),
                toExecution.table(),
                toExecution.refTable(),
                toExecution.refColumn(),
                toExecution.column(),
                scope,
                catalog.column("TST_RSLT", "TST_EXCN_DT"),
                catalog.column("TST_RSLT", "TST_RSLT_ID")));
    joins.add(
        "JOIN last_result lr ON lr.case_id = c.%s AND lr.project_id = %s"
            .formatted(toCase.refColumn(), tc("PRJCT_ID")));
    if (q.result() != null) {
      where.add("lr.result = :result");
      params.addValue("result", q.result().name());
    }
  }

  private String groupedRows(
      GroupBy groupBy, List<String> joins, List<String> where, MapSqlParameterSource params) {
    List<String> groupJoins = new ArrayList<>(joins);
    String extraKey = "";
    String key =
        switch (groupBy) {
          case TAG -> {
            Join tag = catalog.join(REL_TAG_CASE);
            groupJoins.add(
                "JOIN %s g ON g.%s = c.%s".formatted(tag.table(), tag.column(), tag.refColumn()));
            yield "g." + catalog.column("TST_CS_TAG", "TAG_NM");
          }
          case AUTHOR -> tc("CRT_PRSN_NM");
          case CREATED_DATE -> {
            params.addValue("kstShiftSeconds", kstShiftSeconds());
            yield "CAST(%s + :kstShiftSeconds * INTERVAL '1 second' AS date)"
                .formatted(tc("CRT_DT"));
          }
          case RESULT -> "lr.result";
          case FOLDER -> {
            Join parent = catalog.join(REL_CASE_FOLDER);
            groupJoins.add(
                "LEFT JOIN %s f ON f.%s = c.%s"
                    .formatted(parent.refTable(), parent.refColumn(), parent.column()));
            // 이름이 같은 폴더가 하나로 합쳐지지 않게 폴더 ID 로도 묶는다.
            extraKey = ", f." + parent.refColumn();
            yield "coalesce(f.%s, '(최상위)')".formatted(catalog.column("TST_CS", "TST_CS_NM"));
          }
          case PROJECT -> tc("PRJCT_ID");
        };
    // 묶음 식에 바인딩 변수가 있으면 SELECT 와 GROUP BY 의 식이 서로 다른 것으로 취급되므로 열 번호로 묶는다.
    return "SELECT %s AS group_key, count(DISTINCT %s) AS case_count\n%s\nGROUP BY 1%4$s\nORDER BY 2 DESC, 1%4$s"
        .formatted(key, tc("TST_CS_ID"), body(groupJoins, where), extraKey);
  }

  private String listRows(boolean withResult, String body) {
    String resultColumns = withResult ? ", lr.result, lr.execution_name" : "";
    return """
    SELECT %s AS id, %s AS project_id, %s AS display_id, %s AS name,
           %s AS created_at, %s AS created_by%s
    %s
    ORDER BY 5, 1"""
        .formatted(
            tc("TST_CS_ID"),
            tc("PRJCT_ID"),
            tc("DSPLY_ID"),
            tc("TST_CS_NM"),
            tc("CRT_DT"),
            tc("CRT_PRSN_NM"),
            resultColumns,
            body);
  }

  private String body(List<String> joins, List<String> where) {
    return "FROM %s c\n%s\nWHERE %s"
        .formatted(
            catalog.table("TST_CS"), String.join("\n", joins), String.join("\n  AND ", where));
  }

  private String tc(String attribute) {
    return "c." + catalog.column("TST_CS", attribute);
  }

  private static String contains(String column) {
    return squeezed("coalesce(" + column + ", '')") + " ILIKE :keyword ESCAPE '!'";
  }

  /** 열 값에서 공백을 모두 걷어낸 식. 「스키마분석」과 「스키마 분석」을 같게 본다. */
  private static String squeezed(String expression) {
    return "regexp_replace(" + expression + ", '\\s', '', 'g')";
  }

  static String squeeze(String value) {
    return value.replaceAll("\\s+", "");
  }

  static String escapeLike(String value) {
    return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
  }

  private static LocalDateTime toStored(LocalDateTime kst) {
    return kst.atZone(KST).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
  }

  private static int kstShiftSeconds() {
    LocalDateTime now = LocalDateTime.now();
    return KST.getRules().getOffset(now).getTotalSeconds()
        - ZoneId.systemDefault().getRules().getOffset(now).getTotalSeconds();
  }
}
