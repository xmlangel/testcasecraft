package com.testcase.testcasemanagement.service.ontology;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.expectThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

/**
 * 온톨로지와 엔티티가 만든 실제 스키마가 어긋나면 실패한다.
 *
 * <p>엔티티의 열 이름을 바꾸거나 열을 더하면 이 시험이 먼저 알려 준다. 그때는 온톨로지 두 파일을 함께 고친다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
public class OntologySchemaTest extends AbstractTestNGSpringContextTests {

  @Autowired private JdbcTemplate jdbcTemplate;

  private final ObjectMapper objectMapper = new ObjectMapper();
  private JsonNode mapping;
  private JsonNode ontology;
  private final Map<String, Map<String, String>> schema = new HashMap<>();

  @BeforeClass
  public void loadSchema() {
    mapping = OntologyCatalog.read(objectMapper, OntologyCatalog.MAPPING_PATH);
    ontology = OntologyCatalog.read(objectMapper, OntologyCatalog.ONTOLOGY_PATH);
    jdbcTemplate.query(
        "SELECT table_name, column_name, data_type FROM information_schema.columns"
            + " WHERE table_schema = current_schema()",
        row -> {
          schema
              .computeIfAbsent(row.getString(1), key -> new HashMap<>())
              .put(row.getString(2), row.getString(3));
        });
  }

  @Test(description = "온톨로지의 모든 테이블과 열이 실제로 있다")
  public void everyMappedColumnExists() {
    List<String> missing = new ArrayList<>();
    mapping
        .path("classes")
        .fields()
        .forEachRemaining(
            entry -> {
              String table = entry.getValue().path("table").asText();
              Map<String, String> columns = schema.getOrDefault(table, Map.of());
              entry
                  .getValue()
                  .path("attributes")
                  .forEach(
                      attribute -> {
                        String column = attribute.path("column").asText();
                        if (!columns.containsKey(column)) {
                          missing.add(table + "." + column);
                        }
                      });
            });
    assertEquals(missing, List.of());
  }

  @Test(description = "조회를 허용한 테이블에 온톨로지가 모르는 열이 없다")
  public void queryableTablesAreFullyDescribed() {
    List<String> unknown = new ArrayList<>();
    for (String className : OntologyCatalog.QUERYABLE.keySet()) {
      JsonNode entry = mapping.path("classes").path(className);
      Set<String> described = new HashSet<>();
      entry.path("attributes").forEach(a -> described.add(a.path("column").asText()));
      String table = entry.path("table").asText();
      schema.get(table).keySet().stream()
          .filter(column -> !described.contains(column))
          .forEach(column -> unknown.add(table + "." + column));
    }
    assertEquals(unknown, List.of());
  }

  @Test(description = "관계의 양쪽 열 타입이 같다")
  public void joinedColumnsHaveSameType() {
    List<String> mismatched = new ArrayList<>();
    mapping
        .path("relations")
        .fields()
        .forEachRemaining(
            entry -> {
              JsonNode r = entry.getValue();
              String left =
                  schema
                      .getOrDefault(r.path("table").asText(), Map.of())
                      .get(r.path("column").asText());
              String right =
                  schema
                      .getOrDefault(r.path("refTable").asText(), Map.of())
                      .get(r.path("refColumn").asText());
              if (left == null || !left.equals(right)) {
                mismatched.add(entry.getKey() + ": " + left + " / " + right);
              }
            });
    assertEquals(mismatched, List.of());
  }

  @Test(description = "온톨로지 파일과 대응 파일이 같은 클래스·속성·관계를 담는다")
  public void ontologyAndMappingAgree() {
    Map<String, Set<String>> defined = new HashMap<>();
    ontology
        .path("classes")
        .forEach(
            c -> {
              Set<String> names = new HashSet<>();
              c.path("properties").forEach(p -> names.add(p.path("name").asText()));
              defined.put(c.path("graph_label").asText(), names);
            });
    Map<String, Set<String>> mapped = new HashMap<>();
    mapping
        .path("classes")
        .fields()
        .forEachRemaining(
            c -> {
              Set<String> names = new HashSet<>();
              c.getValue().path("attributes").fieldNames().forEachRemaining(names::add);
              mapped.put(c.getKey(), names);
            });
    assertEquals(mapped, defined);

    Set<String> definedRelations = new HashSet<>();
    ontology.path("relations").forEach(r -> definedRelations.add(r.path("graph_label").asText()));
    Set<String> mappedRelations = new HashSet<>();
    mapping.path("relations").fieldNames().forEachRemaining(mappedRelations::add);
    assertEquals(mappedRelations, definedRelations);
  }

  @Test(description = "허용하지 않은 클래스·속성·관계는 온톨로지에 있어도 내주지 않는다")
  public void deniesEverythingNotListed() {
    OntologyCatalog catalog = new OntologyCatalog(objectMapper);
    expectThrows(OntologyAccessException.class, () -> catalog.table("USER"));
    expectThrows(OntologyAccessException.class, () -> catalog.column("USER", "PSWRD"));
    expectThrows(OntologyAccessException.class, () -> catalog.table("SRVC_API_KEY"));
    expectThrows(OntologyAccessException.class, () -> catalog.column("TST_RSLT", "JIRA_ISSUE_URL"));
    expectThrows(OntologyAccessException.class, () -> catalog.join("AUG07_TST_CS_AUTHOR"));
  }
}
