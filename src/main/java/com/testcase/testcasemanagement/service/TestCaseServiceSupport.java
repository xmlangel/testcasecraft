package com.testcase.testcasemanagement.service;

import com.google.api.services.sheets.v4.Sheets;
import com.testcase.testcasemanagement.dto.TestCaseDto;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.TestCase;
import com.testcase.testcasemanagement.repository.TestCaseRepository;
import com.testcase.testcasemanagement.util.SheetsServiceUtil;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DateUtil;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * ICT-521: TestCaseService 에서 나눈 서비스들이 함께 쓰는 도우미. Import폴더 확보, 현재 사용자 이름, 사용자별 구글 시트 클라이언트를 한곳에 둔다.
 */
@Slf4j
@Component
public class TestCaseServiceSupport {

  private final TestCaseRepository testCaseRepository;
  private final GoogleConfigService googleConfigService;

  public TestCaseServiceSupport(
      TestCaseRepository testCaseRepository, GoogleConfigService googleConfigService) {
    this.testCaseRepository = testCaseRepository;
    this.googleConfigService = googleConfigService;
  }

  /** Import 또는 미할당 테스트케이스 보관용 폴더를 조회하거나 새로 생성합니다. */
  public String getOrCreateImportFolder(Project project) {
    String projectId = project.getId();
    Optional<TestCase> importFolderOpt =
        testCaseRepository.findByProjectIdAndType(projectId, "folder").stream()
            .filter(tc -> "Import폴더".equals(tc.getName()))
            .findFirst();

    if (importFolderOpt.isPresent()) {
      return importFolderOpt.get().getId();
    } else {
      TestCase importFolder = new TestCase();
      importFolder.setName("Import폴더");
      importFolder.setType("folder");
      importFolder.setProject(project);
      importFolder.setCreatedAt(LocalDateTime.now());
      importFolder.setUpdatedAt(LocalDateTime.now());
      importFolder.setDisplayOrder(1);
      importFolder.setDescription("시스템 자동 생성 폴더 (Import 및 미할당 항목)");
      importFolder = testCaseRepository.save(importFolder);
      return importFolder.getId();
    }
  }

  /**
   * 현재 로그인한 사용자의 username을 가져옴
   *
   * @return 현재 사용자의 username, 없으면 "system"
   */
  public String getCurrentUsername() {
    try {
      Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
      if (authentication != null
          && authentication.isAuthenticated()
          && !"anonymousUser".equals(authentication.getPrincipal())) {
        return authentication.getName();
      }
    } catch (Exception e) {
      log.warn("현재 사용자 정보를 가져오는데 실패했습니다: {}", e.getMessage());
    }
    return "system";
  }

  /** ICT-GoogleSheets: 현재 로그인한 사용자의 구글 설정을 기반으로 Sheets 서비스를 생성함 */
  public Sheets getSheetsServiceForCurrentUser() throws IOException, GeneralSecurityException {
    try {
      Optional<com.testcase.testcasemanagement.model.GoogleConfig> configOpt =
          googleConfigService.getCurrentUserConfig();

      if (configOpt.isPresent() && configOpt.get().getIsActive()) {
        String decryptedKey = googleConfigService.getDecryptedKey(configOpt.get());
        return SheetsServiceUtil.getSheetsServiceFromContent(decryptedKey);
      }
    } catch (Exception e) {
      log.warn("DB에서 구글 설정을 가져오는데 실패했습니다. 기본 설정을 시도합니다: {}", e.getMessage());
    }

    // DB 설정이 없거나 실패하면 기존 파일 시스템 방식(google.json) 시도
    return SheetsServiceUtil.getSheetsService();
  }

  /** 엑셀 셀 값을 문자열로 읽는다. 날짜는 ISO 형식, 정수로 떨어지는 숫자는 소수점 없이 쓴다. */
  public static String getCellValueAsString(Cell cell) {
    if (cell == null) return "";
    switch (cell.getCellType()) {
      case STRING:
        return cell.getStringCellValue().trim();
      case NUMERIC:
        if (DateUtil.isCellDateFormatted(cell)) {
          return cell.getLocalDateTimeCellValue().toString();
        }
        double d = cell.getNumericCellValue();
        if (d == (long) d) {
          return String.valueOf((long) d);
        } else {
          return String.valueOf(d);
        }
      case BOOLEAN:
        return String.valueOf(cell.getBooleanCellValue());
      case FORMULA:
        try {
          return cell.getStringCellValue();
        } catch (Exception e) {
          return String.valueOf(cell.getNumericCellValue());
        }
      case BLANK:
      default:
        return "";
    }
  }

  /** ICT-349: 테스트케이스 변경 사항 요약 생성 */
  public static String generateChangeSummary(TestCaseDto dto) {
    List<String> changes = new ArrayList<>();

    if (dto.getName() != null) {
      changes.add("testcase.version.summary.updated|field:testcase.version.field.name");
    }
    if (dto.getDescription() != null) {
      changes.add("testcase.version.summary.updated|field:testcase.version.field.description");
    }
    if (dto.getSteps() != null && !dto.getSteps().isEmpty()) {
      changes.add("testcase.version.summary.steps_updated|count:" + dto.getSteps().size());
    }
    if (dto.getExpectedResults() != null) {
      changes.add("testcase.version.summary.updated|field:testcase.version.field.expectedResults");
    }
    if (dto.getPreCondition() != null) {
      changes.add("testcase.version.summary.updated|field:testcase.version.field.preCondition");
    }
    if (dto.getPostCondition() != null) {
      changes.add("testcase.version.summary.updated|field:testcase.version.field.postCondition");
    }
    // Priority field is not available in TestCaseDto directly, but if it were:
    // if (dto.getPriority() != null) {
    // changes.add("testcase.version.summary.updated|field:testcase.version.field.priority"); }

    if (dto.getParentId() != null) {
      changes.add("testcase.version.field.folder");
    }

    if (changes.isEmpty()) {
      return "testcase.versionHistory.changeType.update";
    }

    return String.join("; ", changes);
  }
}
