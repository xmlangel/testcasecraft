package com.testcase.testcasemanagement.controller;

import com.testcase.testcasemanagement.dto.TestResultAttachmentDto;
import com.testcase.testcasemanagement.exception.ResourceNotFoundException;
import com.testcase.testcasemanagement.model.User;
import com.testcase.testcasemanagement.service.FileStorageService;
import com.testcase.testcasemanagement.service.I18nService;
import com.testcase.testcasemanagement.service.UserAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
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

/** ICT-361: 테스트 결과 첨부파일 관리 API 컨트롤러 (MinIO + i18n) */
@Slf4j
@RestController
@RequestMapping("/api/attachments")
@RequiredArgsConstructor
@Tag(name = "Test Result - Attachments", description = "테스트 결과 첨부파일 관리 API")
public class TestResultAttachmentController {

  private final FileStorageService fileStorageService;
  private final UserAccountService userAccountService;
  private final I18nService i18nService;

  private static final String DEFAULT_LANG = "ko";

  /** 파일 업로드 */
  @PreAuthorize("@projectSecurityService.canRecordTestResultById(#testResultId)")
  @PostMapping("/upload/{testResultId}")
  @Operation(summary = "파일 업로드", description = "테스트 결과에 파일을 첨부합니다.")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "200", description = "업로드 성공"),
        @ApiResponse(responseCode = "400", description = "잘못된 요청 (파일 검증 실패)"),
        @ApiResponse(responseCode = "401", description = "인증 실패"),
        @ApiResponse(responseCode = "404", description = "테스트 결과를 찾을 수 없음"),
        @ApiResponse(responseCode = "413", description = "파일 크기 초과"),
        @ApiResponse(responseCode = "500", description = "서버 오류")
      })
  public ResponseEntity<MessageAttachmentResult> uploadFile(
      @Parameter(description = "테스트 결과 ID") @PathVariable String testResultId,
      @Parameter(description = "업로드할 파일") @RequestParam("file") MultipartFile file,
      @Parameter(description = "파일 설명 (선택사항)")
          @RequestParam(value = "description", required = false)
          String description,
      @AuthenticationPrincipal UserDetails userDetails) {
    // 현재 사용자 조회
    User currentUser = userAccountService.findByUsername(userDetails.getUsername()).orElse(null);
    if (currentUser == null) {
      throw new ResponseStatusException(
          HttpStatus.UNAUTHORIZED,
          i18nService.getTranslation("attachment.error.auth.failed", DEFAULT_LANG));
    }

    // 파일 업로드
    TestResultAttachmentDto attachmentDto;
    try {
      attachmentDto = fileStorageService.uploadFile(testResultId, file, currentUser, description);
    } catch (IllegalArgumentException e) {
      // 업로드 검증 실패(빈 파일·크기 초과·허용하지 않는 형식). 전역 처리기에는 이 예외 처리기가 없어 500 이
      // 되므로 원래 상태 코드 400 과 검증 문구를 지키려고 변환한다.
      log.warn("파일 업로드 검증 실패: {}", e.getMessage());
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
    } catch (IOException e) {
      // 저장소 IO 오류. 화면(TestResultForm)이 오류 본문의 message 를 그대로 보여 주므로
      // 원래 500 과 번역 문구를 유지한다. 전역 500 처리기는 메시지를 숨긴다.
      log.error("파일 업로드 중 IO 오류: {}", e.getMessage(), e);
      throw new ResponseStatusException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          i18nService.getTranslation("attachment.error.upload.io", DEFAULT_LANG),
          e);
    }

    log.info("파일 업로드 성공: {} by {}", file.getOriginalFilename(), currentUser.getUsername());

    return ResponseEntity.ok(
        new MessageAttachmentResult(
            true,
            i18nService.getTranslation("attachment.success.upload", DEFAULT_LANG),
            attachmentDto));
  }

  /** 테스트 결과별 첨부파일 목록 조회 */
  @PreAuthorize("@projectSecurityService.canAccessTestResult(#testResultId)")
  @GetMapping("/testresult/{testResultId}")
  @Operation(summary = "첨부파일 목록 조회", description = "특정 테스트 결과의 첨부파일 목록을 조회합니다.")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "200", description = "조회 성공"),
        @ApiResponse(responseCode = "401", description = "인증 실패"),
        @ApiResponse(responseCode = "404", description = "테스트 결과를 찾을 수 없음")
      })
  public ResponseEntity<AttachmentListResult> getAttachmentsByTestResult(
      @Parameter(description = "테스트 결과 ID") @PathVariable String testResultId,
      @AuthenticationPrincipal UserDetails userDetails) {
    List<TestResultAttachmentDto> attachments =
        fileStorageService.getAttachmentsByTestResultId(testResultId);
    return ResponseEntity.ok(new AttachmentListResult(true, attachments, attachments.size()));
  }

  /** 파일 다운로드 */
  @PreAuthorize("@projectSecurityService.canAccessTestResultAttachment(#attachmentId)")
  @GetMapping("/{attachmentId}/download")
  @Operation(summary = "파일 다운로드", description = "첨부파일을 다운로드합니다.")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "200", description = "다운로드 성공", content = @Content),
        @ApiResponse(responseCode = "401", description = "인증 실패"),
        @ApiResponse(responseCode = "404", description = "파일을 찾을 수 없음"),
        @ApiResponse(responseCode = "500", description = "서버 오류")
      })
  public ResponseEntity<Resource> downloadFile(
      @Parameter(description = "첨부파일 ID") @PathVariable String attachmentId,
      @AuthenticationPrincipal UserDetails userDetails)
      throws IOException {
    TestResultAttachmentDto attachmentInfo;
    Resource resource;
    try {
      attachmentInfo = fileStorageService.getAttachmentInfo(attachmentId);
      resource = fileStorageService.loadFileAsResource(attachmentId);
    } catch (IllegalArgumentException e) {
      // 첨부가 없다. 원래 상태 코드 404 를 지킨다. 전역 처리기에는 이 예외 처리기가 없어 500 이 된다.
      log.warn("파일 다운로드 요청 오류: {}", e.getMessage());
      throw new ResourceNotFoundException(
          i18nService.getTranslation("attachment.error.notfound", DEFAULT_LANG));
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

    log.info("파일 다운로드: {} by {}", attachmentInfo.getOriginalFileName(), userDetails.getUsername());

    return ResponseEntity.ok().headers(headers).body(resource);
  }

  /** 첨부파일 정보 조회 */
  @PreAuthorize("@projectSecurityService.canAccessTestResultAttachment(#attachmentId)")
  @GetMapping("/{attachmentId}")
  @Operation(summary = "첨부파일 정보 조회", description = "첨부파일의 상세 정보를 조회합니다.")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "200", description = "조회 성공"),
        @ApiResponse(responseCode = "401", description = "인증 실패"),
        @ApiResponse(responseCode = "404", description = "파일을 찾을 수 없음")
      })
  public ResponseEntity<AttachmentResult> getAttachmentInfo(
      @Parameter(description = "첨부파일 ID") @PathVariable String attachmentId,
      @AuthenticationPrincipal UserDetails userDetails) {
    TestResultAttachmentDto attachmentInfo;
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
  @PreAuthorize("@projectSecurityService.canEditTestResultAttachment(#attachmentId)")
  @DeleteMapping("/{attachmentId}")
  @Operation(summary = "첨부파일 삭제", description = "첨부파일을 삭제합니다. (논리적 삭제)")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "200", description = "삭제 성공"),
        @ApiResponse(responseCode = "401", description = "인증 실패"),
        @ApiResponse(responseCode = "404", description = "파일을 찾을 수 없음"),
        @ApiResponse(responseCode = "500", description = "서버 오류")
      })
  public ResponseEntity<MessageResult> deleteAttachment(
      @Parameter(description = "첨부파일 ID") @PathVariable String attachmentId,
      @AuthenticationPrincipal UserDetails userDetails) {
    // 현재 사용자 조회
    User currentUser = userAccountService.findByUsername(userDetails.getUsername()).orElse(null);
    if (currentUser == null) {
      throw new ResponseStatusException(
          HttpStatus.UNAUTHORIZED,
          i18nService.getTranslation("attachment.error.auth.failed", DEFAULT_LANG));
    }

    // 파일 삭제
    try {
      fileStorageService.deleteAttachment(attachmentId, currentUser);
    } catch (IllegalArgumentException e) {
      // 첨부가 없다. 전역 처리기에 이 예외 처리기가 없어 500 이 되므로 원래 404 를 지키려고 변환한다.
      log.warn("첨부파일 삭제 요청 오류: {}", e.getMessage());
      throw new ResourceNotFoundException(
          i18nService.getTranslation("attachment.error.notfound", DEFAULT_LANG));
    }

    log.info("첨부파일 삭제 완료: {} by {}", attachmentId, currentUser.getUsername());

    return ResponseEntity.ok(
        new MessageResult(
            true, i18nService.getTranslation("attachment.success.delete", DEFAULT_LANG)));
  }

  /** 사용자별 첨부파일 목록 조회 */
  @GetMapping("/user/my")
  @Operation(summary = "내 첨부파일 목록", description = "현재 사용자가 업로드한 첨부파일 목록을 조회합니다.")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "200", description = "조회 성공"),
        @ApiResponse(responseCode = "401", description = "인증 실패")
      })
  public ResponseEntity<AttachmentListResult> getMyAttachments(
      @AuthenticationPrincipal UserDetails userDetails) {
    // 현재 사용자 조회
    User currentUser = userAccountService.findByUsername(userDetails.getUsername()).orElse(null);
    if (currentUser == null) {
      throw new ResponseStatusException(
          HttpStatus.UNAUTHORIZED,
          i18nService.getTranslation("attachment.error.auth.failed", DEFAULT_LANG));
    }

    List<TestResultAttachmentDto> attachments =
        fileStorageService.getAttachmentsByUser(currentUser.getId());

    return ResponseEntity.ok(new AttachmentListResult(true, attachments, attachments.size()));
  }

  /** 첨부파일 미리보기 (스트리밍 방식) */
  @PreAuthorize("@projectSecurityService.canAccessTestResultAttachment(#attachmentId)")
  @GetMapping("/{attachmentId}/preview")
  @Operation(summary = "파일 미리보기", description = "첨부파일을 스트리밍 방식으로 미리보기합니다.")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "200", description = "미리보기 성공", content = @Content),
        @ApiResponse(responseCode = "401", description = "인증 실패"),
        @ApiResponse(responseCode = "404", description = "파일을 찾을 수 없음"),
        @ApiResponse(responseCode = "500", description = "서버 오류")
      })
  public ResponseEntity<Resource> previewFile(
      @Parameter(description = "첨부파일 ID") @PathVariable String attachmentId,
      @AuthenticationPrincipal UserDetails userDetails)
      throws IOException {
    TestResultAttachmentDto attachmentInfo;
    Resource resource;
    try {
      attachmentInfo = fileStorageService.getAttachmentInfo(attachmentId);
      resource = fileStorageService.loadFileAsResource(attachmentId);
    } catch (IllegalArgumentException e) {
      // 첨부가 없다. 원래 상태 코드 404 를 지킨다. 전역 처리기에는 이 예외 처리기가 없어 500 이 된다.
      log.warn("파일 미리보기 요청 오류: {}", e.getMessage());
      throw new ResourceNotFoundException(
          i18nService.getTranslation("attachment.error.notfound", DEFAULT_LANG));
    }

    HttpHeaders headers = new HttpHeaders();
    headers.add(
        HttpHeaders.CONTENT_DISPOSITION,
        "inline; filename=\"" + attachmentInfo.getOriginalFileName() + "\"");
    headers.add(
        HttpHeaders.CONTENT_TYPE,
        attachmentInfo.getMimeType() != null
            ? attachmentInfo.getMimeType()
            : MediaType.APPLICATION_OCTET_STREAM_VALUE);
    headers.add(HttpHeaders.CONTENT_LENGTH, String.valueOf(attachmentInfo.getFileSize()));

    // CORS 헤더 추가 (iframe에서 접근 가능하도록)
    headers.add(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*");
    headers.add(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "GET");

    log.info("파일 미리보기: {} by {}", attachmentInfo.getOriginalFileName(), userDetails.getUsername());

    return ResponseEntity.ok().headers(headers).body(resource);
  }

  /** 스토리지 정보 조회 (관리자용) */
  @GetMapping("/admin/storage-info")
  @Operation(summary = "스토리지 정보 조회", description = "파일 스토리지 사용 현황을 조회합니다. (관리자 전용)")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "200", description = "조회 성공"),
        @ApiResponse(responseCode = "401", description = "인증 실패"),
        @ApiResponse(responseCode = "403", description = "권한 없음")
      })
  public ResponseEntity<StorageInfoResult> getStorageInfo(
      @AuthenticationPrincipal UserDetails userDetails) {
    // 로그인된 사용자면 조회 가능
    FileStorageService.StorageInfo storageInfo = fileStorageService.getStorageInfo();
    return ResponseEntity.ok(new StorageInfoResult(true, storageInfo));
  }

  /** 업로드 성공 응답 */
  public record MessageAttachmentResult(
      boolean success, String message, TestResultAttachmentDto attachment) {}

  /** 첨부 목록 응답 */
  public record AttachmentListResult(
      boolean success, List<TestResultAttachmentDto> attachments, int count) {}

  /** 첨부 정보 응답 */
  public record AttachmentResult(boolean success, TestResultAttachmentDto attachment) {}

  /** 메시지만 담은 성공 응답 */
  public record MessageResult(boolean success, String message) {}

  /** 스토리지 정보 응답 */
  public record StorageInfoResult(boolean success, FileStorageService.StorageInfo storageInfo) {}
}
