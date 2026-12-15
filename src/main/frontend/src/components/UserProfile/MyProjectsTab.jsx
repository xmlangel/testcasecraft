// src/components/UserProfile/MyProjectsTab.jsx
import React, { useCallback, useEffect, useState } from "react";
import PropTypes from "prop-types";
import { useNavigate } from "react-router-dom";
import {
  Alert,
  Box,
  Chip,
  CircularProgress,
  FormControlLabel,
  Switch,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Paper,
  Typography,
} from "@mui/material";
import { useI18n } from "../../context/I18nContext";
import apiService from "../../services/apiService.js";
import MyProjectSearch from "./MyProjectSearch.jsx";

/**
 * ICT-530: 프로필 「내 프로젝트」 탭.
 * 서버가 프로젝트 목록 화면과 같은 권한 규칙으로 고른 프로젝트를 보여 준다.
 * 시스템 관리자는 구성원이 아닌 프로젝트도 보므로 「내가 구성원인 프로젝트만」 필터를 둔다.
 */
function MyProjectsTab({ onNavigate }) {
  const { t } = useI18n();
  const navigate = useNavigate();
  const [projects, setProjects] = useState([]);
  const [memberOnly, setMemberOnly] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  const load = useCallback(async () => {
    setLoading(true);
    setError("");
    try {
      const res = await apiService.get(
        `/api/users/me/projects?memberOnly=${memberOnly}`,
      );
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      setProjects(await res.json());
    } catch (err) {
      console.error(err);
      setError(
        t(
          "profile.myProjects.loadFailed",
          "프로젝트 목록을 불러오지 못했습니다.",
        ),
      );
    } finally {
      setLoading(false);
    }
  }, [memberOnly, t]);

  useEffect(() => {
    load();
  }, [load]);

  // 역할 라벨. 번역 키와 한국어 기본값을 t() 안에 두어야 i18n 스캐너가 하드코딩으로 세지 않는다.
  const projectRoleLabel = (role) => {
    switch (role) {
      case "PROJECT_MANAGER":
        return t("projectSettings.role.projectManager", "프로젝트 매니저");
      case "LEAD_DEVELOPER":
        return t("projectSettings.role.leadDeveloper", "리드 개발자");
      case "DEVELOPER":
        return t("projectSettings.role.developer", "개발자");
      case "TESTER":
        return t("projectSettings.role.tester", "테스터");
      case "CONTRIBUTOR":
        return t("projectSettings.role.contributor", "기여자");
      case "VIEWER":
        return t("projectSettings.role.viewer", "뷰어");
      default:
        return role;
    }
  };

  const organizationRoleLabel = (role) => {
    switch (role) {
      case "OWNER":
        return t("organization.role.owner", "소유자");
      case "ADMIN":
        return t("organization.role.admin", "관리자");
      case "MEMBER":
        return t("organization.role.member", "멤버");
      default:
        return role;
    }
  };

  const renderRole = (p) => {
    if (!p.member) {
      return (
        <Chip
          size="small"
          variant="outlined"
          label={t(
            "profile.myProjects.role.adminAccess",
            "관리자 권한으로 열람",
          )}
        />
      );
    }
    return (
      <Box sx={{ display: "flex", gap: 0.5, flexWrap: "wrap" }}>
        {p.projectRole && (
          <Chip
            size="small"
            color="primary"
            label={projectRoleLabel(p.projectRole)}
          />
        )}
        {p.organizationRole && (
          <Chip
            size="small"
            variant="outlined"
            label={`${t("profile.myProjects.role.organization", "조직")}: ${organizationRoleLabel(p.organizationRole)}`}
          />
        )}
      </Box>
    );
  };

  const openProject = (id) => {
    navigate(`/projects/${id}`);
    if (onNavigate) onNavigate();
  };

  const totalTestCases = projects.reduce(
    (sum, p) => sum + (p.testCaseCount || 0),
    0,
  );

  return (
    <Box>
      <Box
        sx={{
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
          mb: 2,
          gap: 2,
          flexWrap: "wrap",
        }}
      >
        <Box>
          <Typography variant="h6">
            {t("profile.myProjects.title", "내가 볼 수 있는 프로젝트")}
          </Typography>
          <Typography
            variant="body2"
            color="text.secondary"
            data-testid="my-projects-summary"
          >
            {t(
              "profile.myProjects.summary",
              "프로젝트 {count}개, 테스트케이스 {testCases}건",
              { count: projects.length, testCases: totalTestCases },
            )}
          </Typography>
        </Box>
        <FormControlLabel
          control={
            <Switch
              checked={memberOnly}
              onChange={(e) => setMemberOnly(e.target.checked)}
              slotProps={{
                input: { "data-testid": "my-projects-member-only" },
              }}
            />
          }
          label={t("profile.myProjects.memberOnly", "내가 구성원인 프로젝트만")}
        />
      </Box>

      {error && (
        <Alert severity="error" sx={{ mb: 2 }}>
          {error}
        </Alert>
      )}

      {loading ? (
        <Box sx={{ display: "flex", justifyContent: "center", py: 4 }}>
          <CircularProgress size={28} />
        </Box>
      ) : projects.length === 0 && !error ? (
        <Typography color="text.secondary" sx={{ py: 3, textAlign: "center" }}>
          {t("profile.myProjects.empty", "볼 수 있는 프로젝트가 없습니다.")}
        </Typography>
      ) : (
        <TableContainer component={Paper} variant="outlined">
          <Table size="small" data-testid="my-projects-table">
            <TableHead>
              <TableRow>
                <TableCell>
                  {t("profile.myProjects.column.name", "프로젝트")}
                </TableCell>
                <TableCell>
                  {t("profile.myProjects.column.code", "코드")}
                </TableCell>
                <TableCell>
                  {t("profile.myProjects.column.role", "내 역할")}
                </TableCell>
                <TableCell align="right">
                  {t("profile.myProjects.column.testCaseCount", "테스트케이스")}
                </TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {projects.map((p) => (
                <TableRow
                  key={p.id}
                  hover
                  sx={{ cursor: "pointer" }}
                  onClick={() => openProject(p.id)}
                  data-testid={`my-projects-row-${p.code}`}
                >
                  <TableCell>
                    <Typography variant="body2">{p.name}</Typography>
                    {p.organizationName && (
                      <Typography variant="caption" color="text.secondary">
                        {p.organizationName}
                      </Typography>
                    )}
                  </TableCell>
                  <TableCell>{p.code}</TableCell>
                  <TableCell>{renderRole(p)}</TableCell>
                  <TableCell align="right">
                    {(p.testCaseCount || 0).toLocaleString()}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      )}

      {projects.length > 0 && (
        <MyProjectSearch
          projects={projects}
          memberOnly={memberOnly}
          onNavigate={onNavigate}
        />
      )}
    </Box>
  );
}

MyProjectsTab.propTypes = {
  onNavigate: PropTypes.func,
};

export default MyProjectsTab;
