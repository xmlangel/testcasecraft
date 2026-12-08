package com.testcase.testcasemanagement.controller;

import com.testcase.testcasemanagement.dto.JunitCaseAttachmentDto;
import com.testcase.testcasemanagement.model.JunitCaseAttachment;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.service.JunitCaseAttachmentService;
import com.testcase.testcasemanagement.service.UserAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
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

/**
 * 자동화 결과 케이스에 붙는 첨부. 자동화 대시보드가 실행 당시 화면을 함께 보여 주기 위한 것이다.
 *
 * <p>내려받기는 조회 권한, 붙이기와 지우기는 결과를 올릴 수 있는 권한을 요구한다.
 */
@Slf4j
@RestController
@RequestMapping("/api/junit-results")
@RequiredArgsConstructor
@Tag(name = "자동화 결과 첨부", description = "자동화 결과 케이스에 스크린샷 등을 붙인다")
public class JunitCaseAttachmentController {

  private final JunitCaseAttachmentService attachmentService;
  private final UserAccountService userAccountService;

  @PostMapping("/cases/{caseId}/attachments")
  @PreAuthorize("@projectSecurityService.canModifyJunitCase(#caseId)")
  @Operation(summary = "자동화 케이스에 첨부 올리기")
  public ResponseEntity<UploadResult> upload(
      @PathVariable String caseId,
      @RequestParam("file") MultipartFile file,
      @RequestParam(value = "description", required = false) String description,
      @AuthenticationPrincipal UserDetails userDetails)
      throws java.io.IOException {

    User uploader =
        userDetails == null
            ? null
            : userAccountService.findByUsername(userDetails.getUsername()).orElse(null);
    if (uploader == null) {
      throw new ResponseStatusException(
          HttpStatus.UNAUTHORIZED, "Unable to verify login information.");
    }
    try {

      JunitCaseAttachmentDto dto = attachmentService.upload(caseId, file, uploader, description);
      return ResponseEntity.ok(new UploadResult(true, dto));
    } catch (IllegalArgumentException | IllegalStateException e) {
      // 빈 파일·크기 초과·허용하지 않는 형식이다. 전역 처리기에 이 두 예외의 처리기가 없어 400 과 문구를 여기서 지킨다.
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
    }
  }

  @GetMapping("/cases/{caseId}/attachments")
  @PreAuthorize("@projectSecurityService.canAccessJunitCase(#caseId)")
  @Operation(summary = "자동화 케이스 첨부 목록")
  public ResponseEntity<ListResult> list(@PathVariable String caseId) {
    return ResponseEntity.ok(new ListResult(true, attachmentService.list(caseId)));
  }

  @GetMapping("/attachments/{attachmentId}/download")
  @PreAuthorize("@projectSecurityService.canAccessJunitCaseAttachment(#attachmentId)")
  @Operation(summary = "자동화 케이스 첨부 내려받기")
  public ResponseEntity<Resource> download(@PathVariable String attachmentId)
      throws java.io.IOException {
    try {
      JunitCaseAttachment attachment = attachmentService.get(attachmentId);
      Resource resource = attachmentService.load(attachmentId);

      MediaType mediaType =
          attachment.getMimeType() == null
              ? MediaType.APPLICATION_OCTET_STREAM
              : MediaType.parseMediaType(attachment.getMimeType());

      // 이미지는 화면에 그대로 그려야 하므로 inline, 그 밖은 내려받기로 넘긴다
      String disposition = attachment.isImage() ? "inline" : "attachment";
      String encoded =
          URLEncoder.encode(attachment.getOriginalFileName(), StandardCharsets.UTF_8)
              .replace("+", "%20");

      return ResponseEntity.ok()
          .contentType(mediaType)
          .header(HttpHeaders.CONTENT_DISPOSITION, disposition + "; filename*=UTF-8''" + encoded)
          .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300")
          .body(resource);

    } catch (IllegalArgumentException e) {
      // 없는 첨부다. 전역 처리기에 IllegalArgumentException 처리기가 없어 404 를 여기서 지킨다.
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
    }
  }

  @DeleteMapping("/attachments/{attachmentId}")
  @PreAuthorize("@projectSecurityService.canDeleteJunitCaseAttachment(#attachmentId)")
  @Operation(summary = "자동화 케이스 첨부 지우기")
  public ResponseEntity<SuccessResult> delete(@PathVariable String attachmentId) {
    try {
      attachmentService.delete(attachmentId);
      return ResponseEntity.ok(new SuccessResult(true));
    } catch (IllegalArgumentException e) {
      // 없는 첨부다. 404 를 지키고 본문 형식만 맞춘다.
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
    }
  }

  /** 업로드 응답. 필드 이름은 기존 Map 키와 같다. */
  public record UploadResult(boolean success, JunitCaseAttachmentDto attachment) {}

  /** 목록 응답. */
  public record ListResult(boolean success, List<JunitCaseAttachmentDto> attachments) {}

  /** 삭제 응답. */
  public record SuccessResult(boolean success) {}
}
