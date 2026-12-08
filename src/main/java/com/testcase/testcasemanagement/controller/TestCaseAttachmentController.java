package com.testcase.testcasemanagement.controller;

import com.testcase.testcasemanagement.dto.TestCaseAttachmentDto;
import com.testcase.testcasemanagement.exception.ResourceNotFoundException;
import com.testcase.testcasemanagement.model.TestCaseAttachment;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.service.I18nService;
import com.testcase.testcasemanagement.service.TestCaseFileStorageService;
import com.testcase.testcasemanagement.service.UserAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.time.LocalDateTime;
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

/** ICT-386: 테스트케이스 첨부파일 관리 API 컨트롤러 (i18n 적용) */
@Slf4j
@RestController
@RequestMapping("/api/testcase-attachments")
@RequiredArgsConstructor
@Tag(name = "Test Case - Attachments", description = "테스트케이스 첨부파일 관리 API")
public class TestCaseAttachmentController {

  private final TestCaseFileStorageService fileStorageService;
  private final UserAccountService userAccountService;
  private final I18nService i18nService;

  // 기본 언어: 한국어
  private static final String DEFAULT_LANG = "ko";

  /** 파일 업로드 */
  @PreAuthorize("@projectSecurityService.canUploadTestCase(#testCaseId)")
  @PostMapping("/upload/{testCaseId}")
  @Operation(summary = "파일 업로드", description = "테스트케이스에 파일을 첨부합니다.")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "200", description = "업로드 성공"),
        @ApiResponse(responseCode = "400", description = "잘못된 요청 (파일 검증 실패)"),
        @ApiResponse(responseCode = "401", description = "인증 실패"),
        @ApiResponse(responseCode = "404", description = "테스트케이스를 찾을 수 없음"),
        @ApiResponse(responseCode = "413", description = "파일 크기 초과"),
        @ApiResponse(responseCode = "500", description = "서버 오류")
      })
  public ResponseEntity<MessageAttachmentResult> uploadFile(
      @PathVariable String testCaseId,
      @RequestParam("file") MultipartFile file,
      @RequestParam(value = "description", required = false) String description,
      @AuthenticationPrincipal UserDetails userDetails) {
    User currentUser = userAccountService.findByUsername(userDetails.getUsername()).orElse(null);
    if (currentUser == null) {
      throw new ResponseStatusException(
          HttpStatus.UNAUTHORIZED,
          i18nService.getTranslation("attachment.error.auth.failed", DEFAULT_LANG));
    }

    TestCaseAttachmentDto attachmentDto;
    try {
      attachmentDto = fileStorageService.uploadFile(testCaseId, file, currentUser, description);
    } catch (IllegalArgumentException e) {
      // 업로드 검증 실패(빈 파일·크기 초과·허용하지 않는 형식). 전역 처리기에는 이 예외 처리기가 없어 500 이
      // 되므로 원래 상태 코드 400 과 검증 문구를 지키려고 변환한다.
      log.warn("파일 업로드 검증 실패: {}", e.getMessage());
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
    } catch (IOException e) {
      // 저장소 IO 오류. 화면(TestCaseAttachments.jsx)이 오류 본문의 message 를 그대로 보여 주므로
      // 원래 500 과 번역 문구를 유지한다. 전역 500 처리기는 메시지를 숨긴다.
      log.error("파일 업로드 중 IO 오류: {}", e.getMessage(), e);
      throw new ResponseStatusException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          i18nService.getTranslation("attachment.error.upload.io", DEFAULT_LANG),
          e);
    }

    log.info(
        "테스트케이스 파일 업로드 성공: {} by {} (테스트케이스 ID: {})",
        file.getOriginalFilename(),
        currentUser.getUsername(),
        testCaseId);

    return ResponseEntity.ok(
        new MessageAttachmentResult(
            true,
            i18nService.getTranslation("attachment.success.upload", DEFAULT_LANG),
            attachmentDto));
  }

  /** 전체 첨부파일 목록 조회 (관리자용) */
  @PreAuthorize("hasRole('ADMIN')")
  @GetMapping("/admin/all")
  @Operation(
      summary = "전체 첨부파일 목록 조회",
      description = "시스템의 모든 첨부파일 목록을 조회합니다. activeOnly 파라미터로 활성 파일만 조회할 수 있습니다.")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "200", description = "조회 성공"),
        @ApiResponse(responseCode = "401", description = "인증 실패"),
        @ApiResponse(responseCode = "500", description = "서버 오류")
      })
  public ResponseEntity<AdminAttachmentListResult> getAllAttachments(
      @Parameter(description = "활성 파일만 조회 (기본값: true)")
          @RequestParam(value = "activeOnly", defaultValue = "true")
          boolean activeOnly,
      @AuthenticationPrincipal UserDetails userDetails) {
    List<TestCaseAttachmentDto> attachments;

    if (activeOnly) {
      attachments = fileStorageService.getAllActiveAttachments();
    } else {
      attachments = fileStorageService.getAllAttachments();
    }

    log.info(
        "전체 첨부파일 목록 조회 by {} - 총 {}개 (activeOnly: {})",
        userDetails.getUsername(),
        attachments.size(),
        activeOnly);

    return ResponseEntity.ok(
        new AdminAttachmentListResult(true, attachments, attachments.size(), activeOnly));
  }

  /** 테스트케이스별 첨부파일 목록 조회 */
  @PreAuthorize("@projectSecurityService.canAccessTestCase(#testCaseId)")
  @GetMapping("/testcase/{testCaseId}")
  @Operation(summary = "첨부파일 목록 조회")
  public ResponseEntity<AttachmentListResult> getAttachmentsByTestCase(
      @PathVariable String testCaseId, @AuthenticationPrincipal UserDetails userDetails) {
    List<TestCaseAttachmentDto> attachments =
        fileStorageService.getAttachmentsByTestCaseId(testCaseId);
    return ResponseEntity.ok(new AttachmentListResult(true, attachments, attachments.size()));
  }

  /** 파일 다운로드 */
  @PreAuthorize("@projectSecurityService.canAccessTestCaseAttachment(#attachmentId)")
  @GetMapping("/{attachmentId}/download")
  @Operation(summary = "파일 다운로드")
  public ResponseEntity<Resource> downloadFile(
      @PathVariable String attachmentId, @AuthenticationPrincipal UserDetails userDetails)
      throws IOException {
    TestCaseAttachmentDto attachmentInfo;
    Resource resource;
    try {
      attachmentInfo = fileStorageService.getAttachmentInfo(attachmentId);
      resource = fileStorageService.loadFileAsResource(attachmentId);
    } catch (IllegalArgumentException e) {
      // 첨부가 없다. 화면(TestCaseAttachments.jsx)이 404·410 을 "삭제된 첨부" 로 분기하므로 404 를 지킨다.
      log.warn("파일 다운로드 요청 오류: {}", e.getMessage());
      throw new ResourceNotFoundException(
          i18nService.getTranslation("attachment.error.notfound", DEFAULT_LANG));
    } catch (IllegalStateException e) {
      // 이미 삭제된(비활성) 첨부를 가리키는 오래된 목록에서 온 요청 — 서버 오류가 아니다.
      // 스택트레이스 없이 410 으로 답해 클라이언트가 목록을 갱신하도록 한다.
      log.warn("다운로드할 수 없는 첨부파일 요청: {}", e.getMessage());
      throw new ResponseStatusException(HttpStatus.GONE, "Attachment is no longer available.");
    }

    HttpHeaders headers = new HttpHeaders();
    headers.add(
        HttpHeaders.CONTENT_DISPOSITION,
        "attachment; filename=\"" + attachmentInfo.getOriginalFileName() + "\"");
    headers.add(
        HttpHeaders.CONTENT_TYPE,
        attachmentInfo.getMimeType() != null
            ? attachmentInfo.getMimeType()
            : MediaType.APPLICATION_OCTET_STREAM_VALUE);
    headers.add(HttpHeaders.CONTENT_LENGTH, String.valueOf(attachmentInfo.getFileSize()));

    log.info(
        "테스트케이스 파일 다운로드: {} by {}",
        attachmentInfo.getOriginalFileName(),
        userDetails.getUsername());

    return ResponseEntity.ok().headers(headers).body(resource);
  }

  /** 공개 토큰 기반 파일 다운로드 (이미지 인라인 삽입용) */
  @GetMapping("/public/{attachmentId}")
  @Operation(summary = "공개 토큰으로 파일 다운로드")
  public ResponseEntity<Resource> downloadFileWithToken(
      @PathVariable String attachmentId, @RequestParam("token") String token) throws IOException {
    TestCaseAttachment attachment;
    Resource resource;
    try {
      // 공개 토큰은 인증 자격이므로 평문으로 로깅하지 않는다
      log.debug("공개 토큰을 이용한 파일 다운로드 시도: attachmentId={}", attachmentId);
      attachment = fileStorageService.getAttachmentByPublicToken(attachmentId, token);
      log.debug(
          "첨부파일 정보 조회 성공: fileName={}, mimeType={}",
          attachment.getOriginalFileName(),
          attachment.getMimeType());
      resource = fileStorageService.loadFileAsResource(attachment);
    } catch (IllegalArgumentException e) {
      // 첨부가 없거나 토큰이 비었다. 원래 상태 코드 404 를 지킨다.
      log.warn("공개 다운로드 토큰 오류: {}", e.getMessage());
      throw new ResourceNotFoundException(
          i18nService.getTranslation("attachment.error.notfound", DEFAULT_LANG));
    } catch (IllegalStateException e) {
      // 토큰이 맞지 않거나 공개할 수 없는 첨부다. 원래 상태 코드 403 을 지킨다.
      log.error("파일 다운로드 권한 오류 (403 Forbidden): {}", e.getMessage());
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Download is not permitted.");
    }

    HttpHeaders headers = new HttpHeaders();
    headers.add(
        HttpHeaders.CONTENT_DISPOSITION,
        "inline; filename=\"" + attachment.getOriginalFileName() + "\"");
    headers.add(
        HttpHeaders.CONTENT_TYPE,
        attachment.getMimeType() != null
            ? attachment.getMimeType()
            : MediaType.APPLICATION_OCTET_STREAM_VALUE);
    headers.add(HttpHeaders.CONTENT_LENGTH, String.valueOf(attachment.getFileSize()));

    log.info("공개 토큰을 통한 첨부파일 다운로드: {}", attachment.getOriginalFileName());

    return ResponseEntity.ok().headers(headers).body(resource);
  }

  /** 첨부파일 정보 조회 */
  @PreAuthorize("@projectSecurityService.canAccessTestCaseAttachment(#attachmentId)")
  @GetMapping("/{attachmentId}")
  @Operation(summary = "첨부파일 정보 조회")
  public ResponseEntity<AttachmentResult> getAttachmentInfo(
      @PathVariable String attachmentId, @AuthenticationPrincipal UserDetails userDetails) {
    TestCaseAttachmentDto attachmentInfo;
    try {
      attachmentInfo = fileStorageService.getAttachmentInfo(attachmentId);
    } catch (IllegalArgumentException e) {
      // 첨부가 없다. 전역 처리기에 이 예외 처리기가 없어 500 이 되므로 원래 404 를 지키려고 변환한다.
      log.warn("첨부파일 정보 조회 오류: {}", e.getMessage());
      throw new ResourceNotFoundException(
          i18nService.getTranslation("attachment.error.notfound", DEFAULT_LANG));
    }
    return ResponseEntity.ok(new AttachmentResult(true, attachmentInfo));
  }

  /** 첨부파일 삭제 */
  @PreAuthorize("@projectSecurityService.canEditTestCaseAttachment(#attachmentId)")
  @DeleteMapping("/{attachmentId}")
  @Operation(summary = "첨부파일 삭제")
  public ResponseEntity<MessageResult> deleteAttachment(
      @PathVariable String attachmentId, @AuthenticationPrincipal UserDetails userDetails) {
    User currentUser = userAccountService.findByUsername(userDetails.getUsername()).orElse(null);
    if (currentUser == null) {
      throw new ResponseStatusException(
          HttpStatus.UNAUTHORIZED,
          i18nService.getTranslation("attachment.error.auth.failed", DEFAULT_LANG));
    }

    try {
      fileStorageService.deleteAttachment(attachmentId, currentUser);
    } catch (IllegalArgumentException e) {
      // 첨부가 없다. 전역 처리기에 이 예외 처리기가 없어 500 이 되므로 원래 404 를 지키려고 변환한다.
      log.warn("첨부파일 삭제 요청 오류: {}", e.getMessage());
      throw new ResourceNotFoundException(
          i18nService.getTranslation("attachment.error.notfound", DEFAULT_LANG));
    }

    log.info("테스트케이스 첨부파일 삭제 완료: {} by {}", attachmentId, currentUser.getUsername());

    return ResponseEntity.ok(
        new MessageResult(
            true, i18nService.getTranslation("attachment.success.delete", DEFAULT_LANG)));
  }

  /** 사용자별 첨부파일 목록 조회 */
  @GetMapping("/user/my")
  @Operation(summary = "내 첨부파일 목록")
  public ResponseEntity<AttachmentListResult> getMyAttachments(
      @AuthenticationPrincipal UserDetails userDetails) {
    User currentUser = userAccountService.findByUsername(userDetails.getUsername()).orElse(null);
    if (currentUser == null) {
      throw new ResponseStatusException(
          HttpStatus.UNAUTHORIZED,
          i18nService.getTranslation("attachment.error.auth.failed", DEFAULT_LANG));
    }

    List<TestCaseAttachmentDto> attachments =
        fileStorageService.getAttachmentsByUser(currentUser.getId());

    return ResponseEntity.ok(new AttachmentListResult(true, attachments, attachments.size()));
  }

  /** 스토리지 정보 조회 (관리자용) */
  @PreAuthorize("hasRole('ADMIN')")
  @GetMapping("/admin/storage-info")
  @Operation(summary = "스토리지 정보 조회")
  public ResponseEntity<StorageInfoResult> getStorageInfo(
      @AuthenticationPrincipal UserDetails userDetails) {
    TestCaseFileStorageService.StorageInfo storageInfo = fileStorageService.getStorageInfo();
    return ResponseEntity.ok(new StorageInfoResult(true, storageInfo));
  }

  /** 첨부파일 사용 상태 업데이트 (인라인 이미지 추적용) */
  @PreAuthorize("@projectSecurityService.canEditTestCaseAttachment(#attachmentId)")
  @PatchMapping("/{attachmentId}/mark-used")
  @Operation(summary = "첨부파일 사용 상태 업데이트", description = "이미지가 본문에 삽입되었음을 표시합니다.")
  public ResponseEntity<MessageAttachmentResult> markAttachmentAsUsed(
      @PathVariable String attachmentId, @AuthenticationPrincipal UserDetails userDetails) {
    TestCaseAttachmentDto updatedAttachment;
    try {
      updatedAttachment = fileStorageService.markAsUsed(attachmentId);
    } catch (IllegalArgumentException e) {
      // 첨부가 없다. 전역 처리기에 이 예외 처리기가 없어 500 이 되므로 원래 404 를 지키려고 변환한다.
      log.warn("첨부파일 사용 상태 업데이트 오류: {}", e.getMessage());
      throw new ResourceNotFoundException(
          i18nService.getTranslation("attachment.error.notfound", DEFAULT_LANG));
    }

    log.info("첨부파일 사용 상태 업데이트 완료: {} by {}", attachmentId, userDetails.getUsername());

    return ResponseEntity.ok(
        new MessageAttachmentResult(
            true,
            i18nService.getTranslation("attachment.success.markused", DEFAULT_LANG),
            updatedAttachment));
  }

  /** 미사용 첨부파일 정리 (관리자용) */
  @PreAuthorize("hasRole('ADMIN')")
  @DeleteMapping("/admin/cleanup-unused")
  @Operation(
      summary = "미사용 첨부파일 정리",
      description =
          """
          생성일 기준으로 사용되지 않은 첨부파일을 삭제합니다.

          **사용 예시:**
          - daysOld=0: 생성일과 관계없이 모든 미사용 파일 삭제
          - daysOld=7: 7일 이상 지난 미사용 파일 삭제 (기본값)
          - daysOld=30: 30일 이상 지난 미사용 파일 삭제

          **미사용 파일 기준:**
          - isUsedInContent = false 또는 null
          - status = ACTIVE

          **주의사항:**
          - 삭제된 파일은 논리적 삭제(status=DELETED)로 처리됩니다
          - MinIO 스토리지에서도 실제 파일이 삭제됩니다
          - 관리자 권한이 필요합니다
          """)
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "200", description = "정리 완료"),
        @ApiResponse(responseCode = "400", description = "잘못된 파라미터"),
        @ApiResponse(responseCode = "401", description = "인증 실패"),
        @ApiResponse(responseCode = "500", description = "서버 오류")
      })
  public ResponseEntity<CleanupResponse> cleanupUnusedAttachments(
      @Parameter(description = "생성일 기준 일수 (0=모든 미사용 파일, 기본값: 7일)")
          @RequestParam(value = "daysOld", defaultValue = "7")
          int daysOld,
      @AuthenticationPrincipal UserDetails userDetails) {
    if (daysOld < 0 || daysOld > 365) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "daysOld must be between 0 and 365.");
    }

    TestCaseFileStorageService.CleanupResult result =
        fileStorageService.cleanupUnusedAttachments(daysOld);

    log.info(
        "미사용 첨부파일 정리 API 호출 by {} - 삭제: {}, 실패: {}, 확보 공간: {}",
        userDetails.getUsername(),
        result.getDeletedCount(),
        result.getFailedCount(),
        result.getFreedSpaceFormatted());

    return ResponseEntity.ok(
        new CleanupResponse(
            true,
            String.format("미사용 첨부파일 정리 완료 (기준: %d일)", daysOld),
            result.getDeletedCount(),
            result.getFailedCount(),
            result.getFreedSpaceBytes(),
            result.getFreedSpaceFormatted(),
            result.getCutoffDate()));
  }

  /** 업로드·사용 표시 성공 응답 */
  public record MessageAttachmentResult(
      boolean success, String message, TestCaseAttachmentDto attachment) {}

  /** 첨부 목록 응답 */
  public record AttachmentListResult(
      boolean success, List<TestCaseAttachmentDto> attachments, int count) {}

  /** 관리자 전체 목록 응답 */
  public record AdminAttachmentListResult(
      boolean success, List<TestCaseAttachmentDto> attachments, int count, boolean activeOnly) {}

  /** 첨부 정보 응답 */
  public record AttachmentResult(boolean success, TestCaseAttachmentDto attachment) {}

  /** 메시지만 담은 성공 응답 */
  public record MessageResult(boolean success, String message) {}

  /** 스토리지 정보 응답 */
  public record StorageInfoResult(
      boolean success, TestCaseFileStorageService.StorageInfo storageInfo) {}

  /** 미사용 첨부 정리 응답 */
  public record CleanupResponse(
      boolean success,
      String message,
      int deletedCount,
      int failedCount,
      long freedSpaceBytes,
      String freedSpaceFormatted,
      LocalDateTime cutoffDate) {}
}
