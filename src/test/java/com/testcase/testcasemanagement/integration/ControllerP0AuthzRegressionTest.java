package com.testcase.testcasemanagement.integration;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.testng.AbstractTestNGSpringContextTests;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

/**
 * 3모델 코드리뷰에서 P0로 식별된 컨트롤러 인가 결함들의 회귀 가드.
 *
 * <p>SchedulerAuthzTest 패턴을 따른다 — 전체 컨텍스트를 띄우고 MockMvc로 실제 요청을 보내 보호 경계를 검증한다. 데이터 시딩이나 바디 검증에 의존하지
 * 않도록, (1) 비인증 요청은 401/403 이어야 하고 (2) 순수 롤 검사(hasRole)만 하는 관리자 엔드포인트는 권한 없는 인증 사용자에게 403 이어야 함을
 * 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class ControllerP0AuthzRegressionTest extends AbstractTestNGSpringContextTests {

  @Autowired private WebApplicationContext context;
  @Autowired private FilterChainProxy securityFilters;
  private MockMvc mockMvc;

  @BeforeClass
  public void setup() {
    mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
  }

  private void assertRejected(int status, String label) {
    org.testng.Assert.assertTrue(
        status == 401 || status == 403, label + " 는 401/403 이어야 함, 실제=" + status);
  }

  /** P0-E: /executions 가 SPA permitAll 과 겹쳐 비인증 노출되던 것을 /api/executions 로 이전 → 인증 필요. */
  @Test
  public void unauthenticated_getExecutionById_isRejected() throws Exception {
    int status =
        mockMvc.perform(get("/api/executions/any-id")).andReturn().getResponse().getStatus();
    assertRejected(status, "비인증 실행 조회");
  }

  /** P0-I: RAG 문서 단건 조회는 문서 소속 프로젝트 접근 권한 필요(비인증 차단). */
  @Test
  public void unauthenticated_getRagDocument_isRejected() throws Exception {
    int status =
        mockMvc
            .perform(get("/api/rag/documents/11111111-1111-1111-1111-111111111111"))
            .andReturn()
            .getResponse()
            .getStatus();
    assertRejected(status, "비인증 RAG 문서 조회");
  }

  /** P0-J: 첨부 다운로드는 소속 프로젝트 접근 권한 필요(비인증 차단). */
  @Test
  public void unauthenticated_downloadTestCaseAttachment_isRejected() throws Exception {
    int status =
        mockMvc
            .perform(get("/api/testcase-attachments/any-id/download"))
            .andReturn()
            .getResponse()
            .getStatus();
    assertRejected(status, "비인증 첨부 다운로드");
  }

  /** P0-K: JUnit 결과 삭제는 프로젝트 변경 권한 필요(비인증 차단). */
  @Test
  public void unauthenticated_deleteJunitResult_isRejected() throws Exception {
    int status =
        mockMvc.perform(delete("/api/junit-results/any-id")).andReturn().getResponse().getStatus();
    assertRejected(status, "비인증 JUnit 결과 삭제");
  }

  /** P0-D: 첨부 admin 정리(파괴적 삭제) 엔드포인트 — 비인증 차단. */
  @Test
  public void unauthenticated_cleanupUnusedAttachments_isRejected() throws Exception {
    int status =
        mockMvc
            .perform(delete("/api/testcase-attachments/admin/cleanup-unused"))
            .andReturn()
            .getResponse()
            .getStatus();
    assertRejected(status, "비인증 첨부 정리");
  }

  /**
   * P0-D 핵심: 경로 명명(/testcase-attachments/admin/**)이 /api/admin/** 규칙을 안 타서 일반 TESTER 가 파일을 물리 삭제할 수
   * 있던 결함. @PreAuthorize("hasRole('ADMIN')") 부여로 TESTER 는 403 이어야 한다.
   */
  @Test
  public void tester_cleanupUnusedAttachments_isForbidden() throws Exception {
    int status =
        mockMvc
            .perform(
                delete("/api/testcase-attachments/admin/cleanup-unused")
                    .with(user("tester").roles("TESTER")))
            .andReturn()
            .getResponse()
            .getStatus();
    org.testng.Assert.assertEquals(status, 403, "TESTER 의 첨부 정리는 403 이어야 함, 실제=" + status);
  }

  /**
   * RAG 채팅은 인증뿐 아니라 요청한 프로젝트 접근 권한이 필요하다. 비인증 요청은 401/403 이어야 한다.
   *
   * <p>이전에는 @PreAuthorize("isAuthenticated()") 만 있어, 인증만 되면 권한 없는 프로젝트의 데이터를 조회할 수 있었다(크로스 프로젝트
   * 유출). canAccessProject 로 전환한 뒤의 회귀 가드다.
   */
  @Test
  public void unauthenticated_ragChat_isRejected() throws Exception {
    int status =
        mockMvc
            .perform(
                post("/api/rag/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"projectId\":\"11111111-1111-1111-1111-111111111111\",\"message\":\"안녕\"}"))
            .andReturn()
            .getResponse()
            .getStatus();
    assertRejected(status, "비인증 RAG 채팅");
  }

  /** RAG 채팅 스트리밍도 같은 보호 경계를 가진다(비인증 차단). */
  @Test
  public void unauthenticated_ragChatStream_isRejected() throws Exception {
    int status =
        mockMvc
            .perform(
                post("/api/rag/chat/stream")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"projectId\":\"11111111-1111-1111-1111-111111111111\",\"message\":\"안녕\"}"))
            .andReturn()
            .getResponse()
            .getStatus();
    assertRejected(status, "비인증 RAG 채팅 스트리밍");
  }

  /**
   * 스트리밍 응답을 닫을 때 컨테이너가 같은 요청을 ASYNC 로 다시 디스패치한다. 이때 인증을 또 요구하면 이미 응답이 나간 뒤라 예외가 되고 연결이 비정상 종료돼,
   * 화면이 답변을 다 받고도 실패로 처리했다. 처음 요청(REQUEST)은 위 테스트대로 계속 막는다.
   */
  @Test
  public void asyncDispatch_ragChatStream_isNotAuthorizedAgain() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/rag/chat/stream");
    request.setServletPath("/api/rag/chat/stream");
    request.setDispatcherType(DispatcherType.ASYNC);
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    securityFilters.doFilter(request, response, chain);

    org.testng.Assert.assertEquals(response.getStatus(), 200, "ASYNC 디스패치는 막히지 않아야 함");
    org.testng.Assert.assertNotNull(chain.getRequest(), "보안 필터를 지나 서블릿까지 닿아야 함");
  }
}
