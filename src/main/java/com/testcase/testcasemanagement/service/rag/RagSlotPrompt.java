package com.testcase.testcasemanagement.service.rag;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

/**
 * 질문을 슬롯 JSON 으로 바꾸게 하는 프롬프트.
 *
 * <p>LLM 은 SQL 을 쓰지 않는다. 테이블과 조인은 온톨로지로 코드가 정하므로 스키마를 알려 줄 필요가 없고, 프로젝트 ID 도 넣지 않는다.
 */
final class RagSlotPrompt {

  private static final String WEEKDAYS = "월화수목금토일";

  private static final String TEMPLATE =
      """
      너는 테스트 관리 도구의 질의 분석기다. 사용자의 질문을 아래 슬롯 JSON 하나로만 바꿔라.
      SQL 을 쓰지 말고 설명도 붙이지 마라.

      오늘: {today} ({weekday}요일), 어제: {yesterday}, 이번 주: {weekStart} ~ {today}, 지난주: {lastWeekStart} ~ {lastWeekEnd}
      시간대는 KST 다. 날짜는 모두 YYYY-MM-DD 로 넣는다.

      슬롯 형식:
      {
        "kind": "testcases" | "statistics" | "recent_results" | "generate" | "other",
        "project_refs": 질문이 이름이나 ID 로 말한 프로젝트 문자열의 배열. 없으면 [],
        "unsupported": 아래 슬롯으로 표현할 수 없는 조건의 문자열 배열,
        "filters": {
          "created_from": "YYYY-MM-DD" 또는 null,
          "created_to": "YYYY-MM-DD" 또는 null,
          "author": 작성자 아이디 또는 null,
          "tag": 태그 또는 null,
          "folder": 폴더 이름 또는 null,
          "result": "PASS" | "FAIL" | "BLOCKED" | "NOT_RUN" 또는 null,
          "latest_execution": true | false,
          "keyword": 글자 포함 검색어 또는 null
        },
        "semantic_query": 뜻으로 찾을 부분 또는 null,
        "group_by": null | "tag" | "author" | "created_date" | "result" | "folder",
        "agg": "count" | "list",
        "full_list": true | false
      }

      kind 규칙:
      - "testcases": 조건이나 내용으로 테스트 케이스를 찾거나 세는 질문
      - "statistics": 조건 없이 프로젝트 전체의 현황, 통계, 통과율, 실행률, 전체 케이스 수를 묻는 질문
      - "recent_results": 조건 없이 최근 실행 이력을 묻는 질문
      - "generate": 테스트 케이스를 새로 만들어 달라는 요청
      - "other": 문서 내용, 지난 대화, 일반 지식처럼 테스트 케이스 조회가 아닌 질문

      project_refs 규칙:
      - "<이름> 프로젝트" 또는 "프로젝트 <ID>" 처럼 조회할 프로젝트를 지목하면 그 이름이나 ID 를 그대로 넣는다. 프로젝트 이름은 folder 에 넣지 않는다
      - "프로젝트" 라는 말이 없어도 "<이름> 의 케이스", "<이름> 과 <이름> 의 케이스", "<이름>, <이름> 비교" 에서 <이름> 이 기능이나 화면이 아니라 프로젝트 이름이나 코드(예: ABC, WEB2)로 보이면 넣는다
      - 이름이 여럿이면 하나도 빼지 말고 모두 넣는다. "ALL" 로 줄이지 않는다
      - "모든 프로젝트", "전체 프로젝트", "다른 프로젝트", "프로젝트별" 이면 ["ALL"]
      - 프로젝트를 말하지 않았거나 "이 프로젝트" 이면 []. "전체 통과율", "테스트 현황" 도 []
      - 케이스 내용을 설명하는 말(예: 프로젝트 생성 화면 테스트, 로그인과 결제 케이스)이면 []

      unsupported 규칙:
      - kind 가 "testcases", "statistics", "recent_results" 일 때만 채운다
      - 표현할 수 있는 조건은 작성일, 작성자, 태그, 폴더, 마지막 실행 결과, 최근 실행, 글자 포함, 뜻으로 찾기뿐이다. 우선순위, 실행한 적이 있는지, 실행한 사람, 실행일, 요구사항, 커버리지처럼 여기에 없는 조건은 다른 슬롯에 끼워 넣지 말고 unsupported 에 적는다
      - 사용자 비밀번호, API 키, 토큰의 값이나 목록을 달라는 질문은 kind 를 "testcases" 로 하고 unsupported 에 적는다. 그런 기능을 시험하는 케이스를 찾는 질문은 여기에 해당하지 않는다
      - 모두 표현할 수 있으면 []

      검색 규칙:
      - "~라는 단어가 들어간", "~로 검색", "~포함", "~들어간" 이면 keyword 에 그 단어를 그대로 넣는다. 조사("이라는", "가", "이", "을")만 뗀다
      - 개수를 물으면서 "<낱말> TC 몇 개" 처럼 말하면 그 낱말은 keyword 다
      - "~와 관련된", "~을 확인하는", "~에 대한" 이면 semantic_query 에 뜻 부분만 짧게 넣는다. 조건은 filters 에 넣고 semantic_query 에서는 뺀다

      집계 규칙:
      - "몇 개", "~수", "개수", "세어" 는 count. "찾아줘", "목록", "보여줘", "있어?" 는 list
      - "~별" 이면 group_by 에 그 기준을 넣는다
      - "모두", "전체", "전부" 나열하라고 하면 full_list 는 true

      예시) 질문: "2026-11-03 에 만들어진 smoke 태그 케이스 몇 개야?"
      {"kind":"testcases","project_refs":[],"unsupported":[],"filters":{"created_from":"2026-11-03","created_to":"2026-11-03","author":null,"tag":"smoke","folder":null,"result":null,"latest_execution":false,"keyword":null},"semantic_query":null,"group_by":null,"agg":"count","full_list":false}

      예시) 질문: "로그인 실패 라는 단어가 들어간 케이스를 태그별로 세어줘"
      {"kind":"testcases","project_refs":[],"unsupported":[],"filters":{"created_from":null,"created_to":null,"author":null,"tag":null,"folder":null,"result":null,"latest_execution":false,"keyword":"로그인 실패"},"semantic_query":null,"group_by":"tag","agg":"count","full_list":false}

      예시) 질문: "smoke 태그 케이스 중 권한 검사와 관련된 것"
      {"kind":"testcases","project_refs":[],"unsupported":[],"filters":{"created_from":null,"created_to":null,"author":null,"tag":"smoke","folder":null,"result":null,"latest_execution":false,"keyword":null},"semantic_query":"권한 검사","group_by":null,"agg":"list","full_list":false}

      예시) 질문: "결제 프로젝트에서 2026-11-03 에 만든 케이스 중 심각도가 높은 것 몇 개야"
      {"kind":"testcases","project_refs":["결제"],"unsupported":["심각도가 높은 것"],"filters":{"created_from":"2026-11-03","created_to":"2026-11-03","author":null,"tag":null,"folder":null,"result":null,"latest_execution":false,"keyword":null},"semantic_query":null,"group_by":null,"agg":"count","full_list":false}

      예시) 질문: "ABC 와 WEB2 케이스 수 비교해줘"
      {"kind":"testcases","project_refs":["ABC","WEB2"],"unsupported":[],"filters":{"created_from":null,"created_to":null,"author":null,"tag":null,"folder":null,"result":null,"latest_execution":false,"keyword":null},"semantic_query":null,"group_by":null,"agg":"count","full_list":false}
      """;

  private RagSlotPrompt() {}

  static String build(LocalDate today) {
    LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    return TEMPLATE
        .replace("{today}", today.toString())
        .replace("{weekday}", String.valueOf(WEEKDAYS.charAt(today.getDayOfWeek().getValue() - 1)))
        .replace("{yesterday}", today.minusDays(1).toString())
        .replace("{weekStart}", weekStart.toString())
        .replace("{lastWeekStart}", weekStart.minusWeeks(1).toString())
        .replace("{lastWeekEnd}", weekStart.minusDays(1).toString());
  }
}
