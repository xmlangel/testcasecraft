package com.testcase.testcasemanagement.service.ontology;

import java.time.LocalDate;
import lombok.Builder;

/**
 * 테스트 케이스 조회 조건.
 *
 * <p>조회할 프로젝트는 여기에 없다. 조건은 LLM 이나 화면 입력에서 올 수 있지만 범위는 호출하는 코드가 정해야 하므로, {@link
 * OntologyQueryService#search} 의 인자로 따로 받는다.
 *
 * @param createdFrom 작성일 시작(KST, 포함)
 * @param createdTo 작성일 끝(KST, 포함)
 * @param folder 폴더 이름. 공백을 무시하고 견주며 하위 폴더까지 포함한다
 * @param result 마지막 실행 결과
 * @param latestExecution 참이면 결과가 있는 가장 최근 실행만 본다
 * @param keyword 제목·본문·스텝에 들어 있는 글자. 공백을 무시한다
 * @param groupBy 묶는 기준. 있으면 케이스 목록 대신 묶음별 건수를 낸다
 * @param countOnly 참이면 목록 없이 건수만 센다
 */
@Builder(toBuilder = true)
public record TestCaseQuery(
    LocalDate createdFrom,
    LocalDate createdTo,
    String author,
    String tag,
    String folder,
    Result result,
    boolean latestExecution,
    String keyword,
    GroupBy groupBy,
    boolean countOnly) {

  public enum Result {
    PASS,
    FAIL,
    BLOCKED,
    NOT_RUN
  }

  public enum GroupBy {
    TAG,
    AUTHOR,
    CREATED_DATE,
    RESULT,
    FOLDER,
    PROJECT
  }
}
