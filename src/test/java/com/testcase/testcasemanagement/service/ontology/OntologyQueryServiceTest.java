package com.testcase.testcasemanagement.service.ontology;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

import com.testcase.testcasemanagement.service.ontology.TestCaseQuery.GroupBy;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery.Result;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.testng.AbstractTransactionalTestNGSpringContextTests;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/** 조립한 SQL 을 실제 PostgreSQL 에서 돌려 범위와 조건을 확인한다. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({OntologyCatalog.class, OntologySqlBuilder.class, OntologyQueryService.class})
@org.springframework.boot.test.autoconfigure.json.AutoConfigureJson
public class OntologyQueryServiceTest extends AbstractTransactionalTestNGSpringContextTests {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 14);

  @Autowired private OntologyQueryService service;
  @Autowired private JdbcTemplate jdbc;

  @BeforeMethod
  public void insertCases() {
    for (String project : List.of("onto-p1", "onto-p2")) {
      insert("projects", Map.of("id", project, "name", project, "code", project));
    }
    testCase("f-root", "onto-p1", "folder", "스키마 관리", null, DAY.atStartOfDay());
    testCase("f-sub", "onto-p1", "folder", "하위", "f-root", DAY.atStartOfDay());
    testCase("a", "onto-p1", "testcase", "스키마 분석 실행", "f-root", DAY.atStartOfDay());
    testCase("b", "onto-p1", "testcase", "100% 완료_표시", "f-sub", DAY.atTime(23, 59, 59));
    testCase("c", "onto-p1", "testcase", "전날 작성", null, DAY.minusDays(1).atTime(23, 59, 59));
    testCase("d", "onto-p1", "testcase", "다음날 작성", null, DAY.plusDays(1).atStartOfDay());
    testCase("z", "onto-p2", "testcase", "스키마분석 남의 것", null, DAY.atStartOfDay());
    insert("testcase_tags", Map.of("testcase_id", "a", "tag", "Smoke"));
    insert("testcase_tags", Map.of("testcase_id", "b", "tag", "Smoke"));
    insert("testcase_tags", Map.of("testcase_id", "z", "tag", "Smoke"));
    insert(
        "testcasesteps",
        Map.of("testcase_id", "c", "step_number", 1, "step_order", 0, "description", "스키마\n분석 버튼"));

    execution("e-old", "onto-p1", DAY.atStartOfDay());
    execution("e-new", "onto-p1", DAY.atTime(5, 0));
    execution("e-empty", "onto-p1", DAY.atTime(9, 0));
    execution("e-other", "onto-p2", DAY.atTime(10, 0));
    result("r1", "e-old", "a", "FAIL", DAY.atTime(1, 0));
    result("r2", "e-new", "a", "PASS", DAY.atTime(6, 0));
    result("r3", "e-old", "b", "FAIL", DAY.atTime(1, 0));
    // 케이스를 옮겨도 다른 프로젝트의 실행 결과가 섞이면 안 된다.
    result("r4", "e-other", "a", "FAIL", DAY.atTime(11, 0));
  }

  @Test(description = "작성일은 KST 하루로 자른다")
  public void cutsDaysInKst() {
    assertEquals(names(TestCaseQuery.builder().createdFrom(DAY).createdTo(DAY).build()), "a,b");
  }

  @Test(description = "글자 포함은 띄어쓰기를 무시하고 스텝까지 본다")
  public void findsKeywordIgnoringSpaces() {
    for (String keyword : List.of("스키마분석", "스키마 분석", " 스키마 분 석 ")) {
      assertEquals(names(TestCaseQuery.builder().keyword(keyword).build()), "a,c", keyword);
    }
  }

  @Test(description = "검색어의 특수문자는 글자 그대로 찾는다")
  public void treatsWildcardsAsText() {
    assertEquals(names(TestCaseQuery.builder().keyword("%").build()), "b");
    assertEquals(names(TestCaseQuery.builder().keyword("_").build()), "b");
    assertEquals(names(TestCaseQuery.builder().keyword("!").build()), "");
    assertEquals(names(TestCaseQuery.builder().keyword("' OR '1'='1").build()), "");
  }

  @Test(description = "폴더는 하위 폴더까지 포함한다")
  public void includesSubfolders() {
    assertEquals(names(TestCaseQuery.builder().folder("스키마관리").build()), "a,b");
    assertEquals(names(TestCaseQuery.builder().folder("하위").build()), "b");
  }

  @Test(description = "마지막 실행 결과는 같은 프로젝트의 실행에서만 고른다")
  public void usesLastResultOfSameProject() {
    assertEquals(names(TestCaseQuery.builder().result(Result.PASS).build()), "a");
    assertEquals(names(TestCaseQuery.builder().result(Result.FAIL).build()), "b");
    // 최근 실행은 결과가 있는 실행 가운데 가장 나중 것이다. e-empty 는 결과가 없다.
    assertEquals(names(TestCaseQuery.builder().latestExecution(true).build()), "a");
  }

  @Test(description = "넘긴 프로젝트 밖의 케이스는 어떤 조건으로도 나오지 않는다")
  public void neverLeavesGivenProjects() {
    for (TestCaseQuery query :
        List.of(
            TestCaseQuery.builder().build(),
            TestCaseQuery.builder().keyword("남의 것").build(),
            TestCaseQuery.builder().tag("smoke").build(),
            TestCaseQuery.builder().author("onto-p2").build())) {
      assertFalse(names(query).contains("z"), query.toString());
    }
    expectThrows(
        IllegalArgumentException.class,
        () -> service.search(TestCaseQuery.builder().build(), List.of(), 10, 0));
  }

  @Test(description = "묶음별 건수를 센다")
  public void countsByGroup() {
    assertEquals(groups(GroupBy.TAG, List.of("onto-p1")), Map.of("Smoke", 2L));
    assertEquals(
        groups(GroupBy.FOLDER, List.of("onto-p1")), Map.of("스키마 관리", 1L, "하위", 1L, "(최상위)", 2L));
    assertEquals(groups(GroupBy.RESULT, List.of("onto-p1")), Map.of("PASS", 1L, "FAIL", 1L));
    assertEquals(
        groups(GroupBy.CREATED_DATE, List.of("onto-p1")),
        Map.of("2026-12-13", 1L, "2026-12-14", 2L, "2026-12-15", 1L));
    assertEquals(
        groups(GroupBy.PROJECT, List.of("onto-p1", "onto-p2")),
        Map.of("onto-p1", 4L, "onto-p2", 1L));
  }

  @Test(description = "목록이 잘려도 전체 건수는 그대로다")
  public void reportsTotalWhenTruncated() {
    OntologyQueryResult page =
        service.search(TestCaseQuery.builder().build(), List.of("onto-p1"), 2, 1);
    assertEquals(page.total(), 4);
    assertEquals(page.rows().size(), 2);
    assertTrue(page.truncated());

    OntologyQueryResult count =
        service.search(TestCaseQuery.builder().countOnly(true).build(), List.of("onto-p1"), 2, 0);
    assertEquals(count.total(), 4);
    assertTrue(count.rows().isEmpty());
  }

  private String names(TestCaseQuery query) {
    return service.search(query, List.of("onto-p1"), 50, 0).rows().stream()
        .map(row -> (String) row.get("id"))
        .sorted()
        .collect(Collectors.joining(","));
  }

  private Map<String, Object> groups(GroupBy groupBy, List<String> projects) {
    Map<String, Object> counts = new HashMap<>();
    service
        .search(TestCaseQuery.builder().groupBy(groupBy).build(), projects, 50, 0)
        .rows()
        .forEach(row -> counts.put(row.get("group_key").toString(), row.get("case_count")));
    return counts;
  }

  private void testCase(
      String id, String project, String type, String name, String parent, LocalDateTime kst) {
    Map<String, Object> row = new HashMap<>();
    row.put("id", id);
    row.put("project_id", project);
    row.put("type", type);
    row.put("name", name);
    row.put("parent_id", parent);
    row.put("created_by", project);
    row.put("created_at", stored(kst));
    row.put("updated_at", stored(kst));
    insert("testcases", row);
  }

  private void execution(String id, String project, LocalDateTime kst) {
    insert(
        "test_executions",
        Map.of("id", id, "project_id", project, "name", id, "created_at", stored(kst)));
  }

  private void result(
      String id, String execution, String testCase, String value, LocalDateTime at) {
    insert(
        "test_results",
        Map.of(
            "id", id,
            "test_execution_id", execution,
            "test_case_id", testCase,
            "result", value,
            "executed_at", stored(at)));
  }

  /** 앱이 저장하는 것과 같이 서버 시간대로 바꾼다. */
  private static Timestamp stored(LocalDateTime kst) {
    return Timestamp.valueOf(
        kst.atZone(ZoneId.of("Asia/Seoul"))
            .withZoneSameInstant(ZoneId.systemDefault())
            .toLocalDateTime());
  }

  /** NOT NULL 열을 빠뜨려도 시험의 뜻과 무관하면 기본값으로 채운다. */
  private void insert(String table, Map<String, Object> values) {
    Map<String, Object> row = new HashMap<>(values);
    jdbc.query(
        "SELECT column_name, data_type FROM information_schema.columns WHERE table_name = ?"
            + " AND is_nullable = 'NO' AND column_default IS NULL AND is_identity = 'NO'",
        rs -> {
          row.computeIfAbsent(
              rs.getString(1),
              key -> {
                try {
                  String type = rs.getString(2);
                  return type.startsWith("timestamp")
                      ? Timestamp.valueOf("2026-01-01 00:00:00")
                      : type.equals("boolean") ? (Object) false : type.contains("int") ? 0 : key;
                } catch (java.sql.SQLException e) {
                  throw new IllegalStateException(e);
                }
              });
        },
        table);
    List<String> columns = List.copyOf(row.keySet());
    jdbc.update(
        "INSERT INTO "
            + table
            + " ("
            + String.join(", ", columns)
            + ") VALUES ("
            + columns.stream().map(c -> "?").collect(Collectors.joining(", "))
            + ")",
        columns.stream().map(row::get).toArray());
  }
}
