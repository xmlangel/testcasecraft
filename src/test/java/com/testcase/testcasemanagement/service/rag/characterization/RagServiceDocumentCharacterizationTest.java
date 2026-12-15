package com.testcase.testcasemanagement.service.rag.characterization;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.testcase.testcasemanagement.dto.rag.RagAdvancedSearchRequest;
import com.testcase.testcasemanagement.dto.rag.RagChunkListResponse;
import com.testcase.testcasemanagement.dto.rag.RagConversationMessageIndexRequest;
import com.testcase.testcasemanagement.dto.rag.RagConversationMessageIndexResponse;
import com.testcase.testcasemanagement.dto.rag.RagDocumentListResponse;
import com.testcase.testcasemanagement.dto.rag.RagDocumentResponse;
import com.testcase.testcasemanagement.dto.rag.RagSearchRequest;
import com.testcase.testcasemanagement.dto.rag.RagSearchResponse;
import com.testcase.testcasemanagement.exception.RagDisabledException;
import com.testcase.testcasemanagement.exception.RagVectorWriteDisabledException;
import com.testcase.testcasemanagement.repository.LlmConfigRepository;
import com.testcase.testcasemanagement.security.EncryptionUtil;
import com.testcase.testcasemanagement.service.RagServiceImpl;
import com.testcase.testcasemanagement.service.SystemSettingService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.mock.web.MockMultipartFile;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * ICT-521: RagServiceImpl 분해 전 문서 관리·검색·테스트케이스/대화 색인의 현재 동작을 고정한다.
 *
 * <p>RAG API 는 {@link FakeRagApi} 로 대신하고, 어떤 경로로 무엇을 보냈는지와 응답·오류를 어떻게 돌려주는지를 본다.
 */
public class RagServiceDocumentCharacterizationTest {

  private static final UUID DOC = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID PROJECT = UUID.fromString("22222222-2222-2222-2222-222222222222");

  private FakeRagApi api;
  private SystemSettingService settings;
  private RagServiceImpl service;

  @BeforeMethod
  public void setUp() {
    api = new FakeRagApi();
    settings = mock(SystemSettingService.class);
    when(settings.getBooleanSetting(eq(RagDisabledException.SETTING_KEY), anyBoolean()))
        .thenReturn(true);
    when(settings.getBooleanSetting(eq(RagVectorWriteDisabledException.SETTING_KEY), anyBoolean()))
        .thenReturn(true);
    service =
        new RagServiceImpl(
            api.webClient(),
            "http://rag.test",
            mock(LlmConfigRepository.class),
            mock(EncryptionUtil.class),
            settings);
  }

  private static String doc(UUID id, String fileName, String analysisStatus, String embedding) {
    return "{\"id\":\""
        + id
        + "\",\"fileName\":\""
        + fileName
        + "\",\"analysisStatus\":\""
        + analysisStatus
        + "\",\"totalChunks\":3"
        + (embedding == null ? "" : ",\"metaData\":{\"embedding_status\":\"" + embedding + "\"}")
        + "}";
  }

  // ---------------- 문서 관리 ----------------

  @Test
  public void upload_sendsMultipartWithProjectAndUploader() {
    api.on("POST /api/v1/documents/upload", 200, doc(DOC, "a.txt", "pending", null));
    MockMultipartFile file =
        new MockMultipartFile(
            "file", "a.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8));

    RagDocumentResponse r = service.uploadDocument(file, PROJECT, "kim");

    Assert.assertEquals(r.getId(), DOC);
    String body = api.last().body();
    Assert.assertTrue(body.contains("name=\"project_id\""), body);
    Assert.assertTrue(body.contains(PROJECT.toString()));
    Assert.assertTrue(body.contains("name=\"uploaded_by\""));
    Assert.assertTrue(body.contains("filename=\"a.txt\""));
  }

  @Test
  public void upload_wrapsApiErrorsWithMessage() {
    api.on("POST /api/v1/documents/upload", 500, "{\"detail\":\"boom\"}");
    MockMultipartFile file = new MockMultipartFile("file", "a.txt", "text/plain", new byte[] {1});
    RuntimeException e =
        Assert.expectThrows(
            RuntimeException.class, () -> service.uploadDocument(file, PROJECT, null));
    Assert.assertEquals(
        e.getMessage(), "Failed to upload document: RAG API server error: {\"detail\":\"boom\"}");
  }

  @Test
  public void analyzeAndEmbed_useDefaultParserAndConvertEmbeddingResponse() {
    api.on("POST /api/v1/documents/" + DOC + "/analyze", 200, doc(DOC, "a", "processing", null))
        .on(
            "POST /api/v1/embeddings/generate",
            200,
            "{\"document_id\":\"" + DOC + "\",\"total_chunks\":7,\"message\":\"started\"}");

    Assert.assertEquals(service.analyzeDocument(DOC, null).getAnalysisStatus(), "processing");
    Assert.assertEquals(
        api.last().pathAndQuery(), "/api/v1/documents/" + DOC + "/analyze?parser=pymupdf4llm");

    RagDocumentResponse emb = service.generateEmbeddings(DOC);
    Assert.assertEquals(emb.getId(), DOC);
    Assert.assertEquals(emb.getTotalChunks(), Integer.valueOf(7));
    Assert.assertEquals(emb.getMessage(), "started");
    Assert.assertEquals(api.last().body(), "{\"document_id\":\"" + DOC + "\"}");
  }

  @Test
  public void readOperations_buildPathsAndDefaults() {
    api.on("GET /api/v1/documents/" + DOC + "/chunks", 200, "{\"total\":0,\"chunks\":[]}")
        .on("GET /api/v1/documents/" + DOC + "/download", 200, "\"x\"")
        .on("GET /api/v1/documents/" + DOC, 200, doc(DOC, "a.txt", "completed", null))
        .on(
            "GET /api/v1/documents/?",
            200,
            "{\"total\":1,\"page\":1,\"pageSize\":1000,\"documents\":[]}")
        .on("DELETE /api/v1/documents/" + DOC, 200, "done");

    Assert.assertEquals(service.getDocument(DOC).getFileName(), "a.txt");
    RagChunkListResponse chunks = service.getDocumentChunks(DOC, null, null);
    Assert.assertEquals(chunks.getTotal(), Integer.valueOf(0));
    Assert.assertEquals(
        api.last().pathAndQuery(), "/api/v1/documents/" + DOC + "/chunks?skip=0&limit=50");
    RagDocumentListResponse list = service.listDocuments(PROJECT, 2, 5);
    Assert.assertEquals(list.getTotal(), Integer.valueOf(1));
    Assert.assertEquals(
        api.last().pathAndQuery(),
        "/api/v1/documents/?project_id=" + PROJECT + "&page=2&page_size=5");
    // 응답 본문을 그대로 돌려준다(본문이 없을 때만 고정 문구).
    Assert.assertEquals(service.deleteDocument(DOC), "done");
    Assert.assertNotNull(service.downloadDocument(DOC));
  }

  @Test
  public void getDocument_notFoundIsWrapped() {
    RuntimeException e =
        Assert.expectThrows(RuntimeException.class, () -> service.getDocument(DOC));
    Assert.assertEquals(
        e.getMessage(),
        "Failed to retrieve document: RAG API client error: {\"detail\":\"Document not found\"}");
  }

  @Test
  public void globalDocuments_useGlobalProjectId() {
    api.on("POST /api/v1/documents/upload", 200, doc(DOC, "g.txt", "pending", null))
        .on(
            "GET /api/v1/documents/",
            200,
            "{\"total\":0,\"page\":1,\"pageSize\":1000,\"documents\":[]}")
        .on(
            "POST /api/v1/documents/" + DOC + "/move-to-project",
            200,
            doc(DOC, "g.txt", "completed", null));
    MockMultipartFile file = new MockMultipartFile("file", "g.txt", "text/plain", new byte[] {1});

    service.uploadGlobalDocument(file, "kim");
    Assert.assertTrue(api.last().body().contains(RagServiceImpl.GLOBAL_PROJECT_ID.toString()));
    service.listGlobalDocuments(1, 10);
    Assert.assertTrue(
        api.last().pathAndQuery().contains("project_id=" + RagServiceImpl.GLOBAL_PROJECT_ID),
        api.last().pathAndQuery());
    service.moveDocumentToGlobal(DOC, "kim", "shared");
    Assert.assertEquals(api.last().method(), "POST");
    Assert.assertTrue(api.last().body().contains(RagServiceImpl.GLOBAL_PROJECT_ID.toString()));
  }

  // ---------------- 설정 스위치 ----------------

  @Test
  public void ragDisabled_blocksUserOperationsButVectorizeSkipsSilently() {
    when(settings.getBooleanSetting(eq(RagDisabledException.SETTING_KEY), anyBoolean()))
        .thenReturn(false);
    Assert.expectThrows(RagDisabledException.class, () -> service.getDocument(DOC));
    Assert.expectThrows(
        RagDisabledException.class, () -> service.searchSimilar(new RagSearchRequest()));
    Assert.expectThrows(RagDisabledException.class, () -> service.listDocuments(null, 1, 1));
    service.vectorizeTestCase("tc", "n", "c", PROJECT, "kim");
    service.deleteTestCaseFromRAG("tc");
    Assert.assertTrue(api.calls().isEmpty());
  }

  @Test
  public void vectorWriteDisabled_blocksWritesButNotReads() {
    when(settings.getBooleanSetting(eq(RagVectorWriteDisabledException.SETTING_KEY), anyBoolean()))
        .thenReturn(false);
    api.on("GET /api/v1/documents/" + DOC, 200, doc(DOC, "a.txt", "completed", null));
    MockMultipartFile file = new MockMultipartFile("file", "a.txt", "text/plain", new byte[] {1});
    Assert.expectThrows(
        RagVectorWriteDisabledException.class, () -> service.uploadDocument(file, PROJECT, null));
    Assert.expectThrows(
        RagVectorWriteDisabledException.class, () -> service.uploadGlobalDocument(file, null));
    Assert.assertEquals(service.getDocument(DOC).getFileName(), "a.txt");
  }

  // ---------------- 검색 ----------------

  @Test
  public void search_postsRequestAndWrapsErrors() {
    api.on("POST /api/v1/search/similar", 200, "{\"totalResults\":2,\"results\":[]}");
    RagSearchRequest req = new RagSearchRequest();
    req.setQueryText("로그인");
    RagSearchResponse r = service.searchSimilar(req);
    Assert.assertEquals(r.getTotalResults(), Integer.valueOf(2));
    Assert.assertTrue(api.last().body().contains("\"query_text\":\"로그인\""), api.last().body());

    RagAdvancedSearchRequest adv = new RagAdvancedSearchRequest();
    adv.setQueryText("q");
    RuntimeException e =
        Assert.expectThrows(RuntimeException.class, () -> service.searchAdvanced(adv));
    Assert.assertTrue(e.getMessage().startsWith("Advanced search failed: RAG API client error"));
  }

  // ---------------- 테스트케이스 색인 ----------------

  @Test
  public void vectorizeTestCase_replacesOldDocThenUploadsAnalyzesAndEmbeds() {
    UUID old = UUID.fromString("33333333-3333-3333-3333-333333333333");
    api.on(
            "GET /api/v1/documents/?",
            200,
            "{\"total\":1,\"page\":1,\"pageSize\":1000,\"documents\":["
                + doc(old, "testcase_tc-1.txt", "completed", null)
                + "]}")
        .on("DELETE /api/v1/documents/" + old, 200, "")
        .on("POST /api/v1/documents/upload", 200, doc(DOC, "testcase_tc-1.txt", "pending", null))
        .on("POST /api/v1/documents/" + DOC + "/analyze", 200, doc(DOC, "x", "processing", null))
        .on("GET /api/v1/documents/" + DOC, 200, doc(DOC, "x", "completed", "completed"))
        .on("POST /api/v1/embeddings/generate", 200, "{\"total_chunks\":3,\"message\":\"ok\"}");

    service.vectorizeTestCase("tc-1", "로그인", "본문", PROJECT, "kim");

    List<String> seq =
        api.calls().stream()
            .map(c -> c.method() + " " + c.pathAndQuery().split("\\?")[0])
            .collect(Collectors.toList());
    Assert.assertEquals(
        seq,
        List.of(
            "GET /api/v1/documents/",
            "DELETE /api/v1/documents/" + old,
            "POST /api/v1/documents/upload",
            "POST /api/v1/documents/" + DOC + "/analyze",
            "GET /api/v1/documents/" + DOC,
            "POST /api/v1/embeddings/generate",
            "GET /api/v1/documents/" + DOC));
    Assert.assertEquals(
        api.calls().get(0).pathAndQuery(),
        "/api/v1/documents/?file_name=testcase_tc-1.txt&page=1&page_size=1000",
        "ICT-531: 전체 목록이 아니라 파일명으로 찾는다");
    Assert.assertTrue(api.calls().get(2).body().contains("filename=\"testcase_tc-1.txt\""));
  }

  @Test
  public void vectorizeTestCase_stopsWhenAnalysisFails() {
    api.on(
            "GET /api/v1/documents/?",
            200,
            "{\"total\":0,\"page\":1,\"pageSize\":1000,\"documents\":[]}")
        .on("POST /api/v1/documents/upload", 200, doc(DOC, "t", "pending", null))
        .on("POST /api/v1/documents/" + DOC + "/analyze", 200, doc(DOC, "t", "processing", null))
        .on("GET /api/v1/documents/" + DOC, 200, doc(DOC, "t", "failed", null));

    service.vectorizeTestCase("tc-2", "n", "c", PROJECT, "kim");
    Assert.assertTrue(
        api.calls().stream().noneMatch(c -> c.pathAndQuery().startsWith("/api/v1/embeddings")));
  }

  @Test
  public void isTestCaseVectorized_usesTenSecondCacheUntilInvalidated() {
    api.on(
        "GET /api/v1/documents/?",
        200,
        "{\"total\":1,\"page\":1,\"pageSize\":1000,\"documents\":["
            + doc(DOC, "testcase_a.txt", "completed", null)
            + "]}");

    Assert.assertTrue(service.isTestCaseVectorized("a"));
    Assert.assertFalse(service.isTestCaseVectorized("b"));
    Assert.assertEquals(api.calls().size(), 1, "두 번째 조회는 캐시를 쓴다");
    service.invalidateDocumentListCache();
    service.isTestCaseVectorized("a");
    Assert.assertEquals(api.calls().size(), 2);
  }

  @Test
  public void isTestCaseVectorized_returnsFalseWhenApiFails() {
    Assert.assertFalse(service.isTestCaseVectorized("a"));
  }

  @Test
  public void deleteTestCaseFromRag_deletesEveryMatchingFileAndSwallowsErrors() {
    UUID other = UUID.fromString("44444444-4444-4444-4444-444444444444");
    api.on(
            "GET /api/v1/documents/?",
            200,
            "{\"total\":3,\"page\":1,\"pageSize\":1000,\"documents\":["
                + doc(DOC, "testcase_x.txt", "completed", null)
                + ","
                + doc(other, "testcase_x.txt", "completed", null)
                + ","
                + doc(UUID.randomUUID(), "testcase_y.txt", "completed", null)
                + "]}")
        .on("DELETE /api/v1/documents/" + DOC, 500, "{}");

    service.deleteTestCaseFromRAG("x");
    Assert.assertEquals(api.calls().stream().filter(c -> c.method().equals("DELETE")).count(), 2);
  }

  // ---------------- 대화 색인 ----------------

  @Test
  public void conversationIndex_postsAndSkipsWhenWriteDisabled() {
    UUID msg = UUID.randomUUID();
    api.on(
            "POST /api/v1/conversations/messages",
            200,
            "{\"message_id\":\"" + msg + "\",\"status\":\"indexed\"}")
        .on("DELETE /api/v1/conversations/messages/" + msg, 204, "");
    RagConversationMessageIndexResponse r =
        service.indexConversationMessage(
            RagConversationMessageIndexRequest.builder().messageId(msg).question("q").build());
    Assert.assertEquals(r.getStatus(), "indexed");
    service.deleteConversationMessage(msg);
    Assert.assertEquals(api.last().method(), "DELETE");

    RuntimeException e =
        Assert.expectThrows(
            RuntimeException.class, () -> service.deleteConversationMessage(UUID.randomUUID()));
    Assert.assertTrue(
        e.getMessage().startsWith("Failed to delete conversation message embedding: "));
  }

  // ---------------- 응답 필드 누락 (발견한 결함, 현재 동작 그대로 고정) ----------------

  @Test
  public void listWithoutPageFields_failsAndDisablesTestCaseLookups() {
    api.on(
        "GET /api/v1/documents/?",
        200,
        "{\"total\":1,\"documents\":[" + doc(DOC, "testcase_a.txt", "completed", null) + "]}");
    RuntimeException e =
        Assert.expectThrows(RuntimeException.class, () -> service.listDocuments(null, 1, 10));
    Assert.assertTrue(e.getMessage().startsWith("Failed to retrieve document list: "));
    Assert.assertTrue(e.getCause() instanceof NullPointerException);
    // 목록 조회가 실패하므로 같은 목록을 쓰는 두 기능이 조용히 아무것도 하지 않는다.
    Assert.assertFalse(service.isTestCaseVectorized("a"));
    service.deleteTestCaseFromRAG("a");
    Assert.assertTrue(api.calls().stream().noneMatch(c -> c.method().equals("DELETE")));
  }

  @Test
  public void embeddingWithoutTotalChunks_fails() {
    api.on("POST /api/v1/embeddings/generate", 200, "{\"message\":\"ok\"}");
    RuntimeException e =
        Assert.expectThrows(RuntimeException.class, () -> service.generateEmbeddings(DOC));
    Assert.assertTrue(e.getMessage().startsWith("Failed to create embedding: "));
    Assert.assertTrue(e.getCause() instanceof NullPointerException);
  }
}
