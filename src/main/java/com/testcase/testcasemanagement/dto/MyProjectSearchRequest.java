package com.testcase.testcasemanagement.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * ICT-530: 여러 프로젝트 테스트케이스 검색 조건. 비운 조건은 쓰지 않는다.
 *
 * @param keyword 제목·본문·스텝에 들어 있는 글자. 공백은 무시한다
 * @param createdFrom 작성일 시작(KST, 포함)
 * @param createdTo 작성일 끝(KST, 포함)
 * @param author 작성자
 * @param tag 태그
 * @param projectIds 검색할 프로젝트. 비우면 볼 수 있는 프로젝트 전체
 * @param memberOnly true 면 구성원으로 등록된 프로젝트만
 * @param page 0 부터 센다
 * @param size 한 쪽의 케이스 수. 1~200
 */
public record MyProjectSearchRequest(
    String keyword,
    LocalDate createdFrom,
    LocalDate createdTo,
    String author,
    String tag,
    List<String> projectIds,
    boolean memberOnly,
    Integer page,
    Integer size) {}
