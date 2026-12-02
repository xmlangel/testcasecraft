// src/components/common/PageHeader.jsx
//
// ICT-516: 화면 머리줄을 한 모양으로 맞춘다. 왼쪽은 아이콘 + 제목(+ 제목 옆 부속물),
// 오른쪽은 그 화면의 주요 동작 버튼이다. 화면마다 제목 아래 설명문·칩 버튼·청록 띠 등
// 서로 다른 머리줄을 쓰고 있어 같은 제품처럼 보이지 않았다.
// 제목은 왼쪽 메뉴 이름과 같은 번역 키를 써서, 메뉴와 본문 제목이 어긋나지 않게 한다.

import React from "react";
import PropTypes from "prop-types";
import { Box } from "@mui/material";
import PageTitle from "./PageTitle.jsx";

const PageHeader = ({ icon, title, meta, actions, sx, ...rest }) => (
  <Box
    data-testid="page-header"
    sx={{
      display: "flex",
      alignItems: "center",
      justifyContent: "space-between",
      flexWrap: "wrap",
      gap: 1,
      mb: 3,
      ...sx,
    }}
    {...rest}
  >
    <PageTitle icon={icon} title={title} sx={{ mb: 0 }}>
      {meta}
    </PageTitle>
    {actions && (
      <Box
        data-testid="page-header-actions"
        sx={{ display: "flex", alignItems: "center", gap: 1, flexWrap: "wrap" }}
      >
        {actions}
      </Box>
    )}
  </Box>
);

PageHeader.propTypes = {
  icon: PropTypes.elementType,
  title: PropTypes.node.isRequired,
  meta: PropTypes.node,
  actions: PropTypes.node,
  sx: PropTypes.object,
};

export default PageHeader;
