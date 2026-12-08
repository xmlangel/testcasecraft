// src/main/java/com/testcase/testcasemanagement/controller/GoogleConfigController.java
package com.testcase.testcasemanagement.controller;

import com.testcase.testcasemanagement.model.GoogleConfig;
import com.testcase.testcasemanagement.service.GoogleConfigService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Tag(name = "Google Config", description = "사용자별 Google 서비스 계정 설정 API")
@RestController
@RequestMapping("/api/google-configs")
@RequiredArgsConstructor
@Slf4j
public class GoogleConfigController {
  private final GoogleConfigService googleConfigService;

  @Operation(summary = "내 Google 설정 조회")
  @GetMapping("/my")
  public ResponseEntity<GoogleConfig> getMyConfig(Authentication authentication) {
    if (authentication == null) {
      log.warn("인증 정보가 없습니다.");
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required.");
    }

    String userId = authentication.getName();
    log.info("내 Google 설정 조회 요청: username/id='{}'", userId);

    return googleConfigService
        .getConfigByUserId(userId)
        .map(
            config -> {
              log.info(
                  "설정을 찾았습니다: userId={}, clientEmail={}",
                  config.getUserId(),
                  config.getClientEmail());
              return ResponseEntity.ok(config);
            })
        .orElseGet(
            () -> {
              log.info("'{}' 사용자에 대한 설정이 존재하지 않습니다.", userId);
              return ResponseEntity.noContent().build();
            });
  }

  @Operation(summary = "Google 설정 저장/업데이트")
  @PostMapping
  public ResponseEntity<GoogleConfig> saveConfig(
      Authentication authentication, @RequestBody Map<String, String> request) throws Exception {
    String userId = authentication.getName();
    String jsonKeyContent = request.get("jsonKeyContent");

    if (jsonKeyContent == null || jsonKeyContent.trim().isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "JSON key content is required.");
    }

    try {
      GoogleConfig saved = googleConfigService.saveConfig(userId, jsonKeyContent);
      return ResponseEntity.ok(saved);
    } catch (IllegalArgumentException e) {
      // 서비스 계정 키 JSON 검증 실패다. 전역 처리기에 처리기가 없어 400 과 문구를 여기서 지킨다.
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
    }
  }

  @Operation(summary = "Google 설정 삭제 (연동 해제)")
  @DeleteMapping("/my")
  public ResponseEntity<MessageResult> deleteMyConfig(Authentication authentication) {
    String userId = authentication.getName();
    googleConfigService.deleteConfig(userId);
    return ResponseEntity.ok(new MessageResult("Google 설정이 삭제되었습니다."));
  }

  @Operation(summary = "마지막 사용 Google Sheets 정보 업데이트")
  @PatchMapping("/last-used")
  public ResponseEntity<MessageResult> updateLastUsedSheet(
      Authentication authentication, @RequestBody Map<String, String> request) {
    String userId = authentication.getName();
    String type = request.get("type");
    String spreadsheetId = request.get("spreadsheetId");
    String sheetName = request.get("sheetName");

    if (spreadsheetId == null || spreadsheetId.trim().isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Spreadsheet ID is required.");
    }

    if (type == null || (!type.equals("import") && !type.equals("export"))) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "A valid Type (import/export) must be specified.");
    }

    googleConfigService.updateLastUsedSheet(userId, type, spreadsheetId, sheetName);
    return ResponseEntity.ok(new MessageResult("마지막 사용 정보가 업데이트되었습니다."));
  }

  /** 메시지만 담는 응답. 필드 이름은 기존 Map 키와 같다. */
  public record MessageResult(String message) {}
}
