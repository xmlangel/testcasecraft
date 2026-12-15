package com.testcase.testcasemanagement.service.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.testcase.testcasemanagement.dto.rag.RagChatMessage;
import com.testcase.testcasemanagement.model.LlmConfig;
import com.testcase.testcasemanagement.repository.LlmConfigRepository;
import com.testcase.testcasemanagement.service.llm.LlmClient;
import com.testcase.testcasemanagement.service.llm.LlmClientFactory;
import com.testcase.testcasemanagement.service.ontology.TestCaseQuery;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** RAG 질의 의도 분석 서비스 사용자의 질문을 분석하여 어떤 DB 데이터가 필요한지 판단합니다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class RagQueryAnalyzer {

  /**
   * 분석 응답의 토큰 상한.
   *
   * <p>슬롯 JSON 은 200 토큰 안팎이지만 추론 모델은 답을 쓰기 전에 생각하는 데 토큰을 먼저 쓴다. 예전 값 800 에서는 gemma4 의 응답이 JSON 중간에
   * 잘려 분석이 늘 실패했다.
   */
  private static final int ANALYSIS_MAX_TOKENS = 4000;

  private static final ZoneId KST = ZoneId.of("Asia/Seoul");

  /** 형식이 깨진 응답은 한 번 더 물어본다. */
  private static final int MAX_ATTEMPTS = 2;

  private final LlmClientFactory llmClientFactory;
  private final LlmConfigRepository llmConfigRepository;
  private final ObjectMapper objectMapper;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class QueryIntent {
    private boolean needsStatistics; // 프로젝트 전체 통계 필요 여부
    private boolean needsTestCaseSearch; // 뜻으로 케이스를 찾는 질문인지 여부
    private boolean needsRecentResults; // 최근 실행 결과 필요 여부
    private boolean needsTestCaseGeneration; // 테스트케이스 생성 요청 여부
    private boolean needsFullList; // 전체 목록 나열 요청 여부
    private List<String> searchKeywords; // 뜻으로 찾을 때 함께 볼 낱말
    private TestCaseQuery testCaseQuery; // 조건 조회. 없으면 null
    private boolean skipDocumentSearch; // 조건만으로 답이 정해져 문서 검색이 필요 없는지 여부
    private String directAnswer; // LLM 을 부르지 않고 그대로 내보낼 답. 없으면 null
    private String justification; // 판단 근거
  }

  /**
   * 조회가 필요 없는 것이 확실한 문구.
   *
   * <p>여기 걸리면 LLM 을 부르지 않는다. 의도 분석은 스키마 설명과 판단 규칙을 합쳐 1,968자를 매번 보내고 실측에서 7.3초가 걸렸다. 인사 한마디에 같은 값을
   * 보낼 이유가 없다.
   *
   * <p><b>확실한 것만 넣는다.</b> 오판의 비용이 비대칭이다. 잘못 걸러 조회를 건너뛰면 답변 품질이 떨어지지만, 잘못 통과시켜도 지금과 같다. 그래서 애매한 문구는
   * 통과시킨다.
   *
   * <p>공백을 뺀 형태로 적는다. 견줄 때도 공백을 걷어내므로 「잘 부탁드립니다」는 `잘부탁드립니다` 로 걸린다.
   */
  private static final Set<String> CHIT_CHAT =
      Set.of(
          "안녕",
          "안녕하세요",
          "안녕하십니까",
          "반갑습니다",
          "반가워요",
          "고마워",
          "고마워요",
          "고맙습니다",
          "감사",
          "감사해요",
          "감사합니다",
          "수고하셨습니다",
          "수고하세요",
          "잘부탁드립니다",
          "네",
          "예",
          "응",
          "ㅇㅇ",
          "ㅇㅋ",
          "알겠습니다",
          "알겠어요",
          "hi",
          "hello",
          "hey",
          "thanks",
          "thankyou",
          "ok",
          "okay",
          "yes");

  /**
   * 질문을 조회 의도로 바꾼다.
   *
   * <p>LLM 은 조건을 슬롯 JSON 으로 옮기기만 한다. 조회 범위는 {@code scope} 가 정하며 LLM 의 답으로 바뀌지 않는다. 분석에 실패하면 전체 통계로
   * 대신하지 않고 실패했다고 알린다. 묻지 않은 숫자를 답으로 내면 사용자가 틀린 값을 믿게 된다.
   */
  public QueryIntent analyzeIntent(String message, RagProjectScope scope) {
    if (needsNoLookup(message)) {
      log.info("💨 조회가 필요 없는 문구로 판단해 의도 분석을 건너뛴다: {}", message);
      return QueryIntent.builder()
          .searchKeywords(new ArrayList<>())
          .justification("조회가 필요 없는 문구")
          .build();
    }

    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      try {
        LlmConfig llmConfig = withAnalysisModel(getLlmConfig());
        LlmClient llmClient = llmClientFactory.getClient(llmConfig);
        List<RagChatMessage> messages =
            List.of(
                RagChatMessage.system(RagSlotPrompt.build(LocalDate.now(KST))),
                RagChatMessage.user("질문: " + message));
        LlmClient.LlmResponse response =
            llmClient.chat(llmConfig, messages, 0.0, ANALYSIS_MAX_TOKENS);
        JsonNode slots = objectMapper.readTree(extractJson(response.getContent()));
        QueryIntent intent = RagSlotInterpreter.interpret(slots, message, scope);
        log.info("🧭 질의 분석: slots={}, 판단={}", slots, intent.getJustification());
        return intent;
      } catch (LlmClient.LlmClientException e) {
        log.error("질의 의도 분석 실패 (LLM 호출): {}", e.getMessage());
        break;
      } catch (Exception e) {
        log.warn("질의 의도 분석 실패 ({}/{}): {}", attempt, MAX_ATTEMPTS, e.getMessage());
      }
    }
    return QueryIntent.builder()
        .searchKeywords(new ArrayList<>())
        .directAnswer(RagSlotInterpreter.ANALYSIS_FAILED)
        .skipDocumentSearch(true)
        .justification("분석 실패")
        .build();
  }

  /**
   * 모델 응답에서 JSON 본문만 뽑아낸다.
   *
   * <p>모델이 JSON 을 코드펜스로 감싸거나(```json … ```), 추론 모델(예: gemma4:e2b)처럼 설명 문장 사이에 끼워 넣는다. 예전에는 펜스를
   * `lastIndexOf("```")` 로 잘랐는데, 여는 펜스만 있고 닫는 펜스가 없으면 -1 이 되어 {@code substring(0, -1)} 이 예외를
   * 던졌다(실측: Range [0, -1)). 그래서 펜스는 짝이 맞을 때만 걷어내고, 그다음 첫 `{` 부터 마지막 `}` 까지를 취해 앞뒤 산문을 버린다. 어느 경우에도
   * 예외로 죽지 않고, 못 찾으면 원본을 그대로 넘겨 상위 catch 가 기본값으로 처리하게 둔다.
   */
  private String extractJson(String raw) {
    String content = raw == null ? "" : raw.trim();

    // 1. 코드펜스가 여닫이 짝으로 있으면 그 안쪽만 취한다.
    int fenceStart = content.indexOf("```");
    if (fenceStart >= 0) {
      int bodyStart = content.indexOf('\n', fenceStart);
      bodyStart = bodyStart < 0 ? fenceStart + 3 : bodyStart + 1;
      int fenceEnd = content.indexOf("```", bodyStart);
      if (fenceEnd > bodyStart) {
        content = content.substring(bodyStart, fenceEnd).trim();
      }
    }

    // 2. 첫 '{' 부터 마지막 '}' 까지 — 앞뒤 설명 문장을 버린다.
    int objStart = content.indexOf('{');
    int objEnd = content.lastIndexOf('}');
    if (objStart >= 0 && objEnd > objStart) {
      return content.substring(objStart, objEnd + 1);
    }
    return content;
  }

  /**
   * 조회 없이 답할 수 있는 문구인지 본다.
   *
   * <p>정형 문구와 <b>완전히 같을 때만</b> 걸러낸다. 문장부호와 공백은 걷어내고 견주므로 「안녕하세요!」와 「 안녕 」은 같은 것으로 본다. 낱말이 하나라도 더
   * 붙으면(「안녕하세요, 몇 건인가요?」) 통과시켜 LLM 이 판단하게 한다.
   *
   * <p>처음에는 길이 상한과 조회 낱말 검사를 함께 뒀는데, 회귀 확인에서 <b>둘 다 도달할 수 없는 코드</b>임이 드러났다. 완전 일치가 이미 그 경우를 막으므로 앞의
   * 검사를 지워도 판정이 같았다. 조건을 늘리면 안전해 보이지만 실제로는 읽는 사람만 헷갈린다.
   */
  private boolean needsNoLookup(String message) {
    if (message == null) {
      return false;
    }
    String core = message.replaceAll("[\\s.,!?~…·]+", "").toLowerCase(Locale.ROOT);
    return !core.isEmpty() && CHIT_CHAT.contains(core);
  }

  /**
   * 분석용 설정 사본.
   *
   * <p>저장된 엔티티의 모델 이름을 바꾸면 영속 상태가 바뀌어 DB 에 반영될 수 있다. 그래서 복사본을 만들어 쓴다.
   */
  private LlmConfig withAnalysisModel(LlmConfig source) {
    String model = source.resolveAnalysisModelName();
    if (model == null || model.equals(source.getModelName())) {
      return source;
    }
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

  private LlmConfig getLlmConfig() {
    return llmConfigRepository
        .findByIsDefaultTrueAndIsActiveTrue()
        .orElseThrow(() -> new IllegalStateException("No default LLM configuration found."));
  }
}
