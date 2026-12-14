// src/main/java/com/testcase/testcasemanagement/service/JiraConfigService.java
package com.testcase.testcasemanagement.service;

import com.testcase.testcasemanagement.dto.JiraConfigDto;
import com.testcase.testcasemanagement.model.JiraConfig;
import com.testcase.testcasemanagement.repository.JiraConfigRepository;
import com.testcase.testcasemanagement.security.EncryptionUtil;
import com.testcase.testcasemanagement.util.JiraKeyUtils;
import jakarta.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class JiraConfigService {

  private final JiraConfigRepository jiraConfigRepository;
  private final EncryptionUtil encryptionUtil;
  private final JiraApiService jiraApiService;

  @PostConstruct
  public void init() {
    log.info("=== JIRA 설정 서비스 초기화 ===");

    // 암호화 상태 확인
    if (!encryptionUtil.isEncryptionKeyConfigured()) {
      log.error("❌ JIRA 암호화 키가 설정되지 않았습니다!");
      log.error("   환경변수 JIRA_ENCRYPTION_KEY를 설정해주세요.");
      log.error(
          "   예시: export JIRA_ENCRYPTION_KEY=\"5CBRv5FwesBJkQ7ecX1KGCxyUQTcnE1CkkGBYDswb2Y=\"");
      log.error("   ⚠️  JIRA 설정 저장이 불가능합니다!");
    } else {
      log.info("✅ JIRA 암호화 키 설정 완료");
    }

    log.info("JIRA 설정 서비스 초기화 완료 - 암호화 활성화: {}", encryptionUtil.isEncryptionEnabled());
    log.info("=====================================");
  }

  /** 사용자의 활성화된 JIRA 설정 조회 */
  public Optional<JiraConfigDto> getActiveConfigByUserId(String userId) {
    return jiraConfigRepository.findByUserIdAndIsActiveTrue(userId).map(this::convertToDto);
  }

  /** 시스템의 첫 번째 활성화된 JIRA 설정 조회 (Fallback) */
  public Optional<JiraConfigDto> getFirstActiveConfig() {
    return jiraConfigRepository.findFirstByIsActiveTrue().map(this::convertToDto);
  }

  /** 사용자의 모든 JIRA 설정 조회 */
  public List<JiraConfigDto> getAllConfigsByUserId(String userId) {
    return jiraConfigRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
        .map(this::convertToDto)
        .collect(Collectors.toList());
  }

  /** JIRA 설정 생성 또는 업데이트 */
  @Transactional
  public JiraConfigDto saveOrUpdateConfig(String userId, JiraConfigDto configDto) {
    log.info("💾 JIRA 설정 저장 시작: userId={}", userId);

    try {
      // 입력 데이터 검증
      if (configDto == null) {
        throw new IllegalArgumentException("Configuration data is null");
      }
      if (configDto.getServerUrl() == null || configDto.getServerUrl().trim().isEmpty()) {
        throw new IllegalArgumentException("Server URL is required");
      }
      if (configDto.getUsername() == null || configDto.getUsername().trim().isEmpty()) {
        throw new IllegalArgumentException("Username is required");
      }
      if (configDto.getApiToken() == null || configDto.getApiToken().trim().isEmpty()) {
        throw new IllegalArgumentException("API token is required");
      }

      log.debug(
          "📝 입력 데이터 검증 통과: serverUrl={}, username={}",
          configDto.getServerUrl(),
          configDto.getUsername());

      // 암호화 키 설정 확인
      if (!encryptionUtil.isEncryptionKeyConfigured()) {
        log.error("❌ 암호화 키가 설정되지 않음");
        throw new RuntimeException(
            "Encryption key is not configured. Please contact your administrator.");
      }

      // 기존 활성화된 설정이 있으면 비활성화
      jiraConfigRepository
          .findByUserIdAndIsActiveTrue(userId)
          .ifPresent(
              existingConfig -> {
                existingConfig.setIsActive(false);
                jiraConfigRepository.save(existingConfig);
                log.info(
                    "🔄 기존 JIRA 설정 비활성화: userId={}, configId={}", userId, existingConfig.getId());
              });

      // API 토큰 암호화
      String encryptedApiToken;
      try {
        encryptedApiToken = encryptionUtil.encrypt(configDto.getApiToken());
        log.debug("🔐 API 토큰 암호화 성공");
      } catch (Exception e) {
        log.error("❌ API 토큰 암호화 실패", e);
        throw new RuntimeException("Failed to encrypt API token", e);
      }

      // 새로운 설정 생성
      JiraConfig config = new JiraConfig();
      config.setUserId(userId);
      config.setServerUrl(configDto.getServerUrl().trim());
      config.setUsername(configDto.getUsername().trim());
      config.setEncryptedApiToken(encryptedApiToken);
      config.setTestProjectKey(configDto.getTestProjectKey()); // 테스트 프로젝트 키 설정
      config.setIsActive(true);
      config.setConnectionVerified(false);

      log.debug("💾 데이터베이스 저장 시작");
      JiraConfig savedConfig = jiraConfigRepository.save(config);
      log.info("✅ 새 JIRA 설정 저장 성공: userId={}, configId={}", userId, savedConfig.getId());

      return convertToDto(savedConfig);

    } catch (IllegalArgumentException e) {
      log.error("❌ JIRA 설정 저장 실패 - 잘못된 입력: userId={}, error={}", userId, e.getMessage());
      throw e;
    } catch (Exception e) {
      log.error("❌ JIRA 설정 저장 실패: userId={}", userId, e);

      // 구체적인 에러 메시지 제공
      String errorMessage = "Failed to save JIRA configuration";
      if (e.getMessage() != null) {
        if (e.getMessage().contains("암호화")
            || e.getMessage().toLowerCase(Locale.ROOT).contains("encrypt")) {
          errorMessage = "An error occurred during encryption";
        } else if (e.getMessage().contains("database") || e.getMessage().contains("constraint")) {
          errorMessage = "An error occurred while saving to the database";
        } else {
          errorMessage = e.getMessage();
        }
      }

      throw new RuntimeException(errorMessage, e);
    }
  }

  /** 사용자의 JIRA 설정 수정 */
  @Transactional
  public JiraConfigDto updateConfig(String userId, String configId, JiraConfigDto configDto) {
    try {
      // 기존 설정 조회 및 소유권 확인
      Optional<JiraConfig> configOpt = jiraConfigRepository.findById(configId);

      if (configOpt.isEmpty()) {
        log.warn("수정할 JIRA 설정을 찾을 수 없음: configId={}", configId);
        return null;
      }

      JiraConfig existingConfig = configOpt.get();

      // 소유권 확인
      if (!existingConfig.getUserId().equals(userId)) {
        log.warn(
            "JIRA 설정 수정 권한 없음: userId={}, configId={}, owner={}",
            userId,
            configId,
            existingConfig.getUserId());
        return null;
      }

      // 새로운 API 토큰이 제공된 경우만 암호화하여 업데이트
      if (configDto.getApiToken() != null && !configDto.getApiToken().trim().isEmpty()) {
        existingConfig.setEncryptedApiToken(encryptionUtil.encrypt(configDto.getApiToken()));
      }

      // 기타 필드 업데이트
      existingConfig.setServerUrl(configDto.getServerUrl().trim());
      existingConfig.setUsername(configDto.getUsername().trim());
      existingConfig.setTestProjectKey(configDto.getTestProjectKey()); // 테스트 프로젝트 키 업데이트

      // 설정이 변경되면 연결 검증 상태 초기화
      existingConfig.setConnectionVerified(false);
      existingConfig.setLastConnectionTest(null);
      existingConfig.setLastConnectionError(null);

      JiraConfig savedConfig = jiraConfigRepository.save(existingConfig);

      log.info("JIRA 설정 수정 성공: userId={}, configId={}", userId, configId);
      return convertToDto(savedConfig);

    } catch (Exception e) {
      log.error("JIRA 설정 수정 실패: userId={}, configId={}", userId, configId, e);
      throw new RuntimeException("Failed to update JIRA configuration", e);
    }
  }

  /** JIRA 연결 테스트 및 설정 업데이트 */
  @Transactional
  public JiraConfigDto.ConnectionStatusDto testAndUpdateConnection(
      String userId, JiraConfigDto.TestConnectionDto testConfig) {
    try {
      // jiraApiService null 체크
      if (jiraApiService == null) {
        log.error("JiraApiService가 주입되지 않았습니다.");
        return JiraConfigDto.ConnectionStatusDto.builder()
            .isConnected(false)
            .status("ERROR")
            .message("JIRA API service is not initialized.")
            .lastTested(LocalDateTime.now())
            .build();
      }

      // ✅ apiToken이 비어있으면 DB에 저장된 토큰 사용
      if (testConfig.getApiToken() == null || testConfig.getApiToken().trim().isEmpty()) {
        log.debug("⚠️ API 토큰이 비어있음. DB에서 저장된 토큰 사용 시도");

        Optional<JiraConfig> configOpt = jiraConfigRepository.findByUserIdAndIsActiveTrue(userId);
        if (configOpt.isPresent()) {
          JiraConfig savedConfig = configOpt.get();

          // 저장된 암호화된 토큰을 복호화하여 사용
          String decryptedToken = encryptionUtil.decrypt(savedConfig.getEncryptedApiToken());
          testConfig.setApiToken(decryptedToken);

          // serverUrl과 username도 비어있으면 DB 값 사용
          if (testConfig.getServerUrl() == null || testConfig.getServerUrl().trim().isEmpty()) {
            testConfig.setServerUrl(savedConfig.getServerUrl());
          }
          if (testConfig.getUsername() == null || testConfig.getUsername().trim().isEmpty()) {
            testConfig.setUsername(savedConfig.getUsername());
          }

          log.info("✅ DB에 저장된 JIRA 설정으로 연결 테스트 진행: userId={}", userId);
        } else {
          log.error("❌ 활성화된 JIRA 설정을 찾을 수 없음: userId={}", userId);
          return JiraConfigDto.ConnectionStatusDto.builder()
              .isConnected(false)
              .status("ERROR")
              .message("Saved JIRA configuration not found.")
              .lastTested(LocalDateTime.now())
              .build();
        }
      }

      // 연결 테스트 수행
      JiraConfigDto.ConnectionStatusDto status = jiraApiService.testConnection(testConfig, false);

      // 결과 null 체크
      if (status == null) {
        log.error("JiraApiService.testConnection이 null을 반환했습니다.");
        return JiraConfigDto.ConnectionStatusDto.builder()
            .isConnected(false)
            .status("ERROR")
            .message("Unable to get the connection test result.")
            .lastTested(LocalDateTime.now())
            .build();
      }

      // 사용자의 활성화된 설정 업데이트 (설정이 있는 경우)
      Optional<JiraConfig> configOpt = jiraConfigRepository.findByUserIdAndIsActiveTrue(userId);
      if (configOpt.isPresent()) {
        JiraConfig config = configOpt.get();

        if (status.getIsConnected()) {
          config.markConnectionSuccess();
        } else {
          config.markConnectionFailure(status.getMessage());
        }

        jiraConfigRepository.save(config);
        log.info("JIRA 설정 연결 상태 업데이트: userId={}, success={}", userId, status.getIsConnected());

        // ✅ DB에 저장된 lastConnectionTest를 반환할 status에 설정
        status.setLastTested(config.getLastConnectionTest());
        log.debug("📅 마지막 확인 시간 설정: {}", config.getLastConnectionTest());
      } else {
        // 설정이 없는 경우에도 현재 시간 설정
        log.warn("⚠️ 활성화된 JIRA 설정 없음: userId={}", userId);
        status.setLastTested(LocalDateTime.now());
      }

      return status;

    } catch (Exception e) {
      log.error("JIRA 연결 테스트 실패: userId={}", userId, e);
      return JiraConfigDto.ConnectionStatusDto.builder()
          .isConnected(false)
          .status("ERROR")
          .message("Error during connection test: " + e.getMessage())
          .lastTested(LocalDateTime.now())
          .build();
    }
  }

  /** 사용자의 JIRA 설정 삭제 */
  @Transactional
  public boolean deleteConfig(String userId, String configId) {
    try {
      Optional<JiraConfig> configOpt = jiraConfigRepository.findById(configId);

      if (configOpt.isPresent()) {
        JiraConfig config = configOpt.get();

        // 권한 확인 - 본인의 설정만 삭제 가능
        if (!config.getUserId().equals(userId)) {
          log.warn("JIRA 설정 삭제 권한 없음: userId={}, configId={}", userId, configId);
          return false;
        }

        jiraConfigRepository.delete(config);
        log.info("JIRA 설정 삭제 완료: userId={}, configId={}", userId, configId);
        return true;
      }

      return false;

    } catch (Exception e) {
      log.error("JIRA 설정 삭제 실패: userId={}, configId={}", userId, configId, e);
      return false;
    }
  }

  /**
   * 저장된 활성 설정으로 지금 인증되는지 확인하고 결과를 DB에 반영한다.
   *
   * <p>연결 상태 표시에 쓴다. 저장된 connection_verified 를 그대로 믿으면, 공개 엔드포인트만 보고 통과했던 과거 값 때문에 인증이 깨진 설정도 "연결됨"
   * 으로 보인다.
   *
   * @return 활성 설정이 없으면 null
   */
  public JiraConfigDto.ConnectionStatusDto verifyActiveConnection(String userId) {
    Optional<JiraConfig> configOpt = jiraConfigRepository.findByUserIdAndIsActiveTrue(userId);
    if (configOpt.isEmpty()) {
      return null;
    }

    JiraConfig config = configOpt.get();
    String decryptedApiToken;
    try {
      decryptedApiToken = encryptionUtil.decrypt(config.getEncryptedApiToken());
    } catch (Exception e) {
      log.warn("JIRA API 토큰 복호화 실패: userId={}, configId={}", userId, config.getId());
      config.markConnectionFailure("Unable to read the API token. Please re-enter the token.");
      jiraConfigRepository.save(config);
      return JiraConfigDto.ConnectionStatusDto.builder()
          .isConnected(false)
          .status("Token decryption failed")
          .message("Unable to read the saved API token. Please re-enter the token.")
          .lastTested(config.getLastConnectionTest())
          .build();
    }

    return testAndUpdateConnection(
        userId,
        JiraConfigDto.TestConnectionDto.builder()
            .serverUrl(config.getServerUrl())
            .username(config.getUsername())
            .apiToken(decryptedApiToken)
            .build());
  }

  /** JIRA 프로젝트 목록 조회 */
  public List<JiraConfigDto.JiraProjectDto> getJiraProjects(String userId) {
    try {
      Optional<JiraConfig> configOpt = jiraConfigRepository.findByUserIdAndIsActiveTrue(userId);

      if (configOpt.isEmpty()) {
        log.warn("활성화된 JIRA 설정 없음: userId={}", userId);
        return List.of();
      }

      JiraConfig config = configOpt.get();
      String decryptedApiToken = encryptionUtil.decrypt(config.getEncryptedApiToken());

      return jiraApiService.getProjects(
          config.getServerUrl(), config.getUsername(), decryptedApiToken);

    } catch (Exception e) {
      log.error("JIRA 프로젝트 목록 조회 실패: userId={}", userId, e);
      return List.of();
    }
  }

  /** JIRA 이슈에 코멘트 추가 (테스트 결과 연동용) */
  public boolean addTestResultComment(String userId, String issueKey, String comment) {
    try {
      Optional<JiraConfig> configOpt = jiraConfigRepository.findByUserIdAndIsActiveTrue(userId);

      if (configOpt.isEmpty()) {
        log.warn("활성화된 JIRA 설정 없음: userId={}", userId);
        return false;
      }

      JiraConfig config = configOpt.get();

      // 연결 상태 확인 및 자동 재검증
      if (!config.isConnectionHealthy()) {
        log.info("JIRA 연결 상태 불량, 자동 재검증 시도: userId={}, configId={}", userId, config.getId());

        // 자동 재검증 수행
        try {
          String decryptedApiToken = encryptionUtil.decrypt(config.getEncryptedApiToken());

          JiraConfigDto.TestConnectionDto testConfig =
              JiraConfigDto.TestConnectionDto.builder()
                  .serverUrl(config.getServerUrl())
                  .username(config.getUsername())
                  .apiToken(decryptedApiToken)
                  .build();

          JiraConfigDto.ConnectionStatusDto status = jiraApiService.testConnection(testConfig);

          if (status != null && status.getIsConnected()) {
            // 재검증 성공
            config.markConnectionSuccess();
            jiraConfigRepository.save(config);
            log.info("✅ JIRA 연결 자동 재검증 성공: userId={}, configId={}", userId, config.getId());
          } else {
            // 재검증 실패
            String errorMsg = status != null ? status.getMessage() : "No re-validation response";
            config.markConnectionFailure(errorMsg);
            jiraConfigRepository.save(config);
            log.warn(
                "❌ JIRA 연결 자동 재검증 실패: userId={}, configId={}, error={}",
                userId,
                config.getId(),
                errorMsg);
            return false;
          }
        } catch (Exception e) {
          log.error("JIRA 연결 자동 재검증 중 오류: userId={}, configId={}", userId, config.getId(), e);
          return false;
        }
      }

      String decryptedApiToken = encryptionUtil.decrypt(config.getEncryptedApiToken());

      boolean success =
          jiraApiService.addCommentToIssue(
              config.getServerUrl(), config.getUsername(), decryptedApiToken, issueKey, comment);

      if (success) {
        log.info("JIRA 코멘트 추가 성공: userId={}, issueKey={}", userId, issueKey);
      } else {
        log.warn("JIRA 코멘트 추가 실패: userId={}, issueKey={}", userId, issueKey);

        // 실패 시 연결 상태 재확인
        config.markConnectionFailure("Failed to add comment");
        jiraConfigRepository.save(config);
      }

      return success;

    } catch (Exception e) {
      log.error("JIRA 코멘트 추가 중 오류: userId={}, issueKey={}", userId, issueKey, e);
      return false;
    }
  }

  /** JIRA 이슈 검색 (JQL 사용) ICT-177: 테스트 결과 입력 JIRA 이슈 검색 기능 구현 */
  public List<Object> searchIssues(String userId, String query, int maxResults) {
    try {
      Optional<JiraConfig> configOpt = jiraConfigRepository.findByUserIdAndIsActiveTrue(userId);

      if (configOpt.isEmpty()) {
        log.warn("활성화된 JIRA 설정 없음: userId={}", userId);
        return List.of();
      }

      JiraConfig config = configOpt.get();

      // 연결 상태 확인
      if (!config.isConnectionHealthy()) {
        log.warn("JIRA 연결 상태 불량: userId={}, configId={}", userId, config.getId());
        return List.of();
      }

      String decryptedApiToken = encryptionUtil.decrypt(config.getEncryptedApiToken());

      // JQL 변환 - 간단한 텍스트 검색을 JQL로 변환
      String jql = buildJqlFromQuery(query, config.getTestProjectKey());

      List<com.fasterxml.jackson.databind.JsonNode> jsonNodes =
          jiraApiService.searchIssues(
              config.getServerUrl(), config.getUsername(), decryptedApiToken, jql, maxResults);

      // JsonNode를 Map으로 변환하여 반환
      List<Object> issues =
          jsonNodes.stream().map(this::convertJsonNodeToMap).collect(Collectors.toList());

      log.info("JIRA 이슈 검색 성공: userId={}, query={}, results={}", userId, query, issues.size());
      return issues;

    } catch (Exception e) {
      log.error("JIRA 이슈 검색 중 오류: userId={}, query={}", userId, query, e);
      return List.of();
    }
  }

  /** JIRA 이슈 생성 */
  public JiraConfigDto.IssueCreateResponseDto createIssue(
      String userId, JiraConfigDto.IssueCreateRequestDto createRequest) {
    try {
      Optional<JiraConfig> configOpt = jiraConfigRepository.findByUserIdAndIsActiveTrue(userId);

      if (configOpt.isEmpty()) {
        return JiraConfigDto.IssueCreateResponseDto.builder()
            .success(false)
            .errorMessage("Active JIRA configuration not found.")
            .build();
      }

      JiraConfig config = configOpt.get();
      String decryptedApiToken = encryptionUtil.decrypt(config.getEncryptedApiToken());

      // 프로젝트 키가 없으면 기본 설정된 프로젝트 키 사용
      if (createRequest.getProjectKey() == null || createRequest.getProjectKey().trim().isEmpty()) {
        createRequest.setProjectKey(config.getTestProjectKey());
      }

      return jiraApiService.createIssue(
          config.getServerUrl(), config.getUsername(), decryptedApiToken, createRequest);

    } catch (Exception e) {
      log.error("JIRA 이슈 생성 서비스 오류: userId={}", userId, e);
      return JiraConfigDto.IssueCreateResponseDto.builder()
          .success(false)
          .errorMessage("System error while creating issue: " + e.getMessage())
          .build();
    }
  }

  /** JIRA 이슈에 첨부파일 업로드 */
  public boolean uploadAttachment(
      String userId, String issueKey, String fileName, byte[] fileData, String mimeType) {
    try {
      Optional<JiraConfig> configOpt = jiraConfigRepository.findByUserIdAndIsActiveTrue(userId);

      if (configOpt.isEmpty()) {
        log.warn("활성화된 JIRA 설정 없음: userId={}", userId);
        return false;
      }

      JiraConfig config = configOpt.get();
      String decryptedApiToken = encryptionUtil.decrypt(config.getEncryptedApiToken());

      return jiraApiService.uploadAttachment(
          config.getServerUrl(),
          config.getUsername(),
          decryptedApiToken,
          issueKey,
          fileName,
          fileData,
          mimeType);

    } catch (Exception e) {
      log.error("JIRA 이슈 첨부파일 업로드 서비스 오류: userId={}, issueKey={}", userId, issueKey, e);
      return false;
    }
  }

  /** ICT-436: 이슈 설명을 위키 마크업으로 갱신 (본문 이미지를 첨부로 다시 그릴 때 사용) */
  public boolean updateIssueDescriptionWiki(String userId, String issueKey, String wikiText) {
    try {
      Optional<JiraConfig> configOpt = jiraConfigRepository.findByUserIdAndIsActiveTrue(userId);

      if (configOpt.isEmpty()) {
        log.warn("활성화된 JIRA 설정 없음: userId={}", userId);
        return false;
      }

      JiraConfig config = configOpt.get();
      String decryptedApiToken = encryptionUtil.decrypt(config.getEncryptedApiToken());

      return jiraApiService.updateIssueDescriptionWiki(
          config.getServerUrl(), config.getUsername(), decryptedApiToken, issueKey, wikiText);

    } catch (Exception e) {
      log.error("JIRA 이슈 설명 갱신 서비스 오류: userId={}, issueKey={}", userId, issueKey, e);
      return false;
    }
  }

  /** 프로젝트별 이슈 유형 조회 */
  public List<JiraConfigDto.IssueTypeDto> getProjectIssueTypes(String userId, String projectKey) {
    try {
      Optional<JiraConfig> configOpt = jiraConfigRepository.findByUserIdAndIsActiveTrue(userId);

      if (configOpt.isEmpty()) {
        log.warn("활성화된 JIRA 설정 없음: userId={}", userId);
        return List.of();
      }

      JiraConfig config = configOpt.get();
      String decryptedApiToken = encryptionUtil.decrypt(config.getEncryptedApiToken());

      // 프로젝트 키가 전달되지 않았으면 설정된 기본값 사용
      String targetProjectKey =
          (projectKey != null && !projectKey.trim().isEmpty())
              ? projectKey.trim()
              : config.getTestProjectKey();

      if (targetProjectKey == null || targetProjectKey.isEmpty()) {
        log.warn("조회할 프로젝트 키가 없습니다.");
        return List.of();
      }

      return jiraApiService.getProjectIssueTypes(
          config.getServerUrl(), config.getUsername(), decryptedApiToken, targetProjectKey);

    } catch (Exception e) {
      log.error("JIRA 이슈 유형 조회 서비스 오류: userId={}, projectKey={}", userId, projectKey, e);
      return List.of();
    }
  }

  /** 연결 상태가 오래된 설정들을 정리하는 배치 작업 */
  @Transactional
  public void refreshStaleConnections() {
    try {
      LocalDateTime threshold = LocalDateTime.now().minusHours(24);
      List<JiraConfig> staleConfigs =
          jiraConfigRepository.findConfigsNeedingConnectionTest(threshold);

      log.info("연결 상태 갱신 대상 설정 수: {}", staleConfigs.size());

      for (JiraConfig config : staleConfigs) {
        try {
          String decryptedApiToken = encryptionUtil.decrypt(config.getEncryptedApiToken());

          JiraConfigDto.TestConnectionDto testConfig =
              JiraConfigDto.TestConnectionDto.builder()
                  .serverUrl(config.getServerUrl())
                  .username(config.getUsername())
                  .apiToken(decryptedApiToken)
                  .build();

          JiraConfigDto.ConnectionStatusDto status = jiraApiService.testConnection(testConfig);

          if (status.getIsConnected()) {
            config.markConnectionSuccess();
          } else {
            config.markConnectionFailure(status.getMessage());
          }

          jiraConfigRepository.save(config);

        } catch (Exception e) {
          log.warn("개별 설정 연결 테스트 실패: configId={}", config.getId(), e);
          config.markConnectionFailure("Batch test failed: " + e.getMessage());
          jiraConfigRepository.save(config);
        }
      }

    } catch (Exception e) {
      log.error("연결 상태 갱신 배치 작업 실패", e);
    }
  }

  /** 활성화된 JIRA 설정이 있는지 확인 ICT-184: JIRA 이슈 존재 여부 검증을 위한 설정 확인 */
  public boolean hasActiveConfig(String userId) {
    try {
      return jiraConfigRepository.findByUserIdAndIsActiveTrue(userId).isPresent();
    } catch (Exception e) {
      log.error("JIRA 설정 확인 실패: userId={}", userId, e);
      return false;
    }
  }

  /** JIRA 이슈 존재 여부 확인 ICT-184: 이슈 입력 시 존재 여부 검증 */
  public JiraConfigDto.IssueExistsDto checkIssueExists(String userId, String issueKey) {
    try {
      Optional<JiraConfig> configOpt = jiraConfigRepository.findByUserIdAndIsActiveTrue(userId);

      if (configOpt.isEmpty()) {
        return JiraConfigDto.IssueExistsDto.builder()
            .exists(false)
            .issueKey(issueKey)
            .errorMessage("No JIRA configuration found.")
            .build();
      }

      JiraConfig config = configOpt.get();

      String decryptedApiToken = encryptionUtil.decrypt(config.getEncryptedApiToken());

      // JiraApiService를 통해 실제 이슈 존재 여부 확인
      JiraConfigDto.IssueExistsDto result =
          jiraApiService.checkIssueExists(
              config.getServerUrl(), config.getUsername(), decryptedApiToken, issueKey);

      boolean connectionError = isConnectionRelatedError(result.getErrorMessage());
      if (connectionError) {
        config.markConnectionFailure(result.getErrorMessage());
        jiraConfigRepository.save(config);
      } else if (!config.isConnectionHealthy()) {
        config.markConnectionSuccess();
        jiraConfigRepository.save(config);
      }

      return result;

    } catch (Exception e) {
      log.error("JIRA 이슈 존재 확인 실패: userId={}, issueKey={}", userId, issueKey, e);
      return JiraConfigDto.IssueExistsDto.builder()
          .exists(false)
          .issueKey(issueKey)
          .errorMessage("A system error occurred.")
          .build();
    }
  }

  private boolean isConnectionRelatedError(String errorMessage) {
    if (errorMessage == null) {
      return false;
    }
    String normalized = errorMessage.toLowerCase(Locale.ROOT);
    return normalized.contains("연결")
        || normalized.contains("네트워크")
        || normalized.contains("인증")
        || normalized.contains("권한")
        || normalized.contains("서버")
        || normalized.contains("시스템 오류")
        || normalized.contains("connection")
        || normalized.contains("network")
        || normalized.contains("authentication")
        || normalized.contains("permission")
        || normalized.contains("server")
        || normalized.contains("system error");
  }

  /** JIRA 설정 활성화/비활성화 */
  @Transactional
  public boolean activateConfig(String userId, String configId) {
    try {
      // 설정 조회 및 권한 확인
      Optional<JiraConfig> configOpt = jiraConfigRepository.findById(configId);

      if (configOpt.isEmpty()) {
        log.warn("활성화할 JIRA 설정을 찾을 수 없음: configId={}", configId);
        return false;
      }

      JiraConfig config = configOpt.get();

      // 권한 확인
      if (!config.getUserId().equals(userId)) {
        log.warn("JIRA 설정 활성화 권한 없음: userId={}, configId={}", userId, configId);
        return false;
      }

      // 기존 활성화된 설정 비활성화
      jiraConfigRepository
          .findByUserIdAndIsActiveTrue(userId)
          .ifPresent(
              existingConfig -> {
                existingConfig.setIsActive(false);
                jiraConfigRepository.save(existingConfig);
                log.info("기존 JIRA 설정 비활성화: userId={}, configId={}", userId, existingConfig.getId());
              });

      // 해당 설정 활성화
      config.setIsActive(true);
      config.setUpdatedAt(LocalDateTime.now());
      jiraConfigRepository.save(config);

      log.info("JIRA 설정 활성화 완료: userId={}, configId={}", userId, configId);
      return true;

    } catch (Exception e) {
      log.error("JIRA 설정 활성화 실패: userId={}, configId={}", userId, configId, e);
      return false;
    }
  }

  // Helper methods

  /** 간단한 텍스트 쿼리를 JQL로 변환 */
  private String buildJqlFromQuery(String query, String projectKey) {
    if (query == null || query.trim().isEmpty()) {
      // 빈 쿼리인 경우 최근 이슈들을 기본으로 반환
      return "created >= -30d ORDER BY created DESC";
    }

    String trimmedQuery = query.trim();

    // 이슈 키 패턴이면 정확 매치 (예: TEST-123, AGV2-100)
    // 프로젝트 키에 숫자가 섞인 키(AGV2)와 소문자 입력(agv2-100)도 키 검색으로 처리한다 —
    // 과거엔 "^[A-Z]+-\\d+$" 라 둘 다 텍스트 검색으로 흘러가 결과가 0건이었다.
    String normalizedKey = JiraKeyUtils.normalizeIssueKey(trimmedQuery);
    if (normalizedKey != null) {
      return "key = \"" + normalizedKey + "\"";
    }

    // 그 외에는 항상 이스케이프된 텍스트 검색으로만 변환한다.
    // (과거에는 "project"/"and"/"order by" 부분문자열이 있으면 입력을 원문 JQL 로 통과시켜
    //  임의 JQL 주입·평문 오판정 경로가 됐다 — 부분문자열 휴리스틱을 제거해 봉쇄한다.)
    // JQL 문자열 리터럴 이스케이프: 백슬래시를 먼저, 그다음 큰따옴표 순서로 처리.
    String escaped = trimmedQuery.replace("\\", "\\\\").replace("\"", "\\\"");

    StringBuilder jql = new StringBuilder();

    // 프로젝트 키가 있으면 해당 프로젝트로 제한
    if (projectKey != null && !projectKey.trim().isEmpty()) {
      jql.append("project = \"").append(projectKey.replace("\"", "\\\"")).append("\" AND ");
    }

    // 텍스트 검색
    jql.append("(summary ~ \"").append(escaped).append("\"");
    jql.append(" OR description ~ \"").append(escaped).append("\")");
    jql.append(" ORDER BY created DESC");

    return jql.toString();
  }

  /** JsonNode를 Map으로 변환 (프론트엔드 호환성) */
  private Object convertJsonNodeToMap(com.fasterxml.jackson.databind.JsonNode jsonNode) {
    try {
      com.fasterxml.jackson.databind.ObjectMapper mapper =
          new com.fasterxml.jackson.databind.ObjectMapper();
      return mapper.convertValue(jsonNode, java.util.Map.class);
    } catch (Exception e) {
      log.warn("JsonNode를 Map으로 변환 실패", e);
      return java.util.Map.of(
          "key", jsonNode.path("key").asText(),
          "summary", jsonNode.path("fields").path("summary").asText(),
          "error", "Conversion failed");
    }
  }

  private JiraConfigDto convertToDto(JiraConfig config) {
    // API 토큰 복호화 (마스킹된 형태로 제공)
    String maskedApiToken = null;
    if (config.getEncryptedApiToken() != null) {
      try {
        String decryptedToken = encryptionUtil.decrypt(config.getEncryptedApiToken());
        // 보안을 위해 마스킹 처리 (앞 4자리만 표시)
        if (decryptedToken.length() > 4) {
          maskedApiToken =
              decryptedToken.substring(0, 4)
                  + "****"
                  + "*".repeat(Math.max(0, decryptedToken.length() - 8))
                  + (decryptedToken.length() > 8
                      ? decryptedToken.substring(decryptedToken.length() - 4)
                      : "");
        } else {
          maskedApiToken = "****";
        }
      } catch (Exception e) {
        log.warn("API 토큰 복호화 실패: configId={}", config.getId(), e);
        maskedApiToken = "****";
      }
    }

    return JiraConfigDto.builder()
        .id(config.getId())
        .userId(config.getUserId())
        .serverUrl(config.getServerUrl())
        .username(config.getUsername())
        .apiToken(maskedApiToken) // 마스킹된 API 토큰 추가
        .testProjectKey(config.getTestProjectKey()) // 테스트 프로젝트 키 추가
        .isActive(config.getIsActive())
        .connectionVerified(config.getConnectionVerified())
        .lastConnectionTest(config.getLastConnectionTest())
        .lastConnectionError(config.getLastConnectionError())
        .createdAt(config.getCreatedAt())
        .updatedAt(config.getUpdatedAt())
        .build();
  }
}
