// src/main/java/com/testcase/testcasemanagement/config/i18n/TranslationKeyDataInitializer.java
package com.testcase.testcasemanagement.config.i18n;

import com.testcase.testcasemanagement.config.i18n.keys.*;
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
public class TranslationKeyDataInitializer {

  /** ICT-519: 번역 시드 JSON(classpath:i18n/seed/) 적재기. */
  private final I18nSeedFileLoader seedFiles;

  // 아래는 저장소를 직접 쓰는 옛 형태라 JSON 으로 옮기지 않았다(ICT-519 범위 밖).
  // 2026-06-09 즐겨찾기/개인 북마크 기능
  private final BookmarkKeysInitializer bookmarkKeysInitializer;
  private final ProjectSettingsKeysInitializer projectSettingsKeysInitializer;
  // 2026-08-03 화면 ID 배지 (기획 문서 docs/screen_spec 의 화면 구분)
  private final ScreenIdKeysInitializer screenIdKeysInitializer;

  // 2026-09-03 에이전트 연동 설정 탭
  private final AgentConnectionKeysInitializer agentConnectionKeysInitializer;
  private final RequirementKeysInitializer requirementKeysInitializer;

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
    log.info("번역 키 데이터 초기화 중...");

    step("authKeysInitializer", () -> seedFiles.keys("auth"));
    step("commonKeysInitializer", () -> seedFiles.keys("common"));
    step("dashboardKeysInitializer", () -> seedFiles.keys("dashboard"));
    step("organizationKeysInitializer", () -> seedFiles.keys("organization"));
    step("projectKeysInitializer", () -> seedFiles.keys("project"));
    step("testCaseKeysInitializer", () -> seedFiles.keys("test-case"));
    step("testExecutionKeysInitializer", () -> seedFiles.keys("test-execution"));
    step("testPlanKeysInitializer", () -> seedFiles.keys("test-plan"));
    step(
        "testResultKeysInitializer",
        () -> {
          seedFiles.keys("test-result");
          seedFiles.labelTableKeys(ExportLabels.TABLE, "testResult");
        });
    step("userManagementKeysInitializer", () -> seedFiles.keys("user-management"));
    step("mailKeysInitializer", () -> seedFiles.keys("mail"));
    step("ragKeysInitializer", () -> seedFiles.keys("rag"));
    step("attachmentKeysInitializer", () -> seedFiles.keys("attachment"));
    step("schedulerKeysInitializer", () -> seedFiles.keys("scheduler"));
    step("exploratorySessionKeysInitializer", () -> seedFiles.keys("exploratory-session"));

    step("translationManagementKeysInitializer", () -> seedFiles.keys("translation-management"));
    step(
        "jiraIntegrationKeysInitializer",
        () -> {
          seedFiles.keys("jira-integration");
          seedFiles.labelTableKeys(JiraCommentLabels.TABLE, "jira");
        });
    step("extendedUIKeysInitializer", () -> seedFiles.keys("extended-ui"));
    step("googleKeysInitializer", () -> seedFiles.keys("google"));

    // 2026-06-06 i18n 전수 감사 누락분 (481건)
    step("i18nGapKeysInitializer", () -> seedFiles.keys("i18n-gap"));
    // 2026-06-06 하드코딩 래핑 신설 키 (712건)
    step("i18nHardcodedKeysInitializer", () -> seedFiles.keys("i18n-hardcoded"));

    // 2026-06-09 즐겨찾기/개인 북마크 기능
    step("bookmarkKeysInitializer", bookmarkKeysInitializer::initialize);
    step("projectSettingsKeysInitializer", projectSettingsKeysInitializer::initialize);

    // 2026-08-03 화면 ID 배지
    step("screenIdKeysInitializer", screenIdKeysInitializer::initialize);

    // 2026-09-03 에이전트 연동 설정 탭
    step("agentConnectionKeysInitializer", agentConnectionKeysInitializer::initialize);

    // 2026-10-11 요구사항 관리
    step("requirementKeysInitializer", requirementKeysInitializer::initialize);

    log.info("번역 키 데이터 초기화 완료");
  }
}
