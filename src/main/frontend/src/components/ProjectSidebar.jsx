// src/components/ProjectSidebar.jsx

import React, { useState } from "react";
import PropTypes from "prop-types";
import {
  Box,
  Typography,
  List,
  ListItemButton,
  ListItemIcon,
  ListItemText,
  IconButton,
  Tooltip,
  Drawer,
  useMediaQuery,
} from "@mui/material";
import {
  FormatListBulleted as FormatListBulletedIcon,
  Assignment as AssignmentIcon,
  PlayCircle as PlayCircleIcon,
  Dashboard as DashboardIcon,
  BarChart as BarChartIcon,
  SmartToy as SmartToyIcon,
  Description as DescriptionIcon,
  TravelExplore as TravelExploreIcon,
  Rule as RuleIcon,
  ViewSidebarOutlined as ViewSidebarIcon,
  Menu as MenuIcon,
} from "@mui/icons-material";
import { useI18n } from "../context/I18nContext.jsx";
import { useNavMode } from "../context/NavModeContext.jsx";
import { useAppContext } from "../context/AppContext.jsx";
import {
  getVisibleNavItems,
  NAV_COUNT_KEYS,
} from "./navigation/projectNavItems.js";
import { CHROME_TYPOGRAPHY } from "../styles/layoutConstants";
import { CHROME_ICON_SX } from "./common/iconSizes.js";
import { COMPACT_NAV_QUERY } from "../styles/responsive.js";

const EXPANDED_WIDTH = 184;
const COLLAPSED_WIDTH = 56;
// ICT-510: 1024px 미만 서랍 폭. 펼친 사이드바보다 조금 넓혀 라벨·배지가 한 줄에 든다.
const DRAWER_WIDTH = 240;
// ICT-515: 아이콘 칸의 왼쪽 위치. 접힌 폭(56px)에서 20px 아이콘이 가운데 오도록 정했고,
// 펼친 상태도 같은 값을 써서 접고 펼칠 때 아이콘과 접기 버튼이 좌우로 움직이지 않게 한다.
const ICON_INSET = 18;
// 머리줄 위 여백. 옆 칸(테스트케이스 트리·실행 목록)의 접기 버튼과 같은 높이에 맞춘다.
const HEADER_TOP_GAP = 9;

const ICONS = {
  dashboard: DashboardIcon,
  testcases: FormatListBulletedIcon,
  testplans: AssignmentIcon,
  executions: PlayCircleIcon,
  results: BarChartIcon,
  automation: SmartToyIcon,
  rag: DescriptionIcon,
  exploratory: TravelExploreIcon,
  requirements: RuleIcon,
};

/** 항목 우측 개수 배지. 접힌 상태에서는 표시하지 않는다(폭이 없다). */
const CountBadge = ({ count }) => (
  <Typography
    component="span"
    variant="caption"
    sx={{
      ml: 0.75,
      px: 0.75,
      borderRadius: 1,
      bgcolor: "action.selected",
      color: "text.secondary",
      ...CHROME_TYPOGRAPHY.countBadge,
    }}
  >
    {count}
  </Typography>
);

CountBadge.propTypes = { count: PropTypes.number.isRequired };

/**
 * 좌측 영역 이동 사이드바 (가로 탭의 대체 표현).
 *
 * 항목 정의·data-testid·개수 배지는 가로 탭과 같은 소스(projectNavItems)를 쓴다.
 * 그래서 사용자가 어느 구조를 고르든 같은 순서·같은 테스트 훅이 유지된다.
 * 선택 값도 tabIndex 를 그대로 쓰므로 본문 렌더 코드는 손대지 않는다.
 */
function ProjectSidebar({
  tabIndex,
  onSelect,
  counts,
  isRagEnabled = false,
  showExploratory = false,
}) {
  const { t } = useI18n();
  const { sidebarCollapsed, toggleSidebarCollapsed } = useNavMode();
  // 개수 배지는 가로 탭과 같은 소스를 본다. counts 를 넘기면 그 값을 쓴다(테스트용).
  const ctx = useAppContext() || {};
  const projectId = ctx.activeProject?.id;
  const derivedCounts = {
    [NAV_COUNT_KEYS.testCases]: (ctx.testCases || []).filter(
      (tc) =>
        tc?.type === "testcase" && String(tc.projectId) === String(projectId),
    ).length,
    [NAV_COUNT_KEYS.testPlans]: (ctx.testPlans || []).filter(
      (plan) =>
        !plan?.projectId || String(plan.projectId) === String(projectId),
    ).length,
    [NAV_COUNT_KEYS.testExecutions]: (ctx.testExecutions || []).filter(
      (exec) =>
        !exec?.projectId || String(exec.projectId) === String(projectId),
    ).length,
  };
  const effectiveCounts = counts || derivedCounts;

  const items = getVisibleNavItems({ isRagEnabled, showExploratory });
  const width = sidebarCollapsed ? COLLAPSED_WIDTH : EXPANDED_WIDTH;
  // ICT-510: 1024px 미만에서는 고정 폭 사이드바가 본문을 밀어내므로 서랍으로 바꾼다.
  const isCompact = useMediaQuery(COMPACT_NAV_QUERY);
  const [drawerOpen, setDrawerOpen] = useState(false);

  // collapsed: 아이콘만 보이는 접힌 목록인지. onItemSelect: 항목을 고른 뒤 할 일.
  const renderItems = (collapsed, onItemSelect) => (
    <List dense sx={{ py: 0.5, flexGrow: 1, ...CHROME_ICON_SX }}>
      {items.map((item, itemIndex) => {
        // 보이는 항목의 위치가 곧 tabIndex — 가로 탭(MUI Tabs)의 값 규칙과 같다.
        const Icon = ICONS[item.icon] || DashboardIcon;
        const selected = tabIndex === itemIndex;
        const label = t(item.i18nKey, item.label);
        const count = item.countKey
          ? effectiveCounts[item.countKey]
          : undefined;

        // ICT-515: 접힌 상태에서는 라벨 대신 오른쪽 툴팁으로 이름을 보여 준다.
        // 브라우저 기본 title 은 1초가량 늦게 뜨고 모양도 달라 MUI 툴팁으로 바꿨다.
        return (
          <Tooltip
            key={item.key}
            title={label}
            placement="right"
            disableHoverListener={!collapsed}
            disableFocusListener={!collapsed}
            disableTouchListener={!collapsed}
          >
            <ListItemButton
              selected={selected}
              onClick={() => onItemSelect(itemIndex)}
              data-testid={item.testId}
              aria-label={collapsed ? label : undefined}
              sx={{
                ...CHROME_ICON_SX,
                minHeight: 40,
                // 왼쪽 테두리 3px 를 빼고 아이콘이 ICON_INSET 에서 시작하게 한다
                pl: `${ICON_INSET - 3}px`,
                pr: 1.25,
                borderLeft: 3,
                borderColor: selected ? "primary.main" : "transparent",
                justifyContent: "flex-start",
              }}
            >
              <ListItemIcon
                sx={{
                  minWidth: 0,
                  mr: collapsed ? 0 : 1.25,
                  color: selected ? "primary.main" : "inherit",
                }}
              >
                <Icon fontSize="small" />
              </ListItemIcon>
              {!collapsed && (
                <ListItemText
                  primary={
                    <Box
                      component="span"
                      sx={{ display: "flex", alignItems: "center" }}
                    >
                      <Box
                        component="span"
                        sx={
                          selected
                            ? CHROME_TYPOGRAPHY.navItemSelected
                            : CHROME_TYPOGRAPHY.navItem
                        }
                      >
                        {label}
                      </Box>
                      {typeof count === "number" && (
                        <CountBadge count={count} />
                      )}
                    </Box>
                  }
                  sx={{ my: 0 }}
                />
              )}
            </ListItemButton>
          </Tooltip>
        );
      })}
    </List>
  );

  if (isCompact) {
    const currentItem = items[tabIndex];
    const currentLabel = currentItem
      ? t(currentItem.i18nKey, currentItem.label)
      : null;
    return (
      <>
        <Box
          data-testid="project-sidebar-compact-bar"
          sx={{ display: "flex", alignItems: "center", gap: 0.5, mb: 1 }}
        >
          <Tooltip title={t("projectNav.sidebar.open", "영역 메뉴 열기")}>
            <IconButton
              size="small"
              onClick={() => setDrawerOpen(true)}
              aria-label={t("projectNav.sidebar.open", "영역 메뉴 열기")}
              aria-controls={drawerOpen ? "project-sidebar-drawer" : undefined}
              aria-expanded={drawerOpen}
              data-testid="project-sidebar-drawer-toggle"
            >
              <MenuIcon fontSize="small" />
            </IconButton>
          </Tooltip>
          {currentLabel && (
            <Typography
              component="span"
              noWrap
              sx={{ ...CHROME_TYPOGRAPHY.navItemSelected, minWidth: 0 }}
            >
              {currentLabel}
            </Typography>
          )}
        </Box>
        <Drawer
          variant="temporary"
          anchor="left"
          open={drawerOpen}
          onClose={() => setDrawerOpen(false)}
        >
          <Box
            component="nav"
            id="project-sidebar-drawer"
            aria-label={t("projectNav.sidebar.aria", "프로젝트 영역")}
            data-testid="project-sidebar-drawer"
            sx={{ width: DRAWER_WIDTH, whiteSpace: "nowrap" }}
          >
            {renderItems(false, (itemIndex) => {
              setDrawerOpen(false);
              onSelect(itemIndex);
            })}
          </Box>
        </Drawer>
      </>
    );
  }

  return (
    <Box
      component="nav"
      aria-label={t("projectNav.sidebar.aria", "프로젝트 영역")}
      data-testid="project-sidebar"
      sx={{
        width,
        minWidth: width,
        flexShrink: 0,
        borderRight: 1,
        borderColor: "divider",
        display: "flex",
        flexDirection: "column",
        transition: "width 0.15s ease",
      }}
    >
      {/* ICT-515: 접기 버튼을 메뉴 맨 위 왼쪽 칸에 고정한다(ONTOVIA 사이드바와 같은 배치).
          버튼 안 아이콘(20px)이 메뉴 아이콘과 같은 세로줄에 오도록 버튼 여백(5px)만큼 당긴다. */}
      <Box
        data-testid="project-sidebar-header"
        sx={{
          display: "flex",
          justifyContent: "flex-start",
          pl: `${ICON_INSET - 5}px`,
          pt: `${HEADER_TOP_GAP}px`,
          pb: 0.5,
        }}
      >
        <Tooltip
          placement="right"
          title={
            sidebarCollapsed
              ? t("projectNav.sidebar.expand", "사이드바 펼치기")
              : t("projectNav.sidebar.collapse", "사이드바 접기")
          }
        >
          <IconButton
            size="small"
            onClick={toggleSidebarCollapsed}
            aria-label={
              sidebarCollapsed
                ? t("projectNav.sidebar.expand", "사이드바 펼치기")
                : t("projectNav.sidebar.collapse", "사이드바 접기")
            }
            aria-expanded={!sidebarCollapsed}
            data-testid="project-sidebar-collapse-toggle"
          >
            <ViewSidebarIcon fontSize="small" />
          </IconButton>
        </Tooltip>
      </Box>
      {renderItems(sidebarCollapsed, onSelect)}
    </Box>
  );
}

ProjectSidebar.propTypes = {
  tabIndex: PropTypes.number.isRequired,
  onSelect: PropTypes.func.isRequired,
  counts: PropTypes.object,
  isRagEnabled: PropTypes.bool,
  showExploratory: PropTypes.bool,
};

export default ProjectSidebar;
