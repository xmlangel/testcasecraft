// src/components/RAG/RAGDocumentManager.jsx
import PageHeader from "../common/PageHeader.jsx";
import DescriptionIcon from "@mui/icons-material/Description";
import React, { useCallback, useState } from "react";
import PropTypes from "prop-types";
import {
  Box,
  Grid,
  Alert,
  Dialog,
  DialogTitle,
  DialogContent,
  IconButton,
} from "@mui/material";
import CloseIcon from "@mui/icons-material/Close";
import DocumentList from "./DocumentList.jsx";
import SimilarTestCases from "./SimilarTestCases.jsx";
import RAGChatInterface from "./RAGChatInterface.jsx";
import DocumentChunks from "./DocumentChunks.jsx"; // 청크 다이얼로그 임포트
import DocumentAnalysis from "./DocumentAnalysis.jsx"; // LLM 분석 컴포넌트
import RagStateBanner from "./RagStateBanner.jsx";
import { useRAG } from "../../context/RAGContext.jsx"; // RAG_DISABLED_MESSAGE 제거
import { useI18n } from "../../context/I18nContext.jsx";
import {
  PAGE_CONTAINER_SX,
  GRID_SETTINGS,
  RESPONSIVE_SETTINGS,
} from "../../styles/layoutConstants";

function RAGDocumentManagerContent({ projectId, onAddTestCase }) {
  const { t } = useI18n();
  const { getDocument, isRagEnabled, ragStatus } = useRAG();

  // 청크 다이얼로그 상태 관리
  const [chunksModalState, setChunksModalState] = useState({
    open: false,
    document: null,
    highlightChunkId: null,
    relatedChunkIndices: null, // AI가 참조한 관련 청크 인덱스 목록
  });

  // LLM 분석 다이얼로그 상태 관리
  const [llmAnalysisModalState, setLlmAnalysisModalState] = useState({
    open: false,
    document: null,
  });

  const handleAddTestCase = useCallback(
    (testCaseData) => {
      if (onAddTestCase) {
        onAddTestCase(testCaseData);
      }
    },
    [onAddTestCase],
  );

  // 채팅창에서 문서 클릭 시 (청크 인덱스와 함께 호출됨)
  const handleDocumentClick = useCallback(async (ragDocument) => {
    // documentId 결정: ragDocument.documentId 또는 ragDocument.id 사용
    const documentId = ragDocument?.documentId || ragDocument?.id;

    if (
      !ragDocument ||
      !documentId ||
      ragDocument.fileName?.startsWith("testcase_")
    ) {
      return;
    }

    const modalState = {
      open: true,
      document: {
        ...ragDocument,
        id: documentId, // 명시적으로 id 설정
      },
      highlightChunkId: ragDocument.chunkId,
      relatedChunkIndices: ragDocument.relatedChunkIndices || null, // 관련 청크 인덱스 목록 전달
    };

    setChunksModalState(modalState);
  }, []);

  // 문서 목록에서 '청크 보기' 버튼 클릭 시
  const handleViewChunks = useCallback((document) => {
    setChunksModalState({
      open: true,
      document,
      highlightChunkId: null, // 특정 청크 하이라이트 없음
      relatedChunkIndices: null, // 전체 청크 보기
    });
  }, []);

  const handleCloseChunksDialog = useCallback(() => {
    setChunksModalState({
      open: false,
      document: null,
      highlightChunkId: null,
    });
  }, []);

  // LLM 분석 다이얼로그 열기
  const handleLlmAnalysis = useCallback(
    async (documentOrId) => {
      // documentOrId가 문자열(UUID)이면 문서를 조회, 객체면 그대로 사용
      let document = documentOrId;

      if (typeof documentOrId === "string") {
        try {
          document = await getDocument(documentOrId);
        } catch (error) {
          console.error("문서 조회 실패:", error);
          return;
        }
      }

      setLlmAnalysisModalState({
        open: true,
        document,
      });
    },
    [getDocument],
  );

  // LLM 분석 다이얼로그 닫기
  const handleCloseLlmAnalysis = useCallback(() => {
    setLlmAnalysisModalState({ open: false, document: null });
  }, []);

  if (!projectId) {
    return (
      <Box sx={PAGE_CONTAINER_SX.main}>
        <Alert severity="warning">
          {t("rag.manager.noProject", "프로젝트를 먼저 선택해주세요.")}
        </Alert>
      </Box>
    );
  }

  // 꺼져 있을 때는 화면을 대체한다. 목록·채팅을 그려 봐야 모든 요청이 거부되므로
  // 무엇이 막혔고 어떻게 푸는지만 보여 주는 편이 낫다.
  if (!isRagEnabled) {
    return (
      <Box sx={PAGE_CONTAINER_SX.main}>
        <RagStateBanner status={ragStatus} />
      </Box>
    );
  }

  return (
    <Box sx={PAGE_CONTAINER_SX.main}>
      {/* ICT-516: 다른 화면과 같은 머리줄. 제목은 왼쪽 메뉴 이름과 같다 */}
      <PageHeader
        icon={DescriptionIcon}
        title={t("projectHeader.tabs.ragDocuments", "RAG 문서")}
      />
      <Grid {...GRID_SETTINGS.mainContent}>
        {/* 설정으로 막힌 상태면 무엇이 되고 무엇이 안 되는지 먼저 알린다.
            전부 되는 상태에서는 아무것도 그리지 않는다. */}
        <Grid {...RESPONSIVE_SETTINGS.fullWidth}>
          <RagStateBanner status={ragStatus} />
        </Grid>

        {/* AI Q&A Chat Section */}
        <Grid {...RESPONSIVE_SETTINGS.fullWidth}>
          <RAGChatInterface
            projectId={projectId}
            onDocumentClick={handleDocumentClick}
          />
        </Grid>

        {/* Document List (LLM 분석 상태 및 작업 상세 정보 통합) */}
        <Grid {...RESPONSIVE_SETTINGS.fullWidth} id="document-list-section">
          <DocumentList
            projectId={projectId}
            onViewChunks={handleViewChunks}
            onLlmAnalysis={handleLlmAnalysis}
          />
        </Grid>

        {/* Similar Test Cases Search Section - 유사 검색 (비활성화)
        <Grid {...RESPONSIVE_SETTINGS.fullWidth}>
          <SimilarTestCases
            projectId={projectId}
            onAddTestCase={handleAddTestCase}
          />
        </Grid>
        */}
      </Grid>

      {/* 청크 보기 다이얼로그 렌더링 */}
      {chunksModalState.document && (
        <DocumentChunks
          open={chunksModalState.open}
          onClose={handleCloseChunksDialog}
          documentId={chunksModalState.document.id}
          documentName={chunksModalState.document.fileName}
          highlightChunkId={chunksModalState.highlightChunkId}
          relatedChunkIndices={chunksModalState.relatedChunkIndices}
        />
      )}

      {/* LLM 분석 다이얼로그 렌더링 */}
      {llmAnalysisModalState.document && (
        <Dialog
          open={llmAnalysisModalState.open}
          onClose={handleCloseLlmAnalysis}
          maxWidth="lg"
          fullWidth
        >
          <DialogTitle
            sx={{
              display: "flex",
              justifyContent: "space-between",
              alignItems: "center",
            }}
          >
            {t("rag.llmAnalysis.title", "LLM 청크 분석")} -{" "}
            {llmAnalysisModalState.document.fileName}
            <IconButton onClick={handleCloseLlmAnalysis} size="small">
              <CloseIcon />
            </IconButton>
          </DialogTitle>
          <DialogContent dividers>
            <DocumentAnalysis document={llmAnalysisModalState.document} />
          </DialogContent>
        </Dialog>
      )}
    </Box>
  );
}

RAGDocumentManagerContent.propTypes = {
  projectId: PropTypes.string.isRequired,
  onAddTestCase: PropTypes.func,
};

function RAGDocumentManager(props) {
  return <RAGDocumentManagerContent {...props} />;
}

RAGDocumentManager.propTypes = {
  projectId: PropTypes.string.isRequired,
  onAddTestCase: PropTypes.func,
};

export default RAGDocumentManager;
