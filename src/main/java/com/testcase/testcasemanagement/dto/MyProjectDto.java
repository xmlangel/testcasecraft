package com.testcase.testcasemanagement.dto;

/**
 * ICT-530: 프로필 「내 프로젝트」 탭의 한 행.
 *
 * <p>projectRole 은 프로젝트 구성원으로 등록된 역할, organizationRole 은 프로젝트가 속한 조직에서의 역할이다. 둘 다 없으면 시스템 관리자 권한으로만
 * 보이는 프로젝트이며 member 가 false 다.
 */
public record MyProjectDto(
    String id,
    String code,
    String name,
    String organizationId,
    String organizationName,
    String projectRole,
    String organizationRole,
    boolean member,
    long testCaseCount) {}
