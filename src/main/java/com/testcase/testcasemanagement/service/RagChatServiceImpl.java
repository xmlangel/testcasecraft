package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.dto.rag.*;
import com.testcase.testcasemanagement.exception.RagDisabledException;
import com.testcase.testcasemanagement.model.LlmConfig;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.rag.RagChatThread;
import com.testcase.testcasemanagement.repository.LlmConfigRepository;
import com.testcase.testcasemanagement.repository.ProjectRepository;
import com.testcase.testcasemanagement.security.EncryptionUtil;
import com.testcase.testcasemanagement.service.llm.LlmClient;
import com.testcase.testcasemanagement.service.llm.LlmClientFactory;
import com.testcase.testcasemanagement.service.llm.LlmModelCatalog;
import com.testcase.testcasemanagement.service.llm.LlmModelCatalogFactory;
import com.testcase.testcasemanagement.service.rag.RagChatTurn;
import com.testcase.testcasemanagement.service.rag.RagContextCollector;
import com.testcase.testcasemanagement.service.rag.RagProjectScope;
import com.testcase.testcasemanagement.service.rag.RagPromptBuilder;
import com.testcase.testcasemanagement.service.rag.RagQueryAnalyzer;
import com.testcase.testcasemanagement.service.rag.RagQueryAnalyzer.QueryIntent;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * RAG 채팅 서비스 구현
 *
 * <p>RAG 문서 검색과 LLM 질의응답을 통합하여 제공
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RagChatServiceImpl implements RagChatService {

  private final LlmConfigRepository llmConfigRepository;
  private final ProjectRepository projectRepository;
  private final RagChatConversationService conversationService;
  private final LlmClientFactory llmClientFactory;
  private final LlmModelCatalogFactory llmModelCatalogFactory;
  private final EncryptionUtil encryptionUtil;
  private final SystemSettingService systemSettingService;
  private final RagQueryAnalyzer queryAnalyzer;
  private final RagPromptBuilder promptBuilder;
  private final RagContextCollector contextCollector;

  /** 스트리밍 전용 스레드 풀. 이름을 지정해 다른 풀과 섞이지 않게 한다. */
  @Qualifier("ragChatStreamExecutor")
  private final ThreadPoolTaskExecutor streamExecutor;

  @Override
  public RagChatResponse chat(RagChatRequest request, String username) {
    checkRagEnabled();
    long startTime = System.currentTimeMillis();

    try {
      log.info("💬 RAG 채팅 요청: user={}, message={}", username, request.getMessage());

      Project project =
          projectRepository
              .findById(request.getProjectId().toString())
              .orElseThrow(
                  () ->
                      new IllegalArgumentException("Project not found: " + request.getProjectId()));

      boolean persistConversation =
          request.getPersistConversation() == null
              || Boolean.TRUE.equals(request.getPersistConversation());

      RagChatThread thread = null;
      com.testcase.testcasemanagement.model.rag.RagChatMessage storedUserMessage = null;
      com.testcase.testcasemanagement.model.rag.RagChatMessage storedAssistantMessage = null;
      List<String> categoryIds =
          request.getCategoryIds() != null ? request.getCategoryIds() : Collections.emptyList();

      RagChatTurn turn = prepareTurn(request, false);
      LlmConfig llmConfig = turn.llmConfig();
      List<RagChatContext> contextSources = turn.contextSources();
      List<RagChatMessage> messages = turn.messages();

      if (persistConversation) {
        thread = conversationService.ensureThread(project, request, username);
        categoryIds = thread.getCategories().stream().map(category -> category.getId()).toList();
        storedUserMessage =
            conversationService.persistUserMessage(thread, request.getMessage(), username);
      }

      // 4. LLM 클라이언트 선택 및 질의
      LlmClient.LlmResponse llmResponse =
          turn.directAnswer() != null
              ? new LlmClient.LlmResponse(turn.directAnswer(), 0, llmConfig.getModelName())
              : llmClientFactory
                  .getClient(llmConfig)
                  .chat(llmConfig, messages, request.getTemperature(), request.getMaxTokens());

      log.info("✅ LLM 응답 생성 완료: tokens={}", llmResponse.getTokensUsed());

      if (persistConversation && thread != null && storedUserMessage != null) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("llmProvider", llmConfig.getProvider().name());
        metadata.put("llmModel", llmResponse.getModel());

        storedAssistantMessage =
            conversationService.persistAssistantMessage(
                thread,
                llmResponse.getContent(),
                username,
                storedUserMessage.getId(),
                llmConfig.getProvider().name(),
                llmResponse.getModel(),
                llmResponse.getTokensUsed(),
                request.getTemperature(),
                contextSources,
                metadata,
                request.getMessage());
      }

      // 5. 응답 구성
      long responseTime = System.currentTimeMillis() - startTime;
      return RagChatResponse.builder()
          .answer(llmResponse.getContent())
          .llmProvider(llmConfig.getProvider().name())
          .modelName(llmResponse.getModel())
          .documents(RagChatResponse.contextsToDocuments(contextSources))
          .contextCount(contextSources.size())
          .generatedAt(LocalDateTime.now())
          .tokensUsed(llmResponse.getTokensUsed())
          .responseTime(responseTime)
          .error(false)
          .threadId(thread != null ? thread.getId() : request.getThreadId())
          .userMessageId(storedUserMessage != null ? storedUserMessage.getId() : null)
          .assistantMessageId(
              storedAssistantMessage != null ? storedAssistantMessage.getId() : null)
          .categoryIds(categoryIds)
          .build();

    } catch (Exception e) {
      log.error("❌ RAG 채팅 실패", e);
      long responseTime = System.currentTimeMillis() - startTime;

      return RagChatResponse.builder()
          .answer("Sorry, an error occurred while generating the response.")
          .error(true)
          .errorMessage(e.getMessage())
          .generatedAt(LocalDateTime.now())
          .responseTime(responseTime)
          .build();
    }
  }

  @Override
  public SseEmitter chatStream(RagChatRequest request, String username) {
    checkRagEnabled();
    log.info(
        "💬 RAG 채팅 스트리밍 요청: user={}, message={}, persistConversation={}",
        username,
        request.getMessage(),
        request.getPersistConversation());

    SseEmitter emitter = new SseEmitter(180000L); // 180초 (3분) 타임아웃

    // 비동기 스트리밍 처리. 요청마다 스레드를 만들지 않고 전용 풀에 맡긴다. 풀이 가득 차면
    // 즉시 거부되므로 그 사실을 화면에 알린다.
    try {
      streamExecutor.execute(
          () -> {
            try {
              RagChatTurn turn = prepareTurn(request, true);
              LlmConfig llmConfig = turn.llmConfig();

              // 먼저 컨텍스트 정보 전송. 화면이 답변보다 출처를 먼저 그릴 수 있다.
              emitter.send(SseEmitter.event().name("context").data(turn.contextSources()));

              if (turn.directAnswer() != null) {
                emitter.send(SseEmitter.event().name("chunk").data(turn.directAnswer()));
                emitter.send(SseEmitter.event().name("done").data(""));
                emitter.complete();
                return;
              }

              LlmClient llmClient = llmClientFactory.getClient(llmConfig);
              boolean[] streamCompleted = {false}; // 스트리밍 완료 플래그

              try {
                llmClient.chatStream(
                    llmConfig,
                    turn.messages(),
                    request.getTemperature(),
                    request.getMaxTokens(),
                    (chunk, isLast) -> {
                      try {
                        if (!chunk.isEmpty()) {
                          emitter.send(SseEmitter.event().name("chunk").data(chunk));
                        }
                        if (isLast) {
                          emitter.send(SseEmitter.event().name("done").data(""));
                          emitter.complete();
                          streamCompleted[0] = true;
                          log.info("✅ RAG 채팅 스트리밍 완료");
                        }
                      } catch (Exception e) {
                        log.error("❌ SSE 전송 실패", e);
                        emitter.completeWithError(e);
                      }
                    });

                // 스트리밍이 정상적으로 완료되지 않은 경우 강제 완료
                if (!streamCompleted[0]) {
                  log.warn("⚠️ 스트리밍이 완료되지 않아 강제 종료합니다");
                  emitter.send(SseEmitter.event().name("done").data(""));
                  emitter.complete();
                }
              } catch (Exception streamEx) {
                log.error("❌ LLM 스트리밍 처리 중 에러", streamEx);
                throw streamEx;
              }

            } catch (Exception e) {
              log.error("❌ RAG 채팅 스트리밍 실패", e);
              try {
                emitter.send(SseEmitter.event().name("error").data(e.getMessage()));
                emitter.completeWithError(e);
              } catch (Exception ex) {
                log.error("❌ 에러 전송 실패", ex);
              }
            }
          });
    } catch (RejectedExecutionException e) {
      // 동시 대화가 풀 상한을 넘었다. 조용히 실패하면 화면이 답을 기다리며 멈춘 것처럼 보인다.
      log.warn("⚠️ 스트리밍 스레드 풀이 가득 차 요청을 거부했다: active={}", streamExecutor.getActiveCount());
      try {
        emitter.send(
            SseEmitter.event()
                .name("error")
                .data(
                    "Too many conversations are in progress right now. Please try again shortly."));
        emitter.complete();
      } catch (Exception sendError) {
        log.error("❌ 거부 안내 전송 실패", sendError);
        emitter.completeWithError(sendError);
      }
    }

    return emitter;
  }

  /**
   * 한 번의 질의에 필요한 재료를 모은다.
   *
   * <p>동기 채팅과 스트리밍 채팅이 이 준비 단계를 똑같이 수행하고 마지막 호출만 다르다. 예전에는 두 메서드가 각자 열여덟 줄을 갖고 있어, 검색 조건이나 프롬프트 조립을
   * 고칠 때 두 곳을 함께 고쳐야 했다. LLM 클라이언트 여섯 개를 합치기 전에 겪은 것과 같은 형태이고, 그때 오류 문구 처리가 한 곳에만 있어 나머지 다섯이 사용자에게
   * {@code null} 을 보인 실례가 있다.
   *
   * @param streaming 로그에 스트리밍 여부를 밝히기 위한 것. 준비 내용 자체는 두 경로가 같다
   */
  private RagChatTurn prepareTurn(RagChatRequest request, boolean streaming) {
    String mode = streaming ? " (스트리밍)" : "";

    // 1. LLM 설정 가져오기
    LlmConfig llmConfig = resolveLlmConfig(request);
    log.info(
        "🔧 LLM 설정{}: provider={}, model={}, requestedLlmConfigId={}, actualConfigId={}",
        mode,
        llmConfig.getProvider(),
        llmConfig.getModelName(),
        request.getLlmConfigId(),
        llmConfig.getId());

    // 2. 질의 의도 분석 및 DB 데이터 가져오기 (지능형 컨텍스트)
    // 조회 범위는 요청이 연 프로젝트로 고정한다. 사용자의 다른 프로젝트 권한은 여기서 보지 않는다.
    Project project =
        projectRepository
            .findById(request.getProjectId().toString())
            .orElseThrow(
                () -> new IllegalArgumentException("Project not found: " + request.getProjectId()));
    RagProjectScope scope =
        new RagProjectScope(project.getId(), project.getName(), project.getCode());
    QueryIntent intent = queryAnalyzer.analyzeIntent(request.getMessage(), scope);
    if (intent.getDirectAnswer() != null) {
      log.info("🚫 조회하지 않고 안내로 답한다{}: {}", mode, intent.getJustification());
      return new RagChatTurn(
          llmConfig, Collections.emptyList(), List.of(), false, intent.getDirectAnswer());
    }
    Map<String, Object> dbContext = contextCollector.fetchDbContext(scope, intent);

    // 3. RAG 문서 검색으로 관련 컨텍스트 가져오기 (useRagSearch 옵션 확인)
    boolean useRagSearch =
        !intent.isSkipDocumentSearch()
            && (request.getUseRagSearch() == null
                || Boolean.TRUE.equals(request.getUseRagSearch()));
    List<RagChatContext> contextSources =
        useRagSearch ? contextCollector.searchRelevantContext(request) : Collections.emptyList();

    if (useRagSearch) {
      log.info("📚 RAG 검색 활성화{} - 검색된 컨텍스트: {} 개", mode, contextSources.size());
    } else {
      log.info("💬 순수 LLM 대화 모드{} - RAG 검색 스킵", mode);
    }

    // 4. 시스템 프롬프트 + 컨텍스트 + 대화 히스토리 구성
    List<RagChatMessage> messages =
        promptBuilder.buildMessages(request, contextSources, dbContext, intent, llmConfig);

    return new RagChatTurn(llmConfig, contextSources, messages, useRagSearch, null);
  }

  /**
   * 이번 질의에 쓸 LLM 설정을 정한다.
   *
   * <p>요청이 모델을 지정했으면 그 모델로 바꿔 쓴다. 관리자가 설정을 고치지 않고도 사용자가 화면에서 모델을 골라 쓸 수 있게 하려는 것이다. 다만 아무 모델이나 허용하면
   * 사용자가 유료 모델을 골라 과금이 발생한다. 그래서 <b>모델 목록을 내주는 제공자에 한해, 그 목록에 있는 모델만</b> 허용한다. 목록에 없으면 요청을 거부하지 않고
   * 설정의 기본 모델로 진행하며 그 사실을 로그에 남긴다. 모델 하나 때문에 대화가 끊기는 것보다 낫다.
   *
   * <p>저장된 엔티티를 그대로 고치면 영속 상태가 바뀌어 DB 에 반영될 수 있다. 그래서 복사본을 만들어 쓴다.
   */
  private LlmConfig resolveLlmConfig(RagChatRequest request) {
    LlmConfig config = getLlmConfig(request.getLlmConfigId());

    String requestedModel = request.getModel();
    if (requestedModel == null || requestedModel.isBlank()) {
      return config;
    }
    String model = requestedModel.trim();
    if (model.equals(config.getModelName())) {
      return config;
    }

    // 목록을 내주는 제공자에서만 모델 지정을 허용한다. 목록이 없으면 무엇이 허용된 모델인지
    // 판단할 근거가 없고, 그러면 사용자가 유료 모델을 골라 과금이 붙는 경로가 열린다.
    LlmModelCatalog catalog = llmModelCatalogFactory.find(config.getProvider()).orElse(null);
    if (catalog == null) {
      log.warn(
          "⚠️ {} 는 모델 목록을 제공하지 않아 모델 지정을 무시한다: 요청={}",
          config.getProvider().getDisplayName(),
          model);
      return config;
    }

    if (!isAllowedModel(catalog, config, model)) {
      log.warn("⚠️ 목록에 없는 모델이라 무시하고 기본 모델을 쓴다: 요청={}", model);
      return config;
    }

    LlmConfig overridden = copyWithModel(config, model);
    log.info("🔀 사용자가 고른 모델로 진행: {} → {}", config.getModelName(), model);
    return overridden;
  }

  /**
   * 요청한 모델이 이 설정의 키로 고를 수 있는 목록에 있는지 확인한다.
   *
   * <p>제공자마다 목록의 성질이 달라도 판정 방법은 같다. 그 제공자의 카탈로그가 내주는 목록에 있으면 허용한다. OpenRouter 는 무료 모델만 목록에 오르고,
   * NVIDIA 는 채팅 가능한 모델이 오른다. 어느 쪽이든 목록 밖 모델은 받지 않는다.
   */
  private boolean isAllowedModel(LlmModelCatalog catalog, LlmConfig config, String model) {
    try {
      String apiKey = encryptionUtil.decrypt(config.getEncryptedApiKey());
      return catalog.listSelectableModels(apiKey).stream()
          .anyMatch(candidate -> model.equals(candidate.getId()));
    } catch (Exception e) {
      log.warn("⚠️ 모델 목록을 확인할 수 없어 모델 지정을 무시한다: {}", e.getMessage());
      return false;
    }
  }

  /** 모델만 바꾼 복사본. 영속 엔티티를 고치지 않기 위한 것이다. */
  private LlmConfig copyWithModel(LlmConfig source, String model) {
    LlmConfig copy = new LlmConfig();
    copy.setId(source.getId());
    copy.setName(source.getName());
    copy.setProvider(source.getProvider());
    copy.setApiUrl(source.getApiUrl());
    copy.setEncryptedApiKey(source.getEncryptedApiKey());
    copy.setModelName(model);
    copy.setTestCaseTemplate(source.getTestCaseTemplate());
    copy.setAnalysisModelName(source.getAnalysisModelName());
    copy.setIsActive(source.getIsActive());
    copy.setIsDefault(source.getIsDefault());
    return copy;
  }

  /** LLM 설정 가져오기 (ID 지정 or 기본 설정) Repository에서 직접 조회하여 암호화된 API Key 포함 */
  private LlmConfig getLlmConfig(String llmConfigId) {
    if (llmConfigId != null) {
      return llmConfigRepository
          .findById(llmConfigId)
          .orElseThrow(
              () -> new IllegalArgumentException("LLM configuration not found: " + llmConfigId));
    } else {
      return llmConfigRepository
          .findByIsDefaultTrueAndIsActiveTrue()
          .orElseThrow(
              () ->
                  new IllegalStateException(
                      "No default LLM configuration found. Please contact the administrator."));
    }
  }

  private void checkRagEnabled() {
    if (!systemSettingService.getBooleanSetting("RAG_ENABLED", true)) {
      throw new RagDisabledException();
    }
  }
}
