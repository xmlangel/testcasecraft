import React, { memo, useState, useCallback, useMemo } from "react";
import PropTypes from "prop-types";
import {
  Box,
  Typography,
  Paper,
  Tooltip,
  Chip,
  Button,
  useTheme,
  Checkbox,
  IconButton,
  CircularProgress,
  Snackbar,
  Alert,
} from "@mui/material";
import { alpha } from "@mui/material/styles";
import {
  Folder as FolderIcon,
  Description as DescriptionIcon,
  Visibility as VisibilityIcon,
  AttachFile as AttachFileIcon,
  ContentCopy as ContentCopyIcon,
  History as HistoryIcon,
  KeyboardArrowDown as KeyboardArrowDownIcon,
  KeyboardArrowRight as KeyboardArrowRightIcon,
  UnfoldMore as UnfoldMoreIcon,
  UnfoldLess as UnfoldLessIcon,
  Image as ImageIcon,
} from "@mui/icons-material";
import { useI18n } from "../../context/I18nContext.jsx";
import { getPriorityLabel } from "../../utils/statusLabels";
import { TestResult } from "../../models/testExecution.jsx";
import JiraIssueLink from "./JiraIssueLink.jsx";
import { splitNoteSegments, notesTextOnly } from "./noteSegments.js";
import {
  getResultIcon,
  getResultLabel,
  getDisplayValue,
  priorityColor,
  responsiveColumnSx,
  buildGridTemplateColumns,
  gridMinWidth,
  computeCaseNameColumnWidth,
  FOLDER_RESULT_KEYS,
} from "./utils.jsx";
import { useDateFormatter } from "../../hooks/useDateFormatter";
import { copyToClipboard } from "../../utils";

// 작업 열 아이콘 한 칸의 크기(px). 아이콘 20px + 패딩 4px×2.
// 첨부 아이콘은 결과에 첨부가 있을 때만 뜨므로, 없을 때도 같은 크기의 빈 칸을 둬
// 행마다 작업 묶음의 너비가 같게 만든다.
const ACTION_ICON_SLOT = 28;

// 개별 행 컴포넌트 - 메모이제이션 적용
const ExecutionRow = memo(
  ({
    node,
    idx,
    resultObj,
    canEnterResults,
    // 역할 기준. 상태 때문에 못 누르는 것과 권한이 없어 못 누르는 것을 나눠 쓴다.
    // 권한이 없으면 버튼 자체를 내보내지 않고, 상태가 안 맞을 때만 비활성으로 남긴다.
    canRecordResults = true,
    isSelected,
    isActive = false,
    peek = false,
    gridColumns,
    rowMinWidth,
    onSelectionChange,
    handleOpenResultForm,
    handleShowPrevResults,
    handleAttachmentClick,
    handleCopyLink,
    handleCopyNotes,
    isCollapsed,
    childCaseCount,
    childResultCounts,
    onToggleFolder,
    t,
    formatDate,
    formatDateOnly,
    theme,
  }) => {
    const isFolder = node.type === "folder";
    const result = resultObj?.result || TestResult.NOT_RUN;
    const notes = resultObj?.notes;
    const notesCopyText = notesTextOnly(notes);
    const tags = resultObj?.tags || [];
    const jiraIssueKey = resultObj?.jiraIssueKey;
    const effectiveJiraIssueKey = resultObj?.effectiveJiraIssueKey;
    const executedBy = resultObj?.executedBy;
    const executedAt = resultObj?.executedAt;

    let titleStyle = {
      fontWeight: "bold",
      lineHeight: 1.25,
      textAlign: "center",
      width: "100%",
      display: "block",
      whiteSpace: "pre-line",
      overflow: "hidden",
      textOverflow: "ellipsis",
    };
    titleStyle.color = isFolder
      ? theme.palette.text.primary
      : theme.palette.primary.main;

    return (
      <Box
        id={`execution-row-${node.id}`}
        data-testid={`execution-row-${node.id}`}
        // ICT-491 ex-1: 오른쪽 결과 칸에 열린 케이스 행을 표시한다
        data-active={isActive ? "true" : undefined}
        sx={{
          display: "grid",
          gridTemplateColumns: gridColumns,
          width: "100%",
          minWidth: rowMinWidth,
          minHeight: 26,
          backgroundColor: isActive
            ? alpha(theme.palette.primary.main, 0.14)
            : idx % 2 === 0
              ? theme.palette.action.hover
              : theme.palette.background.paper,
          boxShadow: isActive
            ? `inset 3px 0 0 ${theme.palette.primary.main}`
            : "none",
          "&:hover": {
            backgroundColor: theme.palette.action.selected,
          },
        }}
      >
        {/* 0: Checkbox */}
        <Box sx={{ ...responsiveColumnSx[0] }}>
          {!isFolder && (
            <Checkbox
              checked={isSelected}
              onChange={(e) => onSelectionChange?.(node.id, e.target.checked)}
              size="small"
              inputProps={{
                "aria-label": `${t("testExecution.table.selectTestCase")} ${
                  node.name
                }`,
                "data-testid": `execution-table-checkbox-${node.id}`,
              }}
            />
          )}
        </Box>
        {/* 1: ID — ICT-513: 폴더 행에는 ID 칩을 달지 않는다. 케이스와 구분되지 않았다. */}
        <Box sx={{ ...responsiveColumnSx[1] }}>
          {!isFolder && node.displayId && (
            <Chip
              label={node.displayId}
              variant="outlined"
              size="small"
              sx={{ fontSize: "0.70rem", height: "18px" }}
            />
          )}
        </Box>
        {/* 2: 폴더 — ICT-513: 폴더 행은 폴더 열과 케이스명 열을 합친 칸에 그린다.
            폴더 열을 좁혀도 폴더 이름과 집계가 잘리지 않는다. */}
        <Box
          data-testid={
            isFolder ? `execution-table-folder-cell-${node.id}` : undefined
          }
          sx={{
            ...responsiveColumnSx[2],
            ...(isFolder ? { gridColumn: "span 2" } : null),
            pl: `${node.level * 20}px`,
            // 좁은 보기(peek): 케이스 행의 폴더 경로는 감추고, 폴더 행 이름은 케이스명 자리로 넘겨 보인다
            // 폴더 열 폭이 0 이므로 폴더 행은 내용 폭(max-content)으로 펼쳐 넘치게 하고,
            // 케이스 행은 경로가 한 글자씩 접혀 행이 높아지지 않게 한 줄로 둔다.
            ...(peek
              ? isFolder
                ? { overflow: "visible", width: "max-content", zIndex: 1 }
                : { visibility: "hidden", whiteSpace: "nowrap" }
              : null),
          }}
        >
          {isFolder ? (
            <>
              <Tooltip
                title={
                  isCollapsed
                    ? t("testExecution.tree.expandFolder", "폴더 펼치기")
                    : t("testExecution.tree.collapseFolder", "폴더 접기")
                }
              >
                <IconButton
                  size="small"
                  onClick={() => onToggleFolder?.(node.id)}
                  sx={{ p: 0.25, mr: 0.25, flexShrink: 0 }}
                  aria-expanded={!isCollapsed}
                  aria-label={
                    isCollapsed
                      ? `${t("testExecution.tree.expandFolder", "폴더 펼치기")} ${node.name}`
                      : `${t("testExecution.tree.collapseFolder", "폴더 접기")} ${node.name}`
                  }
                  data-testid={`execution-table-folder-toggle-${node.id}`}
                >
                  {isCollapsed ? (
                    <KeyboardArrowRightIcon fontSize="small" />
                  ) : (
                    <KeyboardArrowDownIcon fontSize="small" />
                  )}
                </IconButton>
              </Tooltip>
              <FolderIcon sx={{ mr: 0.5, flexShrink: 0 }} />
              <Tooltip title={node.name}>
                <Typography
                  variant="body2"
                  sx={{
                    ...titleStyle,
                    textAlign: "left",
                    // 폴더명이 먼저 줄어들되 0 까지는 가지 않게 — 집계 배지가 잘리는 쪽이
                    // 아니라 이름이 말줄임되는 쪽으로 눌린다
                    width: "auto",
                    flex: "1 1 auto",
                    minWidth: 40,
                    whiteSpace: "nowrap",
                  }}
                >
                  {node.name}
                </Typography>
              </Tooltip>
              {isCollapsed && childCaseCount > 0 && (
                // 폴더 열이 좁아 알약을 5개 붙이면 이름이 밀려 사라진다. 총계만 칩으로 두고
                // 판정별 건수는 색만 입힌 숫자로 붙인다(테두리·배경 없음).
                <Box
                  sx={{
                    ml: 0.5,
                    display: "flex",
                    alignItems: "center",
                    flexShrink: 0,
                    fontSize: "0.65rem",
                    lineHeight: "16px",
                    fontWeight: 700,
                  }}
                >
                  <Tooltip
                    title={`${t("testExecution.summary.total", "총")} ${childCaseCount}`}
                  >
                    <Box
                      component="span"
                      sx={{
                        px: 0.5,
                        mr: 0.5,
                        borderRadius: "8px",
                        border: `1px solid ${theme.palette.divider}`,
                        color: theme.palette.text.secondary,
                      }}
                      data-testid={`execution-table-folder-count-${node.id}`}
                    >
                      {childCaseCount}
                    </Box>
                  </Tooltip>
                  {FOLDER_RESULT_KEYS.map(
                    ({ key, color, labelKey, labelFallback }, i) => {
                      const count = childResultCounts?.[key] || 0;
                      const label = t(labelKey, labelFallback);
                      return (
                        <React.Fragment key={key}>
                          {i > 0 && (
                            <Box
                              component="span"
                              aria-hidden="true"
                              sx={{
                                color: theme.palette.text.disabled,
                                fontWeight: 400,
                              }}
                            >
                              /
                            </Box>
                          )}
                          <Tooltip title={`${label} ${count}`}>
                            <Box
                              component="span"
                              aria-label={`${label} ${count}`}
                              sx={{
                                color: color,
                                // 0건은 눈이 건너뛰도록 낮춘다 — 순서를 고정하려고 칸은 남긴다
                                opacity: count > 0 ? 1 : 0.4,
                              }}
                              data-testid={`execution-table-folder-${key.toLowerCase()}-${node.id}`}
                            >
                              {count}
                            </Box>
                          </Tooltip>
                        </React.Fragment>
                      );
                    },
                  )}
                </Box>
              )}
            </>
          ) : (
            // ICT-513: 그룹 행이 경로를 이미 보여 주므로 한 줄 말줄임으로 두고 전체는 툴팁으로 본다
            <Tooltip title={node.parentName || ""}>
              <Typography
                variant="body2"
                noWrap
                sx={{
                  color: theme.palette.text.secondary,
                  lineHeight: 1.25,
                  minWidth: 0,
                }}
                data-testid={`execution-table-folder-path-${node.id}`}
              >
                {node.parentName ? `${node.parentName}>` : "-"}
              </Typography>
            </Tooltip>
          )}
        </Box>
        {/* 3: 테스트케이스 (폴더 행은 위 폴더 칸이 이 열까지 차지한다) */}
        {!isFolder && (
          <Box
            sx={{
              ...responsiveColumnSx[3],
              display: "flex",
              alignItems: "center",
              justifyContent: "flex-start",
              pl: 1,
              overflow: "hidden",
            }}
          >
            <>
              <DescriptionIcon
                sx={{
                  mr: 1,
                  color: theme.palette.primary.main,
                  fontSize: "1.2rem",
                  flexShrink: 0,
                }}
              />
              {/* ICT-498: 열 폭을 가장 긴 이름에 맞춰 대부분 한 줄로 보인다.
                  ICT-513: 그 폭에 상한을 두었으므로 넘치는 이름은 두 줄까지 보이고
                  나머지는 말줄임한다. 전체 이름은 툴팁으로 본다. */}
              <Tooltip title={node.name || ""} placement="top-start">
                <Typography
                  variant="body2"
                  sx={{
                    fontWeight: "bold",
                    lineHeight: 1.25,
                    color: theme.palette.primary.main,
                    display: "-webkit-box",
                    WebkitBoxOrient: "vertical",
                    WebkitLineClamp: 2,
                    overflow: "hidden",
                    wordBreak: "break-word",
                    cursor: "pointer",
                    flex: 1,
                    minWidth: 0,
                    "&:hover": {
                      textDecoration: "underline",
                      color: theme.palette.primary.dark,
                    },
                  }}
                  onClick={() => handleOpenResultForm(node.id)}
                  data-testid={`execution-table-case-name-${node.id}`}
                >
                  {node.name}
                </Typography>
              </Tooltip>
              {node.priority && (
                <Chip
                  label={getPriorityLabel(node.priority, t)}
                  color={priorityColor[node.priority] || "default"}
                  size="small"
                  sx={{ ml: 1, flexShrink: 0 }}
                />
              )}
            </>
          </Box>
        )}
        {/* 3: 결과 — ICT-513: 아이콘만으로는 무엇인지 알 수 없어 라벨 글자를 붙인다 */}
        <Box
          sx={{
            ...responsiveColumnSx[4],
            display: "flex",
            alignItems: "center",
            justifyContent: "center",
            gap: 0.5,
            minWidth: 0,
          }}
        >
          {!isFolder ? (
            <>
              {getResultIcon(result)}
              <Typography
                variant="caption"
                noWrap
                sx={{ fontWeight: 600, color: theme.palette.text.secondary }}
                data-testid={`execution-table-result-label-${node.id}`}
              >
                {(() => {
                  const label = getResultLabel(result);
                  return t(label.key, label.fallback);
                })()}
              </Typography>
            </>
          ) : null}
        </Box>
        {/* 4: 실행일시 */}
        <Box
          sx={{
            ...responsiveColumnSx[5],
            display: "flex",
            alignItems: "center",
            justifyContent: "center",
          }}
        >
          {!isFolder ? (
            executedAt ? (
              <Tooltip title={formatDate(executedAt)} placement="top" arrow>
                <Typography
                  variant="body2"
                  sx={{
                    whiteSpace: "nowrap",
                    overflow: "hidden",
                    textOverflow: "ellipsis",
                    lineHeight: 1.25,
                    textAlign: "center",
                    cursor: "help",
                    color: theme.palette.primary.main,
                    fontWeight: "500",
                  }}
                >
                  {formatDateOnly(executedAt)}
                </Typography>
              </Tooltip>
            ) : (
              getDisplayValue(undefined, "executedAt")
            )
          ) : null}
        </Box>
        {/* 5: 실행자 */}
        <Box
          sx={{
            ...responsiveColumnSx[6],
            display: "flex",
            alignItems: "center",
            justifyContent: "center",
          }}
        >
          {!isFolder ? (
            <Typography
              variant="body2"
              sx={{
                whiteSpace: "nowrap",
                overflow: "hidden",
                textOverflow: "ellipsis",
                lineHeight: 1.25,
                color: executedBy ? undefined : theme.palette.text.disabled,
                textAlign: "center",
              }}
            >
              {executedBy
                ? executedBy
                : getDisplayValue(undefined, "executedBy")}
            </Typography>
          ) : null}
        </Box>
        {/* 6: 비고 */}
        <Box
          sx={{
            ...responsiveColumnSx[7],
            display: "flex",
            alignItems: "center",
            justifyContent: "center",
            overflow: "hidden",
            position: "relative",
            "&:hover .copy-notes-btn": {
              opacity: 1,
            },
          }}
        >
          {!isFolder ? (
            <>
              <Typography
                variant="body2"
                sx={{
                  whiteSpace: "pre-wrap",
                  wordBreak: "break-word",
                  maxHeight: "3.75em",
                  overflowY: "auto",
                  lineHeight: 1.25,
                  color: notes ? undefined : theme.palette.text.disabled,
                  textAlign: "center",
                  cursor: canEnterResults ? "pointer" : "default",
                  width: "100%",
                  pr: notes ? 2.5 : 0,
                  "&:hover": canEnterResults
                    ? {
                        textDecoration: "underline",
                        color: theme.palette.primary.main,
                      }
                    : {},
                }}
                onClick={
                  canEnterResults
                    ? () => handleOpenResultForm(node.id)
                    : undefined
                }
                data-testid={`execution-table-notes-${node.id}`}
              >
                {notes
                  ? splitNoteSegments(notes).map((segment, index) =>
                      segment.type === "image" ? (
                        <ImageIcon
                          key={index}
                          titleAccess={
                            segment.value || t("testcase.notes.image", "이미지")
                          }
                          data-testid="execution-table-notes-image"
                          sx={{
                            fontSize: "1.1em",
                            verticalAlign: "text-bottom",
                            mx: 0.25,
                            color: theme.palette.text.secondary,
                          }}
                        />
                      ) : (
                        <React.Fragment key={index}>
                          {segment.value}
                        </React.Fragment>
                      ),
                    )
                  : getDisplayValue(undefined, "notes")}
              </Typography>
              {notesCopyText && (
                <Tooltip title={t("testcase.notes.copy", "노트 복사")}>
                  <IconButton
                    className="copy-notes-btn"
                    size="small"
                    aria-label={t("testcase.notes.copy", "노트 복사")}
                    onClick={(e) => {
                      e.stopPropagation();
                      handleCopyNotes(notesCopyText);
                    }}
                    sx={{
                      position: "absolute",
                      right: 2,
                      opacity: 0,
                      transition: "opacity 0.2s",
                      padding: "2px",
                      backgroundColor: theme.palette.background.paper,
                      "&:hover": {
                        backgroundColor: theme.palette.action.hover,
                      },
                    }}
                  >
                    <ContentCopyIcon sx={{ fontSize: "0.8rem" }} />
                  </IconButton>
                </Tooltip>
              )}
            </>
          ) : null}
        </Box>
        {/* 7: 태그 */}
        <Box
          sx={{
            ...responsiveColumnSx[8],
            display: "flex",
            alignItems: "center",
            justifyContent: "center",
            flexWrap: "wrap",
            gap: 0.5,
          }}
        >
          {!isFolder ? (
            tags && tags.length > 0 ? (
              tags.map((tag, index) => (
                <Chip
                  key={index}
                  label={tag}
                  size="small"
                  variant="outlined"
                  sx={{ fontSize: "0.75rem" }}
                />
              ))
            ) : (
              <Typography
                variant="body2"
                color="text.secondary"
                sx={{ fontSize: "0.875rem" }}
              >
                -
              </Typography>
            )
          ) : null}
        </Box>
        {/* 8: JIRA ID */}
        <Box
          sx={{
            ...responsiveColumnSx[9],
            display: "flex",
            alignItems: "center",
            justifyContent: "center",
          }}
        >
          {!isFolder ? (
            jiraIssueKey ? (
              <JiraIssueLink issueKey={jiraIssueKey} />
            ) : effectiveJiraIssueKey ? (
              <Tooltip
                title={t("testExecution.jira.historical", "과거 연결 이력")}
              >
                <Box
                  sx={{
                    opacity: 0.6,
                    display: "flex",
                    alignItems: "center",
                    gap: 0.5,
                  }}
                >
                  <JiraIssueLink issueKey={effectiveJiraIssueKey} />
                  <HistoryIcon
                    sx={{
                      fontSize: "0.9rem",
                      color: theme.palette.text.secondary,
                    }}
                  />
                </Box>
              </Tooltip>
            ) : (
              getDisplayValue(undefined, "jiraIssueKey")
            )
          ) : null}
        </Box>
        {/* 9: 결과입력 및 기타 액션 */}
        <Box
          sx={{
            ...responsiveColumnSx[10],
            gridColumn: "11 / 14",
            display: "flex",
            alignItems: "center",
            justifyContent: "center",
            gap: 0.5,
          }}
        >
          {!isFolder ? (
            <>
              <Button
                variant="outlined"
                size="small"
                onClick={() => handleOpenResultForm(node.id)}
                disabled={canRecordResults && !canEnterResults}
                sx={{ fontSize: "0.75rem", py: 0.25, px: 1 }}
                data-testid={
                  canRecordResults
                    ? `execution-table-result-button-${node.id}`
                    : `execution-table-view-button-${node.id}`
                }
              >
                {canRecordResults
                  ? t("testExecution.actions.enterResult")
                  : t("common.actions.view", "보기")}
              </Button>
              {/* 결과 입력 링크 복사. 기록 권한이 없으면 내보내지 않는다 —
                  조회는 케이스 이름과 '보기' 버튼으로 들어간다. */}
              {canRecordResults && (
                <Tooltip
                  title={t(
                    "testExecution.actions.copyResultLink",
                    "결과 입력 링크 복사",
                  )}
                >
                  <span>
                    <IconButton
                      size="small"
                      onClick={() => handleCopyLink?.(node.id)}
                      aria-label={t(
                        "testExecution.actions.copyResultLink",
                        "결과 입력 링크 복사",
                      )}
                      disabled={!canEnterResults}
                      sx={{
                        p: 0.5,
                        width: ACTION_ICON_SLOT,
                        height: ACTION_ICON_SLOT,
                      }}
                      data-testid={`execution-table-copy-link-button-${node.id}`}
                    >
                      <ContentCopyIcon
                        fontSize="small"
                        sx={{ fontSize: "0.9rem" }}
                      />
                    </IconButton>
                  </span>
                </Tooltip>
              )}
              <Tooltip title={t("testExecution.actions.prevResults")}>
                <IconButton
                  size="small"
                  onClick={() => handleShowPrevResults(node.id)}
                  aria-label={t(
                    "testExecution.actions.prevResults",
                    "이전 결과",
                  )}
                  sx={{
                    p: 0.5,
                    width: ACTION_ICON_SLOT,
                    height: ACTION_ICON_SLOT,
                  }}
                  data-testid={`execution-table-prev-results-button-${node.id}`}
                >
                  <VisibilityIcon fontSize="small" />
                </IconButton>
              </Tooltip>
              {resultObj?.id &&
              ((resultObj.attachments && resultObj.attachments.length > 0) ||
                resultObj.attachmentCount > 0) ? (
                <Tooltip title={t("testExecution.table.viewAttachments")}>
                  <IconButton
                    size="small"
                    onClick={() => handleAttachmentClick(resultObj.id)}
                    aria-label={t(
                      "testExecution.table.viewAttachments",
                      "첨부파일 보기",
                    )}
                    sx={{
                      p: 0.5,
                      width: ACTION_ICON_SLOT,
                      height: ACTION_ICON_SLOT,
                    }}
                    data-testid={`execution-table-attachments-button-${resultObj.id}`}
                  >
                    <AttachFileIcon fontSize="small" />
                  </IconButton>
                </Tooltip>
              ) : (
                // 첨부가 없어도 자리를 비워 둔다. 첨부 유무로 아이콘 수가 달라지면
                // 가운데 정렬된 묶음의 너비가 행마다 바뀌어 입력 버튼·아이콘이 세로로 어긋난다.
                <Box
                  aria-hidden
                  sx={{ width: ACTION_ICON_SLOT, flexShrink: 0 }}
                />
              )}
            </>
          ) : null}
        </Box>
      </Box>
    );
  },
);

ExecutionRow.displayName = "ExecutionRow";

const TestExecutionTable = ({
  visibleData,
  resultsMap,
  totalItems,
  hasMore,
  loadMore,
  handleOpenResultForm,
  activeTestCaseId = null,
  // ICT-492: 결과 칸이 겹쳐 목록 앞쪽만 보일 때 폴더 열을 접는다
  peek = false,
  handleShowPrevResults,
  handleAttachmentClick,
  handleCopyLink,
  canEnterResults,
  canRecordResults = true,
  selectedTestCases,
  onSelectionChange,
  collapsedFolders,
  folderResultCounts,
  collapsedFolderCount = 0,
  onToggleFolder,
  onExpandAllFolders,
  onCollapseAllFolders,
  treeControlsDisabled = false,
}) => {
  const { t } = useI18n();
  const { formatDate, formatDateOnly } = useDateFormatter();
  const theme = useTheme();
  const sentinelRef = React.useRef(null);
  const [copySuccess, setCopySuccess] = useState(false);

  // ICT-498: 화면에 올라온 케이스 중 가장 긴 이름이 한 줄에 들어가게 케이스명 열 폭을 정한다.
  const caseNameWidth = useMemo(
    () =>
      computeCaseNameColumnWidth(visibleData, {
        font: `bold 14px ${theme.typography.fontFamily}`,
      }),
    [visibleData, theme.typography.fontFamily],
  );
  const gridColumns = useMemo(
    () => buildGridTemplateColumns({ peek, caseNameWidth }),
    [peek, caseNameWidth],
  );
  const rowMinWidth = gridMinWidth({ peek, caseNameWidth });

  // 복사 핸들러
  const handleCopyNotes = useCallback(async (text) => {
    const success = await copyToClipboard(text);
    if (success) {
      setCopySuccess(true);
    }
  }, []);

  // Intersection Observer 설정
  React.useEffect(() => {
    if (!sentinelRef.current || !hasMore) return;

    const observer = new IntersectionObserver(
      (entries) => {
        if (entries[0].isIntersecting) {
          loadMore();
        }
      },
      { threshold: 0.1 },
    );

    observer.observe(sentinelRef.current);
    return () => observer.disconnect();
  }, [hasMore, loadMore]);

  const renderItems = (nodes) =>
    nodes.map((node, idx) => (
      <ExecutionRow
        key={node.id}
        node={node}
        idx={idx}
        resultObj={resultsMap?.get(node.id)}
        canEnterResults={canEnterResults}
        canRecordResults={canRecordResults}
        isSelected={selectedTestCases?.has(node.id) || false}
        isActive={activeTestCaseId != null && node.id === activeTestCaseId}
        peek={peek}
        gridColumns={gridColumns}
        rowMinWidth={rowMinWidth}
        onSelectionChange={onSelectionChange}
        handleOpenResultForm={handleOpenResultForm}
        handleShowPrevResults={handleShowPrevResults}
        handleAttachmentClick={handleAttachmentClick}
        handleCopyLink={handleCopyLink}
        handleCopyNotes={handleCopyNotes}
        isCollapsed={collapsedFolders?.has(node.id) || false}
        childCaseCount={folderResultCounts?.get(node.id)?.total || 0}
        childResultCounts={folderResultCounts?.get(node.id)}
        onToggleFolder={onToggleFolder}
        t={t}
        formatDate={formatDate}
        formatDateOnly={formatDateOnly}
        theme={theme}
      />
    ));

  return (
    <Paper
      variant="outlined"
      sx={{
        p: 0,
        background: theme.palette.background.paper,
        width: "100%",
        overflow: "hidden", // 전체 컨테이너는 hidden 유지
        minHeight: 300,
        maxHeight: "calc(100vh - 270px)",
        display: "flex",
        flexDirection: "column",
      }}
    >
      {/* 인피니티 스크롤이 적용된 테스트 케이스 목록 */}
      <Box
        sx={{
          flex: 1,
          width: "100%",
          display: "flex",
          flexDirection: "column",
          overflow: "hidden",
        }}
      >
        {/* 데이터 요약 정보 표시 */}
        <Box
          sx={{
            mb: 0.5,
            mt: 0.5,
            display: "flex",
            justifyContent: "space-between",
            alignItems: "center",
            flexShrink: 0,
          }}
        >
          <Box sx={{ display: "flex", alignItems: "center", gap: 1, ml: 4 }}>
            <Typography variant="body2" color="text.secondary">
              {t("testExecution.table.totalCount", "전체: {count}건").replace(
                "{count}",
                totalItems,
              )}
            </Typography>
            <Tooltip
              title={
                treeControlsDisabled
                  ? t(
                      "testExecution.tree.disabledByFilter",
                      "필터가 걸려 있어 모두 펼쳐 보여줍니다",
                    )
                  : t("testExecution.tree.expandAll", "폴더 모두 펼치기")
              }
            >
              <span>
                <Button
                  size="small"
                  variant="text"
                  startIcon={<UnfoldMoreIcon />}
                  onClick={onExpandAllFolders}
                  disabled={treeControlsDisabled || collapsedFolderCount === 0}
                  sx={{ fontSize: "0.75rem", py: 0.25, px: 1 }}
                  data-testid="execution-table-expand-all"
                >
                  {t("testExecution.tree.expandAll", "폴더 모두 펼치기")}
                </Button>
              </span>
            </Tooltip>
            <Tooltip
              title={
                treeControlsDisabled
                  ? t(
                      "testExecution.tree.disabledByFilter",
                      "필터가 걸려 있어 모두 펼쳐 보여줍니다",
                    )
                  : t("testExecution.tree.collapseAll", "폴더 모두 접기")
              }
            >
              <span>
                <Button
                  size="small"
                  variant="text"
                  startIcon={<UnfoldLessIcon />}
                  onClick={onCollapseAllFolders}
                  disabled={treeControlsDisabled}
                  sx={{ fontSize: "0.75rem", py: 0.25, px: 1 }}
                  data-testid="execution-table-collapse-all"
                >
                  {t("testExecution.tree.collapseAll", "폴더 모두 접기")}
                </Button>
              </span>
            </Tooltip>
          </Box>
          <Typography variant="caption" color="text.secondary" sx={{ mr: 4 }}>
            {t("testExecution.scroll.hint", "스크롤하여 더 보기")}
          </Typography>
        </Box>

        {/* 인피니티 스크롤 목록 컨테이너 */}
        <Box
          sx={{
            width: "100%",
            flex: 1,
            minHeight: 0, // Flex item shrinking fix
            overflowY: "auto",
            overflowX: "auto", // 가로 스크롤 허용
            border: `1px solid ${theme.palette.divider}`,
            borderRadius: 1,
          }}
        >
          {/* 컬럼 헤더 - Sticky 적용 */}
          <Box
            sx={{
              display: "grid",
              gridTemplateColumns: gridColumns,
              width: "100%",
              minWidth: rowMinWidth,
              position: "sticky",
              top: 0,
              zIndex: 1,
              backgroundColor: theme.palette.background.paper,
              borderBottom: `1px solid ${theme.palette.divider}`,
            }}
          >
            <Box
              sx={{
                ...responsiveColumnSx[0],
                fontWeight: "bold",
                fontSize: "1.08rem",
                color: theme.palette.primary.main,
                py: 0.5,
              }}
            >
              <Checkbox
                size="small"
                indeterminate={
                  selectedTestCases?.size > 0 &&
                  selectedTestCases?.size <
                    visibleData.filter((n) => n.type !== "folder").length
                }
                checked={
                  selectedTestCases?.size > 0 &&
                  selectedTestCases?.size ===
                    visibleData.filter((n) => n.type !== "folder").length
                }
                onChange={(e) => {
                  const testCaseIds = visibleData
                    .filter((n) => n.type !== "folder")
                    .map((n) => n.id);
                  if (e.target.checked) {
                    testCaseIds.forEach((id) => onSelectionChange?.(id, true));
                  } else {
                    testCaseIds.forEach((id) => onSelectionChange?.(id, false));
                  }
                }}
                inputProps={{
                  "aria-label": t("testExecution.table.selectAll"),
                  "data-testid": "execution-table-select-all-checkbox",
                }}
              />
            </Box>
            <Box
              sx={{
                ...responsiveColumnSx[1],
                fontWeight: "bold",
                fontSize: "1.08rem",
                color: theme.palette.primary.main,
                py: 0.5,
              }}
            >
              {t("testExecution.table.id", "ID")}
            </Box>
            <Box
              sx={{
                ...responsiveColumnSx[2],
                fontWeight: "bold",
                fontSize: "1.08rem",
                color: theme.palette.primary.main,
                py: 0.5,
                ...(peek ? { visibility: "hidden" } : null),
              }}
            >
              {t("testExecution.table.folder", "폴더")}
            </Box>
            <Box sx={{ ...responsiveColumnSx[3], py: 0.5 }}>
              <Typography
                variant="body2"
                sx={{
                  fontWeight: "bold",
                  fontSize: "1.08rem",
                  color: theme.palette.primary.main,
                  flex: 1,
                }}
              >
                {t("testExecution.table.caseName", "테스트케이스")}
              </Typography>
              <Typography
                variant="body2"
                sx={{
                  fontWeight: "bold",
                  fontSize: "1.08rem",
                  color: theme.palette.primary.main,
                  flexShrink: 0,
                }}
              >
                {t("testExecution.table.priority", "우선순위")}
              </Typography>
            </Box>
            <Box
              sx={{
                ...responsiveColumnSx[4],
                fontWeight: "bold",
                fontSize: "1.08rem",
                color: theme.palette.primary.main,
                py: 0.5,
              }}
            >
              {t("testExecution.table.result")}
            </Box>
            <Box
              sx={{
                ...responsiveColumnSx[5],
                fontWeight: "bold",
                fontSize: "1.08rem",
                color: theme.palette.primary.main,
                py: 0.5,
              }}
            >
              {t("testExecution.table.executedAt")}
            </Box>
            <Box
              sx={{
                ...responsiveColumnSx[6],
                fontWeight: "bold",
                fontSize: "1.08rem",
                color: theme.palette.primary.main,
                py: 0.5,
              }}
            >
              {t("testExecution.table.executedBy")}
            </Box>
            <Box
              sx={{
                ...responsiveColumnSx[7],
                fontWeight: "bold",
                fontSize: "1.08rem",
                color: theme.palette.primary.main,
                py: 0.5,
              }}
            >
              {t("testExecution.table.notes")}
            </Box>
            <Box
              sx={{
                ...responsiveColumnSx[8],
                fontWeight: "bold",
                fontSize: "1.08rem",
                color: theme.palette.primary.main,
                py: 0.5,
              }}
            >
              {t("testExecution.table.tags", "태그")}
            </Box>
            <Box
              sx={{
                ...responsiveColumnSx[9],
                fontWeight: "bold",
                fontSize: "1.08rem",
                color: theme.palette.primary.main,
                py: 0.5,
              }}
            >
              {t("testExecution.table.jiraId")}
            </Box>
            <Box
              sx={{
                ...responsiveColumnSx[10],
                gridColumn: "11 / 14",
                fontWeight: "bold",
                fontSize: "1.08rem",
                color: theme.palette.primary.main,
                py: 0.5,
              }}
            >
              {t("testExecution.table.actions")}
            </Box>
          </Box>
          {visibleData.length > 0 ? (
            <>
              {renderItems(visibleData)}
              {/* 감시 엘리먼트 */}
              <Box ref={sentinelRef} sx={{ height: 20, width: "100%" }} />
              {hasMore && (
                <Box sx={{ p: 2, textAlign: "center" }}>
                  <CircularProgress size={24} />
                </Box>
              )}
            </>
          ) : (
            <Box sx={{ p: 4, textAlign: "center" }}>
              <Typography variant="body2" color="text.secondary">
                {t("testExecution.table.noData")}
              </Typography>
            </Box>
          )}
        </Box>
      </Box>

      {/* 복사 성공 알림 */}
      <Snackbar
        open={copySuccess}
        autoHideDuration={2000}
        onClose={() => setCopySuccess(false)}
        anchorOrigin={{ vertical: "bottom", horizontal: "center" }}
      >
        <Alert
          onClose={() => setCopySuccess(false)}
          severity="success"
          sx={{ width: "100%" }}
        >
          {t(
            "testcase.notes.copy_message",
            "노트가 클립보드에 복사되었습니다.",
          )}
        </Alert>
      </Snackbar>
    </Paper>
  );
};

TestExecutionTable.propTypes = {
  visibleData: PropTypes.array.isRequired,
  resultsMap: PropTypes.instanceOf(Map),
  totalItems: PropTypes.number.isRequired,
  hasMore: PropTypes.bool.isRequired,
  loadMore: PropTypes.func.isRequired,
  handleOpenResultForm: PropTypes.func.isRequired,
  activeTestCaseId: PropTypes.oneOfType([PropTypes.string, PropTypes.number]),
  peek: PropTypes.bool,
  handleShowPrevResults: PropTypes.func.isRequired,
  handleAttachmentClick: PropTypes.func.isRequired,
  handleCopyLink: PropTypes.func,
  canEnterResults: PropTypes.bool,
  /** 결과를 기록할 수 있는 역할인지 (상태 조건과 별개) */
  canRecordResults: PropTypes.bool,
  selectedTestCases: PropTypes.instanceOf(Set),
  onSelectionChange: PropTypes.func,
  collapsedFolders: PropTypes.instanceOf(Set),
  folderResultCounts: PropTypes.instanceOf(Map),
  collapsedFolderCount: PropTypes.number,
  onToggleFolder: PropTypes.func,
  onExpandAllFolders: PropTypes.func,
  onCollapseAllFolders: PropTypes.func,
  treeControlsDisabled: PropTypes.bool,
};

export default TestExecutionTable;
