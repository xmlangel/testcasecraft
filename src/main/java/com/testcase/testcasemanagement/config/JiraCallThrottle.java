package com.testcase.testcasemanagement.config;

import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * 외부 Jira 호출의 동시 실행 수를 제한한다.
 *
 * <p>연결 시험·동기화 스케줄러·배치 처리가 각자 스레드에서 Jira 를 부르므로, 제한이 없으면 짧은 시간에 호출이 몰린다(2026-12-10 01~07 KST 에 한 시간
 * 115건). 공정 세마포어로 순서대로 내보내고, 앞선 호출이 늦어 대기가 길어지면 기다리지 않고 실패로 돌려준다. 실패는 RestTemplate 이 {@code
 * ResourceAccessException} 으로 감싸 기존 네트워크 오류 처리 경로를 그대로 탄다.
 */
@Slf4j
public class JiraCallThrottle implements ClientHttpRequestInterceptor {

  private final Semaphore permits;
  private final long acquireTimeoutMs;

  /**
   * @param maxConcurrent 동시에 나갈 수 있는 Jira 호출 수. 1 이면 순차 처리.
   * @param acquireTimeoutMs 차례를 기다리는 최대 시간(ms). 넘으면 호출하지 않고 실패한다.
   */
  public JiraCallThrottle(int maxConcurrent, long acquireTimeoutMs) {
    this.permits = new Semaphore(Math.max(1, maxConcurrent), true);
    this.acquireTimeoutMs = Math.max(0, acquireTimeoutMs);
  }

  @Override
  public ClientHttpResponse intercept(
      HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
    boolean acquired;
    try {
      acquired = permits.tryAcquire(acquireTimeoutMs, TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Jira 호출 대기 중 인터럽트됨", e);
    }
    if (!acquired) {
      log.warn(
          "Jira 호출 대기 시간 초과({}ms) - 호출하지 않음: {} {}",
          acquireTimeoutMs,
          request.getMethod(),
          request.getURI().getHost());
      throw new IOException("Jira 호출 대기열 시간 초과(" + acquireTimeoutMs + "ms)");
    }
    try {
      return execution.execute(request, body);
    } finally {
      permits.release();
    }
  }

  /** 지금 비어 있는 호출 자리 수 (모니터링·테스트용). */
  public int availablePermits() {
    return permits.availablePermits();
  }
}
