import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";

vi.mock("../utils/apiConstants", () => ({
  getDynamicApiUrl: async () => "http://test",
}));

const { default: junitVersionService } =
  await import("./junitVersionService.js");

const respond = (status, body) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });

describe("junitVersionService 오류 문구", () => {
  beforeEach(() => {
    global.fetch = vi.fn();
    vi.spyOn(console, "error").mockImplementation(() => {});
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("오류 본문이 ErrorResponse 형식이면 message 를 띄운다", async () => {
    global.fetch.mockResolvedValueOnce(
      respond(500, {
        errorCode: "INTERNAL_ERROR",
        message: "서버 오류입니다. traceId=abc",
        timestamp: "2026-12-03T23:00:00",
      }),
    );

    await expect(
      junitVersionService.createVersion("t1", "/a.xml", "d"),
    ).rejects.toThrow("서버 오류입니다. traceId=abc");
  });

  it("예전 형식의 error 키도 그대로 읽는다", async () => {
    global.fetch.mockResolvedValueOnce(
      respond(200, { success: false, error: "Failed to restore version: x" }),
    );

    await expect(
      junitVersionService.restoreVersion("t1", 1, "/a.xml"),
    ).rejects.toThrow("Failed to restore version: x");
  });
});
