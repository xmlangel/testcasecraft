import React from "react";
import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, waitFor } from "@testing-library/react";

// 번역은 키를 그대로 돌려주지 않고 기본 문구를 돌려준다(화면에 보이는 문구와 같다).
vi.mock("./I18nContext", () => ({
  useTranslation: () => ({ t: (_key, fallback) => fallback }),
  useI18n: () => ({ changeLanguage: () => {} }),
}));
vi.mock("../utils/apiConstants.js", () => ({
  API_CONFIG: { BASE_URL: "http://test" },
  getDynamicApiUrl: async () => "http://test",
  resetRuntimeConfig: () => {},
}));

const { AuthProvider, useAuth } = await import("./AuthContext.jsx");

const errorBody = (errorCode, message, details = null) =>
  JSON.stringify({
    errorCode,
    message,
    timestamp: "2026-12-03T22:50:00",
    details,
  });

const respond = (status, body, contentType = "application/json") =>
  new Response(body, { status, headers: { "Content-Type": contentType } });

let auth;
const Probe = () => {
  auth = useAuth();
  return null;
};

const mount = async () => {
  render(
    <AuthProvider>
      <Probe />
    </AuthProvider>,
  );
  await waitFor(() => expect(auth.loadingUser).toBe(false));
};

describe("AuthContext 오류 문구 (로그인·가입·내 정보 변경)", () => {
  beforeEach(() => {
    localStorage.clear();
    global.fetch = vi.fn();
  });

  afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
  });

  it("로그인 실패는 JSON 본문의 message 만 띄운다", async () => {
    await mount();
    global.fetch.mockResolvedValueOnce(
      respond(401, errorBody("AUTHENTICATION_FAILED", "Invalid credentials")),
    );

    const err = await auth
      .login({ username: "u1", password: "x" })
      .catch((e) => e);

    expect(err.message).toBe("Invalid credentials");
    expect(err.message).not.toContain("timestamp");
    expect(err.statusCode).toBe(401);
  });

  it("로그인 실패 본문이 JSON 이 아니면 원문을 그대로 띄운다", async () => {
    await mount();
    global.fetch.mockResolvedValueOnce(
      respond(503, "Service Unavailable", "text/plain"),
    );

    const err = await auth
      .login({ username: "u1", password: "x" })
      .catch((e) => e);

    expect(err.message).toBe("Service Unavailable");
  });

  it("로그인 실패 본문이 비어 있으면 기본 문구를 띄운다", async () => {
    await mount();
    global.fetch.mockResolvedValueOnce(respond(401, ""));

    const err = await auth
      .login({ username: "u1", password: "x" })
      .catch((e) => e);

    expect(err.message).toBe("아이디 또는 비밀번호가 올바르지 않습니다.");
  });

  it("가입 아이디 중복은 아이디 칸이 겹쳤다고 알린다", async () => {
    await mount();
    global.fetch.mockResolvedValueOnce(
      respond(
        409,
        errorBody("USERNAME_ALREADY_EXISTS", "Username is already in use.", {
          field: "username",
        }),
      ),
    );

    const err = await auth
      .register({ username: "u1", password: "p", name: "n", email: "e@x" })
      .catch((e) => e);

    expect(err.message).toBe("이미 사용 중인 아이디입니다.");
    expect(err.field).toBe("username");
  });

  it("가입 이메일 중복은 이메일 칸이 겹쳤다고 알린다", async () => {
    await mount();
    global.fetch.mockResolvedValueOnce(
      respond(
        409,
        errorBody("EMAIL_ALREADY_EXISTS", "Email is already registered.", {
          field: "email",
        }),
      ),
    );

    const err = await auth
      .register({ username: "u1", password: "p", name: "n", email: "e@x" })
      .catch((e) => e);

    expect(err.message).toBe("이미 등록된 이메일입니다.");
    expect(err.field).toBe("email");
  });

  it("예약 사용자명은 서버 문구를 그대로 띄운다", async () => {
    await mount();
    global.fetch.mockResolvedValueOnce(
      respond(
        400,
        errorBody(
          "USERNAME_RESERVED",
          "This username is reserved and cannot be used.",
          { field: "username" },
        ),
      ),
    );

    const err = await auth
      .register({ username: "admin", password: "p", name: "n", email: "e@x" })
      .catch((e) => e);

    expect(err.message).toBe("This username is reserved and cannot be used.");
  });

  it("내 정보 변경 404 는 JSON 본문의 message 만 띄운다", async () => {
    localStorage.setItem("accessToken", "tok");
    global.fetch.mockImplementation(async (url, init = {}) => {
      if (
        String(url).endsWith("/api/auth/me") &&
        (init.method || "GET") === "GET"
      ) {
        return respond(200, JSON.stringify({ id: "1", username: "u1" }));
      }
      return respond(404, errorBody("USER_NOT_FOUND", "User not found"));
    });
    await mount();

    const err = await auth
      .updateUserProfile({ name: "n", email: "e@x", timezone: "Asia/Seoul" })
      .catch((e) => e);

    expect(err.message).toBe("User not found");
  });
});
