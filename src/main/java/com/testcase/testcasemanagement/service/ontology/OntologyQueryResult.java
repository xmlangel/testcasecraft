package com.testcase.testcasemanagement.service.ontology;

import java.util.List;
import java.util.Map;

/**
 * 조회 결과.
 *
 * @param total 조건에 맞는 테스트 케이스 수. 목록이 잘려도 이 값은 전체 건수다
 * @param rows 목록 또는 묶음별 건수. 건수만 물었으면 비어 있다
 * @param truncated 상한 때문에 {@code rows} 가 전부가 아니면 참
 */
public record OntologyQueryResult(long total, List<Map<String, Object>> rows, boolean truncated) {}
