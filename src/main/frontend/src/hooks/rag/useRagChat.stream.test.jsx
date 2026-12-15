import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { renderHook, act } from "@testing-library/react";

vi.mock("../../context/AuthContext", () => ({
  useAuth: () => ({ api: vi.fn(), ensureValidToken: async () => "token" }),
}));

import { useRagChat } from "./useRagChat.js";

const ActionTypes = {
  CLEAR_ERROR: "CLEAR_ERROR",
  SET_LOADING: "SET_LOADING",
  SET_ERROR: "SET_ERROR",
};

/** 조각을 차례로 내보내고, breakAtEnd 면 정상 종료 대신 연결을 끊는다. */
const streamResponse = (parts, { breakAtEnd = false } = {}) => {
  const queue = parts.map((part) =>
    typeof part === "string" ? new TextEncoder().encode(part) : part,
  );
  return {
    ok: true,
    body: {
      getReader: () => ({
        read: async () => {
          if (queue.length > 0) return { done: false, value: queue.shift() };
          if (breakAtEnd) throw new TypeError("network error");
          return { done: true, value: undefined };
        },
        cancel: async () => {},
      }),
    },
  };
};

const runStream = async (response) => {
  fetch.mockResolvedValue(response);
  const handlers = {
    onChunk: vi.fn(),
    onComplete: vi.fn(),
    onError: vi.fn(),
    onContext: vi.fn(),
  };
  const { result } = renderHook(() =>
    useRagChat(
      { selectedThreadId: null, persistConversation: false },
      vi.fn(),
      ActionTypes,
      () => {},
      { current: new Map() },
    ),
  );
  let thrown = null;
  await act(async () => {
    try {
      await result.current.chatStream(
        "p1",
        "질문",
        handlers.onChunk,
        handlers.onComplete,
        handlers.onError,
        { onContext: handlers.onContext },
      );
    } catch (error) {
      thrown = error;
    }
  });
  const text = handlers.onChunk.mock.calls.map(([chunk]) => chunk).join("");
  return { ...handlers, text, thrown };
};

describe("useRagChat.chatStream", () => {
  beforeEach(() => {
    vi.stubGlobal("fetch", vi.fn());
    vi.spyOn(console, "error").mockImplementation(() => {});
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("서버가 평문으로 보낸 조각을 공백과 줄바꿈까지 그대로 잇는다", async () => {
    const { text, onContext, onComplete, onError } = await runStream(
      streamResponse([
        'event:context\ndata:[{"id":"d1"}]\n\n',
        "event:chunk\ndata:모두\n\nevent:chunk\ndata: 5\n\n",
        "event:chunk\ndata:건\ndata:\ndata:- 끝\n\n",
        "event:done\ndata:\n\n",
      ]),
    );
    expect(text).toBe("모두 5건\n\n- 끝");
    expect(onContext).toHaveBeenCalledWith([{ id: "d1" }]);
    expect(onComplete).toHaveBeenCalledTimes(1);
    expect(onError).not.toHaveBeenCalled();
  });

  it("한글 글자와 이벤트가 네트워크 조각 중간에서 잘려도 잇는다", async () => {
    const bytes = new TextEncoder().encode(
      "event:chunk\ndata:안녕\n\nevent:done\ndata:\n\n",
    );
    const { text } = await runStream(
      streamResponse([
        bytes.slice(0, 19),
        bytes.slice(19, 25),
        bytes.slice(25),
      ]),
    );
    expect(text).toBe("안녕");
  });

  it("done 을 받은 뒤 연결이 끊겨도 실패로 처리하지 않는다", async () => {
    const { text, thrown, onComplete, onError } = await runStream(
      streamResponse(["event:chunk\ndata:답\n\nevent:done\ndata:\n\n"], {
        breakAtEnd: true,
      }),
    );
    expect(text).toBe("답");
    expect(thrown).toBeNull();
    expect(onComplete).toHaveBeenCalledTimes(1);
    expect(onError).not.toHaveBeenCalled();
  });

  it("done 없이 끊기면 실패로 알린다", async () => {
    const { thrown, onComplete, onError } = await runStream(
      streamResponse(["event:chunk\ndata:답\n\n"], { breakAtEnd: true }),
    );
    expect(thrown).toBeInstanceOf(TypeError);
    expect(onComplete).not.toHaveBeenCalled();
    expect(onError).toHaveBeenCalledTimes(1);
  });

  it("서버가 보낸 실패 사유를 한 번만 알리고 다시 묻게 하지 않는다", async () => {
    const { thrown, onComplete, onError } = await runStream(
      streamResponse(["event:error\ndata:LLM 연결 실패\n\n"], {
        breakAtEnd: true,
      }),
    );
    expect(thrown).toBeNull();
    expect(onComplete).not.toHaveBeenCalled();
    expect(onError).toHaveBeenCalledTimes(1);
    expect(onError.mock.calls[0][0].errorMessage).toBe("LLM 연결 실패");
  });
});
