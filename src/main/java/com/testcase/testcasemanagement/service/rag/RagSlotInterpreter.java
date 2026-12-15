package com.testcase.testcasemanagement.service.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery.GroupBy;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery.Result;
import com.testcase.testcasemanagement.service.rag.RagQueryAnalyzer.QueryIntent;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
  private static final Pattern ANY_PROJECT_WORD =
      Pattern.compile("프로젝트|project", Pattern.CASE_INSENSITIVE);
  private static final Pattern THIS_PROJECT = Pattern.compile("(이|현재|해당|우리)\\s*프로젝트");
  private static final Pattern RATE = Pattern.compile("(통과|성공|실패)\\s*[율률]");
  private static final Pattern HISTORY = Pattern.compile("이력|기록");
  private static final Pattern DATE_IN_TEXT =
      Pattern.compile(
          "어제|오늘|그제|그저께|(이번|지난|저번)\\s*(주|달)|\\d+\\s*(일|주|개월|달)\\s*(전|동안|간|이내)|\\d+\\s*월|\\d+\\s*일|\\d{4}-\\d{1,2}");

  /** 값이 현재 프로젝트 이름과 같아도 조건으로 받아들이는 말. 「P1 태그 케이스」의 P1 은 태그다. */
  private static final Map<String, Pattern> CONDITION_WORDS =
      Map.of(
          "tag", Pattern.compile("태그|tag", Pattern.CASE_INSENSITIVE),
          "folder", Pattern.compile("폴더|folder", Pattern.CASE_INSENSITIVE),
          "keyword", Pattern.compile("단어|글자|낱말|들어간|들어가|포함|검색"));

  private static final Pattern UUID_IN_TEXT =
      Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

  /** 「실행한 적이 없는」은 마지막 결과가 NOT_RUN 인 것과 다르다. 결과 행이 아예 없는 케이스를 세지 못한다. */
  private static final Pattern NEVER_EXECUTED =
      Pattern.compile("한\\s*번도.*(실행|수행)|(실행|수행)\\s*(한|된)\\s*적|(실행|수행)\\s*(이력|기록)\\s*(이|도)?\\s*없");

  private static final Set<String> CURRENT_PROJECT_WORDS =
      Set.of("이", "이프로젝트", "현재", "현재프로젝트", "해당프로젝트", "우리프로젝트", "null", "none");

  private RagSlotInterpreter() {}

  static QueryIntent interpret(JsonNode rawSlots, String question, RagProjectScope scope) {
    if (rawSlots == null || !rawSlots.isObject() || !rawSlots.path("kind").isTextual()) {
      throw new IllegalArgumentException("슬롯 형식이 아니다");
    }
    JsonNode slots = withoutProjectNameAsCondition(rawSlots, question, scope);
    String kind = slots.path("kind").asText();
    boolean count = "count".equals(text(slots, "agg")) || text(slots, "group_by") != null;
    boolean asksForNumbers = "statistics".equals(kind) || ("testcases".equals(kind) && count);

    if (refersToOtherProject(projectRefs(slots), question, scope, asksForNumbers)) {
      return refuse(otherProjectMessage(scope), "현재 프로젝트가 아닌 범위를 물었다");
    }

    return switch (kind) {
      case "statistics" -> statistics(slots, question);
      case "recent_results" -> recentResults(slots, question);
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

  /** 전체 현황은 조건을 반영하지 못한다. 조건이 있으면 조건에 맞는 케이스를 세는 조회로 돌린다. */
  private static QueryIntent statistics(JsonNode slots, String question) {
    boolean latestExecution = slots.path("filters").path("latest_execution").asBoolean(false);
    if (conditions(slots).isEmpty() && !latestExecution && text(slots, "group_by") == null) {
      List<String> unsupported = unsupported(slots);
      return unsupported.isEmpty()
          ? intent("전체 현황").needsStatistics(true).build()
          : refuseUnsupported(unsupported);
    }
    return testCases(slots, question, true);
  }

  /** 최근 실행 이력은 조건을 받지 않는다. latest_execution 은 「최근 실행」이라는 말 자체라 조건으로 보지 않는다. */
  private static QueryIntent recentResults(JsonNode slots, String question) {
    if (asksForCasesByLatestResult(slots, question)) {
      ObjectNode copy = slots.deepCopy();
      ((ObjectNode) copy.get("filters")).put("latest_execution", true);
      return testCases(copy, question, "count".equals(text(slots, "agg")));
    }
    List<String> unsupported = unsupported(slots);
    conditions(slots).forEach(value -> unsupported.add("최근 실행 이력의 조건(" + value + ")"));
    if (unsupported.isEmpty() && DATE_IN_TEXT.matcher(question).find()) {
      // LLM 이 실행일을 빠뜨리면 기간과 무관한 이력을 그 기간의 이력처럼 답하게 된다.
      unsupported.add("실행일");
    }
    return unsupported.isEmpty()
        ? intent("최근 실행 이력").needsRecentResults(true).build()
        : refuseUnsupported(unsupported);
  }

  /** 「최근 실행에서 실패한 TC」는 이력이 아니라 케이스를 묻는다. 결과 말고 다른 조건이 있으면 뜻이 갈리므로 제외한다. */
  private static boolean asksForCasesByLatestResult(JsonNode slots, String question) {
    String result = text(slots.path("filters"), "result");
    return result != null
        && conditions(slots).equals(List.of(result))
        && !HISTORY.matcher(question).find()
        && !DATE_IN_TEXT.matcher(question).find();
  }

  /** 「P1 케이스 몇 개야」의 P1 을 LLM 이 태그로 넣는 일이 있다. 현재 프로젝트를 가리킨 말이면 조건에서 뺀다. */
  private static JsonNode withoutProjectNameAsCondition(
      JsonNode slots, String question, RagProjectScope scope) {
    if (!slots.path("filters").isObject()) {
      return slots;
    }
    JsonNode copy = slots.deepCopy();
    ObjectNode filters = (ObjectNode) copy.get("filters");
    CONDITION_WORDS.forEach(
        (field, words) -> {
          String value = text(filters, field);
          if (value != null
              && isCurrentProjectName(value, scope)
              && !words.matcher(question).find()) {
            filters.putNull(field);
          }
        });
    return copy;
  }

  private static List<String> conditions(JsonNode slots) {
    JsonNode filters = slots.path("filters");
    return Stream.concat(
            Stream.of("created_from", "created_to", "author", "tag", "folder", "result", "keyword")
                .map(field -> text(filters, field)),
            Stream.of(text(slots, "semantic_query")))
        .filter(Objects::nonNull)
        .distinct()
        .toList();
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
    Result result = enumValue(Result.class, text(filters, "result"));
    GroupBy groupBy = groupBy(text(slots, "group_by"));
    if (count && groupBy == null && result == null && RATE.matcher(question).find()) {
      // 건수만 주면 비율을 답할 수 없다. 마지막 결과별 건수를 준다.
      groupBy = GroupBy.RESULT;
    }
    TestCaseQuery query =
        TestCaseQuery.builder()
            .createdFrom(from)
            .createdTo(to)
            .author(text(filters, "author"))
            .tag(text(filters, "tag"))
            .folder(text(filters, "folder"))
            .result(result)
            .latestExecution(filters.path("latest_execution").asBoolean(false))
            .keyword(keyword)
            .groupBy(groupBy)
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
      List<String> projectRefs, String question, RagProjectScope scope, boolean asksForNumbers) {
    if (projectRefs.stream().anyMatch(ref -> isOtherProject(ref, question, scope))) {
      return true;
    }
    // LLM 이 놓쳐도 코드가 잡는다. 목록 질문까지 막으면 「프로젝트별 권한 화면 테스트」 같은 질문이 막힌다.
    if (asksForNumbers && ALL_PROJECTS.matcher(question).find()) {
      return true;
    }
    if (ANY_PROJECT_WORD.matcher(question).find()) {
      Matcher ids = UUID_IN_TEXT.matcher(question);
      while (ids.find()) {
        if (!ids.group().equalsIgnoreCase(scope.id())) {
          return true;
        }
      }
    }
    return false;
  }

  /** 하나라도 현재 프로젝트가 아니면 질문 전체를 거절한다. 일부만 답하면 나머지가 없다는 뜻으로 읽힌다. */
  private static boolean isOtherProject(String projectRef, String question, RagProjectScope scope) {
    if ("ALL".equalsIgnoreCase(projectRef)) {
      // LLM 은 「전체 통과율」처럼 프로젝트를 말하지 않은 질문에도 ALL 을 붙인다. 질문에 근거가 있을 때만 받아들인다.
      // 놓치더라도 조회 범위는 현재 프로젝트로 고정되어 있다.
      return ALL_PROJECTS.matcher(question).find()
          || listsWithCurrentProject(question, scope)
          || (ANY_PROJECT_WORD.matcher(question).find() && !THIS_PROJECT.matcher(question).find());
    }
    String ref = normalize(projectRef);
    return !CURRENT_PROJECT_WORDS.contains(ref) && !isCurrentProjectName(ref, scope);
  }

  private static boolean isCurrentProjectName(String value, RagProjectScope scope) {
    String name = normalize(value);
    return Stream.of(scope.id(), scope.name(), scope.code())
        .filter(Objects::nonNull)
        .map(RagSlotInterpreter::normalize)
        .anyMatch(current -> current.equals(name) || (current + "프로젝트").equals(name));
  }

  /** 「P1 과 P2 의 케이스」처럼 현재 프로젝트를 다른 이름과 나란히 말했는지. 「P1 전체 통과율」은 해당하지 않는다. */
  private static boolean listsWithCurrentProject(String question, RagProjectScope scope) {
    String connector = "\\s*(과|와|이랑|랑|하고|및|,|/|&)\\s*";
    return Stream.of(scope.name(), scope.code())
        .filter(value -> value != null && !value.isBlank())
        .map(value -> "(?<![\\p{L}\\p{N}])" + Pattern.quote(value))
        .anyMatch(
            name ->
                Pattern.compile(name + connector + "|" + connector + name, Pattern.CASE_INSENSITIVE)
                    .matcher(question)
                    .find());
  }

  private static List<String> projectRefs(JsonNode slots) {
    List<String> refs = new ArrayList<>();
    slots.path("project_refs").forEach(node -> refs.add(node.asText().trim()));
    refs.removeIf(String::isBlank);
    return refs;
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
