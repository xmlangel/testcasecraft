// src/components/UserProfile/MyProjectSearch.jsx
import React, { useEffect, useState } from "react";
import PropTypes from "prop-types";
import { useNavigate } from "react-router-dom";
import {
  Alert,
  Box,
  Button,
  Chip,
  CircularProgress,
  FormControl,
  InputLabel,
  MenuItem,
  Paper,
  Select,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from "@mui/material";
import { Search as SearchIcon } from "@mui/icons-material";
import { useI18n } from "../../context/I18nContext";
import apiService from "../../services/apiService.js";

const PAGE_SIZE = 20;

const EMPTY_FORM = {
  keyword: "",
  author: "",
  tag: "",
  createdFrom: "",
  createdTo: "",
  projectIds: [],
};

/**
 * ICT-530: 내가 볼 수 있는 여러 프로젝트에서 테스트케이스를 조건으로 찾는다.
 * 검색 범위는 서버가 로그인한 사용자의 권한으로 정하고, 화면은 그 안에서 프로젝트를 고르게만 한다.
 */
function MyProjectSearch({ projects, memberOnly, onNavigate }) {
  const { t } = useI18n();
  const navigate = useNavigate();
  const [form, setForm] = useState(EMPTY_FORM);
  const [result, setResult] = useState(null);
  // 쪽을 넘길 때는 입력 중인 값이 아니라 마지막으로 검색한 조건을 쓴다.
  const [lastCriteria, setLastCriteria] = useState(null);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  const setField = (name) => (e) =>
    setForm((prev) => ({ ...prev, [name]: e.target.value }));

  // 「내가 구성원인 프로젝트만」을 바꾸면 목록에서 빠진 프로젝트 선택과 이전 결과를 지운다.
  // 그대로 두면 보이지 않는 선택 때문에 0건이 나오거나 다른 범위의 결과가 남는다.
  useEffect(() => {
    const visible = new Set(projects.map((p) => p.id));
    setForm((prev) => {
      const kept = prev.projectIds.filter((id) => visible.has(id));
      return kept.length === prev.projectIds.length
        ? prev
        : { ...prev, projectIds: kept };
    });
    setResult(null);
    setLastCriteria(null);
    setPage(0);
  }, [projects, memberOnly]);

  const toCriteria = () => ({
    keyword: form.keyword || null,
    author: form.author || null,
    tag: form.tag || null,
    createdFrom: form.createdFrom || null,
    createdTo: form.createdTo || null,
    projectIds: form.projectIds.length > 0 ? form.projectIds : null,
    memberOnly,
  });

  const runSearch = async (criteria, nextPage) => {
    setLoading(true);
    setError("");
    try {
      const res = await apiService.post("/api/users/me/projects/search", {
        ...criteria,
        page: nextPage,
        size: PAGE_SIZE,
      });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      setResult(await res.json());
      setLastCriteria(criteria);
      setPage(nextPage);
    } catch (err) {
      console.error(err);
      setError(t("profile.myProjects.search.failed", "검색하지 못했습니다."));
    } finally {
      setLoading(false);
    }
  };

  const handleSubmit = (e) => {
    e.preventDefault();
    runSearch(toCriteria(), 0);
  };

  const openTestCase = (item) => {
    navigate(`/projects/${item.projectId}/testcases/${item.id}`);
    if (onNavigate) onNavigate();
  };

  return (
    <Box sx={{ mt: 4 }} data-testid="my-projects-search">
      <Typography variant="h6" gutterBottom>
        {t("profile.myProjects.search.title", "여러 프로젝트에서 찾기")}
      </Typography>
      <Box
        component="form"
        onSubmit={handleSubmit}
        sx={{
          display: "grid",
          gridTemplateColumns: { xs: "1fr", sm: "1fr 1fr 1fr" },
          gap: 1.5,
          mb: 2,
        }}
      >
        <TextField
          size="small"
          label={t("profile.myProjects.search.keyword", "검색어")}
          value={form.keyword}
          onChange={setField("keyword")}
          slotProps={{
            htmlInput: { "data-testid": "my-projects-search-keyword" },
          }}
        />
        <TextField
          size="small"
          label={t("profile.myProjects.search.author", "작성자")}
          value={form.author}
          onChange={setField("author")}
        />
        <TextField
          size="small"
          label={t("profile.myProjects.search.tag", "태그")}
          value={form.tag}
          onChange={setField("tag")}
        />
        <TextField
          size="small"
          type="date"
          label={t("profile.myProjects.search.createdFrom", "작성일 시작")}
          value={form.createdFrom}
          onChange={setField("createdFrom")}
          slotProps={{ inputLabel: { shrink: true } }}
        />
        <TextField
          size="small"
          type="date"
          label={t("profile.myProjects.search.createdTo", "작성일 끝")}
          value={form.createdTo}
          onChange={setField("createdTo")}
          slotProps={{ inputLabel: { shrink: true } }}
        />
        <FormControl size="small">
          <InputLabel id="my-projects-search-projects-label">
            {t("profile.myProjects.search.projects", "프로젝트(비우면 전체)")}
          </InputLabel>
          <Select
            multiple
            labelId="my-projects-search-projects-label"
            label={t(
              "profile.myProjects.search.projects",
              "프로젝트(비우면 전체)",
            )}
            value={form.projectIds}
            onChange={setField("projectIds")}
            renderValue={(ids) =>
              projects
                .filter((p) => ids.includes(p.id))
                .map((p) => p.code)
                .join(", ")
            }
          >
            {projects.map((p) => (
              <MenuItem key={p.id} value={p.id}>
                {p.name} ({p.code})
              </MenuItem>
            ))}
          </Select>
        </FormControl>
        <Box sx={{ gridColumn: "1 / -1", display: "flex", gap: 1 }}>
          <Button
            type="submit"
            variant="contained"
            startIcon={<SearchIcon />}
            disabled={loading}
            data-testid="my-projects-search-submit"
          >
            {t("profile.myProjects.search.submit", "검색")}
          </Button>
          <Button
            onClick={() => {
              setForm(EMPTY_FORM);
              setResult(null);
              setLastCriteria(null);
              setPage(0);
            }}
            disabled={loading}
          >
            {t("profile.myProjects.search.reset", "조건 지우기")}
          </Button>
        </Box>
      </Box>

      {error && (
        <Alert severity="error" sx={{ mb: 2 }}>
          {error}
        </Alert>
      )}
      {loading && (
        <Box sx={{ display: "flex", justifyContent: "center", py: 2 }}>
          <CircularProgress size={24} />
        </Box>
      )}

      {result && !loading && (
        <Box data-testid="my-projects-search-result">
          <Typography variant="body2" sx={{ mb: 1 }}>
            {t("profile.myProjects.search.total", "전체 {total}건", {
              total: result.total,
            })}
          </Typography>
          <Box sx={{ display: "flex", gap: 0.5, flexWrap: "wrap", mb: 1.5 }}>
            {result.byProject.map((p) => (
              <Chip
                key={p.projectId}
                size="small"
                variant={p.count > 0 ? "filled" : "outlined"}
                label={`${p.projectName} ${p.count}`}
              />
            ))}
          </Box>
          {result.items.length === 0 ? (
            <Typography color="text.secondary" sx={{ py: 2 }}>
              {t(
                "profile.myProjects.search.empty",
                "조건에 맞는 테스트케이스가 없습니다.",
              )}
            </Typography>
          ) : (
            <TableContainer component={Paper} variant="outlined">
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>
                      {t("profile.myProjects.search.column.id", "ID")}
                    </TableCell>
                    <TableCell>
                      {t("profile.myProjects.search.column.name", "제목")}
                    </TableCell>
                    <TableCell>
                      {t("profile.myProjects.column.name", "프로젝트")}
                    </TableCell>
                    <TableCell>
                      {t("profile.myProjects.search.author", "작성자")}
                    </TableCell>
                    <TableCell>
                      {t(
                        "profile.myProjects.search.column.createdAt",
                        "작성일",
                      )}
                    </TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {result.items.map((item) => (
                    <TableRow
                      key={item.id}
                      hover
                      sx={{ cursor: "pointer" }}
                      onClick={() => openTestCase(item)}
                    >
                      <TableCell>{item.displayId}</TableCell>
                      <TableCell>{item.name}</TableCell>
                      <TableCell>{item.projectName}</TableCell>
                      <TableCell>{item.createdBy}</TableCell>
                      <TableCell>{item.createdDate}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          )}
          <Box
            sx={{ display: "flex", justifyContent: "flex-end", gap: 1, mt: 1 }}
          >
            <Button
              size="small"
              disabled={page === 0 || !lastCriteria}
              onClick={() => runSearch(lastCriteria, page - 1)}
            >
              {t("profile.myProjects.search.prev", "이전")}
            </Button>
            <Button
              size="small"
              disabled={!result.hasMore || !lastCriteria}
              onClick={() => runSearch(lastCriteria, page + 1)}
            >
              {t("profile.myProjects.search.next", "다음")}
            </Button>
          </Box>
        </Box>
      )}
    </Box>
  );
}

MyProjectSearch.propTypes = {
  projects: PropTypes.arrayOf(
    PropTypes.shape({
      id: PropTypes.string.isRequired,
      code: PropTypes.string,
      name: PropTypes.string,
    }),
  ).isRequired,
  memberOnly: PropTypes.bool.isRequired,
  onNavigate: PropTypes.func,
};

export default MyProjectSearch;
