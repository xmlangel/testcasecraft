package com.testcase.testcasemanagement.service.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery.GroupBy;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery.Result;
import com.testcase.testcasemanagement.service.rag.RagQueryAnalyzer.QueryIntent;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * LLM 이 낸 슬롯을 검증해 조회 의도로 바꾼다.
 *
 * <p>LLM 의 답을 그대로 믿지 않는다. 프로젝트를 지목했는지, 지원하지 않는 조건이 있는지를 여기서 다시 보고, 걸리면 조회하지 않고 정해진 문구로 답하게 한다. 형식이
 * 틀리면 {@link IllegalArgumentException} 을 던져 분석 실패로 다루게 한다.
 *
 * <p>다른 프로젝트를 거절할 때 그 프로젝트가 실제로 있는지 확인하지 않는다. 확인하면 있는 이름과 없는 이름의 답이 달라져, 볼 수 없는 프로젝트의 존재가 드러난다.
 */
final class RagSlotInterpreter {

  static final String ANALYSIS_FAILED = "질문을 분석하지 못해 조회하지 않았습니다. 조건을 나누거나 표현을 바꿔 다시 질문해 주세요.";

  private static final Pattern ALL_PROJECTS =
      Pattern.compile("(모든|전체|다른|여러)\\s*프로젝트|프로젝트\\s*(별|마다)");
  private static final Pattern UUID_IN_TEXT =
      Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

  /** 「실행한 적이 없는」은 마지막 결과가 NOT_RUN 인 것과 다르다. 결과 행이 아예 없는 케이스를 세지 못한다. */
  private static final Pattern NEVER_EXECUTED =
      Pattern.compile("한\\s*번도.*(실행|수행)|(실행|수행)\\s*(한|된)\\s*적|(실행|수행)\\s*(이력|기록)\\s*(이|도)?\\s*없");

  private static final Set<String> CURRENT_PROJECT_WORDS =
      Set.of("이", "이프로젝트", "현재", "현재프로젝트", "해당프로젝트", "우리프로젝트", "null", "none");

  private RagSlotInterpreter() {}

  static QueryIntent interpret(JsonNode slots, String question, RagProjectScope scope) {
    if (slots == null || !slots.isObject() || !slots.path("kind").isTextual()) {
      throw new IllegalArgumentException("슬롯 형식이 아니다");
    }
    String kind = slots.path("kind").asText();
    boolean count = "count".equals(text(slots, "agg")) || text(slots, "group_by") != null;
    boolean asksForNumbers = "statistics".equals(kind) || ("testcases".equals(kind) && count);

    if (refersToOtherProject(text(slots, "project_ref"), question, scope, asksForNumbers)) {
      return refuse(otherProjectMessage(scope), "현재 프로젝트가 아닌 범위를 물었다");
    }

    return switch (kind) {
      case "statistics" -> {
        List<String> unsupported = unsupported(slots);
        yield unsupported.isEmpty()
            ? intent("전체 현황").needsStatistics(true).build()
            : refuseUnsupported(unsupported);
      }
      case "recent_results" -> intent("최근 실행 이력").needsRecentResults(true).build();
      case "generate" -> intent("테스트케이스 생성").needsTestCaseGeneration(true).build();
      case "other" -> intent("테스트케이스 조회가 아님").build();
      case "testcases" -> testCases(slots, question, count);
      default -> throw new IllegalArgumentException("모르는 kind: " + kind);
    };
  }

  static String otherProjectMessage(RagProjectScope scope) {
    return "현재 열려 있는 「%s」 프로젝트의 데이터만 조회할 수 있습니다. 다른 프로젝트는 그 프로젝트를 열고 질문해 주세요."
        .formatted(scope.name());
  }

  private static QueryIntent testCases(JsonNode slots, String question, boolean count) {
    List<String> unsupported = unsupported(slots);
    if (unsupported.isEmpty() && NEVER_EXECUTED.matcher(question).find()) {
      unsupported.add("실행한 적이 있는지 여부");
    }

    JsonNode filters = slots.path("filters");
    String keyword = text(filters, "keyword");
    String semantic = text(slots, "semantic_query");
    if (count && semantic != null && keyword == null) {
      // 뜻으로 찾은 결과는 상위 몇 건뿐이라 셀 수 없다. 질문에 적힌 낱말이면 글자 포함으로 센다.
      if (squeeze(question).contains(squeeze(semantic))) {
        keyword = semantic;
      } else {
        unsupported.add("뜻으로 찾은 결과의 개수(" + semantic + ")");
      }
      semantic = null;
    }
    if (!unsupported.isEmpty()) {
      return refuseUnsupported(unsupported);
    }

    LocalDate from = date(filters, "created_from");
    LocalDate to = date(filters, "created_to");
    if (from != null && to != null && from.isAfter(to)) {
      throw new IllegalArgumentException("작성일 범위가 거꾸로다");
    }
    TestCaseQuery query =
        TestCaseQuery.builder()
            .createdFrom(from)
            .createdTo(to)
            .author(text(filters, "author"))
            .tag(text(filters, "tag"))
            .folder(text(filters, "folder"))
            .result(enumValue(Result.class, text(filters, "result")))
            .latestExecution(filters.path("latest_execution").asBoolean(false))
            .keyword(keyword)
            .groupBy(groupBy(text(slots, "group_by")))
            .countOnly(count)
            .build();

    boolean fullList = slots.path("full_list").asBoolean(false);
    boolean hasCondition = hasCondition(query);
    if (semantic != null) {
      // 뜻으로 찾는 부분은 문서 검색이 맡는다. 조건이 함께 있으면 조건 조회 결과도 재료로 준다.
      return intent("뜻으로 찾기")
          .needsTestCaseSearch(true)
          .searchKeywords(List.of(semantic))
          .testCaseQuery(hasCondition ? query : null)
          .needsFullList(fullList)
          .build();
    }
    return intent("조건 조회")
        .testCaseQuery(query)
        .needsFullList(fullList)
        .skipDocumentSearch(true)
        .build();
  }

  private static boolean hasCondition(TestCaseQuery q) {
    return q.latestExecution()
        || Stream.of(
                q.createdFrom(),
                q.createdTo(),
                q.author(),
                q.tag(),
                q.folder(),
                q.result(),
                q.keyword())
            .anyMatch(value -> value != null);
  }

  private static boolean refersToOtherProject(
      String projectRef, String question, RagProjectScope scope, boolean asksForNumbers) {
    if (projectRef != null) {
      String ref = normalize(projectRef);
      boolean current =
          CURRENT_PROJECT_WORDS.contains(ref)
              || Stream.of(scope.id(), scope.name(), scope.code())
                  .filter(value -> value != null)
                  .map(RagSlotInterpreter::normalize)
                  .anyMatch(value -> value.equals(ref) || (value + "프로젝트").equals(ref));
      if (!current) {
        return true;
      }
    }
    // LLM 이 놓쳐도 코드가 잡는다. 목록 질문까지 막으면 「프로젝트별 권한 화면 테스트」 같은 질문이 막힌다.
    if (asksForNumbers && ALL_PROJECTS.matcher(question).find()) {
      return true;
    }
    if (question.toLowerCase(Locale.ROOT).matches("(?s).*(프로젝트|project).*")) {
      Matcher ids = UUID_IN_TEXT.matcher(question);
      while (ids.find()) {
        if (!ids.group().equalsIgnoreCase(scope.id())) {
          return true;
        }
      }
    }
    return false;
  }

  private static List<String> unsupported(JsonNode slots) {
    List<String> conditions = new ArrayList<>();
    slots.path("unsupported").forEach(node -> conditions.add(node.asText()));
    conditions.removeIf(String::isBlank);
    return conditions;
  }

  private static QueryIntent refuseUnsupported(List<String> unsupported) {
    return refuse(
        "아직 지원하지 않는 조건이 있어 조회하지 않았습니다: %s\n\n지금은 작성일, 작성자, 태그, 폴더, 마지막 실행 결과, 최근 실행, 글자 포함 조건으로 조회할 수 있습니다."
            .formatted(String.join(", ", unsupported)),
        "지원하지 않는 조건");
  }

  private static QueryIntent refuse(String message, String reason) {
    return intent(reason).directAnswer(message).skipDocumentSearch(true).build();
  }

  private static QueryIntent.QueryIntentBuilder intent(String reason) {
    return QueryIntent.builder().searchKeywords(new ArrayList<>()).justification(reason);
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.path(field);
    if (!value.isTextual()) {
      return null;
    }
    String text = value.asText().trim();
    return text.isEmpty() || "null".equalsIgnoreCase(text) ? null : text;
  }

  private static LocalDate date(JsonNode filters, String field) {
    String value = text(filters, field);
    try {
      return value == null ? null : LocalDate.parse(value);
    } catch (java.time.format.DateTimeParseException e) {
      throw new IllegalArgumentException("날짜 형식이 아니다: " + value, e);
    }
  }

  private static GroupBy groupBy(String value) {
    GroupBy groupBy = enumValue(GroupBy.class, value);
    if (groupBy == GroupBy.PROJECT) {
      throw new IllegalArgumentException("채팅에서는 프로젝트로 묶을 수 없다");
    }
    return groupBy;
  }

  private static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
    return value == null ? null : Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
  }

  private static String normalize(String value) {
    return value.replaceAll("[\\s_-]+", "").toLowerCase(Locale.ROOT);
  }

  private static String squeeze(String value) {
    return value.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
  }
}
