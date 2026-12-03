package com.testcase.testcasemanagement.controller;

import com.testcase.testcasemanagement.dto.ErrorResponse;
import com.testcase.testcasemanagement.dto.TestSessionAttachmentDto;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.service.I18nService;
import com.testcase.testcasemanagement.service.TestSessionFileStorageService;
import com.testcase.testcasemanagement.service.UserAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@RestController
@RequestMapping("/api/session-attachments")
@RequiredArgsConstructor
@Tag(name = "Test Session - Attachments", description = "탐색적 세션 첨부파일 관리 API")
public class TestSessionAttachmentController {

  private final TestSessionFileStorageService fileStorageService;
  private final UserAccountService userAccountService;
  private final I18nService i18nService;

  @PostMapping("/upload/{sessionId}")
  @PreAuthorize("@projectSecurityService.canUploadToTestSession(#sessionId)")
  @Operation(summary = "파일 업로드")
  public ResponseEntity<AttachmentResult> uploadFile(
      @PathVariable String sessionId,
      @RequestParam("file") MultipartFile file,
      @RequestParam(value = "description", required = false) String description,
      @AuthenticationPrincipal UserDetails userDetails)
      throws IOException {

    User currentUser = userAccountService.findByUsername(userDetails.getUsername()).orElse(null);
    if (currentUser == null) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required.");
    }

    TestSessionAttachmentDto attachmentDto =
        fileStorageService.uploadFile(sessionId, file, currentUser, description);

    return ResponseEntity.ok(new AttachmentResult(true, attachmentDto));
  }

  @GetMapping("/session/{sessionId}")
  @PreAuthorize("@projectSecurityService.canAccessTestSession(#sessionId)")
  @Operation(summary = "세션별 첨부파일 목록 조회")
  public ResponseEntity<AttachmentListResult> getAttachmentsBySession(
      @PathVariable String sessionId) {
    List<TestSessionAttachmentDto> attachments =
        fileStorageService.getAttachmentsBySessionId(sessionId);
    return ResponseEntity.ok(new AttachmentListResult(true, attachments));
  }

  @GetMapping("/{attachmentId}/download")
  @PreAuthorize("@projectSecurityService.canAccessTestSessionAttachment(#attachmentId)")
  @Operation(summary = "파일 다운로드")
  public ResponseEntity<Resource> downloadFile(
      @PathVariable String attachmentId, @AuthenticationPrincipal UserDetails userDetails)
      throws IOException {

    TestSessionAttachmentDto attachmentInfo = fileStorageService.getAttachmentInfo(attachmentId);
    Resource resource = fileStorageService.loadFileAsResource(attachmentId);

    return ResponseEntity.ok()
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            "attachment; filename=\"" + attachmentInfo.getOriginalFileName() + "\"")
        .contentType(
            attachmentInfo.getMimeType() != null
                ? MediaType.parseMediaType(attachmentInfo.getMimeType())
                : MediaType.APPLICATION_OCTET_STREAM)
        .body(resource);
  }

  @PatchMapping("/{attachmentId}")
  @PreAuthorize("@projectSecurityService.canEditTestSessionAttachment(#attachmentId)")
  @Operation(summary = "첨부파일 정보 수정")
  public ResponseEntity<AttachmentResult> updateAttachment(
      @PathVariable String attachmentId,
      @RequestBody Map<String, String> body,
      @AuthenticationPrincipal UserDetails userDetails) {
    String description = body.get("description");
    TestSessionAttachmentDto updated =
        fileStorageService.updateAttachmentDescription(attachmentId, description);
    return ResponseEntity.ok(new AttachmentResult(true, updated));
  }

  @DeleteMapping("/{attachmentId}")
  @PreAuthorize("@projectSecurityService.canEditTestSessionAttachment(#attachmentId)")
  @Operation(summary = "첨부파일 삭제")
  public ResponseEntity<SuccessResult> deleteAttachment(
      @PathVariable String attachmentId, @AuthenticationPrincipal UserDetails userDetails) {

    User currentUser = userAccountService.findByUsername(userDetails.getUsername()).orElse(null);
    if (currentUser == null) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    fileStorageService.deleteAttachment(attachmentId, currentUser);
    return ResponseEntity.ok(new SuccessResult(true));
  }

  /**
   * 첨부 서비스는 업로드 검증 실패(빈 파일·크기 초과·허용하지 않는 형식), 세션·첨부 없음을 IllegalArgumentException 으로, 다운로드할 수 없는 첨부를
   * IllegalStateException 으로 알린다. 이전에는 각 메서드의 catch 가 이 예외를 500 과 예외 문구로 돌려줬고, 탐색적 세션
   * 화면(ExploratorySessionWorkspace)이 그 문구를 그대로 보여 준다. 전역 처리기로 보내면 문구가 traceId 안내로 바뀌므로, 상태 코드 500 과
   * 문구를 지키면서 본문만 ErrorResponse 형식으로 맞춘다(ICT-520). 400·404 가 맞는 상태 코드지만 동작 변경이라 이번에는 바꾸지 않는다.
   */
  @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
  public ResponseEntity<ErrorResponse> handleAttachmentError(RuntimeException e) {
    log.error("세션 첨부파일 처리 오류: {}", e.getMessage(), e);
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(new ErrorResponse("ERROR", e.getMessage(), LocalDateTime.now(), null));
  }

  /** 업로드·정보 수정 성공 응답 */
  public record AttachmentResult(boolean success, TestSessionAttachmentDto attachment) {}

  /** 세션별 첨부 목록 응답 */
  public record AttachmentListResult(boolean success, List<TestSessionAttachmentDto> attachments) {}

  /** 삭제 성공 응답 */
  public record SuccessResult(boolean success) {}
}
