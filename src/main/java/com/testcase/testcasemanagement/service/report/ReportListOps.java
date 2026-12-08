package com.testcase.testcasemanagement.service.report;

import com.testcase.testcasemanagement.dto.TestResultReportDto;
import java.time.LocalDateTime;
import java.util.*;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * ICT-521: 리포트 목록에 쓰는 정렬과 태그 필터. TestResultReportService 에서 옮겨 왔다.
 *
 * <p>상태가 없는 순수 함수만 둔다. 상세 리포트·전체 케이스 목록·DTO 변환이 함께 쓴다.
 */
public final class ReportListOps {

  private ReportListOps() {}

  /** 정렬 적용 */
  public static List<TestResultReportDto> applySorting(
      List<TestResultReportDto> cases, String sortBy, String sortDirection) {
    if (sortBy == null) return cases;

    Comparator<TestResultReportDto> comparator = null;

    switch (sortBy) {
      case "testCaseName":
        comparator =
            Comparator.comparing(
                TestResultReportDto::getTestCaseName,
                Comparator.nullsLast(String::compareToIgnoreCase));
        break;
      case "result":
        comparator =
            Comparator.comparing(
                TestResultReportDto::getResult, Comparator.nullsLast(String::compareToIgnoreCase));
        break;
      case "executedAt":
        comparator =
            Comparator.comparing(
                TestResultReportDto::getExecutedAt, Comparator.nullsLast(LocalDateTime::compareTo));
        break;
      default:
        return cases; // 지원하지 않는 정렬 필드
    }

    if ("desc".equalsIgnoreCase(sortDirection)) {
      comparator = comparator.reversed();
    }

    return cases.stream().sorted(comparator).collect(Collectors.toList());
  }

  /**
   * ICT-427: 태그 필터 정규화 — null·공백 제거 후 소문자화. DB 쿼리(LOWER(tag) IN)와 Java 비교가 같은 기준을 쓰도록 여기서 한 번에 맞춘다.
   */
  public static List<String> normalizeTagFilter(List<String> tags) {
    if (tags == null || tags.isEmpty()) return Collections.emptyList();
    return tags.stream()
        .filter(Objects::nonNull)
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .map(s -> s.toLowerCase())
        .distinct()
        .collect(Collectors.toList());
  }

  /** ICT-427: 결과 태그가 필터 태그 중 하나라도 일치하면 통과(OR, 대소문자 무시) */
  public static boolean matchesTagFilter(
      Collection<String> resultTags, List<String> normalizedTagFilter) {
    if (normalizedTagFilter.isEmpty()) return true;
    if (resultTags == null || resultTags.isEmpty()) return false;
    return resultTags.stream()
        .filter(Objects::nonNull)
        .map(t -> t.trim().toLowerCase())
        .anyMatch(normalizedTagFilter::contains);
  }

  /** ICT-427: 결과 태그를 정렬된 목록으로 변환 (엔티티는 Set 이라 순서가 들쭉날쭉해 화면 표시가 흔들린다) */
  public static List<String> toSortedTagList(Collection<String> tags) {
    if (tags == null || tags.isEmpty()) return Collections.emptyList();
    return tags.stream().filter(Objects::nonNull).sorted().collect(Collectors.toList());
  }

  /** ICT-427: DTO 목록에 태그 필터 적용 (모집단 기반 경로용) */
  public static List<TestResultReportDto> applyTagFilterToDtos(
      List<TestResultReportDto> dtos, List<String> tags) {
    List<String> tagFilter = normalizeTagFilter(tags);
    if (tagFilter.isEmpty()) return dtos;
    return dtos.stream()
        .filter(dto -> matchesTagFilter(dto.getTags(), tagFilter))
        .collect(Collectors.toList());
  }
}
