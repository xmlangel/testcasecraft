package com.testcase.testcasemanagement.service.rag.api;

import java.time.Duration;

/** ICT-521: RAG API 호출에 함께 쓰는 상수. RagServiceImpl 에서 옮겨 왔다. */
public final class RagApiConstants {

  /** WebClient block 호출의 기본 타임아웃. 무한 대기를 막아 응답 없는 RAG API로부터 시스템 보호. */
  public static final Duration DEFAULT_BLOCK_TIMEOUT = Duration.ofSeconds(30);

  /** 벡터 색인을 끈 상태에서 건너뛴 메시지에 남기는 상태값. "failed" 와 갈라 기록한다. */
  public static final String EMBEDDING_STATUS_SKIPPED = "skipped";

  /** 기본 PDF 파서 식별자. RAG API에서 인식하는 파서명. */
  public static final String DEFAULT_PDF_PARSER = "pymupdf4llm";

  /** RAG API의 'Document not found' 에러 메시지 식별자. statusCode 404와 함께 의미적 매칭에 사용. */
  public static final String RAG_DOCUMENT_NOT_FOUND_MESSAGE = "Document not found";

  private RagApiConstants() {}
}
