import { describe, it, expect, vi } from "vitest";
import { useRef, useState } from "react";
import { renderHook, act, waitFor } from "@testing-library/react";
import { useChatSender } from "./useChatSender.js";
import { useStreamingChat } from "./useStreamingChat.js";

let nextId = 0;

/** 채팅 화면과 같은 방식으로 두 훅을 묶는다. */
const useHarness = ({ chat, chatStream, handleChatResult }) => {
  const [messages, setMessages] = useState([]);
  const shouldAutoScrollRef = useRef(false);
  const streaming = useStreamingChat({
    setMessages,
    scrollToBottom: () => {},
    shouldAutoScrollRef,
  });
  const sender = useChatSender({
    ...streaming,
    projectId: "p1",
    chat,
    chatStream,
    createMessageId: () => `m${++nextId}`,
    ensureUniqueMessageIds: (list) => list,
    setMessages,
    setIsLoading: () => {},
    scrollToBottom: () => {},
    shouldAutoScrollRef,
    handleChatResult,
    listDocuments: vi.fn(),
  });
  return { messages, streaming, sender };
};

const brokenStream = async (_p, _m, _chunk, _complete, onError) => {
  const error = new TypeError("network error");
  onError(error);
  throw error;
};

const sendWithFallback = async (result) => {
  let handled;
  await act(async () => {
    try {
      await result.current.sender.handleStreamingChat("질문", {});
    } catch (error) {
      handled = await result.current.sender.handleFallback(
        error,
        "질문",
        {},
        result.current.streaming.streamingMessageIdRef.current,
      );
    }
  });
  return handled;
};

describe("스트리밍이 끊겨 일반 호출로 다시 물을 때", () => {
  it("오류 말풍선을 남기지 않고 답변 하나만 보인다", async () => {
    const handleChatResult = vi.fn();
    const { result } = renderHook(() =>
      useHarness({
        chat: async () => ({ answer: "5건입니다.", documents: [] }),
        chatStream: brokenStream,
        handleChatResult,
      }),
    );

    expect(await sendWithFallback(result)).toBe(true);

    await waitFor(() =>
      expect(result.current.messages[0]).toMatchObject({
        content: "5건입니다.",
        isStreaming: false,
        isError: false,
      }),
    );
    expect(result.current.messages).toHaveLength(1);
    // 이 함수는 답변 말풍선을 새로 붙이므로 부르면 같은 답이 두 번 보인다.
    expect(handleChatResult).not.toHaveBeenCalled();
  });

  it("다시 물은 것도 실패하면 말풍선에 실패를 남긴다", async () => {
    const { result } = renderHook(() =>
      useHarness({
        chat: async () => {
          throw new Error("down");
        },
        chatStream: brokenStream,
        handleChatResult: vi.fn(),
      }),
    );

    expect(await sendWithFallback(result)).toBe(false);

    await waitFor(() =>
      expect(result.current.messages[0]).toMatchObject({
        isStreaming: false,
        isError: true,
      }),
    );
    expect(result.current.messages).toHaveLength(1);
  });
});
