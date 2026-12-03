// src/utils/authError.js
/**
 * 인증 API(로그인·가입·내 정보 변경)의 실패 본문에서 화면에 띄울 문구를 고른다.
 *
 * 서버는 오류를 `{errorCode, message, timestamp, details}` 형식의 JSON 으로 보낸다.
 * 본문을 그대로 띄우면 timestamp·details 가 섞인 JSON 이 사용자에게 보이므로
 * message 만 꺼낸다. JSON 이 아니면(평문·프록시 오류 페이지 등) 원문을 그대로 쓴다.
 */

/**
 * 실패 본문 원문을 해석한다.
 *
 * @param {string} raw 응답 본문 원문
 * @returns {{message: string|null, errorCode: string|null, field: string|null}}
 */
export function parseAuthFailure(raw) {
  const text = typeof raw === "string" ? raw.trim() : "";
  if (!text) return { message: null, errorCode: null, field: null };

  let parsed;
  try {
    parsed = JSON.parse(text);
  } catch {
    return { message: text, errorCode: null, field: null };
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    return { message: text, errorCode: null, field: null };
  }

  const message = parsed.message || parsed.errorMessage || parsed.error || null;
  return {
    message: typeof message === "string" ? message : null,
    errorCode: parsed.errorCode || null,
    field: parsed.details?.field || null,
  };
}

/**
 * 실패 응답으로 에러를 만든다. 문구가 없으면 fallbackMessage 를 쓴다.
 *
 * @param {Response} response fetch 응답
 * @param {string} fallbackMessage 본문에서 문구를 얻지 못했을 때 쓸 문구
 * @returns {Promise<Error>} errorCode·field·statusCode 가 붙은 에러
 */
export async function buildAuthError(response, fallbackMessage) {
  let raw = "";
  try {
    raw = await response.text();
  } catch {
    // 본문을 읽지 못해도 상태 코드와 기본 문구는 남긴다.
  }
  const { message, errorCode, field } = parseAuthFailure(raw);
  const error = new Error(message || fallbackMessage);
  error.statusCode = response.status;
  error.errorCode = errorCode;
  error.field = field;
  return error;
}
