package com.testcase.testcasemanagement.config.i18n;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.testcase.testcasemanagement.util.LabelTable;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * ICT-519: 번역 키·번역값 시드를 {@code classpath:i18n/seed/} 의 JSON 파일에서 읽어 {@link I18nSeedIndex} 로 넣는다.
 *
 * <p>예전에는 같은 내용을 Java 클래스 41개(약 3만 줄)가 메서드 호출로 들고 있었다. 파일 하나가 옛 클래스 하나에 대응하고, 항목 순서도 옛 호출
 * 순서 그대로다. 같은 키가 여러 파일에 있으면 먼저 넣은 쪽이 키를 만들고, 번역값은 {@code updateExisting} 이 참일 때 뒤에 넣은 값으로
 * 바뀐다. 그래서 파일과 항목의 순서가 결과를 정한다.
 *
 * <p>키 파일 형식: {@code {"entries":[{"key","category","description","defaultValue"}]}}
 *
 * <p>번역 파일 형식: {@code {"language","createdBy","updateExisting","entries":[{"key","value"}]}}. 항목에
 * {@code updateExisting} 이 있으면 파일 기본값 대신 그 값을 쓴다.
 *
 * <p>{@link LabelTable} 로 정의된 서버 문구(내보내기·Jira 댓글)는 JSON 에 넣지 않는다. 문구를 쓰는 서비스와 같은 표를 읽어야 하므로
 * {@link #labelTableKeys}·{@link #labelTableTranslations} 로 표에서 바로 넣는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class I18nSeedFileLoader {

  static final String BASE = "i18n/seed/";

  private final I18nSeedIndex seedIndex;
  private final ObjectMapper objectMapper;

  /** {@code keys/<name>.json} 의 키를 없을 때만 만든다. */
  public void keys(String name) {
    for (JsonNode e : read("keys/" + name + ".json").path("entries")) {
      createKey(
          e.path("key").asText(),
          e.path("category").asText(null),
          e.path("description").asText(null),
          e.path("defaultValue").asText(null));
    }
  }

  /** {@code translations/<language>/<name>.json} 의 번역값을 넣는다. */
  public void translations(String language, String name) {
    JsonNode root = read("translations/" + language + "/" + name + ".json");
    String languageCode = root.path("language").asText();
    String createdBy = root.path("createdBy").asText();
    boolean fileDefault = root.path("updateExisting").asBoolean();
    for (JsonNode e : root.path("entries")) {
      boolean update = e.has("updateExisting") ? e.get("updateExisting").asBoolean() : fileDefault;
      upsert(e.path("key").asText(), languageCode, e.path("value").asText(null), createdBy, update);
    }
  }

  /** 라벨 표의 키를 표에 적힌 설명과 한국어 값으로 만든다. */
  public void labelTableKeys(LabelTable table, String category) {
    for (LabelTable.Entry e : table.entries()) {
      createKey(table.fullKey(e), category, e.description(), e.ko());
    }
  }

  /** 라벨 표의 한국어(ko) 또는 영어(en) 값을 넣는다. 기존 값은 표 값으로 맞춘다. */
  public void labelTableTranslations(LabelTable table, String languageCode) {
    boolean english = "en".equals(languageCode);
    for (LabelTable.Entry e : table.entries()) {
      upsert(table.fullKey(e), languageCode, english ? e.en() : e.ko(), "system", true);
    }
  }

  private void createKey(String keyName, String category, String description, String defaultValue) {
    if (seedIndex.createKeyIfAbsent(keyName, category, description, defaultValue)) {
      log.debug("번역 키 생성: {}", keyName);
    } else {
      log.debug("번역 키 이미 존재: {}", keyName);
    }
  }

  private void upsert(
      String keyName, String languageCode, String value, String createdBy, boolean update) {
    I18nSeedIndex.UpsertResult result =
        seedIndex.upsertTranslation(keyName, languageCode, value, createdBy, update);
    switch (result) {
      case KEY_MISSING -> log.warn("번역 키를 찾을 수 없음: {}", keyName);
      case CREATED -> log.debug("번역 생성: {} - {}", keyName, languageCode);
      case UPDATED -> log.debug("번역 업데이트: {} - {}", keyName, languageCode);
      case UNCHANGED -> log.debug("번역 이미 존재하며 동일함: {} - {}", keyName, languageCode);
      default -> {
        // LANGUAGE_MISSING 은 옛 초기화기에서도 조용히 지나갔다.
      }
    }
  }

  private JsonNode read(String path) {
    try (InputStream in = new ClassPathResource(BASE + path).getInputStream()) {
      return objectMapper.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException("i18n 시드 파일을 읽지 못했다: " + BASE + path, e);
    }
  }
}
