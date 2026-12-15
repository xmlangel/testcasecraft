package com.testcase.testcasemanagement.controller;

import com.testcase.testcasemanagement.dto.MyProjectDto;
import com.testcase.testcasemanagement.dto.MyProjectSearchRequest;
import com.testcase.testcasemanagement.dto.MyProjectSearchResponse;
import com.testcase.testcasemanagement.service.MyProjectSearchService;
import com.testcase.testcasemanagement.service.MyProjectService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** ICT-530: 프로필 「내 프로젝트」 탭. */
@RestController
@Tag(name = "My Projects", description = "프로필의 내 프로젝트 목록과 여러 프로젝트 검색")
public class MyProjectController {

  private final MyProjectService myProjectService;
  private final MyProjectSearchService myProjectSearchService;

  public MyProjectController(
      MyProjectService myProjectService, MyProjectSearchService myProjectSearchService) {
    this.myProjectService = myProjectService;
    this.myProjectSearchService = myProjectSearchService;
  }

  @GetMapping("/api/users/me/projects")
  @PreAuthorize("isAuthenticated()")
  @Operation(
      summary = "내가 볼 수 있는 프로젝트 목록",
      description = "프로젝트 목록 화면과 같은 접근 규칙으로 고른 프로젝트와 내 역할, 테스트 케이스 수를 돌려준다.")
  public ResponseEntity<List<MyProjectDto>> getMyProjects(
      @Parameter(description = "true 면 구성원으로 등록된 프로젝트만")
          @RequestParam(name = "memberOnly", defaultValue = "false")
          boolean memberOnly) {
    return ResponseEntity.ok(myProjectService.getMyProjects(memberOnly));
  }

  @PostMapping("/api/users/me/projects/search")
  @PreAuthorize("isAuthenticated()")
  @Operation(
      summary = "내가 볼 수 있는 프로젝트의 테스트케이스 검색",
      description =
          "검색어·작성일·작성자·태그로 찾는다. 프로젝트를 고르지 않으면 볼 수 있는 프로젝트 전체를 찾는다. 볼 수 없는 프로젝트 ID 가"
              + " 있으면 없는 ID 와 똑같이 403 으로 거절한다.")
  public ResponseEntity<MyProjectSearchResponse> search(
      @RequestBody MyProjectSearchRequest request) {
    return ResponseEntity.ok(myProjectSearchService.search(request));
  }
}
