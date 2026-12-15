package com.testcase.testcasemanagement.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testcase.testcasemanagement.service.JiraMonitoringService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

/**
 * 컨테이너 헬스체크가 보는 readiness 프로브가 외부 Jira 상태와 무관하게 열려 있는지 확인한다.
 *
 * <p>Dockerfile·docker-compose 의 HEALTHCHECK 는 /actuator/health/readiness 를 본다. 전체 /actuator/health
 * 에는 외부 Jira 연동 지표가 섞여 있어, 외부 장애가 컨테이너 unhealthy 로 이어졌다(2026-12-14 운영 1.0.141).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class ActuatorReadinessProbeTest extends AbstractTestNGSpringContextTests {

  @Autowired private MockMvc mockMvc;

  @Autowired(required = false)
  private JiraMonitoringService jiraMonitoringService;

  @AfterMethod
  public void resetJiraMetrics() {
    if (jiraMonitoringService != null) {
      jiraMonitoringService.resetMetrics();
    }
  }

  @Test
  public void readiness_프로브는_인증_없이_UP_을_돌려준다() throws Exception {
    mockMvc
        .perform(get("/actuator/health/readiness"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));
  }

  @Test
  public void Jira_연동이_DOWN_이어도_readiness_는_UP_이다() throws Exception {
    if (jiraMonitoringService == null) {
      return;
    }
    for (int i = 0; i < 30; i++) {
      jiraMonitoringService.recordApiCall(false, 10);
    }

    mockMvc.perform(get("/actuator/health")).andExpect(status().isServiceUnavailable());
    mockMvc
        .perform(get("/actuator/health/readiness"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));
  }
}
