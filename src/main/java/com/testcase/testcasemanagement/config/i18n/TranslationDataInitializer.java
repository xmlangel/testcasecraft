// src/main/java/com/testcase/testcasemanagement/config/i18n/TranslationDataInitializer.java
package com.testcase.testcasemanagement.config.i18n;

import com.testcase.testcasemanagement.config.i18n.translations.*;
import com.testcase.testcasemanagement.util.ExportLabels;
import com.testcase.testcasemanagement.util.JiraCommentLabels;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
public class TranslationDataInitializer {

  /** ICT-519: 번역 시드 JSON(classpath:i18n/seed/) 적재기. */
  private final I18nSeedFileLoader seedFiles;

  // 아래는 저장소를 직접 쓰는 옛 형태라 JSON 으로 옮기지 않았다(ICT-519 범위 밖).
  // 2026-06-09 즐겨찾기/개인 북마크 기능
  private final KoreanBookmarkTranslations koreanBookmarkTranslations;
  private final EnglishBookmarkTranslations englishBookmarkTranslations;
  private final KoreanProjectSettingsTranslations koreanProjectSettingsTranslations;
  private final EnglishProjectSettingsTranslations englishProjectSettingsTranslations;

  // 2026-09-03 에이전트 연동 설정 탭
  private final KoreanAgentConnectionTranslations koreanAgentConnectionTranslations;
  private final EnglishAgentConnectionTranslations englishAgentConnectionTranslations;
  private final AgentConnectionHintRevisions agentConnectionHintRevisions;
  private final KoreanRequirementTranslations koreanRequirementTranslations;
  private final EnglishRequirementTranslations englishRequirementTranslations;
  // 2026-08-03 화면 ID 배지
  private final KoreanScreenIdTranslations koreanScreenIdTranslations;
  private final EnglishScreenIdTranslations englishScreenIdTranslations;

  /**
   * 시딩 중 영속성 컨텍스트를 비우기 위한 것. 같은 트랜잭션을 유지하므로 롤백 성질은 그대로다.
   *
   * <p>왜 필요한가 — 헬퍼가 항목마다 `findBy...` 로 조회하는데, JPA 는 조회 전에 보류 중인 변경을 flush 하고 관리 중인 엔티티를 dirty check
   * 한다. 컨텍스트가 커질수록 이 비용이 커져 뒤 단계가 앞 단계보다 느려진다. 실측에서 같은 분량의 한국어 49초 대 영어 75초로 벌어졌다.
   */
  @PersistenceContext private EntityManager entityManager;

  private void step(String label, Runnable body) {
    long started = System.currentTimeMillis();
    body.run();
    entityManager.flush();
    entityManager.clear();
    log.debug("  {} {}ms", label, System.currentTimeMillis() - started);
  }

  @Transactional
  public void initialize() {
    log.info("기본 번역 데이터 초기화 중...");

    // Initialize Korean translations
    log.info("한국어 번역 초기화 시작");
    step(
        "koreanTranslationManagementTranslations",
        () -> seedFiles.translations("ko", "translation-management"));
    step(
        "koreanJiraIntegrationTranslations",
        () -> {
          seedFiles.translations("ko", "jira-integration");
          seedFiles.labelTableTranslations(JiraCommentLabels.TABLE, "ko");
        });
    step("koreanTestExecutionTranslations", () -> seedFiles.translations("ko", "test-execution"));
    step(
        "koreanTestResultTranslations",
        () -> {
          seedFiles.translations("ko", "test-result");
          seedFiles.labelTableTranslations(ExportLabels.TABLE, "ko");
        });
    step(
        "koreanLoginDashboardAndProjectTranslations",
        () -> seedFiles.translations("ko", "login-dashboard-and-project"));
    step(
        "koreanTestCaseAndAutomationTranslations",
        () -> seedFiles.translations("ko", "test-case-and-automation"));
    step(
        "koreanOrganizationAndUserManagementTranslations",
        () -> seedFiles.translations("ko", "organization-and-user-management"));
    step(
        "koreanAdvancedFeaturesAndCommonUITranslations",
        () -> seedFiles.translations("ko", "advanced-features-and-common-ui"));
    log.info("한국어 번역 초기화 완료");

    // Initialize English translations
    log.info("영어 번역 초기화 시작");
    step(
        "englishTranslationManagementTranslations",
        () -> seedFiles.translations("en", "translation-management"));
    step(
        "englishJiraIntegrationTranslations",
        () -> {
          seedFiles.translations("en", "jira-integration");
          seedFiles.labelTableTranslations(JiraCommentLabels.TABLE, "en");
        });
    step("englishTestExecutionTranslations", () -> seedFiles.translations("en", "test-execution"));
    step(
        "englishTestResultTranslations",
        () -> {
          seedFiles.translations("en", "test-result");
          seedFiles.labelTableTranslations(ExportLabels.TABLE, "en");
        });
    step(
        "englishLoginDashboardAndProjectTranslations",
        () -> seedFiles.translations("en", "login-dashboard-and-project"));
    step(
        "englishTestCaseAndAutomationTranslations",
        () -> seedFiles.translations("en", "test-case-and-automation"));
    step(
        "englishOrganizationAndUserManagementTranslations",
        () -> seedFiles.translations("en", "organization-and-user-management"));
    step(
        "englishAdvancedFeaturesAndCommonUITranslations",
        () -> seedFiles.translations("en", "advanced-features-and-common-ui"));
    log.info("영어 번역 초기화 완료");

    // 2026-06-06 i18n 전수 감사 누락분 (481건 × ko/en)
    step("koreanI18nGapTranslations", () -> seedFiles.translations("ko", "i18n-gap"));
    step("englishI18nGapTranslations", () -> seedFiles.translations("en", "i18n-gap"));

    // 2026-06-06 하드코딩 래핑 신설 키 (712건 × ko/en)
    step("koreanI18nHardcodedTranslations", () -> seedFiles.translations("ko", "i18n-hardcoded"));
    step("englishI18nHardcodedTranslations", () -> seedFiles.translations("en", "i18n-hardcoded"));

    // 2026-06-09 즐겨찾기/개인 북마크 기능
    step("koreanBookmarkTranslations", koreanBookmarkTranslations::initialize);
    step("englishBookmarkTranslations", englishBookmarkTranslations::initialize);
    step("koreanProjectSettingsTranslations", koreanProjectSettingsTranslations::initialize);
    step("englishProjectSettingsTranslations", englishProjectSettingsTranslations::initialize);

    // 2026-09-03 에이전트 연동 설정 탭
    step("koreanAgentConnectionTranslations", koreanAgentConnectionTranslations::initialize);
    step("englishAgentConnectionTranslations", englishAgentConnectionTranslations::initialize);
    // 시드 뒤에 돈다 — 이미 심어진 옛 문구를 새 문구로 정정한다(손댄 값은 남긴다)
    step("agentConnectionHintRevisions", agentConnectionHintRevisions::initialize);

    // 2026-10-11 요구사항 관리
    step("koreanRequirementTranslations", koreanRequirementTranslations::initialize);
    step("englishRequirementTranslations", englishRequirementTranslations::initialize);

    // 2026-08-03 화면 ID 배지
    step("koreanScreenIdTranslations", koreanScreenIdTranslations::initialize);
    step("englishScreenIdTranslations", englishScreenIdTranslations::initialize);

    log.info("번역 데이터 초기화 완료");
  }
}
