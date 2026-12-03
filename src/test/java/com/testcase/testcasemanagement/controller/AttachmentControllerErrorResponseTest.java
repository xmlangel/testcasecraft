package com.testcase.testcasemanagement.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testcase.testcasemanagement.dto.TestCaseAttachmentDto;
import com.testcase.testcasemanagement.dto.TestResultAttachmentDto;
import com.testcase.testcasemanagement.dto.TestSessionAttachmentDto;
import com.testcase.testcasemanagement.exception.GlobalExceptionHandler;
import com.testcase.testcasemanagement.model.TestCaseAttachment;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.repository.UserRepository;
import com.testcase.testcasemanagement.service.FileStorageService;
import com.testcase.testcasemanagement.service.I18nService;
import com.testcase.testcasemanagement.service.TestCaseFileStorageService;
import com.testcase.testcasemanagement.service.TestSessionFileStorageService;
import com.testcase.testcasemanagement.service.UserAccountService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * ICT-520: 첨부 컨트롤러 세 개(TestCase·TestResult·TestSession Attachment)의 오류 응답이 ErrorResponse 형식으로 모였는지,
 * 상태 코드와 다운로드 응답 헤더가 변경 전과 같은지 확인한다. 스프링 컨텍스트 없이 컨트롤러와 전역 처리기만 올린다.
 */
public class AttachmentControllerErrorResponseTest {

  private static final String TC = "/api/testcase-attachments";
  private static final String TR = "/api/attachments";
  private static final String TS = "/api/session-attachments";

  private TestCaseFileStorageService caseStorage;
  private FileStorageService resultStorage;
  private TestSessionFileStorageService sessionStorage;
  private UserRepository userRepository;
  private MockMvc mvc;

  @BeforeMethod
  public void setUp() {
    caseStorage = mock(TestCaseFileStorageService.class);
    resultStorage = mock(FileStorageService.class);
    sessionStorage = mock(TestSessionFileStorageService.class);
    userRepository = mock(UserRepository.class);
    I18nService i18n = mock(I18nService.class);
    when(i18n.getTranslation(anyString(), anyString())).thenAnswer(inv -> inv.getArgument(0));

    User user = new User();
    user.setId("u1");
    user.setUsername("u1");
    when(userRepository.findByUsername("u1")).thenReturn(Optional.of(user));

    org.springframework.security.core.userdetails.User principal =
        new org.springframework.security.core.userdetails.User("u1", "pw", List.of());
    SecurityContextHolder.getContext()
        .setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));

    mvc =
        MockMvcBuilders.standaloneSetup(
                new TestCaseAttachmentController(
                    caseStorage, new UserAccountService(userRepository), i18n),
                new TestResultAttachmentController(
                    resultStorage, new UserAccountService(userRepository), i18n),
                new TestSessionAttachmentController(
                    sessionStorage, new UserAccountService(userRepository), i18n))
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .setControllerAdvice(new GlobalExceptionHandler(new SimpleMeterRegistry()))
            .build();
  }

  @AfterMethod
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private void noUser() {
    when(userRepository.findByUsername("u1")).thenReturn(Optional.empty());
  }

  private static MockMultipartFile file() {
    return new MockMultipartFile("file", "a.png", "image/png", new byte[] {1, 2, 3});
  }

  private static TestCaseAttachmentDto caseDto() {
    TestCaseAttachmentDto d = new TestCaseAttachmentDto();
    d.setId("a1");
    d.setOriginalFileName("a.png");
    d.setMimeType("image/png");
    d.setFileSize(3L);
    return d;
  }

  private static TestResultAttachmentDto resultDto() {
    TestResultAttachmentDto d = new TestResultAttachmentDto();
    d.setId("a1");
    d.setOriginalFileName("a.png");
    d.setMimeType("image/png");
    d.setFileSize(3L);
    return d;
  }

  private static TestSessionAttachmentDto sessionDto() {
    return TestSessionAttachmentDto.builder()
        .id("a1")
        .originalFileName("a.png")
        .mimeType("image/png")
        .fileSize(3L)
        .build();
  }

  private static ByteArrayResource body() {
    return new ByteArrayResource(new byte[] {1, 2, 3});
  }

  // ---- TestCaseAttachmentController ----

  @Test
  public void caseUploadValidationFailureKeeps400WithMessage() throws Exception {
    when(caseStorage.uploadFile(eq("tc1"), any(), any(), any()))
        .thenThrow(new IllegalArgumentException("File size exceeds the limit."));
    mvc.perform(multipart(TC + "/upload/tc1").file(file()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("ERROR"))
        .andExpect(jsonPath("$.message").value("File size exceeds the limit."));
  }

  @Test
  public void caseUploadIoErrorKeeps500WithTranslatedMessage() throws Exception {
    when(caseStorage.uploadFile(eq("tc1"), any(), any(), any())).thenThrow(new IOException("disk"));
    mvc.perform(multipart(TC + "/upload/tc1").file(file()))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("ERROR"))
        .andExpect(jsonPath("$.message").value("attachment.error.upload.io"));
  }

  @Test
  public void caseUploadUnexpectedErrorIs500() throws Exception {
    when(caseStorage.uploadFile(eq("tc1"), any(), any(), any()))
        .thenThrow(new RuntimeException("boom"));
    mvc.perform(multipart(TC + "/upload/tc1").file(file()))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void caseUploadWithoutUserIs401() throws Exception {
    noUser();
    mvc.perform(multipart(TC + "/upload/tc1").file(file()))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("attachment.error.auth.failed"));
  }

  @Test
  public void caseUploadKeepsBodyShape() throws Exception {
    when(caseStorage.uploadFile(eq("tc1"), any(), any(), any())).thenReturn(caseDto());
    mvc.perform(multipart(TC + "/upload/tc1").file(file()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.message").value("attachment.success.upload"))
        .andExpect(jsonPath("$.attachment.id").value("a1"));
  }

  @Test
  public void caseDownloadMissingKeeps404() throws Exception {
    when(caseStorage.getAttachmentInfo("x")).thenThrow(new IllegalArgumentException("none"));
    mvc.perform(get(TC + "/x/download"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  public void caseDownloadDeletedKeeps410() throws Exception {
    when(caseStorage.getAttachmentInfo("a1")).thenReturn(caseDto());
    when(caseStorage.loadFileAsResource("a1"))
        .thenThrow(new IllegalStateException("File cannot be downloaded"));
    mvc.perform(get(TC + "/a1/download")).andExpect(status().isGone());
  }

  @Test
  public void caseDownloadIoErrorIs500() throws Exception {
    when(caseStorage.getAttachmentInfo("a1")).thenReturn(caseDto());
    when(caseStorage.loadFileAsResource("a1")).thenThrow(new IOException("minio"));
    mvc.perform(get(TC + "/a1/download"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void caseDownloadKeepsHeaders() throws Exception {
    when(caseStorage.getAttachmentInfo("a1")).thenReturn(caseDto());
    when(caseStorage.loadFileAsResource("a1")).thenReturn(body());
    mvc.perform(get(TC + "/a1/download"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Disposition", "attachment; filename=\"a.png\""))
        .andExpect(header().string("Content-Type", "image/png"))
        .andExpect(header().string("Content-Length", "3"));
  }

  @Test
  public void casePublicDownloadMissingKeeps404() throws Exception {
    when(caseStorage.getAttachmentByPublicToken("x", "t"))
        .thenThrow(new IllegalArgumentException("none"));
    mvc.perform(get(TC + "/public/x").param("token", "t")).andExpect(status().isNotFound());
  }

  @Test
  public void casePublicDownloadBadTokenKeeps403() throws Exception {
    when(caseStorage.getAttachmentByPublicToken("a1", "t"))
        .thenThrow(new IllegalStateException("token"));
    mvc.perform(get(TC + "/public/a1").param("token", "t")).andExpect(status().isForbidden());
  }

  @Test
  public void casePublicDownloadKeepsHeaders() throws Exception {
    TestCaseAttachment a = new TestCaseAttachment();
    a.setOriginalFileName("a.png");
    a.setMimeType("image/png");
    a.setFileSize(3L);
    when(caseStorage.getAttachmentByPublicToken("a1", "t")).thenReturn(a);
    when(caseStorage.loadFileAsResource(a)).thenReturn(body());
    mvc.perform(get(TC + "/public/a1").param("token", "t"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Disposition", "inline; filename=\"a.png\""))
        .andExpect(header().string("Content-Type", "image/png"))
        .andExpect(header().string("Content-Length", "3"));
  }

  @Test
  public void caseInfoMissingKeeps404() throws Exception {
    when(caseStorage.getAttachmentInfo("x")).thenThrow(new IllegalArgumentException("none"));
    mvc.perform(get(TC + "/x"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("attachment.error.notfound"));
  }

  @Test
  public void caseDeleteMissingKeeps404() throws Exception {
    doThrow(new IllegalArgumentException("none"))
        .when(caseStorage)
        .deleteAttachment(eq("x"), any());
    mvc.perform(delete(TC + "/x")).andExpect(status().isNotFound());
  }

  @Test
  public void caseDeleteWithoutUserIs401() throws Exception {
    noUser();
    mvc.perform(delete(TC + "/a1")).andExpect(status().isUnauthorized());
  }

  @Test
  public void caseDeleteKeepsBodyShape() throws Exception {
    mvc.perform(delete(TC + "/a1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.message").value("attachment.success.delete"));
  }

  @Test
  public void caseMarkUsedMissingKeeps404() throws Exception {
    when(caseStorage.markAsUsed("x")).thenThrow(new IllegalArgumentException("none"));
    mvc.perform(patch(TC + "/x/mark-used")).andExpect(status().isNotFound());
  }

  @Test
  public void caseListErrorIs500() throws Exception {
    when(caseStorage.getAttachmentsByTestCaseId("tc1")).thenThrow(new RuntimeException("db"));
    mvc.perform(get(TC + "/testcase/tc1"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void caseListKeepsBodyShape() throws Exception {
    when(caseStorage.getAttachmentsByTestCaseId("tc1")).thenReturn(List.of(caseDto()));
    mvc.perform(get(TC + "/testcase/tc1"))
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.attachments[0].id").value("a1"))
        .andExpect(jsonPath("$.count").value(1));
  }

  @Test
  public void caseAdminListKeepsBodyShape() throws Exception {
    when(caseStorage.getAllActiveAttachments()).thenReturn(List.of(caseDto()));
    mvc.perform(get(TC + "/admin/all"))
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.count").value(1))
        .andExpect(jsonPath("$.activeOnly").value(true));
  }

  @Test
  public void caseCleanupOutOfRangeKeeps400() throws Exception {
    mvc.perform(delete(TC + "/admin/cleanup-unused").param("daysOld", "400"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("daysOld must be between 0 and 365."));
  }

  @Test
  public void caseCleanupKeepsBodyShape() throws Exception {
    when(caseStorage.cleanupUnusedAttachments(anyInt()))
        .thenReturn(
            new TestCaseFileStorageService.CleanupResult(
                2, 1, 2048L, LocalDateTime.of(2026, 1, 1, 0, 0)));
    mvc.perform(delete(TC + "/admin/cleanup-unused").param("daysOld", "7"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.deletedCount").value(2))
        .andExpect(jsonPath("$.failedCount").value(1))
        .andExpect(jsonPath("$.freedSpaceBytes").value(2048))
        .andExpect(jsonPath("$.freedSpaceFormatted").exists())
        .andExpect(jsonPath("$.cutoffDate").exists())
        .andExpect(jsonPath("$.message").exists());
  }

  // ---- TestResultAttachmentController ----

  @Test
  public void resultUploadValidationFailureKeeps400WithMessage() throws Exception {
    when(resultStorage.uploadFile(eq("r1"), any(), any(), any()))
        .thenThrow(new IllegalArgumentException("File size exceeds the limit."));
    mvc.perform(multipart(TR + "/upload/r1").file(file()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("File size exceeds the limit."));
  }

  @Test
  public void resultUploadIoErrorKeeps500WithTranslatedMessage() throws Exception {
    when(resultStorage.uploadFile(eq("r1"), any(), any(), any()))
        .thenThrow(new IOException("disk"));
    mvc.perform(multipart(TR + "/upload/r1").file(file()))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("attachment.error.upload.io"));
  }

  @Test
  public void resultUploadWithoutUserIs401() throws Exception {
    noUser();
    mvc.perform(multipart(TR + "/upload/r1").file(file())).andExpect(status().isUnauthorized());
  }

  @Test
  public void resultUploadKeepsBodyShape() throws Exception {
    when(resultStorage.uploadFile(eq("r1"), any(), any(), any())).thenReturn(resultDto());
    mvc.perform(multipart(TR + "/upload/r1").file(file()))
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.message").value("attachment.success.upload"))
        .andExpect(jsonPath("$.attachment.id").value("a1"));
  }

  @Test
  public void resultDownloadMissingKeeps404() throws Exception {
    when(resultStorage.getAttachmentInfo("x")).thenThrow(new IllegalArgumentException("none"));
    mvc.perform(get(TR + "/x/download")).andExpect(status().isNotFound());
  }

  @Test
  public void resultDownloadIoErrorIs500() throws Exception {
    when(resultStorage.getAttachmentInfo("a1")).thenReturn(resultDto());
    when(resultStorage.loadFileAsResource("a1")).thenThrow(new IOException("minio"));
    mvc.perform(get(TR + "/a1/download")).andExpect(status().isInternalServerError());
  }

  @Test
  public void resultDownloadInactiveStays500() throws Exception {
    when(resultStorage.getAttachmentInfo("a1")).thenReturn(resultDto());
    when(resultStorage.loadFileAsResource("a1")).thenThrow(new IllegalStateException("inactive"));
    mvc.perform(get(TR + "/a1/download")).andExpect(status().isInternalServerError());
  }

  @Test
  public void resultDownloadKeepsHeaders() throws Exception {
    when(resultStorage.getAttachmentInfo("a1")).thenReturn(resultDto());
    when(resultStorage.loadFileAsResource("a1")).thenReturn(body());
    mvc.perform(get(TR + "/a1/download"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Disposition", "attachment; filename=\"a.png\""))
        .andExpect(header().string("Content-Type", "image/png"))
        .andExpect(header().string("Content-Length", "3"));
  }

  @Test
  public void resultPreviewMissingKeeps404() throws Exception {
    when(resultStorage.getAttachmentInfo("x")).thenThrow(new IllegalArgumentException("none"));
    mvc.perform(get(TR + "/x/preview")).andExpect(status().isNotFound());
  }

  @Test
  public void resultPreviewMissingKeeps404ForBrowserImageRequest() throws Exception {
    when(resultStorage.getAttachmentInfo("x")).thenThrow(new IllegalArgumentException("none"));
    mvc.perform(
            get(TR + "/x/preview").header("Accept", "image/avif,image/webp,image/png,*/*;q=0.8"))
        .andExpect(status().isNotFound());
  }

  @Test
  public void resultPreviewKeepsHeaders() throws Exception {
    when(resultStorage.getAttachmentInfo("a1")).thenReturn(resultDto());
    when(resultStorage.loadFileAsResource("a1")).thenReturn(body());
    mvc.perform(get(TR + "/a1/preview"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Disposition", "inline; filename=\"a.png\""))
        .andExpect(header().string("Content-Type", "image/png"))
        .andExpect(header().string("Content-Length", "3"))
        .andExpect(header().string("Access-Control-Allow-Origin", "*"))
        .andExpect(header().string("Access-Control-Allow-Methods", "GET"));
  }

  @Test
  public void resultInfoMissingKeeps404() throws Exception {
    when(resultStorage.getAttachmentInfo("x")).thenThrow(new IllegalArgumentException("none"));
    mvc.perform(get(TR + "/x"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("attachment.error.notfound"));
  }

  @Test
  public void resultDeleteMissingKeeps404() throws Exception {
    doThrow(new IllegalArgumentException("none"))
        .when(resultStorage)
        .deleteAttachment(eq("x"), any());
    mvc.perform(delete(TR + "/x")).andExpect(status().isNotFound());
  }

  @Test
  public void resultMyListWithoutUserIs401() throws Exception {
    noUser();
    mvc.perform(get(TR + "/user/my")).andExpect(status().isUnauthorized());
  }

  @Test
  public void resultListKeepsBodyShape() throws Exception {
    when(resultStorage.getAttachmentsByTestResultId("r1")).thenReturn(List.of(resultDto()));
    mvc.perform(get(TR + "/testresult/r1"))
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.attachments[0].id").value("a1"))
        .andExpect(jsonPath("$.count").value(1));
  }

  @Test
  public void resultStorageInfoErrorIs500() throws Exception {
    when(resultStorage.getStorageInfo()).thenThrow(new RuntimeException("db"));
    mvc.perform(get(TR + "/admin/storage-info"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  // ---- TestSessionAttachmentController ----

  @Test
  public void sessionUploadValidationFailureKeeps500WithMessage() throws Exception {
    when(sessionStorage.uploadFile(eq("s1"), any(), any(), any()))
        .thenThrow(new IllegalArgumentException("File size exceeds the limit."));
    mvc.perform(multipart(TS + "/upload/s1").file(file()))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("ERROR"))
        .andExpect(jsonPath("$.message").value("File size exceeds the limit."));
  }

  @Test
  public void sessionUploadIoErrorIs500() throws Exception {
    when(sessionStorage.uploadFile(eq("s1"), any(), any(), any()))
        .thenThrow(new IOException("minio"));
    mvc.perform(multipart(TS + "/upload/s1").file(file()))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));
  }

  @Test
  public void sessionUploadWithoutUserIs401() throws Exception {
    noUser();
    mvc.perform(multipart(TS + "/upload/s1").file(file()))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.message").value("Authentication required."));
  }

  @Test
  public void sessionUploadKeepsBodyShape() throws Exception {
    when(sessionStorage.uploadFile(eq("s1"), any(), any(), any())).thenReturn(sessionDto());
    mvc.perform(multipart(TS + "/upload/s1").file(file()))
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.attachment.id").value("a1"));
  }

  @Test
  public void sessionDownloadInactiveStays500() throws Exception {
    when(sessionStorage.getAttachmentInfo("a1")).thenReturn(sessionDto());
    when(sessionStorage.loadFileAsResource("a1"))
        .thenThrow(new IllegalStateException("File cannot be downloaded"));
    mvc.perform(get(TS + "/a1/download")).andExpect(status().isInternalServerError());
  }

  @Test
  public void sessionDownloadKeepsHeaders() throws Exception {
    when(sessionStorage.getAttachmentInfo("a1")).thenReturn(sessionDto());
    when(sessionStorage.loadFileAsResource("a1")).thenReturn(body());
    mvc.perform(get(TS + "/a1/download"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Disposition", "attachment; filename=\"a.png\""))
        .andExpect(header().string("Content-Type", "image/png"));
  }

  @Test
  public void sessionUpdateMissingKeeps500WithMessage() throws Exception {
    when(sessionStorage.updateAttachmentDescription(eq("x"), any()))
        .thenThrow(new IllegalArgumentException("Attachment not found: x"));
    mvc.perform(
            patch(TS + "/x")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"description\":\"d\"}"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("Attachment not found: x"));
  }

  @Test
  public void sessionDeleteWithoutUserIs401() throws Exception {
    noUser();
    mvc.perform(delete(TS + "/a1")).andExpect(status().isUnauthorized());
  }

  @Test
  public void sessionDeleteKeepsBodyShape() throws Exception {
    mvc.perform(delete(TS + "/a1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true));
  }

  @Test
  public void sessionListKeepsBodyShape() throws Exception {
    when(sessionStorage.getAttachmentsBySessionId("s1")).thenReturn(List.of(sessionDto()));
    mvc.perform(get(TS + "/session/s1"))
        .andExpect(jsonPath("$.success").value(true))
        .andExpect(jsonPath("$.attachments[0].id").value("a1"));
  }
}
