package com.testcase.testcasemanagement.service.ontology;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 온톨로지의 클래스·속성·관계를 실제 테이블과 열로 바꿔 준다.
 *
 * <p>온톨로지 파일에는 사용자 비밀번호, API 키, 토큰 열의 정의도 들어 있다. 그래서 파일에 있다고 모두 열지 않고 {@link #QUERYABLE} 에 적은 것만
 * 내준다. 나머지는 이름이 맞아도 {@link OntologyAccessException} 으로 거부한다.
 */
@Component
public class OntologyCatalog {

  static final String ONTOLOGY_PATH = "ontology/testcasecraft-ontology.json";
  static final String MAPPING_PATH = "ontology/testcasecraft-mapping.json";

  /** 조회를 허용한 클래스와 속성. 새 질문을 받으려면 여기에 먼저 더한다. */
  static final Map<String, Set<String>> QUERYABLE =
      Map.of(
          "TST_CS",
          Set.of(
              "TST_CS_ID",
              "PRJCT_ID",
              "UP_FLDR_ID",
              "TYPE_CD",
              "DSPLY_ID",
              "TST_CS_NM",
              "DESC",
              "PRCNDT",
              "PSTCND",
              "EXPT_RSLT",
              "CRT_DT",
              "CRT_PRSN_NM"),
          "TST_CS_TAG",
          Set.of("TST_CS_ID", "TAG_NM"),
          "TST_STP",
          Set.of("TST_CS_ID", "STP_DESC", "EXPT_RSLT"),
          "TST_EXCN",
          Set.of("EXCN_ID", "PRJCT_ID", "EXCN_NM", "CRT_DT"),
          "TST_RSLT",
          Set.of("TST_RSLT_ID", "TST_CS_ID", "TST_EXCN_ID", "TST_RSLT_STTS", "TST_EXCN_DT"));

  /** 글자 포함 검색의 대상 속성. 식별자와 코드값은 뺀다. */
  static final List<String> CASE_TEXT_ATTRIBUTES =
      List.of("TST_CS_NM", "DESC", "PRCNDT", "PSTCND", "EXPT_RSLT");

  static final List<String> STEP_TEXT_ATTRIBUTES = List.of("STP_DESC", "EXPT_RSLT");

  /** 관계 하나의 조인 정보. {@code table.column = refTable.refColumn} 이다. */
  public record Join(String table, String column, String refTable, String refColumn) {}

  private final JsonNode mapping;

  public OntologyCatalog(ObjectMapper objectMapper) {
    this.mapping = read(objectMapper, MAPPING_PATH);
  }

  static JsonNode read(ObjectMapper objectMapper, String path) {
    try (InputStream in = new ClassPathResource(path).getInputStream()) {
      return objectMapper.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException("온톨로지 파일을 읽지 못했다: " + path, e);
    }
  }

  public String table(String className) {
    if (!QUERYABLE.containsKey(className)) {
      throw new OntologyAccessException("Class is not queryable: " + className);
    }
    return mapping.path("classes").path(className).path("table").asText();
  }

  public String column(String className, String attribute) {
    Set<String> allowed = QUERYABLE.get(className);
    if (allowed == null || !allowed.contains(attribute)) {
      throw new OntologyAccessException(
          "Attribute is not queryable: " + className + "." + attribute);
    }
    return mapping
        .path("classes")
        .path(className)
        .path("attributes")
        .path(attribute)
        .path("column")
        .asText();
  }

  /** 두 클래스를 잇는 관계를 찾는다. 양쪽 클래스가 모두 허용돼 있어야 한다. */
  public Join join(String relationLabel) {
    JsonNode relation = mapping.path("relations").path(relationLabel);
    if (relation.isMissingNode()
        || !QUERYABLE.containsKey(relation.path("source").asText())
        || !QUERYABLE.containsKey(relation.path("target").asText())) {
      throw new OntologyAccessException("Relation is not queryable: " + relationLabel);
    }
    return new Join(
        relation.path("table").asText(),
        relation.path("column").asText(),
        relation.path("refTable").asText(),
        relation.path("refColumn").asText());
  }
}
