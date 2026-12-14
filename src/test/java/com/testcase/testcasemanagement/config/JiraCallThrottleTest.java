package com.testcase.testcasemanagement.config;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.fail;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.testng.annotations.Test;

/** Jira 호출이 한꺼번에 몰리지 않고 순서대로 나가는지 확인한다. */
public class JiraCallThrottleTest {

  private static MockClientHttpRequest request() {
    return new MockClientHttpRequest(HttpMethod.GET, URI.create("https://jira.example.com/x"));
  }

  @Test
  public void 동시_호출_수를_1로_제한하면_한_번에_하나씩만_나간다() throws Exception {
    JiraCallThrottle throttle = new JiraCallThrottle(1, 10_000);
    AtomicInteger inFlight = new AtomicInteger();
    AtomicInteger maxInFlight = new AtomicInteger();
    ClientHttpRequestExecution slowJira =
        (req, body) -> {
          int now = inFlight.incrementAndGet();
          maxInFlight.accumulateAndGet(now, Math::max);
          try {
            Thread.sleep(20);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          } finally {
            inFlight.decrementAndGet();
          }
          return new MockClientHttpResponse(new byte[0], HttpStatus.OK);
        };

    ExecutorService pool = Executors.newFixedThreadPool(8);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<?>> futures = new ArrayList<>();
    for (int i = 0; i < 16; i++) {
      futures.add(
          pool.submit(
              () -> {
                start.await();
                return throttle.intercept(request(), new byte[0], slowJira);
              }));
    }
    start.countDown();
    for (Future<?> f : futures) {
      f.get(10, TimeUnit.SECONDS);
    }
    pool.shutdown();

    assertEquals(maxInFlight.get(), 1);
    assertEquals(throttle.availablePermits(), 1);
  }

  @Test
  public void 대기_한도를_넘기면_호출하지_않고_실패한다() throws Exception {
    JiraCallThrottle throttle = new JiraCallThrottle(1, 50);
    CountDownLatch holding = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    ClientHttpRequestExecution blockingJira =
        (req, body) -> {
          holding.countDown();
          try {
            release.await(5, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          return new MockClientHttpResponse(new byte[0], HttpStatus.OK);
        };
    AtomicInteger secondCalls = new AtomicInteger();

    ExecutorService pool = Executors.newSingleThreadExecutor();
    Future<?> first = pool.submit(() -> throttle.intercept(request(), new byte[0], blockingJira));
    assertTrue(holding.await(5, TimeUnit.SECONDS));

    try {
      throttle.intercept(
          request(),
          new byte[0],
          (req, body) -> {
            secondCalls.incrementAndGet();
            return new MockClientHttpResponse(new byte[0], HttpStatus.OK);
          });
      fail("대기 한도를 넘겼는데 예외가 나지 않았다");
    } catch (IOException expected) {
      assertTrue(expected.getMessage().contains("대기열 시간 초과"));
    }

    release.countDown();
    first.get(5, TimeUnit.SECONDS);
    pool.shutdown();

    assertEquals(secondCalls.get(), 0);
    assertEquals(throttle.availablePermits(), 1);
  }
}
