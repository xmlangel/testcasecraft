// src/components/common/RefreshIconButton.jsx
//
// ICT-516: 새로고침 버튼이 화면마다 칩·외곽선 버튼·아이콘 네 가지 모양이었다.
// 아이콘 버튼 한 가지로 맞추고, 이름은 툴팁과 aria-label 로 준다.

import React from "react";
import PropTypes from "prop-types";
import { IconButton, Tooltip } from "@mui/material";
import { Refresh as RefreshIcon } from "@mui/icons-material";

// 번역은 부르는 쪽이 label 로 넘긴다. 화면마다 번역 훅(useI18n·useTranslation)이 달라
// 여기서 훅을 부르면 한쪽만 모의한 단위 시험이 깨진다.
const RefreshIconButton = ({ onClick, disabled, label, ...rest }) => {
  const text = label || "새로고침";
  return (
    <Tooltip title={text}>
      {/* 비활성 버튼에도 툴팁이 뜨도록 span 으로 감싼다 */}
      <span>
        <IconButton
          size="small"
          onClick={onClick}
          disabled={disabled}
          aria-label={text}
          {...rest}
        >
          <RefreshIcon fontSize="small" />
        </IconButton>
      </span>
    </Tooltip>
  );
};

RefreshIconButton.propTypes = {
  onClick: PropTypes.func,
  disabled: PropTypes.bool,
  label: PropTypes.node,
};

export default RefreshIconButton;
