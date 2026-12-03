package com.testcase.testcasemanagement.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.testcase.testcasemanagement.exception.GlobalExceptionHandler;
import com.testcase.testcasemanagement.exception.RagDisabledException;
import com.testcase.testcasemanagement.exception.ResourceNotFoundException;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.service.RagGlobalDocumentRequestService;
import com.testcase.testcasemanagement.service.RagService;
import com.testcase.testcasemanagement.service.TestCaseAiGenerationService;
import com.testcase.testcasemanagement.service.TestCaseCrossProjectService;
import com.testcase.testcasemanagement.service.TestCaseService;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService.CrossProjectMoveException;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService.MoveForbiddenException;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService.MoveNotFoundException;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService.MoveValidationException;
import com.testcase.testcasemanagement.service.TestCaseTreeMoveService.SystemFolderProtectedException;
import com.testcase.testcasemanagement.service.llm.LlmCallRateLimiter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * ICT-520: TestCaseController·RagController 의 오류 응답이 GlobalExceptionHandler 형식(ErrorResponse)으로
 * 모였는지와 상태 코드가 변경 전과 같은지 확인한다. 스프링 컨텍스트 없이 컨트롤러와 전역 처리기만 올린다.
 */
public class ControllerErrorResponseTest {

  private static final String CASE_JSON = "{\"name\":\"tc\",\"projectId\":\"p1\"}";
  private static final String TRANSFER_JSON = "{\"ids\":[\"a\"],\"targetProjectId\":\"p2\"}";

  private TestCaseService testCaseService;
  private TestCaseTreeMoveService treeMoveService;
  private TestCaseCrossProjectService crossProjectService;
  private TestCaseRepository testCaseRepository;
  private RagService ragService;
  private RagGlobalDocumentRequestService globalRequestService;
  private MockMvc mvc;

  @BeforeMethod
  public void setUp() {
    testCaseService = mock(TestCaseService.class);
    treeMoveService = mock(TestCaseTreeMoveService.class);
    crossProjectService = mock(TestCaseCrossProjectService.class);
    testCaseRepository = mock(TestCaseRepository.class);
    ragService = mock(RagService.class);
    globalRequestService = mock(RagGlobalDocumentRequestService.class);

    TestCaseController testCaseController =
        new TestCaseController(
            testCaseService,
            new ObjectMapper(),
            mock(TestCaseAiGenerationService.class),
            treeMoveService,
            crossProjectService);
    ReflectionTestUtils.setField(testCaseController, "testCaseRepository", testCaseRepository);
    RagController ragController =
        new RagController(
            ragService, testCaseService, globalRequestService, mock(LlmCallRateLimiter.class));

    mvc =
        MockMvcBuilders.standaloneSetup(testCaseController, ragController)
            .setControllerAdvice(new GlobalExceptionHandler(new SimpleMeterRegistry()))
            .build();
  }

  // ==================== TestCaseController: 이동·복사 ====================

  @Test
  public void moveValidationFailureReturns400WithErrorResponse() throws Exception {
    when(treeMoveService.move(eq("c1"), any())).thenThrow(new MoveValidationException("bad"));
    mvc.perform(
            post("/api/testcases/c1/move").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("MOVE_VALIDATION_FAILED"))
        .andExpect(jsonPath("$.message").value("bad"));
  }

  @Test
  public void moveTargetMissingReturns404() throws Exception {
    when(treeMoveService.move(eq("c1"), any())).thenThrow(new MoveNotFoundException("gone"));
    mvc.perform(
            post("/api/testcases/c1/move").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("gone"));
  }

  @Test
  public void moveBatchForbiddenReturns403() throws Exception {
    when(treeMoveService.moveBatch(any())).thenThrow(new MoveForbiddenException("no"));
    mvc.perform(
            post("/api/testcases/move-batch").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.errorCode").value("MOVE_FORBIDDEN"));
  }

  @Test
  public void moveBatchSystemFolderReturns409() throws Exception {
    when(treeMoveService.moveBatch(any())).thenThrow(new SystemFolderProtectedException("sys"));
    mvc.perform(
            post("/api/testcases/move-batch").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.errorCode").value("MOVE_CONFLICT"));
  }

  @Test
  public void crossProjectMoveConflictReturns409() throws Exception {
    when(crossProjectService.moveToProject(any())).thenThrow(new CrossProjectMoveException("x"));
    mvc.perform(
            post("/api/testcases/cross-project/move")
                .contentType(MediaType.APPLICATION_JSON)
                .content(TRANSFER_JSON))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.message").value("x"));
  }

  @Test
  public void crossProjectCopyMissingReturns404() throws Exception {
    when(crossProjectService.copyToProject(any())).thenThrow(new MoveNotFoundException("none"));
    mvc.perform(
            post("/api/testcases/cross-project/copy")
                .contentType(MediaType.APPLICATION_JSON)
                .content(TRANSFER_JSON))
        .andExpect(status().isNotFound());
  }

  // ==================== TestCaseController: 생성·수정·삭제·조회 ====================

  @Test
  public void createWithIllegalArgumentReturns400WithMessage() throws Exception {
    when(testCaseService.saveTestCase(any())).thenThrow(new IllegalArgumentException("dup name"));
    mvc.perform(post("/api/testcases").contentType(MediaType.APPLICATION_JSON).content(CASE_JSON))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("dup name"));
  }

  @Test
  public void createWithUnexpectedErrorReturns500WithoutInternalMessage() throws Exception {
    when(testCaseService.saveTestCase(any())).thenThrow(new IllegalStateException("db secret"));
    mvc.perform(post("/api/testcases").contentType(MediaType.APPLICATION_JSON).content(CASE_JSON))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void updateWithIllegalArgumentReturns400() throws Exception {
    when(testCaseService.updateTestCase(eq("c1"), any()))
        .thenThrow(new IllegalArgumentException("bad parent"));
    mvc.perform(put("/api/testcases/c1").contentType(MediaType.APPLICATION_JSON).content(CASE_JSON))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("bad parent"));
  }

  @Test
  public void deleteMissingReturns404WithErrorResponse() throws Exception {
    when(testCaseRepository.findById("c1")).thenReturn(Optional.empty());
    mvc.perform(delete("/api/testcases/c1"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  public void batchDeleteEmptyReturns400() throws Exception {
    mvc.perform(
            post("/api/testcases/batch/delete")
                .contentType(MediaType.APPLICATION_JSON)
                .content("[]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("The list of IDs to delete is empty."));
  }

  @Test
  public void getByIdFailureStays404() throws Exception {
    when(testCaseService.getTestCaseDtoById("c1")).thenThrow(new RuntimeException("not here"));
    mvc.perform(get("/api/testcases/c1"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  public void batchSaveEmptyReturns400() throws Exception {
    mvc.perform(post("/api/testcases/batch").contentType(MediaType.APPLICATION_JSON).content("[]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("The test case list is empty."));
  }

  @Test
  public void batchSaveIllegalArgumentReturns400() throws Exception {
    when(testCaseService.batchSaveTestCases(any()))
        .thenThrow(new IllegalArgumentException("projectId missing"));
    mvc.perform(
            post("/api/testcases/batch")
                .contentType(MediaType.APPLICATION_JSON)
                .content("[" + CASE_JSON + "]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("projectId missing"));
  }

  @Test
  public void projectTagsFailureReturns500() throws Exception {
    when(testCaseService.getProjectTags("p1")).thenThrow(new RuntimeException("boom"));
    mvc.perform(get("/api/testcases/projects/p1/tags"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  // ==================== TestCaseController: 가져오기·내보내기 ====================

  @Test
  public void csvImportTooLargeReturns400() throws Exception {
    MockMultipartFile big =
        new MockMultipartFile("file", "a.csv", "text/csv", new byte[2 * 1024 * 1024 + 1]);
    mvc.perform(multipart("/api/testcases/import/csv").file(big).param("projectId", "p1"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("File size exceeds 2MB limit"));
  }

  @Test
  public void csvImportRowErrorsKeepErrorAndDetails() throws Exception {
    when(testCaseService.importFromCsv(any(InputStream.class), eq("p1"), any()))
        .thenThrow(
            new TestCaseService.CsvImportException(
                "2 rows failed", List.of(Map.of("row", 3, "message", "name empty"))));
    MockMultipartFile file = new MockMultipartFile("file", "a.csv", "text/csv", "x".getBytes());
    mvc.perform(multipart("/api/testcases/import/csv").file(file).param("projectId", "p1"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("2 rows failed"))
        .andExpect(jsonPath("$.details[0].row").value(3));
  }

  @Test
  public void standardExcelImportSuccessKeepsBodyShape() throws Exception {
    when(testCaseService.importFromStandardExcel(any(InputStream.class), eq("p1")))
        .thenReturn(List.of());
    MockMultipartFile file = new MockMultipartFile("file", "a.xlsx", "application/x", new byte[1]);
    mvc.perform(
            multipart("/api/testcases/import/excel-standard").file(file).param("projectId", "p1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.importedCount").value(0))
        .andExpect(jsonPath("$.items").isArray());
  }

  @Test
  public void standardJsonImportTooLargeReturns400() throws Exception {
    MockMultipartFile big =
        new MockMultipartFile("file", "a.json", "application/json", new byte[5 * 1024 * 1024 + 1]);
    mvc.perform(multipart("/api/testcases/import/json").file(big).param("projectId", "p1"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("File size exceeds 5MB"));
  }

  @Test
  public void validateImportFailureReturns500() throws Exception {
    when(testCaseService.validateImport(any(InputStream.class), anyString(), anyString()))
        .thenThrow(new RuntimeException("parse"));
    MockMultipartFile file = new MockMultipartFile("file", "a.csv", "text/csv", "x".getBytes());
    mvc.perform(
            multipart("/api/testcases/import/validate")
                .file(file)
                .param("format", "csv")
                .param("projectId", "p1"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void csvExportFailureReturns500() throws Exception {
    when(testCaseService.exportToCsvBytes("p1")).thenThrow(new RuntimeException("io"));
    mvc.perform(get("/api/testcases/export/csv").param("projectId", "p1"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void googleSheetExportFailureKeeps500AndCauseMessage() throws Exception {
    org.mockito.Mockito.doThrow(new RuntimeException("sheet locked"))
        .when(testCaseService)
        .exportToGoogleSheetByProject(any(), any(), any(), any());
    mvc.perform(
            post("/api/testcases/export/google-sheet")
                .principal(new UsernamePasswordAuthenticationToken("u1", null, List.of()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"projectId\":\"p1\",\"googleSheetId\":\"s1\"}"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("sheet locked"));
  }

  // ==================== RagController ====================

  @Test
  public void ragDisabledStill503() throws Exception {
    when(ragService.listDocuments(any(), anyInt(), anyInt())).thenThrow(new RagDisabledException());
    mvc.perform(get("/api/rag/documents").param("projectId", UUID.randomUUID().toString()))
        .andExpect(status().isServiceUnavailable());
  }

  @Test
  public void ragUnexpectedErrorReturns500WithErrorResponse() throws Exception {
    when(ragService.listDocuments(any(), anyInt(), anyInt()))
        .thenThrow(new RuntimeException("fastapi down"));
    mvc.perform(get("/api/rag/documents").param("projectId", UUID.randomUUID().toString()))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void vectorizeSingleRuntimeErrorStays404() throws Exception {
    when(testCaseService.vectorizeSingleTestCase("c1")).thenThrow(new RuntimeException("missing"));
    mvc.perform(post("/api/rag/testcases/c1/vectorize"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  public void vectorizationStatusFailureIsAbsorbedAsNotVectorized() throws Exception {
    when(ragService.isTestCaseVectorized("c1")).thenThrow(new RuntimeException("timeout"));
    mvc.perform(get("/api/rag/testcases/c1/status"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.testCaseId").value("c1"))
        .andExpect(jsonPath("$.vectorized").value(false));
  }

  @Test
  public void vectorizationStatusRagDisabledStill503() throws Exception {
    when(ragService.isTestCaseVectorized("c1")).thenThrow(new RagDisabledException());
    mvc.perform(get("/api/rag/testcases/c1/status")).andExpect(status().isServiceUnavailable());
  }

  @Test
  public void globalRequestForMissingDocumentReturns404() throws Exception {
    when(globalRequestService.createRequest(any(), any(), any()))
        .thenThrow(new ResourceNotFoundException("Document not found in RAG API"));
    mvc.perform(
            post("/api/rag/documents/" + UUID.randomUUID() + "/global-request")
                .principal(new UsernamePasswordAuthenticationToken("u1", null, List.of())))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Document not found in RAG API"));
  }
}
