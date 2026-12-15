package com.testcase.testcasemanagement.service.rag;

import com.testcase.testcasemanagement.service.ontology.OntologyQueryResult;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 조회 결과를 답변 프롬프트에 실을 글로 바꾼다. 적용한 조건을 함께 적어 잘못 해석한 질문이 답변에 드러나게 한다. */
final class RagQueryResultFormatter {

  private static final DateTimeFormatter MINUTES = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

  private RagQueryResultFormatter() {}

  static String format(TestCaseQuery query, OntologyQueryResult result, RagProjectScope scope) {
    StringBuilder text = new StringBuilder();
    text.append("- 조회 범위: 「").append(scope.name()).append("」 프로젝트\n");
    text.append("- 적용한 조건: ").append(conditions(query)).append('\n');
    text.append("- 조건에 맞는 테스트 케이스: ").append(result.total()).append("건\n");
    if (result.rows().isEmpty()) {
      return text.toString();
    }
    if (result.truncated()) {
      text.append("- 아래 표는 앞의 ").append(result.rows().size()).append("행만 보인 것이다\n");
    }
    text.append('\n').append(query.groupBy() != null ? groups(query, result) : cases(result));
    return text.toString();
  }

  private static String conditions(TestCaseQuery q) {
    List<String> parts = new ArrayList<>();
    if (q.createdFrom() != null || q.createdTo() != null) {
      parts.add(
          "작성일 %s ~ %s (KST)"
              .formatted(
                  q.createdFrom() != null ? q.createdFrom() : "처음",
                  q.createdTo() != null ? q.createdTo() : "지금"));
    }
    add(parts, "작성자", q.author());
    add(parts, "태그", q.tag());
    add(parts, "폴더(하위 포함)", q.folder());
    if (q.latestExecution()) {
      parts.add("결과가 있는 가장 최근 실행");
    }
    add(parts, "마지막 실행 결과", q.result());
    add(parts, "글자 포함(제목·본문·스텝, 띄어쓰기 무시)", q.keyword());
    return parts.isEmpty() ? "없음(프로젝트 전체)" : String.join(", ", parts);
  }

  private static void add(List<String> parts, String label, Object value) {
    if (value != null) {
      parts.add(label + " = " + value);
    }
  }

  private static String groups(TestCaseQuery query, OntologyQueryResult result) {
    String label =
        switch (query.groupBy()) {
          case TAG -> "태그";
          case AUTHOR -> "작성자";
          case CREATED_DATE -> "작성일";
          case RESULT -> "마지막 결과";
          case FOLDER -> "폴더";
          case PROJECT -> "프로젝트";
        };
    StringBuilder table = new StringBuilder("| " + label + " | 케이스 수 |\n|---|---|\n");
    for (Map<String, Object> row : result.rows()) {
      table.append(line(row.get("group_key"), row.get("case_count")));
    }
    return table.toString();
  }

  private static String cases(OntologyQueryResult result) {
    boolean withResult = result.rows().get(0).containsKey("result");
    StringBuilder table =
        new StringBuilder(
            withResult
                ? "| ID | 제목 | 작성 시각(KST) | 작성자 | 결과 | 실행 |\n|---|---|---|---|---|---|\n"
                : "| ID | 제목 | 작성 시각(KST) | 작성자 |\n|---|---|---|---|\n");
    for (Map<String, Object> row : result.rows()) {
      Object created = row.get("created_at");
      String createdText = created instanceof LocalDateTime at ? at.format(MINUTES) : "";
      table.append(
          withResult
              ? line(
                  row.get("display_id"),
                  row.get("name"),
                  createdText,
                  row.get("created_by"),
                  row.get("result"),
                  row.get("execution_name"))
              : line(row.get("display_id"), row.get("name"), createdText, row.get("created_by")));
    }
    return table.toString();
  }

  private static String line(Object... cells) {
    StringBuilder line = new StringBuilder("|");
    for (Object cell : cells) {
      String value = cell == null ? "" : cell.toString();
      line.append(' ')
          .append(value.replace("|", "\\|").replaceAll("\\s*[\\r\\n]+\\s*", " "))
          .append(" |");
    }
    return line.append('\n').toString();
  }
}
