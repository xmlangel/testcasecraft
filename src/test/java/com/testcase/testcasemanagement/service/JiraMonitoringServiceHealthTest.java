package com.testcase.testcasemanagement.service;

import static org.testng.Assert.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.testcase.testcasemanagement.dto.JiraConfigDto;
import java.lang.reflect.Field;
import java.net.URI;
import java.util.Optional;
import org.springframework.boot.actuate.health.Status;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import org.testng.annotations.Test;

/**
 * Jira 모니터링 헬스 지표가 외부 요인으로 운영 헬스를 끌어내리지 않는지 확인한다.
 *
 * <p>2026-12-14 운영(1.0.141)에서 도달할 수 없는 주소로 한 연결 시험이 몰려 성공률이 27% 가 됐고, 누적 카운터라 회복되지 않아 컨테이너가 4일 넘게
 * unhealthy 로 남았다.
 */
public class JiraMonitoringServiceHealthTest {

  /** 모든 요청에서 네트워크 오류를 던지는 RestTemplate. 실제 접속은 하지 않는다. */
  private static class UnreachableRestTemplate extends RestTemplate {
    @Override
    public <T> ResponseEntity<T> exchange(
        URI url, HttpMethod method, HttpEntity<?> request, Class<T> responseType) {
      throw new ResourceAccessException("Connection refused (connect failed)");
    }
  }

  private static JiraMonitoringService monitoring() throws Exception {
    JiraMonitoringService service = new JiraMonitoringService(Optional.empty(), Optional.empty());
    Field enabled = JiraMonitoringService.class.getDeclaredField("monitoringEnabled");
    enabled.setAccessible(true);
    enabled.set(service, true);
    Field retention = JiraMonitoringService.class.getDeclaredField("metricRetentionHours");
    retention.setAccessible(true);
    retention.set(service, 72);
    return service;
  }

  private static JiraApiService apiWith(JiraMonitoringService monitoring) throws Exception {
    JiraApiService service =
        new JiraApiService(
            new UnreachableRestTemplate(),
            new ObjectMapper(),
            Optional.empty(),
            Optional.of(monitoring));
    Field allowPrivate = JiraApiService.class.getDeclaredField("allowPrivateTargets");
    allowPrivate.setAccessible(true);
    allowPrivate.set(service, true);
    return service;
  }

  private static JiraConfigDto.TestConnectionDto unreachableConfig() {
    return JiraConfigDto.TestConnectionDto.builder()
        .serverUrl("https://jira.example.com")
        .username("qa@example.com")
        .apiToken("token")
        .build();
  }

  @Test
  public void 오류_한_건으로는_DOWN_이_되지_않는다() throws Exception {
    JiraMonitoringService monitoring = monitoring();

    monitoring.recordError("JIRA 네트워크 오류", new RuntimeException("refused"));

    assertEquals(monitoring.health().getStatus(), Status.UP);
  }

  @Test
  public void 성공률이_70퍼센트_미만이면_DOWN_이다() throws Exception {
    JiraMonitoringService monitoring = monitoring();

    for (int i = 0; i < 30; i++) {
      monitoring.recordApiCall(false, 10);
    }

    assertEquals(monitoring.health().getStatus(), Status.DOWN);
  }

  @Test
  public void 사용자_입력_주소로_한_연결_시험은_헬스에_반영하지_않는다() throws Exception {
    JiraMonitoringService monitoring = monitoring();
    JiraApiService api = apiWith(monitoring);

    for (int i = 0; i < 30; i++) {
      JiraConfigDto.ConnectionStatusDto status = api.testConnection(unreachableConfig(), false);
      assertEquals(status.getIsConnected(), Boolean.FALSE);
    }

    assertEquals(monitoring.getSystemMetrics().getTotalApiCalls(), 0L);
    assertEquals(monitoring.health().getStatus(), Status.UP);
  }

  @Test
  public void 저장된_설정으로_한_연결_시험은_계속_기록한다() throws Exception {
    JiraMonitoringService monitoring = monitoring();
    JiraApiService api = apiWith(monitoring);

    for (int i = 0; i < 30; i++) {
      api.testConnection(unreachableConfig());
    }

    assertEquals(monitoring.getSystemMetrics().getTotalApiCalls(), 30L);
    assertEquals(monitoring.health().getStatus(), Status.DOWN);
  }
}
