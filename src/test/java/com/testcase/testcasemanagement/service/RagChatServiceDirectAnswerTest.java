package com.testcase.testcasemanagement.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;

import com.testcase.testcasemanagement.dto.rag.RagChatRequest;
import com.testcase.testcasemanagement.dto.rag.RagChatResponse;
import com.testcase.testcasemanagement.model.LlmConfig;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.repository.LlmConfigRepository;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.security.EncryptionUtil;
import com.testcase.testcasemanagement.service.llm.LlmClientFactory;
import com.testcase.testcasemanagement.service.llm.LlmModelCatalogFactory;
import com.testcase.testcasemanagement.service.rag.RagContextCollector;
import com.testcase.testcasemanagement.service.rag.RagProjectScope;
import com.testcase.testcasemanagement.service.rag.RagPromptBuilder;
import com.testcase.testcasemanagement.service.rag.RagQueryAnalyzer;
import com.testcase.testcasemanagement.service.rag.RagQueryAnalyzer.QueryIntent;
import java.util.Optional;
import java.util.UUID;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.testng.annotations.Test;

/** 조회하지 않기로 한 질문에는 LLM 도 문서 검색도 부르지 않고 정해진 문구를 돌려준다. */
public class RagChatServiceDirectAnswerTest {

  @Test(description = "다른 프로젝트를 물으면 데이터를 읽지 않고 안내 문구로 답한다")
  public void answersWithoutReadingAnything() {
    UUID projectId = UUID.randomUUID();
    Project project = new Project();
    project.setId(projectId.toString());
    project.setName("P1");
    project.setCode("P1");
    ProjectRepository projects = mock(ProjectRepository.class);
    when(projects.findById(projectId.toString())).thenReturn(Optional.of(project));

    LlmConfig config = new LlmConfig();
    config.setProvider(LlmConfig.LlmProvider.OLLAMA);
    config.setModelName("m");
    LlmConfigRepository configs = mock(LlmConfigRepository.class);
    when(configs.findByIsDefaultTrueAndIsActiveTrue()).thenReturn(Optional.of(config));

    SystemSettingService settings = mock(SystemSettingService.class);
    when(settings.getBooleanSetting("RAG_ENABLED", true)).thenReturn(true);

    RagQueryAnalyzer analyzer = mock(RagQueryAnalyzer.class);
    when(analyzer.analyzeIntent(any(), any()))
        .thenReturn(QueryIntent.builder().directAnswer("안내 문구").build());
    RagContextCollector collector = mock(RagContextCollector.class);
    LlmClientFactory clients = mock(LlmClientFactory.class);

    RagChatServiceImpl service =
        new RagChatServiceImpl(
            configs,
            projects,
            mock(RagChatConversationService.class),
            clients,
            mock(LlmModelCatalogFactory.class),
            mock(EncryptionUtil.class),
            settings,
            analyzer,
            mock(RagPromptBuilder.class),
            collector,
            mock(ThreadPoolTaskExecutor.class));

    RagChatRequest request = new RagChatRequest();
    request.setProjectId(projectId);
    request.setMessage("다른 프로젝트 TC 몇 개야");
    request.setPersistConversation(false);
    RagChatResponse response = service.chat(request, "user");

    assertEquals(response.getAnswer(), "안내 문구");
    assertTrue(response.getDocuments() == null || response.getDocuments().isEmpty());
    verifyNoInteractions(collector, clients);
    verify(analyzer)
        .analyzeIntent(
            eq("다른 프로젝트 TC 몇 개야"), eq(new RagProjectScope(projectId.toString(), "P1", "P1")));
    verify(configs, never()).save(any());
  }
}
