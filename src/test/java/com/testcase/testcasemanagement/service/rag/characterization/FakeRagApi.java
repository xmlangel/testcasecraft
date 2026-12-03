package com.testcase.testcasemanagement.service.rag.characterization;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.HttpMessageWriter;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.BodyInserter;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * ICT-521: 특성화 테스트용 가짜 RAG API. 실제 HTTP 없이 WebClient 의 교환 함수만 바꿔 끼우고, 들어온 요청(메서드·경로·본문)을 기록한다. 응답은
 * "메서드 경로" 앞부분이 맞는 첫 규칙을 쓰고, 규칙이 없으면 404 를 준다.
 */
final class FakeRagApi {

  /** 기록된 요청 한 건. */
  record Call(String method, String pathAndQuery, String body) {}

  private record Reply(int status, String json) {}

  private final Map<String, Reply> replies = new HashMap<>();
  private final List<Call> calls = new ArrayList<>();
  private final ExchangeStrategies strategies = ExchangeStrategies.withDefaults();

  FakeRagApi on(String methodAndPathPrefix, int status, String json) {
    replies.put(methodAndPathPrefix, new Reply(status, json));
    return this;
  }

  List<Call> calls() {
    return calls;
  }

  Call last() {
    return calls.get(calls.size() - 1);
  }

  WebClient webClient() {
    return WebClient.builder().baseUrl("http://rag.test").exchangeFunction(this::exchange).build();
  }

  private Mono<ClientResponse> exchange(ClientRequest request) {
    String path = request.url().getRawPath();
    String query = request.url().getRawQuery();
    String pathAndQuery = query == null ? path : path + "?" + query;
    calls.add(new Call(request.method().name(), pathAndQuery, bodyOf(request)));

    String key = request.method().name() + " " + pathAndQuery;
    Reply reply =
        replies.entrySet().stream()
            .filter(e -> key.startsWith(e.getKey()))
            .max((a, b) -> Integer.compare(a.getKey().length(), b.getKey().length()))
            .map(Map.Entry::getValue)
            .orElse(new Reply(404, "{\"detail\":\"Document not found\"}"));
    return Mono.just(
        ClientResponse.create(HttpStatus.valueOf(reply.status()), strategies)
            .header("Content-Type", "application/json")
            .body(reply.json())
            .build());
  }

  private String bodyOf(ClientRequest request) {
    MockClientHttpRequest mock = new MockClientHttpRequest(request.method(), request.url());
    request
        .body()
        .insert(
            mock,
            new BodyInserter.Context() {
              @Override
              public List<HttpMessageWriter<?>> messageWriters() {
                return strategies.messageWriters();
              }

              @Override
              public java.util.Optional<org.springframework.http.server.reactive.ServerHttpRequest>
                  serverRequest() {
                return java.util.Optional.empty();
              }

              @Override
              public Map<String, Object> hints() {
                return Map.of();
              }
            })
        .block();
    return mock.getBodyAsString().defaultIfEmpty("").block();
  }
}
