// src/main/java/com/testcase/testcasemanagement/config/i18n/translations/KoreanI18nGapTranslations.java
package com.testcase.testcasemanagement.config.i18n.translations;

import com.testcase.testcasemanagement.config.i18n.I18nSeedIndex;
import com.testcase.testcasemanagement.repository.LanguageRepository;
import com.testcase.testcasemanagement.repository.TranslationKeyRepository;
import com.testcase.testcasemanagement.repository.TranslationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 2026-06-06 i18n 전수 감사 누락분 — ko 번역 (481건). */
@Slf4j
@Component
@RequiredArgsConstructor
public class KoreanI18nGapTranslations {

  private final I18nSeedIndex seedIndex;
  private final LanguageRepository languageRepository;
  private final TranslationKeyRepository translationKeyRepository;
  private final TranslationRepository translationRepository;

  public void initialize() {
    String languageCode = "ko";
    String createdBy = "system";

    createTranslationIfNotExists(
        "admin.globalDoc.jobHistoryFailed", languageCode, "작업 이력을 불러오지 못했습니다.", createdBy);
    createTranslationIfNotExists(
        "admin.globalDoc.message.fetchFailed", languageCode, "공통 문서를 불러오지 못했습니다.", createdBy);
    createTranslationIfNotExists(
        "admin.globalDoc.summary.fetchFailed", languageCode, "분석 결과 조회에 실패했습니다.", createdBy);
    createTranslationIfNotExists(
        "admin.globalDoc.summary.notReady", languageCode, "아직 요약을 확인할 수 없습니다.", createdBy);
    createTranslationIfNotExists(
        "admin.llmConfig.tab.globalDocuments", languageCode, "RAG 공통 문서", createdBy);
    createTranslationIfNotExists("admin.llmConfig.tab.system", languageCode, "시스템 설정", createdBy);
    createTranslationIfNotExists("admin.llmTemplate.cancel", languageCode, "취소", createdBy);
    createTranslationIfNotExists(
        "admin.llmTemplate.chunkBatchSize", languageCode, "배치 크기", createdBy);
    createTranslationIfNotExists(
        "admin.llmTemplate.chunkBatchSizeHelper", languageCode, "한 번에 처리할 청크 개수", createdBy);
    createTranslationIfNotExists(
        "admin.llmTemplate.description",
        languageCode,
        "RAG 문서 분석 시 사용되는 기본 설정입니다. UI와 Backend 스케줄러가 공통으로 사용합니다.",
        createdBy);
    createTranslationIfNotExists("admin.llmTemplate.edit", languageCode, "수정", createdBy);
    createTranslationIfNotExists(
        "admin.llmTemplate.lastModified", languageCode, "마지막 수정: {0}", createdBy);
    createTranslationIfNotExists("admin.llmTemplate.maxTokens", languageCode, "최대 토큰", createdBy);
    createTranslationIfNotExists(
        "admin.llmTemplate.message.updateFailed", languageCode, "LLM 템플릿 업데이트 실패", createdBy);
    createTranslationIfNotExists(
        "admin.llmTemplate.message.updated", languageCode, "LLM 분석 템플릿이 업데이트되었습니다", createdBy);
    createTranslationIfNotExists(
        "admin.llmTemplate.pauseAfterBatch", languageCode, "배치마다 일시정지", createdBy);
    createTranslationIfNotExists(
        "admin.llmTemplate.promptTemplate", languageCode, "프롬프트 템플릿", createdBy);
    createTranslationIfNotExists(
        "admin.llmTemplate.promptTemplateHelper",
        languageCode,
        "{chunk_text} 플레이스홀더를 사용하세요",
        createdBy);
    createTranslationIfNotExists("admin.llmTemplate.save", languageCode, "저장", createdBy);
    createTranslationIfNotExists("admin.llmTemplate.temperature", languageCode, "온도", createdBy);
    createTranslationIfNotExists(
        "admin.llmTemplate.title", languageCode, "🤖 LLM 청크 분석 기본 템플릿", createdBy);
    createTranslationIfNotExists(
        "admin.systemSettings.fetchError", languageCode, "설정을 불러오는데 실패했습니다.", createdBy);
    createTranslationIfNotExists(
        "admin.systemSettings.ragTitle", languageCode, "RAG 시스템 설정", createdBy);
    createTranslationIfNotExists(
        "admin.systemSettings.ragToggleDesc",
        languageCode,
        "이 설정을 끄면 시스템 전체에서 RAG 기능 및 LLM 호출이 비활성화됩니다. RAG 시스템이 불안정하거나 유지보수가 필요할 때 사용하세요.",
        createdBy);
    createTranslationIfNotExists(
        "admin.systemSettings.ragToggleTitle", languageCode, "RAG 기능 활성화 상태", createdBy);
    createTranslationIfNotExists(
        "admin.systemSettings.vectorWriteTitle", languageCode, "벡터 색인", createdBy);
    createTranslationIfNotExists(
        "admin.systemSettings.vectorWriteDesc",
        languageCode,
        "이 설정을 끄면 새 벡터를 만드는 작업만 멈춥니다. 문서 업로드·분석·임베딩 생성과 테스트케이스·대화 색인이 중지되고, 이미 색인된 자료로 질문하는 것은 그대로"
            + " 됩니다. 임베딩 비용을 묶어 두거나 색인을 잠시 멈출 때 사용하세요.",
        createdBy);
    createTranslationIfNotExists(
        "admin.systemSettings.vectorWriteRagOff",
        languageCode,
        "RAG 기능이 꺼져 있어 이 설정은 적용되지 않습니다. 질문과 색인이 모두 중지된 상태입니다.",
        createdBy);
    createTranslationIfNotExists(
        "admin.systemSettings.vectorWriteOffNotice",
        languageCode,
        "색인이 멈춘 동안 추가하거나 수정한 테스트케이스는 검색 결과에 반영되지 않습니다. 다시 켜도 그 사이 변경분은 자동으로 따라잡지 않으므로 필요하면 문서를 다시"
            + " 분석해야 합니다.",
        createdBy);
    createTranslationIfNotExists(
        "admin.systemSettings.vectorWriteToggleDescription",
        languageCode,
        "벡터 색인 활성화 토글",
        createdBy);
    createTranslationIfNotExists(
        "admin.systemSettings.saveError", languageCode, "설정 저장에 실패했습니다.", createdBy);
    createTranslationIfNotExists(
        "admin.systemSettings.saveSuccess", languageCode, "시스템 설정이 성공적으로 저장되었습니다.", createdBy);
    createTranslationIfNotExists("attachments.button.preview", languageCode, "미리보기", createdBy);
    createTranslationIfNotExists(
        "attachments.error.previewError", languageCode, "미리보기를 생성할 수 없습니다.", createdBy);
    createTranslationIfNotExists("autoSave.error", languageCode, "자동 저장에 실패했습니다.", createdBy);
    createTranslationIfNotExists("common.add", languageCode, "추가", createdBy);
    createTranslationIfNotExists("common.backToProjects", languageCode, "프로젝트 목록으로 이동", createdBy);
    createTranslationIfNotExists("common.boolean.no", languageCode, "아니오", createdBy);
    createTranslationIfNotExists("common.boolean.yes", languageCode, "예", createdBy);
    createTranslationIfNotExists("common.button.back", languageCode, "뒤로가기", createdBy);
    createTranslationIfNotExists("common.button.next", languageCode, "다음", createdBy);
    createTranslationIfNotExists("common.button.previous", languageCode, "이전", createdBy);
    createTranslationIfNotExists("common.button.search", languageCode, "검색", createdBy);
    createTranslationIfNotExists("common.confirmDelete", languageCode, "삭제하시겠습니까?", createdBy);
    createTranslationIfNotExists("common.content", languageCode, "내용", createdBy);
    createTranslationIfNotExists("common.copied", languageCode, "복사됨!", createdBy);
    createTranslationIfNotExists("common.copy", languageCode, "복사", createdBy);
    createTranslationIfNotExists("common.description", languageCode, "버그 설명", createdBy);
    createTranslationIfNotExists("common.disabled", languageCode, "비활성화됨", createdBy);
    createTranslationIfNotExists("common.duration", languageCode, "수행 시간", createdBy);
    createTranslationIfNotExists("common.enabled", languageCode, "활성화됨", createdBy);
    createTranslationIfNotExists(
        "common.errors.invalidIssueKey", languageCode, "유효하지 않은 이슈 키입니다.", createdBy);
    createTranslationIfNotExists(
        "common.errors.noAssociatedExecution",
        languageCode,
        "연결된 테스트 실행 정보를 찾을 수 없습니다.",
        createdBy);
    createTranslationIfNotExists(
        "common.errors.noDataFound", languageCode, "데이터를 찾을 수 없습니다.", createdBy);
    createTranslationIfNotExists(
        "common.errors.noExecutionForIssue",
        languageCode,
        "해당 이슈와 연결된 최근 테스트 결과가 없습니다.",
        createdBy);
    createTranslationIfNotExists(
        "common.errors.serverError", languageCode, "서버와의 통신 중 오류가 발생했습니다.", createdBy);
    createTranslationIfNotExists("common.exitFullscreen", languageCode, "전체화면 종료", createdBy);
    createTranslationIfNotExists("common.expectedResult", languageCode, "기대 결과", createdBy);
    createTranslationIfNotExists("common.folder", languageCode, "폴더", createdBy);
    createTranslationIfNotExists("common.fullscreen", languageCode, "전체화면", createdBy);
    createTranslationIfNotExists("common.hide", languageCode, "숨기기", createdBy);
    createTranslationIfNotExists("common.hideAll", languageCode, "모두 숨김", createdBy);
    createTranslationIfNotExists("common.loadingMore", languageCode, "더 불러오는 중...", createdBy);
    createTranslationIfNotExists("common.name", languageCode, "이름", createdBy);
    createTranslationIfNotExists("common.next", languageCode, "다음", createdBy);
    createTranslationIfNotExists("common.noMoreData", languageCode, "모든 데이터를 불러왔습니다.", createdBy);
    createTranslationIfNotExists(
        "common.pagination.rowsPerPage", languageCode, "페이지당 행:", createdBy);
    createTranslationIfNotExists("common.previous", languageCode, "이전", createdBy);
    createTranslationIfNotExists("common.processing", languageCode, "처리 중...", createdBy);
    createTranslationIfNotExists("common.redirecting.failed", languageCode, "연결 실패", createdBy);
    createTranslationIfNotExists(
        "common.redirecting.processing", languageCode, "연관 데이터 조회 중...", createdBy);
    createTranslationIfNotExists("common.refresh", languageCode, "새로고침", createdBy);
    createTranslationIfNotExists("header.nav.globalDashboard", languageCode, "전체 대시보드", createdBy);
    createTranslationIfNotExists("testPlan.workspace.detailHintPlan", languageCode, "플랜을 고르면 상세가 여기에 열립니다.", createdBy);
    createTranslationIfNotExists("common.reset", languageCode, "기본값", createdBy);
    createTranslationIfNotExists("common.saveError", languageCode, "저장 중 오류가 발생했습니다.", createdBy);
    createTranslationIfNotExists("common.saveSuccess", languageCode, "저장되었습니다.", createdBy);
    createTranslationIfNotExists("common.saving", languageCode, "Saving...", createdBy);
    createTranslationIfNotExists("common.search", languageCode, "검색", createdBy);
    createTranslationIfNotExists("common.showAll", languageCode, "모두 표시", createdBy);
    createTranslationIfNotExists("common.steps", languageCode, "테스트 절차", createdBy);
    createTranslationIfNotExists("common.testcase", languageCode, "테스트케이스", createdBy);
    createTranslationIfNotExists("common.title", languageCode, "제목", createdBy);
    createTranslationIfNotExists("common.type", languageCode, "유형", createdBy);
    createTranslationIfNotExists("common.update", languageCode, "수정", createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.dialog.missionPlaceholder",
        languageCode,
        "차터 내용을 마크다운으로 작성하세요.",
        createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.empty", languageCode, "등록된 차터가 없습니다.", createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.error.checkFields", languageCode, "필수 항목을 확인해 주세요.", createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.error.missionRequired", languageCode, "내용은 필수입니다.", createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.error.titleRequired", languageCode, "차터 이름은 필수입니다.", createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.examples.login.goal",
        languageCode,
        "- 목표: 일반/특수 사용자 로그인 안정성 검증",
        createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.examples.login.notes",
        languageCode,
        "- 주의점: 토큰 유효성, 다국어 처리, 네트워크 지연",
        createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.examples.login.resources",
        languageCode,
        "- 자원: 테스트 계정, Postman, 개발자 도구",
        createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.examples.templateTitle", languageCode, "작성 예시 (로그인 기능)", createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.guide.formula",
        languageCode,
        "무엇을(Target) + 어떤 자원으로(Resources) + 무엇을 찾을 것인지(Information)",
        createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.guide.show", languageCode, "작성 가이드 보기", createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.guide.title", languageCode, "차터 기본형 템플릿", createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.principles.focus",
        languageCode,
        "한 번에 한 임무 집중: 세션 중 몰입 환경 확보",
        createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.principles.riskBased",
        languageCode,
        "리스크 기반 접근: 고위험 영역에 집중 배치",
        createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.principles.specificity",
        languageCode,
        "적정 수준의 구체성: 테스트 방향을 제시할 수 있을 정도",
        createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.principles.title", languageCode, "차터 설계 원칙", createdBy);
    createTranslationIfNotExists(
        "exploratory.debrief.action.finalSubmit", languageCode, "SUBMIT FOR REVIEW", createdBy);
    createTranslationIfNotExists(
        "exploratory.debrief.evaluation.achievement", languageCode, "차터 달성도", createdBy);
    createTranslationIfNotExists(
        "exploratory.debrief.evaluation.nextCharter", languageCode, "후속 액션 / 다음 차터 제안", createdBy);
    createTranslationIfNotExists(
        "exploratory.debrief.evaluation.summary", languageCode, "세션 전체 평가", createdBy);
    createTranslationIfNotExists(
        "exploratory.debrief.section.artifacts", languageCode, "산출물 및 증적", createdBy);
    createTranslationIfNotExists(
        "exploratory.debrief.section.bugs", languageCode, "발견된 버그", createdBy);
    createTranslationIfNotExists(
        "exploratory.debrief.section.notes", languageCode, "테스트 수행 노트", createdBy);
    createTranslationIfNotExists(
        "exploratory.debrief.section.tests", languageCode, "구조화된 테스트", createdBy);
    createTranslationIfNotExists(
        "exploratory.detail.empty", languageCode, "Select a session to view details", createdBy);
    createTranslationIfNotExists(
        "exploratory.editor.btn.backToList", languageCode, "목록보기", createdBy);
    createTranslationIfNotExists("exploratory.editor.btn.submit", languageCode, "제출", createdBy);
    createTranslationIfNotExists(
        "exploratory.editor.bugs.empty", languageCode, "발견된 버그가 없습니다.", createdBy);
    createTranslationIfNotExists(
        "exploratory.editor.bugs.title", languageCode, "FOUND BUGS / DEFECTS", createdBy);
    createTranslationIfNotExists(
        "exploratory.editor.notes.empty",
        languageCode,
        "노트가 없습니다. 추가 버튼을 눌러 기록을 시작하세요.",
        createdBy);
    createTranslationIfNotExists(
        "exploratory.editor.section.sessionConfig",
        languageCode,
        "SESSION CONFIGURATION",
        createdBy);
    createTranslationIfNotExists(
        "exploratory.editor.section.timeDistribution", languageCode, "테스트 활동 배분", createdBy);
    createTranslationIfNotExists("exploratory.editor.tab.basic", languageCode, "기본 정보", createdBy);
    createTranslationIfNotExists(
        "exploratory.editor.tab.recording", languageCode, "세션 기록", createdBy);
    createTranslationIfNotExists(
        "exploratory.editor.tests.empty", languageCode, "등록된 테스트가 없습니다.", createdBy);
    createTranslationIfNotExists(
        "exploratory.editor.tests.title", languageCode, "STRUCTURED TESTS", createdBy);
    createTranslationIfNotExists(
        "exploratory.editor.timer.currentStatus", languageCode, "세션 상태", createdBy);
    createTranslationIfNotExists(
        "exploratory.editor.timer.progress", languageCode, "TIME ALLOCATION VISUALIZER", createdBy);
    createTranslationIfNotExists(
        "exploratory.session.approveSuccess", languageCode, "세션이 승인되었습니다.", createdBy);
    createTranslationIfNotExists(
        "exploratory.session.btn.createNew", languageCode, "새 세션 시작", createdBy);
    createTranslationIfNotExists(
        "exploratory.session.countUnit", languageCode, "개의 세션이 있습니다.", createdBy);
    createTranslationIfNotExists(
        "exploratory.session.empty", languageCode, "조건에 맞는 세션이 없습니다.", createdBy);
    createTranslationIfNotExists(
        "exploratory.session.rejectSuccess", languageCode, "보완 요청이 완료되었습니다.", createdBy);
    createTranslationIfNotExists(
        "exploratory.session.saveFirst", languageCode, "파일을 업로드하려면 먼저 세션을 저장해야 합니다.", createdBy);
    createTranslationIfNotExists(
        "exploratory.session.submitSuccess", languageCode, "세션이 제출되었습니다.", createdBy);
    createTranslationIfNotExists(
        "google.config.email.hint", languageCode, "공유 추가할 이메일:", createdBy);
    createTranslationIfNotExists("jira.issue.open", languageCode, "JIRA에서 열기", createdBy);
    createTranslationIfNotExists("jira.linker.alreadyLinked", languageCode, "이미 연결됨", createdBy);
    createTranslationIfNotExists(
        "jira.linker.connectionError", languageCode, "JIRA 연결 상태를 확인할 수 없습니다.", createdBy);
    createTranslationIfNotExists("jira.linker.createIssue", languageCode, "이슈 생성", createdBy);
    createTranslationIfNotExists(
        "jira.linker.detailsError", languageCode, "이슈 정보를 불러올 수 없습니다.", createdBy);
    createTranslationIfNotExists(
        "jira.linker.enterSearchQuery", languageCode, "검색어를 입력하세요.", createdBy);
    createTranslationIfNotExists(
        "jira.linker.issueNotFound", languageCode, "해당 이슈가 존재하지 않아 검색할 수 없습니다.", createdBy);
    createTranslationIfNotExists("jira.linker.link", languageCode, "연결", createdBy);
    createTranslationIfNotExists(
        "jira.linker.linkedIssues", languageCode, "연결된 JIRA 이슈", createdBy);
    createTranslationIfNotExists(
        "jira.linker.noConfig", languageCode, "JIRA 설정이 없거나 연결에 실패했습니다.", createdBy);
    createTranslationIfNotExists(
        "jira.linker.noConfigWarning",
        languageCode,
        "JIRA 이슈 연동을 사용하려면 먼저 JIRA 설정을 완료해주세요.",
        createdBy);
    createTranslationIfNotExists("jira.linker.noResults", languageCode, "검색 결과가 없습니다.", createdBy);
    createTranslationIfNotExists("jira.linker.openInJira", languageCode, "JIRA에서 열기", createdBy);
    createTranslationIfNotExists(
        "jira.linker.placeholder",
        languageCode,
        "이슈 키, 제목 또는 JIRA URL을 입력하세요 (예: TEST-123)",
        createdBy);
    createTranslationIfNotExists("jira.linker.recentIssues", languageCode, "최근 검색한 이슈", createdBy);
    createTranslationIfNotExists(
        "jira.linker.searchAndLink", languageCode, "JIRA 이슈 검색 및 연결", createdBy);
    createTranslationIfNotExists("jira.linker.searchResults", languageCode, "검색 결과", createdBy);
    createTranslationIfNotExists("jira.linker.unlink", languageCode, "연결 해제", createdBy);
    createTranslationIfNotExists("junit.list.previousExecution", languageCode, "이전 실행", createdBy);
    createTranslationIfNotExists("login.error.failed", languageCode, "로그인에 실패했습니다.", createdBy);
    createTranslationIfNotExists(
        "login.error.general", languageCode, "로그인 중 오류가 발생했습니다.", createdBy);
    createTranslationIfNotExists(
        "organization.error.selectMember", languageCode, "이전할 멤버를 선택해주세요.", createdBy);
    createTranslationIfNotExists(
        "profile.apiToken.dialog.delete.button.cancel", languageCode, "취소", createdBy);
    createTranslationIfNotExists("profile.tabs.theme", languageCode, "테마 설정", createdBy);
    createTranslationIfNotExists(
        "profile.theme.description", languageCode, "애플리케이션의 전반적인 디자인 스타일을 선택합니다.", createdBy);
    createTranslationIfNotExists(
        "profile.theme.glass.desc", languageCode, "화려한 그라데이션과 블러 효과가 적용된 현대적인 스타일입니다.", createdBy);
    createTranslationIfNotExists(
        "profile.theme.glass.title", languageCode, "Modern Glass (현재)", createdBy);
    createTranslationIfNotExists(
        "profile.theme.m3.desc", languageCode, "구글의 최신 가이드라인을 따른 정갈하고 체계적인 스타일입니다.", createdBy);
    createTranslationIfNotExists(
        "profile.theme.m3.title", languageCode, "Material 3 (Design System)", createdBy);
    createTranslationIfNotExists(
        "profile.theme.mode.desc", languageCode, "전체 화면의 밝기를 조절합니다.", createdBy);
    createTranslationIfNotExists("profile.theme.mode.title", languageCode, "화면 모드", createdBy);
    createTranslationIfNotExists("profile.theme.systemLabel", languageCode, "디자인 시스템", createdBy);
    createTranslationIfNotExists("profile.theme.title", languageCode, "디자인 시스템 설정", createdBy);
    createTranslationIfNotExists("project.buttons.forceDelete", languageCode, "강제 삭제", createdBy);
    createTranslationIfNotExists("project.buttons.transfer", languageCode, "이전", createdBy);
    createTranslationIfNotExists(
        "project.dialog.deleteTitle", languageCode, "프로젝트 삭제 확인", createdBy);
    createTranslationIfNotExists(
        "project.dialog.deleteWarningMessage1", languageCode, "이 작업은 되돌릴 수 없습니다.", createdBy);
    createTranslationIfNotExists(
        "project.dialog.deleteWarningMessage2",
        languageCode,
        "프로젝트에 속한 모든 테스트케이스와 데이터도 함께 삭제됩니다.",
        createdBy);
    createTranslationIfNotExists(
        "project.form.codeRequired", languageCode, "프로젝트 코드를 입력해주세요.", createdBy);
    createTranslationIfNotExists(
        "project.form.convertToIndependent", languageCode, "독립 프로젝트로 전환", createdBy);
    createTranslationIfNotExists(
        "project.form.nameRequired", languageCode, "프로젝트 이름을 입력해주세요.", createdBy);
    createTranslationIfNotExists(
        "project.form.targetOrganization", languageCode, "대상 조직", createdBy);
    createTranslationIfNotExists("project.members.more", languageCode, "외 {count}명", createdBy);
    createTranslationIfNotExists("project.members.noMembers", languageCode, "멤버가 없습니다", createdBy);
    createTranslationIfNotExists("project.members.title", languageCode, "프로젝트 멤버", createdBy);
    createTranslationIfNotExists("project.menu.forceDelete", languageCode, "강제 삭제", createdBy);
    createTranslationIfNotExists("project.menu.transfer", languageCode, "조직 이전", createdBy);
    createTranslationIfNotExists(
        "project.messages.addOrganizationProjectsHint",
        languageCode,
        "조직에 프로젝트를 추가하거나 새 조직 프로젝트를 생성해보세요.",
        createdBy);
    createTranslationIfNotExists(
        "project.messages.noOrganizationProjects", languageCode, "조직별 프로젝트가 없습니다", createdBy);
    createTranslationIfNotExists(
        "project.messages.noProjectsInOrganization",
        languageCode,
        "이 조직에는 아직 프로젝트가 없습니다.",
        createdBy);
    createTranslationIfNotExists("project.types.independent", languageCode, "독립 프로젝트", createdBy);
    createTranslationIfNotExists(
        "rag.analysis.chunkNumber.header", languageCode, "청크 #", createdBy);
    createTranslationIfNotExists("rag.analysis.costHeader", languageCode, "비용", createdBy);
    createTranslationIfNotExists(
        "rag.chat.conversationThreadLabel", languageCode, "대화 스레드: {title}", createdBy);
    createTranslationIfNotExists(
        "rag.chat.conversationThreadTooltip", languageCode, "참조된 대화 스레드", createdBy);
    createTranslationIfNotExists(
        "rag.chat.documentFallback", languageCode, "문서 {index}", createdBy);
    createTranslationIfNotExists(
        "rag.chat.documentTooltip", languageCode, "문서 상세 정보 보기", createdBy);
    seedIndex.upsertTranslation(
        "rag.chat.generatedTestCases", languageCode, "생성된 테스트케이스 ({count})", createdBy, true);
    createTranslationIfNotExists("rag.chat.hideJson", languageCode, "JSON 원본 숨기기", createdBy);
    seedIndex.upsertTranslation(
        "rag.chat.jsonHidden", languageCode, "테스트케이스 데이터가 감지되었습니다.", createdBy, true);
    createTranslationIfNotExists("rag.chat.showJson", languageCode, "JSON 원본 보기", createdBy);
    createTranslationIfNotExists("rag.chat.stopStreaming", languageCode, "전송 중지", createdBy);
    createTranslationIfNotExists("rag.chat.send", languageCode, "보내기", createdBy);
    createTranslationIfNotExists(
        "rag.chat.testCaseDocumentLabel", languageCode, "테스트케이스: {name}", createdBy);
    createTranslationIfNotExists(
        "rag.chat.testCaseDocumentTooltip", languageCode, "새 탭에서 테스트케이스 상세 보기", createdBy);
    createTranslationIfNotExists(
        "rag.chat.threadDeleteConfirm",
        languageCode,
        "이 스레드를 삭제하시겠습니까? 대화 내역이 모두 삭제됩니다.",
        createdBy);
    createTranslationIfNotExists(
        "rag.chunk.preview.chunkNumber", languageCode, "청크 #{number}", createdBy);
    createTranslationIfNotExists(
        "rag.chunk.preview.conversationThread", languageCode, "대화 스레드", createdBy);
    createTranslationIfNotExists("rag.chunk.preview.copy", languageCode, "복사", createdBy);
    createTranslationIfNotExists(
        "rag.chunk.preview.similarity", languageCode, "유사도: {score}%", createdBy);
    createTranslationIfNotExists("rag.chunk.preview.title", languageCode, "청크 상세 보기", createdBy);
    createTranslationIfNotExists(
        "rag.chunk.preview.typeConversation", languageCode, "대화", createdBy);
    createTranslationIfNotExists("rag.chunk.preview.typeDocument", languageCode, "문서", createdBy);
    createTranslationIfNotExists(
        "rag.chunk.preview.typeTestCase", languageCode, "테스트케이스", createdBy);
    createTranslationIfNotExists(
        "rag.chunk.preview.viewDocument", languageCode, "전체 문서 보기", createdBy);
    createTranslationIfNotExists("rag.document.analyze", languageCode, "문서 분석", createdBy);
    createTranslationIfNotExists("rag.document.completedAt", languageCode, "완료 시각", createdBy);
    createTranslationIfNotExists("rag.document.cost", languageCode, "비용 (USD)", createdBy);
    createTranslationIfNotExists("rag.document.error", languageCode, "에러", createdBy);
    createTranslationIfNotExists("rag.document.errorPresent", languageCode, "에러 있음", createdBy);
    createTranslationIfNotExists(
        "rag.document.generateEmbedding", languageCode, "임베딩 생성", createdBy);
    createTranslationIfNotExists("rag.document.jobHistory", languageCode, "작업 이력", createdBy);
    createTranslationIfNotExists(
        "rag.document.jobHistoryEmpty", languageCode, "이 문서에 대한 작업 이력이 없습니다.", createdBy);
    createTranslationIfNotExists("rag.document.jobId", languageCode, "작업 ID", createdBy);
    createTranslationIfNotExists("rag.document.list.loading", languageCode, "로딩 중", createdBy);
    createTranslationIfNotExists("rag.document.list.parserAuto", languageCode, "자동 선택", createdBy);
    createTranslationIfNotExists(
        "rag.document.list.parserUnknown", languageCode, "알 수 없음", createdBy);
    createTranslationIfNotExists("rag.document.llmAnalysis", languageCode, "LLM 분석", createdBy);
    createTranslationIfNotExists("rag.document.llmModel", languageCode, "LLM 모델", createdBy);
    createTranslationIfNotExists("rag.document.llmProvider", languageCode, "LLM 제공자", createdBy);
    createTranslationIfNotExists("rag.document.pausedAt", languageCode, "일시정지 시각", createdBy);
    createTranslationIfNotExists("rag.document.preview", languageCode, "PDF 미리보기", createdBy);
    createTranslationIfNotExists("rag.document.startedAt", languageCode, "시작 시각", createdBy);
    createTranslationIfNotExists("rag.document.status", languageCode, "상태", createdBy);
    createTranslationIfNotExists("rag.document.summary", languageCode, "LLM 분석 요약 보기", createdBy);
    createTranslationIfNotExists(
        "rag.document.summary.analyzedChunks", languageCode, "분석 완료: {0}개", createdBy);
    createTranslationIfNotExists(
        "rag.document.summary.progress", languageCode, "진행률: {0}%", createdBy);
    createTranslationIfNotExists(
        "rag.document.summary.totalChunks", languageCode, "총 {0}개 청크", createdBy);
    createTranslationIfNotExists("rag.document.summaryProgress", languageCode, "진행률", createdBy);
    createTranslationIfNotExists("rag.document.tokens", languageCode, "토큰", createdBy);
    createTranslationIfNotExists("rag.llmAnalysis.title", languageCode, "LLM 청크 분석", createdBy);
    createTranslationIfNotExists(
        "rag.testcase.bulkAddButton", languageCode, "스프레드시트로 일괄 추가", createdBy);
    createTranslationIfNotExists(
        "rag.testcase.spreadsheet.dialog.subtitle",
        languageCode,
        "총 {count}개의 테스트케이스를 스프레드시트에서 편집하고 저장하세요.",
        createdBy);
    createTranslationIfNotExists(
        "rag.testcase.spreadsheet.dialog.title", languageCode, "AI 생성 테스트케이스 일괄 추가", createdBy);
    createTranslationIfNotExists(
        "testCase.export.noData", languageCode, "내보낼 데이터가 없습니다.", createdBy);
    createTranslationIfNotExists(
        "testCase.export.pdfError", languageCode, "PDF 다운로드 중 오류가 발생했습니다: {message}", createdBy);
    createTranslationIfNotExists(
        "testCase.export.pdfSuccess", languageCode, "PDF 파일이 다운로드되었습니다: {filename}", createdBy);
    createTranslationIfNotExists("testCase.form.tags", languageCode, "태그", createdBy);
    createTranslationIfNotExists("testCase.priority.label", languageCode, "우선순위", createdBy);
    seedIndex.upsertTranslation(
        "testCaseResult.page.loadingData", languageCode, "테스트케이스 정보를 불러오는 중입니다...", createdBy, true);
    createTranslationIfNotExists(
        "testExecution.actions.copyResultLink", languageCode, "결과 입력 링크 복사", createdBy);
    createTranslationIfNotExists(
        "testExecution.actions.linkCopied", languageCode, "결과 입력 링크가 클립보드에 복사되었습니다.", createdBy);
    createTranslationIfNotExists(
        "testExecution.bulk.dialog.jiraHelp",
        languageCode,
        "여러 개의 이슈 키는 콤마(,)로 구분하여 입력하세요.",
        createdBy);
    createTranslationIfNotExists(
        "testExecution.filter.executionDate", languageCode, "실행일자", createdBy);
    createTranslationIfNotExists("testExecution.filter.notes", languageCode, "노트", createdBy);
    createTranslationIfNotExists(
        "testExecution.filter.notes.placeholder", languageCode, "search notes", createdBy);
    // ICT-427 / ICT-428
    createTranslationIfNotExists("testExecution.filter.tags", languageCode, "태그", createdBy);
    createTranslationIfNotExists(
        "testExecution.filter.tags.placeholder", languageCode, "태그 선택 또는 입력", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.filter.placeholderAll", languageCode, "이름·ID·태그 검색", createdBy);
    // 레이아웃 선택
    // 3단 작업 화면
    createTranslationIfNotExists(
        "testPlan.workspace.backToPlan", languageCode, "플랜으로 돌아가기", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.runsInTree", languageCode, "이 플랜의 실행은 왼쪽 트리에서 볼 수 있습니다.", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.collapseList", languageCode, "목록 접기", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.expandList", languageCode, "목록 펼치기", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.collapseRuns", languageCode, "실행 목록 접기", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.expandRuns", languageCode, "실행 목록 펼치기", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.executions", languageCode, "이 플랜의 실행", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.newExecution", languageCode, "실행 만들기", createdBy);
    createTranslationIfNotExists("testPlan.workspace.newPlan", languageCode, "플랜 만들기", createdBy);
    createTranslationIfNotExists("testPlan.workspace.filter", languageCode, "이름으로 찾기", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.filterExecution", languageCode, "실행 이름으로 찾기", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.emptyExecutions", languageCode, "실행이 없습니다.", createdBy);
    createTranslationIfNotExists("testPlan.workspace.loadMore", languageCode, "더 보기", createdBy);
    createTranslationIfNotExists("testPlan.workspace.empty", languageCode, "항목이 없습니다.", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.selectPlan",
        languageCode,
        "왼쪽에서 테스트 플랜을 고르면 그 플랜의 실행이 여기에 보입니다.",
        createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.noExecution", languageCode, "아직 실행이 없습니다. 실행 만들기로 시작하세요.", createdBy);
    createTranslationIfNotExists("testPlan.workspace.planInfo", languageCode, "연결된 플랜", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.caseCount", languageCode, "{count}개 케이스", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.selectExecution",
        languageCode,
        "왼쪽에서 실행을 고르면 연결된 플랜이 여기에 보입니다.",
        createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.detailHint",
        languageCode,
        "플랜을 고르면 내용이 여기에 열립니다. 실행을 고르면 실행 상세로 바뀝니다.",
        createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.detailHintExecution", languageCode, "실행을 고르면 상세가 여기에 열립니다.", createdBy);
    createTranslationIfNotExists(
        "testPlan.workspace.executionsFailed", languageCode, "실행 목록을 불러오지 못했습니다.", createdBy);
    createTranslationIfNotExists("projectNav.project.select", languageCode, "프로젝트 선택", createdBy);
    createTranslationIfNotExists(
        "projectNav.project.openList", languageCode, "프로젝트 목록 보기", createdBy);
    createTranslationIfNotExists("profile.nav.title", languageCode, "메뉴 구조", createdBy);
    createTranslationIfNotExists(
        "profile.nav.description",
        languageCode,
        "프로젝트 안에서 대시보드·테스트케이스·테스트 플랜 같은 영역을 어떻게 이동할지 고릅니다.",
        createdBy);
    createTranslationIfNotExists(
        "profile.nav.tabs.title", languageCode, "현재 레이아웃 — 가로 탭", createdBy);
    createTranslationIfNotExists(
        "profile.nav.tabs.desc",
        languageCode,
        "프로젝트 이름 아래에 영역을 가로로 늘어놓습니다. 지금까지 쓰던 구조이고 기본값입니다.",
        createdBy);
    createTranslationIfNotExists(
        "profile.nav.sidebar.title", languageCode, "신규 레이아웃 — 좌측 메뉴", createdBy);
    createTranslationIfNotExists(
        "profile.nav.sidebar.desc",
        languageCode,
        "영역을 화면 왼쪽에 세로로 놓습니다. 영역이 많아도 이름이 잘리지 않고, 접어서 아이콘만 남길 수 있습니다.",
        createdBy);
    createTranslationIfNotExists("profile.nav.sidebar.name", languageCode, "좌측 메뉴 (기본)", createdBy);
    createTranslationIfNotExists(
        "profile.nav.sidebar.summary",
        languageCode,
        "영역을 화면 왼쪽에 세로로 놓습니다. 영역이 많아도 이름이 잘리지 않고, 접어서 아이콘만 남길 수 있습니다.",
        createdBy);
    createTranslationIfNotExists("profile.nav.tabs.name", languageCode, "가로 탭", createdBy);
    createTranslationIfNotExists(
        "profile.nav.tabs.summary",
        languageCode,
        "프로젝트 이름 아래에 영역을 가로로 늘어놓습니다. 영역이 늘어나면 이름이 잘립니다.",
        createdBy);
    createTranslationIfNotExists(
        "projectNav.mode.switchToTabs", languageCode, "가로 탭 구조로 보기", createdBy);
    createTranslationIfNotExists(
        "projectNav.mode.switchToSidebar", languageCode, "좌측 메뉴 구조로 보기", createdBy);
    createTranslationIfNotExists("projectNav.sidebar.aria", languageCode, "프로젝트 영역", createdBy);
    createTranslationIfNotExists("projectNav.sidebar.collapse", languageCode, "사이드바 접기", createdBy);
    createTranslationIfNotExists("projectNav.sidebar.expand", languageCode, "사이드바 펼치기", createdBy);
    // ICT-510 좁은 화면: 영역 메뉴 서랍·상단 햄버거 메뉴
    createTranslationIfNotExists("projectNav.sidebar.open", languageCode, "영역 메뉴 열기", createdBy);
    createTranslationIfNotExists("header.nav.menu", languageCode, "메뉴", createdBy);
    // ICT-491 화면 밀도
    createTranslationIfNotExists("profile.density.title", languageCode, "화면 밀도", createdBy);
    createTranslationIfNotExists(
        "profile.density.description",
        languageCode,
        "입력칸·버튼·탭의 크기와 간격을 고릅니다. 처음에는 촘촘으로 설정되어 있습니다.",
        createdBy);
    createTranslationIfNotExists("profile.density.compact.name", languageCode, "촘촘", createdBy);
    createTranslationIfNotExists(
        "profile.density.compact.summary",
        languageCode,
        "입력칸과 탭을 낮추고 버튼 글자를 그대로 둡니다. 목록과 상세를 한 화면에서 보기 좋습니다.",
        createdBy);
    createTranslationIfNotExists("profile.density.comfortable.name", languageCode, "기본", createdBy);
    createTranslationIfNotExists(
        "profile.density.comfortable.summary",
        languageCode,
        "입력칸과 버튼을 크게 두고 간격을 넓힙니다. 이전 화면과 같습니다.",
        createdBy);
    // ICT-431
    createTranslationIfNotExists("testcase.tree.checkAll.all", languageCode, "전체 선택", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.checkAll.filtered", languageCode, "검색 결과 전체 선택 (검색 밖 선택은 유지)", createdBy);
    createTranslationIfNotExists(
        "testExecution.list.noMoreExecutions", languageCode, "모든 데이터를 불러왔습니다.", createdBy);
    createTranslationIfNotExists(
        "testExecution.prevResults.currentExecution", languageCode, "현재 실행", createdBy);
    createTranslationIfNotExists(
        "testExecution.prevResults.notesView.label", languageCode, "노트 보기 형식", createdBy);
    createTranslationIfNotExists(
        "testExecution.prevResults.notesView.markdown", languageCode, "마크다운", createdBy);
    createTranslationIfNotExists(
        "testExecution.prevResults.notesView.text", languageCode, "텍스트", createdBy);
    createTranslationIfNotExists(
        "testExecution.scroll.hint", languageCode, "스크롤하여 더 보기", createdBy);
    createTranslationIfNotExists("testExecution.sections.filters", languageCode, "필터", createdBy);
    createTranslationIfNotExists(
        "testExecution.sections.list", languageCode, "테스트 실행 목록", createdBy);
    seedIndex.upsertTranslation(
        "testExecution.sections.caseList", languageCode, "테스트케이스 실행 목록", createdBy, true);
    createTranslationIfNotExists("testExecution.summary.cases", languageCode, "건", createdBy);
    createTranslationIfNotExists("testExecution.summary.total", languageCode, "총", createdBy);
    createTranslationIfNotExists("testExecution.table.id", languageCode, "ID", createdBy);
    createTranslationIfNotExists(
        "testExecution.table.totalCount", languageCode, "전체: {count}건", createdBy);
    createTranslationIfNotExists(
        "testPlan.linkAutomated.searchPlaceholder", languageCode, "실행 이름 또는 파일명으로 검색", createdBy);
    createTranslationIfNotExists(
        "testPlan.linkAutomated.title", languageCode, "자동화 테스트 연결", createdBy);
    createTranslationIfNotExists(
        "testResult.button.jiraStatusLoading", languageCode, "JIRA 상태 확인 중...", createdBy);
    createTranslationIfNotExists(
        "testResult.caseAttachments.title", languageCode, "테스트케이스 첨부파일", createdBy);
    createTranslationIfNotExists(
        "testResult.caseDetails.expandAll", languageCode, "모두 펼치기", createdBy);
    createTranslationIfNotExists(
        "testResult.caseDetails.expandAllTooltip",
        languageCode,
        "단계 내용을 상하 스크롤 없이 모두 표시합니다.",
        createdBy);
    createTranslationIfNotExists("testResult.caseDetails.wrap", languageCode, "줄바꿈", createdBy);
    createTranslationIfNotExists(
        "testResult.caseDetails.wrapTooltip",
        languageCode,
        "자동 줄바꿈(워드랩) — 작은 화면에서 가로 스크롤 없이 표시합니다.",
        createdBy);
    createTranslationIfNotExists("testResult.qaSummary.title", languageCode, "QA 총평", createdBy);
    createTranslationIfNotExists("testResult.qaSummary.write", languageCode, "총평 작성", createdBy);
    createTranslationIfNotExists(
        "testResult.qaSummary.placeholder",
        languageCode,
        "이 실행에 대한 QA 총평을 마크다운으로 작성하세요.",
        createdBy);
    // ICT-476: "고급 내보내기" 명칭을 "내보내기"로 바꿨으므로 기존 DB 값도 덮어쓴다.
    seedIndex.upsertTranslation(
        "testResult.qaSummary.empty",
        languageCode,
        "아직 작성된 QA 총평이 없습니다. 내보내기 PDF의 상세 리스트 위에 함께 출력됩니다.",
        createdBy,
        true);
    createTranslationIfNotExists(
        "testResult.qaSummary.updatedBy", languageCode, "{user} · {date} 수정", createdBy);
    createTranslationIfNotExists(
        "testResult.qaSummary.saveError", languageCode, "QA 총평 저장에 실패했습니다.", createdBy);
    createTranslationIfNotExists(
        "testResult.qaSummary.editSection", languageCode, "이 부분 수정", createdBy);
    createTranslationIfNotExists("testResult.qaSummary.editAll", languageCode, "전체 수정", createdBy);
    createTranslationIfNotExists("testResult.qaSummary.preamble", languageCode, "머리글", createdBy);
    createTranslationIfNotExists(
        "testResult.qaSummary.conflict",
        languageCode,
        "편집하는 동안 총평이 다른 곳에서 바뀌었습니다. 작성한 내용을 복사해 두고 화면을 새로 고친 뒤 다시 저장하세요.",
        createdBy);
    createTranslationIfNotExists(
        "testResult.export.pdf.qaSummaryTitle", languageCode, "💬 QA 총평", createdBy);
    createTranslationIfNotExists(
        "testResult.export.pdf.qaSummaryBy", languageCode, "작성", createdBy);
    createTranslationIfNotExists(
        "testResult.export.option.includeQaSummary", languageCode, "QA 총평 포함", createdBy);
    createTranslationIfNotExists(
        "testResult.export.attachmentsAvailable", languageCode, "첨부 있음", createdBy);
    createTranslationIfNotExists(
        "testResult.export.error.noData", languageCode, "내보내기할 데이터가 없습니다.", createdBy);
    createTranslationIfNotExists(
        "testResult.export.pdf.detailTitle", languageCode, "🔍 상세 테스트 결과 리스트", createdBy);
    createTranslationIfNotExists(
        "testResult.export.pdf.generatedAt", languageCode, "생성일시", createdBy);
    createTranslationIfNotExists("testResult.export.pdf.project", languageCode, "프로젝트", createdBy);
    createTranslationIfNotExists(
        "testResult.export.pdf.summary.executionRate", languageCode, "실행률", createdBy);
    createTranslationIfNotExists(
        "testResult.export.pdf.summary.jiraLinked", languageCode, "JIRA 연동", createdBy);
    createTranslationIfNotExists(
        "testResult.export.pdf.summary.noPeriod", languageCode, "기간 정보 없음", createdBy);
    createTranslationIfNotExists(
        "testResult.export.pdf.summary.successRate", languageCode, "성공률", createdBy);
    createTranslationIfNotExists(
        "testResult.export.pdf.summary.total", languageCode, "총 테스트", createdBy);
    createTranslationIfNotExists(
        "testResult.export.pdf.summaryTitle", languageCode, "📝 테스트 수행 요약", createdBy);
    createTranslationIfNotExists("testResult.filter.executionView", languageCode, "실행별", createdBy);
    createTranslationIfNotExists("testResult.filter.folderView", languageCode, "폴더별", createdBy);
    createTranslationIfNotExists(
        "testResult.filteredCases.col.action", languageCode, "이동", createdBy);
    createTranslationIfNotExists(
        "testResult.filteredCases.col.folder", languageCode, "폴더 경로", createdBy);
    seedIndex.upsertTranslation(
        "testResult.filteredCases.col.testCase", languageCode, "테스트케이스", createdBy, true);
    createTranslationIfNotExists(
        "testResult.filteredCases.col.testPlan", languageCode, "테스트 플랜", createdBy);
    createTranslationIfNotExists(
        "testResult.filteredCases.count", languageCode, "{count}건", createdBy);
    createTranslationIfNotExists(
        "testResult.filteredCases.goToExecutionAll", languageCode, "실행 페이지로 이동", createdBy);
    createTranslationIfNotExists(
        "testResult.filteredCases.loadError",
        languageCode,
        "케이스 목록을 불러오는 중 오류가 발생했습니다.",
        createdBy);
    createTranslationIfNotExists(
        "testResult.filteredCases.noFail", languageCode, "실패 케이스가 없습니다.", createdBy);
    createTranslationIfNotExists(
        "testResult.filteredCases.noNotRun", languageCode, "미실행 케이스가 없습니다.", createdBy);
    createTranslationIfNotExists(
        "testResult.filteredCases.unnamed", languageCode, "(이름 없음)", createdBy);
    createTranslationIfNotExists(
        "testResult.folder.depthView", languageCode, "폴더 트리 (Depth View)", createdBy);
    createTranslationIfNotExists(
        "testResult.folder.detailStats", languageCode, "상세 통계 (선택된 폴더)", createdBy);
    createTranslationIfNotExists(
        "testResult.folder.executionCount", languageCode, "수행 횟수", createdBy);
    createTranslationIfNotExists("testResult.folder.name", languageCode, "폴더명", createdBy);
    createTranslationIfNotExists("testResult.folder.root", languageCode, "전체", createdBy);
    createTranslationIfNotExists("testResult.folder.successRate", languageCode, "성공률", createdBy);
    createTranslationIfNotExists("testResult.folder.total", languageCode, "전체", createdBy);
    createTranslationIfNotExists("testResult.folder.totalCases", languageCode, "전체 케이스", createdBy);
    createTranslationIfNotExists(
        "testResult.folder.totalSuccessRate", languageCode, "전체 성공률", createdBy);
    createTranslationIfNotExists("testResult.form.priority", languageCode, "우선순위", createdBy);
    createTranslationIfNotExists(
        "testResult.form.tagsPlaceholder", languageCode, "태그를 입력하고 Enter를 누르세요", createdBy);
    createTranslationIfNotExists(
        "testResult.helper.tags", languageCode, "여러 태그를 입력할 수 있습니다", createdBy);
    createTranslationIfNotExists(
        "testResult.jiraDialog.caseCount", languageCode, "{count}개 케이스", createdBy);
    createTranslationIfNotExists(
        "testResult.jiraDialog.col.folder", languageCode, "폴더 경로", createdBy);
    createTranslationIfNotExists(
        "testResult.jiraDialog.col.jiraKey", languageCode, "JIRA 이슈", createdBy);
    createTranslationIfNotExists("testResult.jiraDialog.col.result", languageCode, "결과", createdBy);
    seedIndex.upsertTranslation(
        "testResult.jiraDialog.col.testCase", languageCode, "테스트케이스", createdBy, true);
    createTranslationIfNotExists(
        "testResult.jiraDialog.count", languageCode, "{count}건", createdBy);
    createTranslationIfNotExists(
        "testResult.jiraDialog.deduplicatedNote",
        languageCode,
        "* JIRA 이슈 키 기준 중복 제거된 목록",
        createdBy);
    createTranslationIfNotExists(
        "testResult.jiraDialog.empty", languageCode, "연동된 JIRA 이슈가 없습니다.", createdBy);
    createTranslationIfNotExists(
        "testResult.jiraDialog.loadError", languageCode, "JIRA 목록을 불러오는 중 오류가 발생했습니다.", createdBy);
    createTranslationIfNotExists(
        "testResult.jiraDialog.openJira", languageCode, "JIRA에서 열기", createdBy);
    createTranslationIfNotExists(
        "testResult.jiraDialog.title", languageCode, "JIRA 연동 이슈 목록", createdBy);
    createTranslationIfNotExists(
        "testResult.message.noChange", languageCode, "변경 사항이 없어 저장하지 않았습니다.", createdBy);
    createTranslationIfNotExists("testResult.status.loading", languageCode, "불러오는 중...", createdBy);
    createTranslationIfNotExists(
        "testResult.tooltip.jiraNotConfigured", languageCode, "JIRA 설정이 필요합니다", createdBy);
    createTranslationIfNotExists(
        "testResult.tooltip.noJiraTargets", languageCode, "연결된 JIRA ID가 없습니다", createdBy);
    createTranslationIfNotExists(
        "testResult.tooltip.noTestTechnique", languageCode, "테스트 기법 없음", createdBy);
    createTranslationIfNotExists(
        "testResultDashboard.chart.executionComparison", languageCode, "실행별 결과 비교", createdBy);
    createTranslationIfNotExists(
        "testResultDashboard.chart.folderComparison", languageCode, "폴더별 결과 비교", createdBy);
    createTranslationIfNotExists(
        "testcase.advancedGrid.features.edit",
        languageCode,
        "더블 클릭으로 셀 편집, Enter로 편집 완료 및 다음 행 이동, Tab으로 다음 셀 이동.",
        createdBy);
    createTranslationIfNotExists(
        "testcase.advancedGrid.tips.multiline",
        languageCode,
        "여러 줄 입력이 필요한 경우 일반 입력 모드를 사용하세요.",
        createdBy);
    createTranslationIfNotExists("testcase.advancedGrid.tips.title", languageCode, "팁:", createdBy);
    createTranslationIfNotExists("testcase.ai.autoLabel", languageCode, "자동", createdBy);
    createTranslationIfNotExists(
        "testcase.ai.autoMode.off", languageCode, "자동 생성 OFF - 버튼을 눌러 수동 생성", createdBy);
    createTranslationIfNotExists(
        "testcase.ai.autoMode.on",
        languageCode,
        "자동 생성 ON - 스텝 입력 시 자동으로 Name/Description 생성",
        createdBy);
    createTranslationIfNotExists(
        "testcase.ai.error.failed", languageCode, "AI 생성에 실패했습니다.", createdBy);
    createTranslationIfNotExists(
        "testcase.ai.error.noSteps", languageCode, "AI 생성을 위해 최소 1개 이상의 스텝을 입력해주세요.", createdBy);
    createTranslationIfNotExists(
        "testcase.ai.generateTooltip", languageCode, "AI로 Name/Description 자동 생성", createdBy);
    createTranslationIfNotExists("testcase.ai.generating", languageCode, "AI 생성 중...", createdBy);
    createTranslationIfNotExists("testcase.ai.manualLabel", languageCode, "수동", createdBy);
    createTranslationIfNotExists("testcase.autoSave.error", languageCode, "자동 저장 실패", createdBy);
    createTranslationIfNotExists("testcase.autoSave.saved", languageCode, "저장됨", createdBy);
    createTranslationIfNotExists("testcase.autoSave.saving", languageCode, "저장 중...", createdBy);
    createTranslationIfNotExists("testcase.column.createdBy", languageCode, "작성자", createdBy);
    createTranslationIfNotExists("testcase.column.description", languageCode, "설명", createdBy);
    createTranslationIfNotExists("testcase.column.name", languageCode, "이름", createdBy);
    createTranslationIfNotExists("testcase.column.notes", languageCode, "비고", createdBy);
    createTranslationIfNotExists("testcase.column.priority", languageCode, "우선순위", createdBy);
    createTranslationIfNotExists("testcase.column.steps", languageCode, "스텝", createdBy);
    createTranslationIfNotExists("testcase.column.tags", languageCode, "태그", createdBy);
    createTranslationIfNotExists("testcase.column.updatedBy", languageCode, "수정자", createdBy);
    createTranslationIfNotExists("testcase.description", languageCode, "설명", createdBy);
    seedIndex.upsertTranslation(
        "testcase.dialog.delete.folderWarning",
        languageCode,
        "폴더를 삭제하면 하위 테스트케이스도 모두 삭제됩니다.",
        createdBy, true);
    createTranslationIfNotExists("testcase.expectedResults", languageCode, "예상 결과 (전체)", createdBy);
    createTranslationIfNotExists("testcase.field.description", languageCode, "설명", createdBy);
    createTranslationIfNotExists(
        "testcase.field.expectedResults", languageCode, "예상 결과", createdBy);
    createTranslationIfNotExists("testcase.field.name", languageCode, "테스트케이스명", createdBy);
    createTranslationIfNotExists("testcase.field.preCondition", languageCode, "전제조건", createdBy);
    createTranslationIfNotExists("testcase.field.priority", languageCode, "우선순위", createdBy);
    createTranslationIfNotExists("testcase.field.steps", languageCode, "테스트 스텝", createdBy);
    createTranslationIfNotExists("testcase.field.tags", languageCode, "태그", createdBy);
    createTranslationIfNotExists("testcase.form.button.cancel", languageCode, "취소", createdBy);
    createTranslationIfNotExists("testcase.form.button.save", languageCode, "저장", createdBy);
    createTranslationIfNotExists("testcase.form.button.saving", languageCode, "저장 중...", createdBy);
    createTranslationIfNotExists("testcase.form.button.update", languageCode, "수정", createdBy);
    createTranslationIfNotExists(
        "testcase.form.fieldVisibility", languageCode, "표시할 필드 선택", createdBy);
    createTranslationIfNotExists("testcase.form.readOnly", languageCode, "읽기 전용", createdBy);
    createTranslationIfNotExists("testcase.form.reorder", languageCode, "순서", createdBy);
    createTranslationIfNotExists(
        "testcase.helper.enterContent", languageCode, "내용을 입력하세요.", createdBy);
    createTranslationIfNotExists(
        "testcase.helper.folderTags",
        languageCode,
        "폴더에 태그를 추가하면 하위 모든 테스트케이스에도 적용됩니다 (자동 전파)",
        createdBy);
    createTranslationIfNotExists(
        "testcase.inlineImage.altLabel", languageCode, "대체 텍스트", createdBy);
    createTranslationIfNotExists(
        "testcase.inlineImage.description", languageCode, "본문에 삽입된 이미지", createdBy);
    createTranslationIfNotExists(
        "testcase.inlineImage.dialogTitle", languageCode, "클립보드 이미지 옵션", createdBy);
    createTranslationIfNotExists(
        "testcase.inlineImage.helper",
        languageCode,
        "이미지는 MinIO에 업로드되며 공개 토큰 URL로 본문에 삽입됩니다.",
        createdBy);
    createTranslationIfNotExists("testcase.inlineImage.insert", languageCode, "삽입", createdBy);
    createTranslationIfNotExists(
        "testcase.inlineImage.previewUnavailable", languageCode, "미리보기를 불러오는 중입니다...", createdBy);
    createTranslationIfNotExists(
        "testcase.inlineImage.saveRequired",
        languageCode,
        "이미지를 붙여넣으려면 테스트케이스를 먼저 저장하세요.",
        createdBy);
    createTranslationIfNotExists("testcase.inlineImage.unit", languageCode, "단위", createdBy);
    createTranslationIfNotExists(
        "testcase.inlineImage.uploadFailed", languageCode, "이미지 업로드에 실패했습니다.", createdBy);
    createTranslationIfNotExists(
        "testcase.inlineImage.uploadingProgress",
        languageCode,
        "클립보드 이미지를 업로드하는 중입니다...",
        createdBy);
    createTranslationIfNotExists(
        "testcase.inlineImage.urlMissing", languageCode, "이미지 URL을 생성하지 못했습니다.", createdBy);
    createTranslationIfNotExists("testcase.inlineImage.width", languageCode, "가로 크기", createdBy);
    createTranslationIfNotExists(
        "testcase.inlineImage.widthHelper", languageCode, "비워두면 100%로 표시합니다.", createdBy);
    createTranslationIfNotExists(
        "testcase.io.export.google.label", languageCode, "2. Google Sheets 설정", createdBy);
    createTranslationIfNotExists(
        "testcase.message.confirmDiscard",
        languageCode,
        "작성 중인 내용이 있습니다. 새 케이스를 추가하시겠습니까? 기존 내용은 사라집니다.",
        createdBy);
    createTranslationIfNotExists(
        "testcase.message.selectTreeItem",
        languageCode,
        "좌측 트리에서 항목을 선택하면 상세 정보를 볼 수 있습니다.",
        createdBy);
    createTranslationIfNotExists("testcase.metadata", languageCode, "메타데이터", createdBy);
    createTranslationIfNotExists("testcase.noSteps", languageCode, "스텝이 없습니다.", createdBy);
    createTranslationIfNotExists("testcase.postCondition", languageCode, "사후 조건", createdBy);
    createTranslationIfNotExists("testcase.preCondition", languageCode, "전제 조건", createdBy);
    createTranslationIfNotExists(
        "testcase.rag.checking.label", languageCode, "상태 확인 중...", createdBy);
    createTranslationIfNotExists(
        "testcase.rag.checking.tooltip", languageCode, "RAG 등록 상태를 확인하는 중입니다...", createdBy);
    createTranslationIfNotExists(
        "testcase.rag.notVectorized.label", languageCode, "RAG 미등록", createdBy);
    createTranslationIfNotExists(
        "testcase.rag.notVectorized.tooltip",
        languageCode,
        "이 테스트케이스는 아직 RAG 시스템에 등록되지 않았습니다. 등록하면 유사 테스트케이스 검색에 활용됩니다.",
        createdBy);
    createTranslationIfNotExists("testcase.rag.register", languageCode, "RAG 등록", createdBy);
    createTranslationIfNotExists(
        "testcase.rag.register.tooltip",
        languageCode,
        "RAG 시스템에 등록하면 유사 테스트케이스 검색 및 AI 추천에 활용됩니다.",
        createdBy);
    createTranslationIfNotExists("testcase.rag.registering", languageCode, "등록 중...", createdBy);
    createTranslationIfNotExists(
        "testcase.rag.vectorized.label", languageCode, "RAG 등록됨", createdBy);
    createTranslationIfNotExists(
        "testcase.rag.vectorized.tooltip",
        languageCode,
        "이 테스트케이스는 RAG 시스템에 등록되어 유사도 검색에 활용됩니다.",
        createdBy);
    createTranslationIfNotExists(
        "testcase.spreadsheet.button.addRow", languageCode, "행 추가", createdBy);
    createTranslationIfNotExists(
        "testcase.spreadsheet.button.deleteRows", languageCode, "선택 삭제", createdBy);
    createTranslationIfNotExists(
        "testcase.spreadsheet.delete.description",
        languageCode,
        "{count}개 항목을 삭제하시겠습니까? 삭제된 항목은 복구할 수 없습니다.",
        createdBy);
    createTranslationIfNotExists(
        "testcase.spreadsheet.notification.stepChanged",
        languageCode,
        "스텝 수가 {count}개로 변경되었습니다.",
        createdBy);
    createTranslationIfNotExists(
        "testcase.spreadsheet.status.batchEdit", languageCode, "대량 편집", createdBy);
    createTranslationIfNotExists(
        "testcase.spreadsheet.validation.successTitle", languageCode, "검증 통과", createdBy);
    createTranslationIfNotExists("testcase.step.action", languageCode, "설명", createdBy);
    createTranslationIfNotExists("testcase.step.expected", languageCode, "예상 결과", createdBy);
    createTranslationIfNotExists("testcase.step.number", languageCode, "번호", createdBy);
    createTranslationIfNotExists("testcase.steps", languageCode, "스텝 상세", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.action.addTestCase", languageCode, "테스트케이스 추가", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.action.cancelOrder", languageCode, "순서 변경 취소", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.action.deleteSelected", languageCode, "삭제 ({count})", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.action.editOrder", languageCode, "순서 변경", createdBy);
    createTranslationIfNotExists("testcase.tree.action.refresh", languageCode, "새로고침", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.action.saveOrder", languageCode, "순서 저장", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.count.folder", languageCode, "Folder: {count}", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.count.testcase", languageCode, "TC: {count}", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.dialog.deleting", languageCode, "삭제 중입니다...", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.dialog.deletingMessage",
        languageCode,
        "하위 항목과 첨부파일을 포함하여 삭제하고 있습니다. 잠시만 기다려주세요.",
        createdBy);
    createTranslationIfNotExists(
        "testcase.tree.error.moveFailed", languageCode, "이동에 실패했습니다.", createdBy);
    createTranslationIfNotExists("theme.dark", languageCode, "다크 모드", createdBy);
    createTranslationIfNotExists("theme.light", languageCode, "라이트 모드", createdBy);
    createTranslationIfNotExists(
        "userList.action.sendVerificationEmail", languageCode, "인증 이메일 발송", createdBy);
    createTranslationIfNotExists(
        "userList.email.error", languageCode, "이메일 발송 중 오류가 발생했습니다.", createdBy);
    createTranslationIfNotExists(
        "userList.email.failed", languageCode, "이메일 발송에 실패했습니다.", createdBy);
    createTranslationIfNotExists("userList.email.notVerified", languageCode, "미인증", createdBy);
    createTranslationIfNotExists(
        "userList.email.sent", languageCode, "인증 이메일이 발송되었습니다.", createdBy);
    createTranslationIfNotExists(
        "userList.email.sending", languageCode, "인증 이메일을 보내는 중입니다...", createdBy);
    createTranslationIfNotExists(
        "profile.email.sending", languageCode, "인증 이메일을 보내는 중입니다...", createdBy);
    createTranslationIfNotExists(
        "mailSend.result.sent", languageCode, "인증 이메일이 발송되었습니다. 이메일을 확인하세요.", createdBy);
    createTranslationIfNotExists(
        "mailSend.result.unknown",
        languageCode,
        "발송 결과를 아직 확인하지 못했습니다. 잠시 뒤 메일함을 확인하고, 메일이 오지 않으면 다시 시도하세요.",
        createdBy);
    createTranslationIfNotExists(
        "mailSend.error.connectFailed",
        languageCode,
        "메일 서버에 연결하지 못해 인증 이메일을 보내지 못했습니다. 관리자에게 메일 서버 주소와 포트를 확인해 달라고 요청하세요.",
        createdBy);
    createTranslationIfNotExists(
        "mailSend.error.authFailed",
        languageCode,
        "메일 서버 로그인에 실패해 인증 이메일을 보내지 못했습니다. 관리자에게 메일 계정 설정을 확인해 달라고 요청하세요.",
        createdBy);
    createTranslationIfNotExists(
        "mailSend.error.timeout",
        languageCode,
        "메일 서버가 응답하지 않아 인증 이메일을 보내지 못했습니다. 잠시 뒤 다시 시도하세요.",
        createdBy);
    createTranslationIfNotExists(
        "mailSend.error.rejected",
        languageCode,
        "발송 요청이 몰려 인증 이메일을 보내지 못했습니다. 잠시 뒤 다시 시도하세요.",
        createdBy);
    createTranslationIfNotExists(
        "mailSend.error.failed", languageCode, "인증 이메일 발송에 실패했습니다. 잠시 뒤 다시 시도하세요.", createdBy);
    createTranslationIfNotExists("userList.email.verified", languageCode, "인증됨", createdBy);
    createTranslationIfNotExists("userList.table.emailVerified", languageCode, "이메일 인증", createdBy);
    createTranslationIfNotExists(
        "validation.password.mismatch", languageCode, "비밀번호가 일치하지 않습니다.", createdBy);
    createTranslationIfNotExists(
        "validation.required.all", languageCode, "모든 필드를 입력해주세요.", createdBy);
    createTranslationIfNotExists(
        "testcase.message.confirmTagCleanup",
        languageCode,
        "이전 폴더의 태그 [{tags}]를 삭제하시겠습니까?\n'예'를 선택하면 해당 태그가 삭제되고, '아니오'를 선택하면 유지됩니다.",
        createdBy);
    // ICT-511: 상태값 현지화, 아이콘 버튼의 접근 가능한 이름, 헤더 버튼 문구
    createTranslationIfNotExists(
        "testExecution.status.cancelled", languageCode, "취소됨", createdBy);
    createTranslationIfNotExists(
        "testExecution.status.aborted", languageCode, "중단됨", createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.status.active", languageCode, "활성", createdBy);
    createTranslationIfNotExists(
        "exploratory.charter.status.archived", languageCode, "보관됨", createdBy);
    createTranslationIfNotExists(
        "testcase.spreadsheet.button.importExport", languageCode, "가져오기/내보내기", createdBy);
    createTranslationIfNotExists(
        "header.aria.userMenu", languageCode, "사용자 메뉴", createdBy);
    createTranslationIfNotExists(
        "header.theme.switchToLight", languageCode, "밝은 테마로 전환", createdBy);
    createTranslationIfNotExists(
        "header.theme.switchToDark", languageCode, "어두운 테마로 전환", createdBy);
    createTranslationIfNotExists(
        "project.card.moreActions", languageCode, "프로젝트 메뉴", createdBy);
    createTranslationIfNotExists(
        "project.card.moreActionsFor", languageCode, "{name} 프로젝트 메뉴", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.button.add", languageCode, "추가", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.node.moreActions", languageCode, "작업 메뉴", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.node.moreActionsFor", languageCode, "{name} 작업 메뉴", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.node.expand", languageCode, "{name} 펼치기", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.node.collapse", languageCode, "{name} 접기", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.node.moveUp", languageCode, "위로 이동", createdBy);
    createTranslationIfNotExists(
        "testcase.tree.node.moveDown", languageCode, "아래로 이동", createdBy);
    createTranslationIfNotExists(
        "testcase.crossProject.button.title", languageCode, "선택 항목을 다른 프로젝트로 이동/복사", createdBy);
    createTranslationIfNotExists(
        "testcase.spreadsheet.button.export", languageCode, "내보내기", createdBy);

    log.info("i18n gap ko 번역 초기화 완료");
  }

  private void createTranslationIfNotExists(
      String keyName, String languageCode, String value, String createdBy) {
    I18nSeedIndex.UpsertResult result =
        seedIndex.upsertTranslation(keyName, languageCode, value, createdBy, false);
    switch (result) {
      case KEY_MISSING -> log.warn("Translation key not found: {}", keyName);
      default -> {
        // LANGUAGE_MISSING 과 그 밖의 결과는 원래도 조용히 지나갔다.
      }
    }
  }
}
