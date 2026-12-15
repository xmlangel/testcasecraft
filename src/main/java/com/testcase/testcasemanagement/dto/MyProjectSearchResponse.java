package com.testcase.testcasemanagement.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * ICT-530: 여러 프로젝트 검색 결과. {@code byProject} 건수의 합은 {@code total} 과 같다.
 *
 * @param total 조건에 맞는 테스트케이스 수
 * @param byProject 검색한 프로젝트별 건수. 0 건인 프로젝트도 넣는다
 * @param items 이번 쪽의 케이스
 * @param hasMore 다음 쪽이 있으면 참
 */
public record MyProjectSearchResponse(
    long total,
    List<ProjectCount> byProject,
    List<Item> items,
    int page,
    int size,
    boolean hasMore) {

  public record ProjectCount(
      String projectId, String projectCode, String projectName, long count) {}

  public record Item(
      String id,
      String projectId,
      String projectCode,
      String projectName,
      String displayId,
      String name,
      LocalDateTime createdAt,
      String createdBy) {}
}
