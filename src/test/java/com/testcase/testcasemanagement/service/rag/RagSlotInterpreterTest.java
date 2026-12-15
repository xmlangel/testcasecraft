package com.testcase.testcasemanagement.service.rag;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery;
import com.testcase.testcasemanagement.service.rag.RagQueryAnalyzer.QueryIntent;
import java.time.LocalDate;
import java.util.List;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/** LLM 이 낸 슬롯을 그대로 믿지 않고 다시 검사하는 동작을 고정한다. */
public class RagSlotInterpreterTest {

  private static final RagProjectScope SCOPE =
      new RagProjectScope("11111111-1111-1111-1111-111111111111", "ONTOVIA 2.0", "ONTS");

  private static QueryIntent interpret(String question, String slots) {
    try {
      return RagSlotInterpreter.interpret(new ObjectMapper().readTree(slots), question, SCOPE);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new AssertionError(e);
    }
  }

  @DataProvider
  public Object[][] otherProjects() {
    return new Object[][] {
      {
        "AgensGraph 프로젝트 TC 몇 개야",
        "{'kind':'testcases','project_refs':['AgensGraph'],'agg':'count'}"
      },
      {"없는이름 프로젝트 TC 몇 개야", "{'kind':'testcases','project_refs':['없는이름'],'agg':'count'}"},
      {"모든 프로젝트 TC 보여줘", "{'kind':'testcases','project_refs':['ALL'],'agg':'list'}"},
      // 「프로젝트」라는 말 없이 이름만 나열한 경우. 현재 프로젝트가 섞여 있어도 전체를 거절한다.
      {"ONTS 와 P2 의 케이스를 모두 보여줘", "{'kind':'testcases','project_refs':['ONTS','P2'],'agg':'list'}"},
      {"ONTS 와 P2 의 케이스를 모두 보여줘", "{'kind':'testcases','project_refs':['ALL'],'agg':'list'}"},
      {"P2, ONTS 비교", "{'kind':'statistics','project_refs':['ALL']}"},
      // LLM 이 프로젝트를 놓친 경우
      {"모든 프로젝트에서 어제 작성한 TC 개수", "{'kind':'testcases','project_refs':[],'agg':'count'}"},
      {"프로젝트별 TC 수", "{'kind':'testcases','project_refs':[],'group_by':'folder'}"},
      {"전체 프로젝트 통과율", "{'kind':'statistics','project_refs':[]}"},
      {
        "프로젝트 22222222-2222-2222-2222-222222222222 의 TC",
        "{'kind':'testcases','project_refs':[],'agg':'list'}"
      },
    };
  }

  @Test(dataProvider = "otherProjects", description = "다른 프로젝트를 물으면 있든 없든 같은 문구로 거절한다")
  public void refusesOtherProjects(String question, String slots) {
    QueryIntent intent = interpret(question, slots.replace('\'', '"'));

    assertEquals(intent.getDirectAnswer(), RagSlotInterpreter.otherProjectMessage(SCOPE));
    assertNull(intent.getTestCaseQuery(), "조회를 만들지 않는다");
    assertFalse(intent.isNeedsStatistics());
    assertTrue(intent.isSkipDocumentSearch(), "문서도 찾지 않는다");
  }

  @DataProvider
  public Object[][] currentProject() {
    return new Object[][] {
      {"이 프로젝트 TC 몇 개야", "{'kind':'testcases','project_refs':['이 프로젝트'],'agg':'count'}"},
      {"ONTOVIA 2.0 프로젝트 TC", "{'kind':'testcases','project_refs':['ontovia 2.0'],'agg':'list'}"},
      {"ONTS 프로젝트 TC", "{'kind':'testcases','project_refs':['ONTS 프로젝트'],'agg':'list'}"},
      {
        "프로젝트별 권한 화면 테스트 있어?",
        "{'kind':'testcases','project_refs':[],'semantic_query':'프로젝트별 권한','agg':'list'}"
      },
    };
  }

  @Test(dataProvider = "currentProject", description = "현재 프로젝트를 묻는 질문은 막지 않는다")
  public void allowsCurrentProject(String question, String slots) {
    assertNull(interpret(question, slots.replace('\'', '"')).getDirectAnswer(), question);
  }

  @Test(description = "조건을 조회 객체로 옮긴다")
  public void mapsFilters() {
    QueryIntent intent =
        interpret(
            "어제 작성한 TC 중 스키마분석 들어간 것",
            """
            {"kind":"testcases","project_refs":[],"unsupported":[],
             "filters":{"created_from":"2026-12-14","created_to":"2026-12-14","result":"fail",
                        "latest_execution":true,"keyword":"스키마분석"},
             "group_by":null,"agg":"list"}""");

    TestCaseQuery query = intent.getTestCaseQuery();
    assertEquals(query.createdFrom(), LocalDate.of(2026, 12, 14));
    assertEquals(query.keyword(), "스키마분석");
    assertEquals(query.result(), TestCaseQuery.Result.FAIL);
    assertTrue(query.latestExecution());
    assertFalse(query.countOnly());
    assertTrue(intent.isSkipDocumentSearch(), "조건만으로 답이 정해진다");
  }

  @Test(description = "지원하지 않는 조건은 숫자 대신 안내로 답한다")
  public void explainsUnsupportedConditions() {
    QueryIntent priority =
        interpret(
            "우선순위가 HIGH 인 TC 몇 개야",
            "{\"kind\":\"testcases\",\"unsupported\":[\"우선순위 HIGH\"],\"agg\":\"count\"}");
    assertTrue(priority.getDirectAnswer().contains("우선순위 HIGH"));
    assertNull(priority.getTestCaseQuery());

    // LLM 이 「실행한 적 없음」을 NOT_RUN 으로 바꿔치기한 실제 사례. 139건을 2건으로 답했다.
    QueryIntent neverRun =
        interpret(
            "한 번도 실행하지 않은 TC 몇 개야",
            "{\"kind\":\"testcases\",\"unsupported\":[],\"filters\":{\"result\":\"NOT_RUN\"},\"agg\":\"count\"}");
    assertNotNull(neverRun.getDirectAnswer());
    assertNull(neverRun.getTestCaseQuery());
  }

  @Test(description = "개수를 묻는데 뜻 검색으로 분류하면 질문에 적힌 낱말을 글자 포함으로 센다")
  public void countsByKeywordInsteadOfMeaning() {
    QueryIntent intent =
        interpret(
            "스키마 분석 포함된 TC 몇 개야",
            "{\"kind\":\"testcases\",\"semantic_query\":\"스키마 분석\",\"agg\":\"count\"}");
    assertEquals(intent.getTestCaseQuery().keyword(), "스키마 분석");
    assertTrue(intent.getTestCaseQuery().countOnly());

    QueryIntent rephrased =
        interpret(
            "로그인이 안 되는 상황을 보는 TC 몇 개야",
            "{\"kind\":\"testcases\",\"semantic_query\":\"인증 실패\",\"agg\":\"count\"}");
    assertNotNull(rephrased.getDirectAnswer(), "질문에 없는 말로 센 숫자는 내지 않는다");
  }

  @Test(description = "뜻으로 찾는 질문은 문서 검색으로 보낸다")
  public void sendsMeaningToDocumentSearch() {
    QueryIntent intent =
        interpret(
            "연결 정보 수정과 관련된 테스트 있어?",
            "{\"kind\":\"testcases\",\"semantic_query\":\"연결 정보 수정\",\"agg\":\"list\"}");
    assertFalse(intent.isSkipDocumentSearch());
    assertEquals(intent.getSearchKeywords(), List.of("연결 정보 수정"));
    assertNull(intent.getTestCaseQuery(), "조건이 없으면 전체 목록을 조회하지 않는다");
  }

  @Test(description = "형식이 틀리면 분석 실패로 다룬다")
  public void rejectsMalformedSlots() {
    for (String slots :
        List.of(
            "[]",
            "{}",
            "{\"kind\":\"drop\"}",
            "{\"kind\":\"testcases\",\"filters\":{\"created_from\":\"어제\"}}",
            "{\"kind\":\"testcases\",\"filters\":{\"result\":\"BROKEN\"}}",
            "{\"kind\":\"testcases\",\"group_by\":\"project\"}")) {
      expectThrows(IllegalArgumentException.class, () -> interpret("질문", slots));
    }
  }

  @Test(description = "현황 질문에 지원하지 않는 조건이 있으면 전체 현황으로 바꿔 답하지 않는다")
  public void refusesUnsupportedStatistics() {
    QueryIntent intent =
        interpret("요구사항별 커버리지 알려줘", "{\"kind\":\"statistics\",\"unsupported\":[\"요구사항별 커버리지\"]}");

    assertFalse(intent.isNeedsStatistics());
    assertTrue(intent.getDirectAnswer().contains("요구사항별 커버리지"));
  }

  @Test(description = "현황 질문에 조건이 있으면 전체 숫자 대신 조건에 맞는 건수를 조회한다")
  public void countsWhenStatisticsHasConditions() {
    QueryIntent intent =
        interpret(
            "kim 이 12월 14일부터 작성한 케이스 현황",
            "{'kind':'statistics','filters':{'author':'kim','created_from':'2026-12-14'},'agg':'list'}"
                .replace('\'', '"'));

    assertFalse(intent.isNeedsStatistics());
    assertEquals(intent.getTestCaseQuery().author(), "kim");
    assertEquals(intent.getTestCaseQuery().createdFrom(), LocalDate.of(2026, 12, 14));
    assertTrue(intent.getTestCaseQuery().countOnly());
  }

  @Test(description = "최근 실행이나 묶음 기준도 현황의 조건으로 본다")
  public void countsWhenStatisticsHasLatestExecutionOrGroup() {
    for (String slots :
        List.of(
            "{'kind':'statistics','filters':{'latest_execution':true}}",
            "{'kind':'statistics','group_by':'tag'}")) {
      QueryIntent intent = interpret("현황", slots.replace('\'', '"'));
      assertFalse(intent.isNeedsStatistics(), slots);
      assertNotNull(intent.getTestCaseQuery(), slots);
    }
  }

  @Test(description = "최근 실행 이력에 조건이나 지원하지 않는 조건이 있으면 조회하지 않는다")
  public void refusesConditionedRecentResults() {
    for (String slots :
        List.of(
            "{'kind':'recent_results','filters':{'author':'kim'}}",
            "{'kind':'recent_results','unsupported':['kim']}")) {
      QueryIntent intent = interpret("kim 의 최근 실행 이력", slots.replace('\'', '"'));
      assertFalse(intent.isNeedsRecentResults(), slots);
      assertTrue(intent.getDirectAnswer().contains("kim"), slots);
    }
  }

  @Test(description = "조건 없는 최근 실행 이력은 latest_execution 이 켜져 있어도 조회한다")
  public void keepsPlainRecentResults() {
    QueryIntent intent =
        interpret(
            "최근 실행 이력 보여줘",
            "{'kind':'recent_results','filters':{'latest_execution':true}}".replace('\'', '"'));

    assertTrue(intent.isNeedsRecentResults());
    assertNull(intent.getDirectAnswer());
  }

  @Test(description = "최근 실행에서 실패한 케이스를 물으면 이력이 아니라 케이스를 조회한다")
  public void findsCasesByLatestResult() {
    String slots = "{'kind':'recent_results','filters':{'result':'FAIL'},'agg':'list'}";
    QueryIntent intent = interpret("최근 실행에서 실패한 TC", slots.replace('\'', '"'));

    assertNull(intent.getDirectAnswer());
    assertEquals(intent.getTestCaseQuery().result(), TestCaseQuery.Result.FAIL);
    assertTrue(intent.getTestCaseQuery().latestExecution());
    for (String question : List.of("실패한 실행 이력 보여줘", "어제 실행에서 실패한 TC")) {
      QueryIntent refused = interpret(question, slots.replace('\'', '"'));
      assertNotNull(refused.getDirectAnswer(), question);
      assertNull(refused.getTestCaseQuery(), question);
    }
  }

  @Test(description = "실행일을 LLM 이 빠뜨려도 기간과 무관한 이력을 주지 않는다")
  public void refusesRecentResultsWithDateInQuestion() {
    for (String question :
        List.of("어제 실행한 이력 보여줘", "지난주 실행 이력", "최근 3일 동안의 실행 이력", "12월 14일 실행 이력")) {
      QueryIntent intent = interpret(question, "{\"kind\":\"recent_results\",\"filters\":{}}");
      assertFalse(intent.isNeedsRecentResults(), question);
      assertTrue(intent.getDirectAnswer().contains("실행일"), question);
    }
  }

  @Test(description = "현재 프로젝트 이름을 LLM 이 조건으로 넣으면 빼고, 질문이 조건이라고 말했으면 남긴다")
  public void dropsCurrentProjectNameFromConditions() {
    String tag = "{\"kind\":\"testcases\",\"filters\":{\"tag\":\"ONTS\"},\"agg\":\"count\"}";
    String keyword =
        "{\"kind\":\"testcases\",\"filters\":{\"keyword\":\"ONTS\"},\"agg\":\"count\"}";

    assertNull(interpret("ONTS 케이스 몇 개야", tag).getTestCaseQuery().tag());
    assertNull(interpret("ONTS 케이스 몇 개야", keyword).getTestCaseQuery().keyword());
    assertEquals(interpret("ONTS 태그 케이스 몇 개야", tag).getTestCaseQuery().tag(), "ONTS");
    assertEquals(
        interpret("ONTS 라는 단어가 들어간 케이스 몇 개야", keyword).getTestCaseQuery().keyword(), "ONTS");
  }

  @Test(description = "프로젝트를 말하지 않은 질문은 LLM 이 ALL 을 붙여도 거절하지 않는다")
  public void ignoresAllWithoutProjectInQuestion() {
    for (String question : List.of("테스트 현황 알려줘", "전체 통과율 알려줘", "이 프로젝트 전체 통과율", "ONTS 전체 통과율")) {
      QueryIntent intent =
          interpret(question, "{\"kind\":\"statistics\",\"project_refs\":[\"ALL\"]}");
      assertNull(intent.getDirectAnswer(), question);
      assertTrue(intent.isNeedsStatistics(), question);
    }
    assertEquals(
        interpret("A 프로젝트와 B 프로젝트 비교", "{\"kind\":\"statistics\",\"project_refs\":[\"ALL\"]}")
            .getDirectAnswer(),
        RagSlotInterpreter.otherProjectMessage(SCOPE));
  }

  @Test(description = "조건이 붙은 통과율은 결과별 건수를 조회한다")
  public void groupsByResultForConditionedRate() {
    QueryIntent intent =
        interpret("smoke 태그 케이스의 통과율", "{\"kind\":\"statistics\",\"filters\":{\"tag\":\"smoke\"}}");
    assertEquals(intent.getTestCaseQuery().groupBy(), TestCaseQuery.GroupBy.RESULT);
    assertEquals(intent.getTestCaseQuery().tag(), "smoke");
  }
}
