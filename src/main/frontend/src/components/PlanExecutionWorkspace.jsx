// src/components/PlanExecutionWorkspace.jsx

import React, { useCallback, useEffect, useMemo, useState } from "react";
import PropTypes from "prop-types";
import {
  Box,
  Paper,
  Typography,
  List,
  ListItemButton,
  ListItemText,
  Divider,
  Button,
  IconButton,
  Chip,
  CircularProgress,
  Alert,
  TextField,
  InputAdornment,
  Tooltip,
  Collapse,
  Dialog,
  DialogActions,
  DialogContent,
  DialogContentText,
  DialogTitle,
  Menu,
  MenuItem,
  ListItemIcon,
} from "@mui/material";
import {
  Add as AddIcon,
  Search as SearchIcon,
  Clear as ClearIcon,
  Refresh as RefreshIcon,
  ArrowBack as ArrowBackIcon,
  ChevronLeft as ChevronLeftIcon,
  ChevronRight as ChevronRightIcon,
  ExpandLess as ExpandLessIcon,
  ExpandMore as ExpandMoreIcon,
  Delete as DeleteIcon,
  MoreVert as MoreVertIcon,
  AssignmentOutlined as AssignmentOutlinedIcon,
  PlayCircleOutline as PlayCircleOutlineIcon,
} from "@mui/icons-material";
import { useAppContext } from "../context/AppContext.jsx";
import { useI18n } from "../context/I18nContext.jsx";
import { getExecutionStatusLabel } from "../utils/statusLabels";
import apiService from "../services/apiService.js";
import TestPlanForm from "./TestPlanForm.jsx";
import ExecutionProgressBar from "./TestExecution/ExecutionProgressBar.jsx";
import TestExecutionForm from "./TestExecutionForm.jsx";
import EmptyState from "./common/EmptyState.jsx";
import { CHROME_TYPOGRAPHY } from "../styles/layoutConstants";
import { useAuth } from "../context/AuthContext.jsx";
import useProjectRole from "../hooks/useProjectRole.js";
import { canEditProjectContent } from "./TestCaseTree/utils/permissionUtils.js";
import {
  IN_PROGRESS_CHIP_SX,
  isInProgressStatus,
} from "./common/inProgressPulse.js";

const LIST_WIDTH = 260;
const LIST_COLLAPSED_WIDTH = 44;
// 목록 칸과 상세 칸 사이 간격(gap: 1)
const LIST_GAP_WIDTH = 8;
/** 실행 영역 목록을 한 번에 가져오는 개수 (서버 기본 정렬 createdAt DESC) */
const EXECUTIONS_PAGE_SIZE = 50;

/** 실행 상태 칩 색 — 목록에서 한눈에 구분되게. */
const statusColor = (status) => {
  switch (String(status || "").toUpperCase()) {
    case "COMPLETED":
      return "success";
    case "IN_PROGRESS":
    case "INPROGRESS":
      return "warning";
    case "ABORTED":
    case "CANCELLED":
      return "error";
    default:
      return "default";
  }
};

/**
 * 테스트 플랜·테스트 실행 작업 화면 — 목록과 상세를 나란히 둔 2단 (신규 레이아웃 전용).
 *
 * 기존 구조는 플랜을 고르면 팝업이 화면을 덮고, 실행을 고르면 상단 바·좌측 메뉴가
 * 없는 전체 화면으로 빠졌다. 플랜을 오가며 실행을 만들거나 결과를 보려면 매번 닫고
 * 다시 열어야 했다. 여기서는 왼쪽 목록에서 고르면 오른쪽 상세가 바뀐다.
 *
 *   plans      모드: [플랜 트리 — 플랜 아래 그 플랜의 실행] [플랜 내용]
 *   executions 모드: [실행 목록 — 최신순 · 상태 · 소속 플랜] [실행 상세]
 *
 * 두 영역은 왼쪽 목록이 다르다. 한동안 같은 트리를 공유했더니 사이드바에서 어느
 * 영역에 들어왔는지 알 수 없었다 — 플랜을 짜는 자리와 실행을 굴리는 자리는 찾는
 * 대상이 다르므로, 플랜 영역은 플랜을 부모로 세운 트리를, 실행 영역은 프로젝트의
 * 실행을 최신순으로 세운 평면 목록을 보여준다.
 *
 * 각 단은 접을 수 있다 — 상세를 넓게 보려면 목록을 접는다.
 * 팝업이 없으므로 목록 사이를 오가는 동안 맥락이 끊기지 않는다.
 */
function PlanExecutionWorkspace({
  mode = "plans",
  projectId,
  initialPlanId = null,
  initialExecutionId = null,
  initialCreatePlan = false,
  onExitCreatePlan,
}) {
  const { t } = useI18n();
  const { user } = useAuth();
  // 편집 가능 역할만 플랜·실행을 만들거나 고칠 수 있다.
  // 백엔드 TestPlanService·TestExecutionService 의 canEditProject 와 같은 규칙이다.
  const { projectRole } = useProjectRole(projectId, user);
  const canEdit = canEditProjectContent(projectRole);
  const {
    testPlans = [],
    testPlansLoading,
    testExecutions = [],
  } = useAppContext() || {};

  const [selectedPlanId, setSelectedPlanId] = useState(initialPlanId);
  const [selectedExecutionId, setSelectedExecutionId] =
    useState(initialExecutionId);
  const [creatingExecution, setCreatingExecution] = useState(false);
  // 새 플랜을 만드는 중인지 — 상세 열에 빈 TestPlanForm 이 열린다.
  const [creatingPlan, setCreatingPlan] = useState(
    mode === "plans" && initialCreatePlan,
  );
  const [executionsByPlan, setExecutionsByPlan] = useState({});
  const [expandedPlanIds, setExpandedPlanIds] = useState([]);
  const [loadingPlanIds, setLoadingPlanIds] = useState([]);
  const [errorDetail, setErrorDetail] = useState(null);
  const [filterText, setFilterText] = useState("");
  const [listCollapsed, setListCollapsed] = useState(false);
  // ICT-492: 실행 화면이 1단(결과 칸을 전체 폭으로 겹침)일 때 왼쪽 목록을 잠시 감춘다.
  // 사용자가 정한 접힘(listCollapsed)은 바꾸지 않는다.
  const [listHiddenByLayout, setListHiddenByLayout] = useState(false);
  // 실행 영역 목록 (executions 모드 전용 — 프로젝트의 실행을 최신순으로)
  const [projectExecutions, setProjectExecutions] = useState([]);
  const [execListLoading, setExecListLoading] = useState(false);
  const [execFetchingMore, setExecFetchingMore] = useState(false);
  const [execHasMore, setExecHasMore] = useState(false);
  const [execPage, setExecPage] = useState(0);
  // ICT-452: 지울 실행 (확인 창이 열려 있는 동안만 값이 있다)
  const [executionToDelete, setExecutionToDelete] = useState(null);
  const [deleting, setDeleting] = useState(false);
  const [deleteError, setDeleteError] = useState(null);
  // ICT-513: 실행 항목의 ⋮ 메뉴 — 열린 동안 기준 버튼과 대상 실행을 기억한다
  const [executionMenu, setExecutionMenu] = useState(null);

  const plansOfProject = useMemo(
    () =>
      (testPlans || []).filter(
        (plan) =>
          !plan?.projectId || String(plan.projectId) === String(projectId),
      ),
    [testPlans, projectId],
  );

  const executionsOfProject = useMemo(
    () =>
      (testExecutions || []).filter(
        (exec) =>
          !exec?.projectId || String(exec.projectId) === String(projectId),
      ),
    [testExecutions, projectId],
  );

  // 실행에 붙은 플랜 이름 — 평면 목록에서 어느 플랜의 실행인지 바로 보이게
  const planNameById = useMemo(() => {
    const map = new Map();
    plansOfProject.forEach((plan) => map.set(String(plan.id), plan.name));
    return map;
  }, [plansOfProject]);

  // 왼쪽 트리 — 플랜(부모) 아래 그 플랜의 실행(자식).
  // 이름으로 좁힐 때는 플랜 이름과 실행 이름을 함께 본다.
  const visiblePlans = useMemo(() => {
    const query = filterText.trim().toLowerCase();
    if (!query) return plansOfProject;
    return plansOfProject.filter((plan) => {
      if (
        String(plan.name || "")
          .toLowerCase()
          .includes(query)
      )
        return true;
      const children = executionsByPlan[String(plan.id)] || [];
      return children.some((exec) =>
        String(exec.name || "")
          .toLowerCase()
          .includes(query),
      );
    });
  }, [plansOfProject, filterText, executionsByPlan]);

  const loadPlanExecutions = useCallback(
    async (planId) => {
      if (!planId) return;
      setLoadingPlanIds((prev) =>
        prev.includes(String(planId)) ? prev : [...prev, String(planId)],
      );
      setErrorDetail(null);
      try {
        const res = await apiService.get(
          `/api/test-executions?testPlanId=${planId}`,
        );
        const data = await res.json();
        setExecutionsByPlan((prev) => ({
          ...prev,
          [String(planId)]: Array.isArray(data) ? data : [],
        }));
      } catch (err) {
        setErrorDetail(err?.message || "unknown");
        setExecutionsByPlan((prev) => ({ ...prev, [String(planId)]: [] }));
      } finally {
        setLoadingPlanIds((prev) => prev.filter((id) => id !== String(planId)));
      }
    },
    // t 를 의존성에 넣으면(구현에 따라 매 렌더 새 함수) 이 콜백이 매번 새로 만들어져
    // 아래 effect 가 무한히 재실행된다. 메시지는 렌더에서 조립한다.
    [],
  );

  /**
   * 실행 영역 목록을 가져온다. 이름 검색·정렬·페이지는 서버에 맡긴다
   * (`/by-project` 는 createdAt DESC 페이지를 준다).
   */
  const loadProjectExecutions = useCallback(
    async (page, query, replace) => {
      if (!projectId) return;
      if (replace) {
        setExecListLoading(true);
      } else {
        setExecFetchingMore(true);
      }
      setErrorDetail(null);
      try {
        let url = `/api/test-executions/by-project/${projectId}?page=${page}&size=${EXECUTIONS_PAGE_SIZE}`;
        if (query) url += `&name=${encodeURIComponent(query)}`;
        const res = await apiService.get(url);
        const data = await res.json();
        const content = data?.content || (Array.isArray(data) ? data : []);
        setProjectExecutions((prev) => {
          if (replace) return content;
          const seen = new Set(prev.map((exec) => String(exec.id)));
          return [
            ...prev,
            ...content.filter((exec) => !seen.has(String(exec.id))),
          ];
        });
        setExecHasMore(
          data?.last !== undefined
            ? !data.last
            : content.length === EXECUTIONS_PAGE_SIZE,
        );
        setExecPage(page);
      } catch (err) {
        setErrorDetail(err?.message || "unknown");
        if (replace) setProjectExecutions([]);
        setExecHasMore(false);
      } finally {
        setExecListLoading(false);
        setExecFetchingMore(false);
      }
    },
    // t 는 의존성에 넣지 않는다 — 아래 effect 가 매 렌더 재실행된다(무한 렌더).
    [projectId],
  );

  /** 플랜 가지를 펼치고, 아직 안 불러온 실행이면 그때 불러온다. */
  const expandPlan = useCallback(
    (planId) => {
      const key = String(planId);
      setExpandedPlanIds((prev) =>
        prev.includes(key) ? prev : [...prev, key],
      );
      setExecutionsByPlan((prev) => {
        if (!Object.prototype.hasOwnProperty.call(prev, key)) {
          loadPlanExecutions(planId);
        }
        return prev;
      });
    },
    [loadPlanExecutions],
  );

  // URL 로 특정 실행·플랜을 열고 들어온 경우 그 선택을 이어받는다.
  // (예: /projects/:id/executions/:execId — 예전에는 전체 화면으로 빠졌다)
  useEffect(() => {
    if (initialExecutionId) setSelectedExecutionId(initialExecutionId);
  }, [initialExecutionId]);
  useEffect(() => {
    if (initialPlanId) setSelectedPlanId(initialPlanId);
  }, [initialPlanId]);

  // 주소로 새 플랜 화면(.../testplans/new)에 들어오거나 빠져나갈 때 상태를 맞춘다.
  useEffect(() => {
    if (mode !== "plans") return;
    if (initialCreatePlan) {
      setCreatingPlan(true);
      setSelectedExecutionId(null);
      setCreatingExecution(false);
    } else {
      setCreatingPlan(false);
    }
  }, [mode, initialCreatePlan]);

  // 플랜을 고르면 그 가지를 펼쳐 실행을 보여준다 (플랜 영역의 트리)
  useEffect(() => {
    if (mode !== "plans" || !selectedPlanId) return;
    expandPlan(selectedPlanId);
  }, [mode, selectedPlanId, expandPlan]);

  // 실행을 URL 로 열고 들어왔으면 그 실행이 속한 플랜 가지도 펼친다
  useEffect(() => {
    if (mode !== "plans" || !initialExecutionId) return;
    const owner = executionsOfProject.find(
      (e) => String(e.id) === String(initialExecutionId),
    );
    if (owner?.testPlanId) expandPlan(owner.testPlanId);
  }, [mode, initialExecutionId, executionsOfProject, expandPlan]);

  // 실행 영역: 입력이 멎으면 그 이름으로 서버에 다시 물어본다
  useEffect(() => {
    if (mode !== "executions" || !projectId) return undefined;
    const query = filterText.trim();
    const timer = setTimeout(
      () => loadProjectExecutions(0, query, true),
      query ? 300 : 0,
    );
    return () => clearTimeout(timer);
  }, [mode, projectId, filterText, loadProjectExecutions]);

  const selectedExecution = useMemo(() => {
    const pool = [
      ...Object.values(executionsByPlan).flat(),
      ...projectExecutions,
      ...executionsOfProject,
    ];
    return (
      pool.find((e) => String(e.id) === String(selectedExecutionId)) || null
    );
  }, [
    executionsByPlan,
    projectExecutions,
    executionsOfProject,
    selectedExecutionId,
  ]);

  const effectivePlanId =
    mode === "plans" ? selectedPlanId : selectedExecution?.testPlanId || null;

  // 생성 화면을 닫을 때는 상위에도 알린다. 주소(.../testplans/new)로 들어온 경우
  // App 의 showTestPlanForm 이 켜진 채로 남아 있어서, 여기서만 닫으면 화면과 주소가
  // 어긋난다. 그 상태로 컴포넌트가 다시 마운트되면 빈 폼이 되살아나 방금 고른 플랜을
  // 덮는다.
  // 생성 중일 때만 상위에 알린다. 그냥 목록에서 플랜을 고르는 경우까지 알리면
  // 주소가 매번 목록으로 되돌아간다.
  const closeCreatePlan = useCallback(() => {
    if (!creatingPlan) return;
    setCreatingPlan(false);
    onExitCreatePlan?.();
  }, [creatingPlan, onExitCreatePlan]);

  const handleSelectPlan = (plan) => {
    setCreatingExecution(false);
    closeCreatePlan();
    setSelectedExecutionId(null);
    setSelectedPlanId(plan.id);
  };

  const handleSelectExecution = (exec) => {
    setCreatingExecution(false);
    closeCreatePlan();
    setSelectedExecutionId(exec.id);
    if (exec.testPlanId) setSelectedPlanId(exec.testPlanId);
  };

  // 새 플랜을 저장하면 생성 화면을 닫고 방금 만든 플랜을 그대로 연다.
  const handleAfterPlanCreated = (createdPlanId) => {
    closeCreatePlan();
    if (createdPlanId) {
      setSelectedExecutionId(null);
      setSelectedPlanId(createdPlanId);
    }
  };

  const togglePlanBranch = (planId) => {
    const key = String(planId);
    if (expandedPlanIds.includes(key)) {
      setExpandedPlanIds((prev) => prev.filter((id) => id !== key));
    } else {
      expandPlan(planId);
    }
  };

  const handleStartCreatePlan = () => {
    setCreatingExecution(false);
    setSelectedExecutionId(null);
    setSelectedPlanId(null);
    setCreatingPlan(true);
  };

  // 실행 영역에서는 플랜을 고르지 않은 상태로도 실행을 만들 수 있다.
  // 소속 플랜은 실행 폼 안에서 고른다 — 가로 탭 레이아웃의 실행 목록과 같은 흐름이다.
  //
  // selectedPlanId 를 반드시 비운다. 실행을 하나 열어 보면 handleSelectExecution 이
  // 그 실행의 소속 플랜을 골라 두는데, 그 상태로 만들기를 누르면 직전에 보던 플랜이
  // 새 실행에 조용히 상속된다. 처음 들어와 누를 때와 결과가 달라지므로 화면에서
  // 확인하지 않은 플랜에 실행이 붙는다.
  const handleStartCreateExecution = () => {
    closeCreatePlan();
    setSelectedExecutionId(null);
    setSelectedPlanId(null);
    setCreatingExecution(true);
  };

  const handleOpenExecutionMenu = (event, exec) => {
    // 행을 누른 것으로 처리되면 상세가 열리므로 막는다
    event.stopPropagation();
    setExecutionMenu({ anchorEl: event.currentTarget, exec });
  };

  const handleCloseExecutionMenu = () => setExecutionMenu(null);

  // 메뉴의 「삭제」는 곧바로 지우지 않고 기존 확인 창을 연다
  const handleRequestDeleteExecution = (exec) => {
    setExecutionMenu(null);
    setDeleteError(null);
    setExecutionToDelete(exec);
  };

  const handleCloseDeleteDialog = () => {
    if (deleting) return;
    setExecutionToDelete(null);
    setDeleteError(null);
  };

  /** ICT-452: 가로 모드 실행 목록과 같은 API 로 지우고, 두 목록과 선택 상태에서 뺀다. */
  const handleConfirmDeleteExecution = async () => {
    if (!executionToDelete) return;
    const deletedId = String(executionToDelete.id);
    setDeleting(true);
    setDeleteError(null);
    try {
      await apiService.delete(`/api/test-executions/${deletedId}`);
      setProjectExecutions((prev) =>
        prev.filter((exec) => String(exec.id) !== deletedId),
      );
      setExecutionsByPlan((prev) => {
        const next = {};
        Object.entries(prev).forEach(([planKey, list]) => {
          next[planKey] = (list || []).filter(
            (exec) => String(exec.id) !== deletedId,
          );
        });
        return next;
      });
      if (String(selectedExecutionId) === deletedId) {
        setSelectedExecutionId(null);
      }
      setExecutionToDelete(null);
    } catch (err) {
      setDeleteError(err?.message || "unknown");
    } finally {
      setDeleting(false);
    }
  };

  // ICT-513: 빨간 휴지통을 항목마다 늘 보이던 것을 ⋮ 메뉴 안의 「삭제」로 옮겼다.
  // 메뉴는 목록 밖에 하나만 둔다 — 항목 안에 두면 메뉴 클릭이 포털을 건너 행까지
  // 올라가 실행 상세가 열린다.
  const renderExecutionMenuButton = (exec) => {
    if (!canEdit) return null;
    const label = t("testPlan.workspace.executionActions", "실행 메뉴");
    return (
      <Tooltip title={label}>
        <IconButton
          size="small"
          aria-label={`${label} ${exec.name || ""}`.trim()}
          aria-haspopup="menu"
          onClick={(event) => handleOpenExecutionMenu(event, exec)}
          data-testid={`workspace-execution-menu-${exec.id}`}
          sx={{ ml: 0.5, alignSelf: "center", color: "action.active" }}
        >
          <MoreVertIcon fontSize="small" />
        </IconButton>
      </Tooltip>
    );
  };

  const handleAfterExecutionSaved = () => {
    setCreatingExecution(false);
    if (mode === "executions") {
      loadProjectExecutions(0, filterText.trim(), true);
    } else if (selectedPlanId) {
      loadPlanExecutions(selectedPlanId);
    }
  };

  const paneSx = {
    display: "flex",
    flexDirection: "column",
    minHeight: "calc(100vh - 200px)",
    overflow: "hidden",
  };

  // 목록 제목·개수 — 사이드바에서 고른 영역이 그대로 보이게
  const isExecutionsMode = mode === "executions";
  const listTitle = isExecutionsMode
    ? t("projectHeader.tabs.testExecution", "테스트실행")
    : t("testPlan.tab.label", "테스트플랜");
  const createLabel = isExecutionsMode
    ? t("testPlan.workspace.newExecution", "실행 만들기")
    : t("testPlan.workspace.newPlan", "플랜 만들기");
  const listCount = isExecutionsMode
    ? projectExecutions.length
    : visiblePlans.length;

  // ── 실행 영역 목록 — 최신 실행부터, 상태와 소속 플랜을 함께 ────────────────
  const executionsList = (
    <List dense sx={{ overflowY: "auto", flexGrow: 1 }}>
      {projectExecutions.length === 0 && (
        <Box sx={{ p: 2 }}>
          <Typography variant="body2" color="text.secondary">
            {t("testPlan.workspace.emptyExecutions", "실행이 없습니다.")}
          </Typography>
        </Box>
      )}
      {projectExecutions.map((exec) => {
        const selected = String(exec.id) === String(selectedExecutionId);
        const planName = planNameById.get(String(exec.testPlanId));
        return (
          <ListItemButton
            key={exec.id}
            selected={selected}
            onClick={() => handleSelectExecution(exec)}
            data-testid={`workspace-execution-item-${exec.id}`}
            sx={{
              borderLeft: 3,
              borderColor: selected ? "primary.main" : "transparent",
              alignItems: "flex-start",
              py: 0.5,
            }}
          >
            <ListItemText
              primary={exec.name}
              primaryTypographyProps={{
                noWrap: true,
                sx: selected
                  ? CHROME_TYPOGRAPHY.navItemSelected
                  : CHROME_TYPOGRAPHY.navItem,
              }}
              secondaryTypographyProps={{ component: "div" }}
              secondary={
                <Box
                  sx={{
                    display: "flex",
                    alignItems: "center",
                    gap: 0.5,
                    flexWrap: "wrap",
                  }}
                >
                  {exec.status && (
                    <Chip
                      size="small"
                      label={getExecutionStatusLabel(exec.status, t)}
                      color={statusColor(exec.status)}
                      variant={
                        isInProgressStatus(exec.status) ||
                        String(exec.status).toUpperCase() === "COMPLETED"
                          ? "filled"
                          : "outlined"
                      }
                      sx={{
                        ...CHROME_TYPOGRAPHY.statusChip,
                        ...(isInProgressStatus(exec.status)
                          ? IN_PROGRESS_CHIP_SX
                          : {}),
                      }}
                    />
                  )}
                  {/* 어느 플랜의 실행인지 이름으로만 알려준다 (누를 데는 없다) */}
                  {planName && (
                    <Typography
                      component="span"
                      color="text.secondary"
                      noWrap
                      data-testid={`workspace-execution-plan-name-${exec.id}`}
                      sx={CHROME_TYPOGRAPHY.hint}
                    >
                      {planName}
                    </Typography>
                  )}
                  {/* ICT-491 ex-4: 진행률 막대 */}
                  <Box sx={{ ml: "auto" }}>
                    <ExecutionProgressBar execution={exec} width={72} />
                  </Box>
                </Box>
              }
            />
            {renderExecutionMenuButton(exec)}
          </ListItemButton>
        );
      })}
      {execHasMore && (
        <Box sx={{ p: 1, textAlign: "center" }}>
          <Button
            size="small"
            disabled={execFetchingMore}
            onClick={() =>
              loadProjectExecutions(execPage + 1, filterText.trim(), false)
            }
            data-testid="workspace-executions-load-more"
          >
            {execFetchingMore ? (
              <CircularProgress size={14} />
            ) : (
              t("testPlan.workspace.loadMore", "더 보기")
            )}
          </Button>
        </Box>
      )}
    </List>
  );

  // ── 왼쪽: 목록 (접을 수 있다) ──────────────────────────────────────────────
  const listPane = (
    <Paper
      variant="outlined"
      sx={{
        ...paneSx,
        width: listCollapsed ? LIST_COLLAPSED_WIDTH : LIST_WIDTH,
        minWidth: listCollapsed ? LIST_COLLAPSED_WIDTH : LIST_WIDTH,
        flexShrink: 0,
        transition: "width 0.15s ease",
      }}
      data-testid="workspace-list-pane"
    >
      <Box
        sx={{
          px: listCollapsed ? 0.5 : 1.5,
          py: 1,
          display: "flex",
          alignItems: "center",
          justifyContent: listCollapsed ? "center" : "space-between",
          gap: 0.5,
        }}
      >
        {!listCollapsed && (
          <>
            {/* ICT-510: 제목은 줄어들지 않는다. 260px 줄에 제목·건수·글자 버튼이 함께 들어가
                "테스트 플..." 처럼 잘렸으므로 만들기 버튼을 아이콘으로 바꿨다(이름은 툴팁·aria). */}
            <Typography
              sx={{ ...CHROME_TYPOGRAPHY.paneTitle, flexShrink: 0 }}
              noWrap
              data-testid="workspace-list-title"
            >
              {listTitle}
            </Typography>
            <Chip size="small" label={listCount} sx={{ flexShrink: 0 }} />
            <Box sx={{ flexGrow: 1 }} />
            {canEdit && (
              <Tooltip title={createLabel}>
                <IconButton
                  size="small"
                  color="primary"
                  aria-label={createLabel}
                  onClick={
                    isExecutionsMode
                      ? handleStartCreateExecution
                      : handleStartCreatePlan
                  }
                  data-testid={
                    isExecutionsMode
                      ? "workspace-new-execution-top"
                      : "workspace-new-plan"
                  }
                  sx={{
                    flexShrink: 0,
                    bgcolor: "primary.main",
                    color: "primary.contrastText",
                    "&:hover": { bgcolor: "primary.dark" },
                  }}
                >
                  <AddIcon fontSize="small" />
                </IconButton>
              </Tooltip>
            )}
          </>
        )}
        <Tooltip
          title={
            listCollapsed
              ? t("testPlan.workspace.expandList", "목록 펼치기")
              : t("testPlan.workspace.collapseList", "목록 접기")
          }
        >
          <IconButton
            size="small"
            onClick={() => setListCollapsed((prev) => !prev)}
            aria-label={
              listCollapsed
                ? t("testPlan.workspace.expandList", "목록 펼치기")
                : t("testPlan.workspace.collapseList", "목록 접기")
            }
            data-testid="workspace-list-collapse-toggle"
          >
            {listCollapsed ? (
              <ChevronRightIcon fontSize="small" />
            ) : (
              <ChevronLeftIcon fontSize="small" />
            )}
          </IconButton>
        </Tooltip>
      </Box>

      {!listCollapsed && (
        <>
          <Divider />
          <Box sx={{ px: 1, pt: 1 }}>
            <TextField
              fullWidth
              size="small"
              value={filterText}
              onChange={(e) => setFilterText(e.target.value)}
              placeholder={
                isExecutionsMode
                  ? t(
                      "testPlan.workspace.filterExecution",
                      "실행 이름으로 찾기",
                    )
                  : t("testPlan.workspace.filter", "이름으로 찾기")
              }
              inputProps={{ "data-testid": "workspace-primary-filter" }}
              InputProps={{
                startAdornment: (
                  <InputAdornment position="start">
                    <SearchIcon fontSize="small" color="action" />
                  </InputAdornment>
                ),
                endAdornment: filterText ? (
                  <InputAdornment position="end">
                    <IconButton
                      size="small"
                      onClick={() => setFilterText("")}
                      aria-label={t(
                        "testcase.tree.filter.clear",
                        "필터 지우기",
                      )}
                    >
                      <ClearIcon fontSize="small" />
                    </IconButton>
                  </InputAdornment>
                ) : null,
              }}
            />
          </Box>
          {(isExecutionsMode ? execListLoading : testPlansLoading) ? (
            <Box sx={{ p: 2, textAlign: "center" }}>
              <CircularProgress size={20} />
            </Box>
          ) : isExecutionsMode ? (
            executionsList
          ) : (
            <List dense sx={{ overflowY: "auto", flexGrow: 1 }}>
              {visiblePlans.length === 0 && (
                <Box sx={{ p: 2 }}>
                  <Typography variant="body2" color="text.secondary">
                    {t("testPlan.workspace.empty", "항목이 없습니다.")}
                  </Typography>
                </Box>
              )}
              {visiblePlans.map((plan) => {
                const key = String(plan.id);
                const expanded = expandedPlanIds.includes(key);
                const planSelected =
                  !selectedExecutionId && key === String(selectedPlanId);
                const children = executionsByPlan[key] || [];
                const loading = loadingPlanIds.includes(key);
                return (
                  <React.Fragment key={plan.id}>
                    {/* 부모: 플랜 */}
                    <ListItemButton
                      selected={planSelected}
                      onClick={() => handleSelectPlan(plan)}
                      data-testid={`workspace-primary-item-${plan.id}`}
                      sx={{
                        borderLeft: 3,
                        borderColor: planSelected
                          ? "primary.main"
                          : "transparent",
                        pl: 0.5,
                      }}
                    >
                      <IconButton
                        size="small"
                        onClick={(e) => {
                          e.stopPropagation();
                          togglePlanBranch(plan.id);
                        }}
                        data-testid={`workspace-plan-toggle-${plan.id}`}
                        aria-expanded={expanded}
                        aria-label={
                          expanded
                            ? t(
                                "testPlan.workspace.collapseRuns",
                                "실행 목록 접기",
                              )
                            : t(
                                "testPlan.workspace.expandRuns",
                                "실행 목록 펼치기",
                              )
                        }
                        title={
                          expanded
                            ? t(
                                "testPlan.workspace.collapseRuns",
                                "실행 목록 접기",
                              )
                            : t(
                                "testPlan.workspace.expandRuns",
                                "실행 목록 펼치기",
                              )
                        }
                        sx={{ mr: 0.25 }}
                      >
                        {expanded ? (
                          <ExpandLessIcon fontSize="small" />
                        ) : (
                          <ExpandMoreIcon fontSize="small" />
                        )}
                      </IconButton>
                      <ListItemText
                        primary={plan.name}
                        primaryTypographyProps={{
                          noWrap: true,
                          sx: planSelected
                            ? CHROME_TYPOGRAPHY.navItemSelected
                            : CHROME_TYPOGRAPHY.navItem,
                        }}
                      />
                      {expanded && !loading && (
                        <Chip
                          size="small"
                          label={children.length}
                          sx={CHROME_TYPOGRAPHY.statusChip}
                        />
                      )}
                      {loading && <CircularProgress size={14} />}
                    </ListItemButton>

                    {/* 자식: 그 플랜의 실행 */}
                    <Collapse in={expanded} unmountOnExit>
                      {children.length === 0 && !loading ? (
                        <Box sx={{ pl: 5, py: 0.75 }}>
                          <Typography variant="caption" color="text.secondary">
                            {t(
                              "testPlan.workspace.noExecution",
                              "아직 실행이 없습니다. 실행 만들기로 시작하세요.",
                            )}
                          </Typography>
                        </Box>
                      ) : (
                        children.map((exec) => {
                          const execSelected =
                            String(exec.id) === String(selectedExecutionId);
                          return (
                            <ListItemButton
                              key={exec.id}
                              selected={execSelected}
                              onClick={() => handleSelectExecution(exec)}
                              data-testid={`workspace-execution-item-${exec.id}`}
                              sx={{
                                pl: 5,
                                py: 0.25,
                                borderLeft: 3,
                                borderColor: execSelected
                                  ? "primary.main"
                                  : "transparent",
                              }}
                            >
                              <ListItemText
                                primary={exec.name}
                                primaryTypographyProps={{
                                  noWrap: true,
                                  sx: execSelected
                                    ? CHROME_TYPOGRAPHY.navItemSelected
                                    : CHROME_TYPOGRAPHY.navItem,
                                }}
                              />
                              {/* ICT-491 ex-4: 진행률 막대 */}
                              <Box sx={{ mx: 0.5 }}>
                                <ExecutionProgressBar
                                  execution={exec}
                                  width={48}
                                  showPercent={false}
                                />
                              </Box>
                              {exec.status && (
                                <Chip
                                  size="small"
                                  label={getExecutionStatusLabel(
                                    exec.status,
                                    t,
                                  )}
                                  color={statusColor(exec.status)}
                                  variant={
                                    isInProgressStatus(exec.status) ||
                                    String(exec.status).toUpperCase() ===
                                      "COMPLETED"
                                      ? "filled"
                                      : "outlined"
                                  }
                                  sx={{
                                    ...CHROME_TYPOGRAPHY.statusChip,
                                    ...(isInProgressStatus(exec.status)
                                      ? IN_PROGRESS_CHIP_SX
                                      : {}),
                                  }}
                                />
                              )}
                              {renderExecutionMenuButton(exec)}
                            </ListItemButton>
                          );
                        })
                      )}
                    </Collapse>
                  </React.Fragment>
                );
              })}
            </List>
          )}
        </>
      )}
    </Paper>
  );

  // ── 오른쪽 상세 안의 실행 섹션 (접을 수 있다) ─────────────────────────────
  // 실행 목록은 왼쪽 트리가 보여주므로, 상세에는 실행을 만드는 입구만 둔다
  const planRunsSection = (
    <Box
      sx={{ px: 2, pb: 2, display: "flex", gap: 1, alignItems: "center" }}
      data-testid="workspace-runs-section"
    >
      {canEdit && (
        <Button
          size="small"
          variant="contained"
          startIcon={<AddIcon />}
          disabled={!selectedPlanId}
          onClick={() => {
            setSelectedExecutionId(null);
            setCreatingExecution(true);
          }}
          data-testid="workspace-new-execution"
        >
          {t("testPlan.workspace.newExecution", "실행 만들기")}
        </Button>
      )}
      <Tooltip title={t("common.refresh", "새로고침")}>
        <IconButton
          size="small"
          onClick={() => loadPlanExecutions(selectedPlanId)}
          aria-label={t("common.refresh", "새로고침")}
          data-testid="workspace-executions-refresh"
        >
          <RefreshIcon fontSize="small" />
        </IconButton>
      </Tooltip>
      <Typography color="text.secondary" sx={CHROME_TYPOGRAPHY.hint}>
        {t(
          "testPlan.workspace.runsInTree",
          "이 플랜의 실행은 왼쪽 트리에서 볼 수 있습니다.",
        )}
      </Typography>
    </Box>
  );

  const backToPlan = (
    <Box sx={{ px: 2, pt: 1.5 }}>
      <Button
        size="small"
        startIcon={<ArrowBackIcon />}
        onClick={() => setSelectedExecutionId(null)}
        data-testid="workspace-back-to-plan"
      >
        {t("testPlan.workspace.backToPlan", "플랜으로 돌아가기")}
      </Button>
    </Box>
  );

  // 아무것도 고르지 않았을 때의 상세 영역 — 다른 화면과 같은 EmptyState 모양 (ICT-514).
  // 목록이 비어 있으면 "없음"을 제목으로, 있으면 고르라는 안내를 제목으로 둔다.
  // 쓰기 권한이 있으면 목록 머리의 만들기 버튼과 같은 동작을 가운데에도 둔다.
  const listIsEmpty = isExecutionsMode
    ? projectExecutions.length === 0
    : plansOfProject.length === 0;
  const detailHintText = isExecutionsMode
    ? t(
        "testPlan.workspace.detailHintExecution",
        "실행을 고르면 상세가 여기에 열립니다.",
      )
    : // ICT-516: 실행 화면과 같은 한 문장으로 줄였다
      t(
        "testPlan.workspace.detailHintPlan",
        "플랜을 고르면 상세가 여기에 열립니다.",
      );
  const emptyListText = isExecutionsMode
    ? t("testPlan.workspace.emptyExecutions", "실행이 없습니다.")
    : t("testPlan.list.empty.message", "등록된 테스트 플랜이 없습니다.");
  let detail = (
    <EmptyState
      fill
      icon={isExecutionsMode ? PlayCircleOutlineIcon : AssignmentOutlinedIcon}
      data-testid="workspace-detail-empty"
      title={listIsEmpty ? emptyListText : detailHintText}
      description={listIsEmpty ? detailHintText : undefined}
      actionIcon={<AddIcon />}
      actionLabel={
        canEdit
          ? isExecutionsMode
            ? t("testPlan.workspace.newExecution", "실행 만들기")
            : t("testPlan.workspace.newPlan", "플랜 만들기")
          : undefined
      }
      onAction={
        canEdit
          ? isExecutionsMode
            ? handleStartCreateExecution
            : handleStartCreatePlan
          : undefined
      }
    />
  );

  if (mode === "plans" && creatingPlan && canEdit) {
    detail = (
      <TestPlanForm
        key="new-plan"
        testPlanId={null}
        inline
        onCancel={closeCreatePlan}
        onSave={handleAfterPlanCreated}
      />
    );
  } else if (
    creatingExecution &&
    canEdit &&
    (isExecutionsMode || effectivePlanId)
  ) {
    detail = (
      <>
        {mode === "plans" && backToPlan}
        <TestExecutionForm
          executionId={null}
          projectId={projectId}
          initialTestPlanId={effectivePlanId}
          embedded
          onCancel={() => setCreatingExecution(false)}
          onSave={handleAfterExecutionSaved}
        />
      </>
    );
  } else if (selectedExecutionId) {
    detail = (
      <>
        {mode === "plans" && backToPlan}
        <TestExecutionForm
          key={selectedExecutionId}
          executionId={selectedExecutionId}
          projectId={projectId}
          embedded
          listReserveWidth={
            (listCollapsed ? LIST_COLLAPSED_WIDTH : LIST_WIDTH) + LIST_GAP_WIDTH
          }
          listHiddenByLayout={listHiddenByLayout}
          onListHiddenByLayoutChange={setListHiddenByLayout}
          onCancel={() => setSelectedExecutionId(null)}
          onSave={handleAfterExecutionSaved}
        />
      </>
    );
  } else if (mode === "plans" && selectedPlanId) {
    detail = (
      <>
        <TestPlanForm
          key={selectedPlanId}
          testPlanId={selectedPlanId}
          inline
          startInViewMode
          onCancel={() => setSelectedPlanId(null)}
          onSave={() => loadPlanExecutions(selectedPlanId)}
        />
        <Divider />
        {planRunsSection}
      </>
    );
  }

  return (
    <Box data-testid={`plan-execution-workspace-${mode}`}>
      {errorDetail && (
        <Alert severity="error" sx={{ mb: 1 }}>
          {t(
            "testPlan.workspace.executionsFailed",
            "실행 목록을 불러오지 못했습니다.",
          )}
          {errorDetail !== "unknown" ? ` (${errorDetail})` : ""}
        </Alert>
      )}
      <Box sx={{ display: "flex", gap: 1, alignItems: "stretch" }}>
        {listHiddenByLayout && selectedExecutionId ? null : listPane}
        <Paper
          variant="outlined"
          // ICT-492: 실행 화면의 결과 칸(나란히·겹침)은 창 스크롤을 따라 화면 위에 붙어(sticky) 있어야 한다.
          // overflow hidden·auto 는 스크롤 상자를 새로 만들어 sticky 가 이 칸 안에서만 동작하고, 목록을
          // 내려서 누르면 결과 칸이 화면 위쪽 밖에 남았다. clip 은 모서리만 자르고 스크롤 상자를 만들지 않는다.
          sx={{ ...paneSx, overflow: "clip", flexGrow: 1, minWidth: 0 }}
          data-testid="workspace-detail-pane"
        >
          <Box sx={{ flexGrow: 1, minWidth: 0 }}>{detail}</Box>
        </Paper>
      </Box>
      <Menu
        anchorEl={executionMenu?.anchorEl || null}
        open={Boolean(executionMenu)}
        onClose={handleCloseExecutionMenu}
        anchorOrigin={{ vertical: "bottom", horizontal: "right" }}
        transformOrigin={{ vertical: "top", horizontal: "right" }}
      >
        <MenuItem
          onClick={() => handleRequestDeleteExecution(executionMenu?.exec)}
          data-testid={
            executionMenu?.exec
              ? `workspace-execution-delete-${executionMenu.exec.id}`
              : undefined
          }
          sx={{ color: "error.main" }}
        >
          <ListItemIcon sx={{ color: "inherit" }}>
            <DeleteIcon fontSize="small" />
          </ListItemIcon>
          {t("testExecution.list.delete.delete", "삭제")}
        </MenuItem>
      </Menu>
      <Dialog
        open={Boolean(executionToDelete)}
        onClose={handleCloseDeleteDialog}
        disableRestoreFocus
      >
        <DialogTitle>
          {t("testExecution.list.delete.title", "테스트 실행 삭제")}
        </DialogTitle>
        <DialogContent>
          <DialogContentText>
            {t(
              "testExecution.list.delete.confirm",
              "정말로 이 테스트 실행을 삭제하시겠습니까?",
            )}
          </DialogContentText>
          {executionToDelete?.name && (
            <Typography sx={{ mt: 1, fontWeight: 600 }}>
              {executionToDelete.name}
            </Typography>
          )}
          {deleteError && (
            <Alert severity="error" sx={{ mt: 2 }}>
              {deleteError}
            </Alert>
          )}
        </DialogContent>
        <DialogActions>
          <Button
            onClick={handleCloseDeleteDialog}
            disabled={deleting}
            data-testid="workspace-execution-delete-cancel"
          >
            {t("testExecution.list.delete.cancel", "취소")}
          </Button>
          <Button
            onClick={handleConfirmDeleteExecution}
            color="error"
            disabled={deleting}
            startIcon={deleting ? <CircularProgress size={20} /> : null}
            data-testid="workspace-execution-delete-confirm"
          >
            {t("testExecution.list.delete.delete", "삭제")}
          </Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
}

PlanExecutionWorkspace.propTypes = {
  mode: PropTypes.oneOf(["plans", "executions"]),
  projectId: PropTypes.string,
  initialPlanId: PropTypes.string,
  initialExecutionId: PropTypes.string,
  initialCreatePlan: PropTypes.bool,
  onExitCreatePlan: PropTypes.func,
};

export default PlanExecutionWorkspace;
