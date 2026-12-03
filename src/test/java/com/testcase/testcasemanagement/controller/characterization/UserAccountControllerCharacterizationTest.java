package com.testcase.testcasemanagement.controller.characterization;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.testcase.testcasemanagement.model.Organization;
import com.testcase.testcasemanagement.model.OrganizationUser;
import com.testcase.testcasemanagement.model.Project;
import com.testcase.testcasemanagement.model.ProjectUser;
import com.testcase.testcasemanagement.model.User;
import org.springframework.http.MediaType;
import org.testng.annotations.Test;

/**
 * ICT-521 4-4: 사용자 리포지토리와 서비스 API 키 리포지토리를 컨트롤러가 직접 쓰던 경로의 특성화 테스트. 대상은 멤버 후보 검색, 내 권한 조회, 내 정보와 UI
 * 환경설정, 서비스 API 키 수명 주기다.
 */
public class UserAccountControllerCharacterizationTest
    extends ControllerRepositoryCharacterizationBase {

  private final ObjectMapper json = new ObjectMapper();

  // ---------- MemberCandidateController ----------

  @Test
  public void projectMemberCandidates_returnsOnlyActiveNonMembersMatchingQuery() throws Exception {
    User admin = newUser("mcadm", "ADMIN");
    Project project = newProject(null);
    User member = newUser("mcin", "USER");
    newUser("mcout", "USER");
    projectMember(project, member, ProjectUser.ProjectRole.CONTRIBUTOR);

    mvc.perform(
            get("/api/projects/" + project.getId() + "/member-candidates")
                .param("query", "mcout" + tag)
                .with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(1)))
        .andExpect(jsonPath("$[0].username").value("mcout" + tag))
        .andExpect(jsonPath("$[0].email").value("mcout" + tag + "@char.test"));

    mvc.perform(
            get("/api/projects/" + project.getId() + "/member-candidates")
                .param("query", "mcin" + tag)
                .with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));
  }

  @Test
  public void projectMemberCandidates_shortQuery_returnsEmptyList() throws Exception {
    User admin = newUser("mcadm", "ADMIN");
    Project project = newProject(null);

    mvc.perform(
            get("/api/projects/" + project.getId() + "/member-candidates")
                .param("query", " m ")
                .with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));
  }

  @Test
  public void organizationMemberCandidates_excludesExistingMembers() throws Exception {
    User admin = newUser("ocadm", "ADMIN");
    Organization org = newOrganization();
    User member = newUser("ocin", "USER");
    newUser("ocout", "USER");
    organizationMember(org, member, OrganizationUser.OrganizationRole.MEMBER);

    mvc.perform(
            get("/api/organizations/" + org.getId() + "/member-candidates")
                .param("query", "ocout" + tag)
                .with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(1)))
        .andExpect(jsonPath("$[0].username").value("ocout" + tag));

    mvc.perform(
            get("/api/organizations/" + org.getId() + "/member-candidates")
                .param("query", "ocin" + tag)
                .with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));
  }

  // ---------- UserPermissionController ----------

  @Test
  public void myPermissions_existingUser_returnsOwnPermissions() throws Exception {
    User u = newUser("perm", "USER");

    mvc.perform(get("/api/user-permissions/my-permissions").with(asUser(u)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(u.getId()))
        .andExpect(jsonPath("$.username").value(u.getUsername()));
  }

  @Test
  public void myPermissions_userMissingFromDb_isRejected() throws Exception {
    User ghost = new User();
    ghost.setUsername("ghost" + tag);

    mvc.perform(get("/api/user-permissions/my-permissions").with(asUser(ghost)))
        .andExpect(status().isBadRequest());
  }

  // ---------- AuthController ----------

  @Test
  public void me_returnsCurrentUser() throws Exception {
    User u = newUser("me", "USER");

    mvc.perform(get("/api/auth/me").with(asUser(u)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.username").value(u.getUsername()));
  }

  @Test
  public void patchPreferences_mergesKeyIntoStoredJson() throws Exception {
    User u = newUser("pref", "USER");
    u.setUiPreferences("{\"a\":1}");
    userRepository.saveAndFlush(u);

    mvc.perform(
            patch("/api/auth/me/preferences")
                .with(asUser(u))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"key\":\"b\",\"value\":2}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.uiPreferences", containsString("\"a\":1")))
        .andExpect(jsonPath("$.uiPreferences", containsString("\"b\":2")));
  }

  @Test
  public void patchPreferences_unknownUser_returns404() throws Exception {
    User ghost = new User();
    ghost.setUsername("ghost" + tag);

    mvc.perform(
            patch("/api/auth/me/preferences")
                .with(asUser(ghost))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"key\":\"b\",\"value\":2}"))
        .andExpect(status().isNotFound());
  }

  @Test
  public void register_duplicateUsername_isRejected() throws Exception {
    User u = newUser("dup", "USER");

    mvc.perform(
            post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"username\":\""
                        + u.getUsername()
                        + "\",\"password\":\"Passw0rd!x\",\"email\":\"other"
                        + tag
                        + "@char.test\",\"name\":\"dup\"}"))
        .andExpect(status().isConflict());
  }

  // ---------- ServiceApiKeyController ----------

  @Test
  public void serviceApiKey_lifecycle_generateListExchangeDeactivate() throws Exception {
    User u = newUser("key", "USER");

    mvc.perform(get("/api/users/me/service-api-keys").with(asUser(u)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(0)));

    String generated =
        mvc.perform(
                post("/api/users/me/service-api-keys/generate")
                    .param("name", "k" + tag)
                    .with(asUser(u)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.name").value("k" + tag))
            .andExpect(jsonPath("$.apiKey", notNullValue()))
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode gen = json.readTree(generated);
    String apiKey = gen.get("apiKey").asText();
    String keyId = gen.get("keyId").asText();

    mvc.perform(get("/api/users/me/service-api-keys").with(asUser(u)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", hasSize(1)))
        .andExpect(jsonPath("$[0].id").value(keyId))
        .andExpect(jsonPath("$[0].createdBy").value(u.getUsername()))
        .andExpect(jsonPath("$[0].active").value(true));

    User admin = newUser("keyadm", "ADMIN");
    mvc.perform(get("/api/admin/service-api-keys").with(asAdmin(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == '" + keyId + "')].name").value("k" + tag));

    String redirect =
        mvc.perform(post("/api/service-api-keys/redirect-token").header("X-API-KEY", apiKey))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.expiresInSeconds").value(300))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String token = json.readTree(redirect).get("token").asText();

    mvc.perform(
            post("/api/service-api-keys/exchange-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.tokenType").value("Bearer"))
        .andExpect(jsonPath("$.accessToken", notNullValue()));

    mvc.perform(delete("/api/users/me/service-api-keys/" + keyId).with(asUser(u)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.success").value(true));

    mvc.perform(get("/api/users/me/service-api-keys").with(asUser(u)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].active").value(false));

    // 비활성 키는 컨트롤러에 닿기 전에 인증 필터가 401 로 막는다. 본문 형식은 필터가 정하므로 토큰이 없다는 것만 고정한다.
    mvc.perform(post("/api/service-api-keys/redirect-token").header("X-API-KEY", apiKey))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.token").doesNotExist());
  }

  @Test
  public void serviceApiKey_unknownIdsAndMissingHeader() throws Exception {
    User u = newUser("keyx", "USER");
    User admin = newUser("keyxadm", "ADMIN");

    mvc.perform(delete("/api/users/me/service-api-keys/none-" + tag).with(asUser(u)))
        .andExpect(status().isNotFound());
    mvc.perform(delete("/api/admin/service-api-keys/none-" + tag).with(asAdmin(admin)))
        .andExpect(status().isNotFound());
    mvc.perform(post("/api/service-api-keys/redirect-token"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.error").value("The X-API-KEY header is missing."));
  }
}
