import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import MyProjectSearch from "./MyProjectSearch.jsx";
import apiService from "../../services/apiService.js";

// ICT-530: 여러 프로젝트 검색 화면.
// 쪽을 넘길 때는 마지막으로 검색한 조건을 써야 하고, 구성원 필터를 바꾸면
// 보이지 않게 된 프로젝트 선택과 이전 결과가 남지 않아야 한다.

vi.mock("../../context/I18nContext", () => ({
  useI18n: () => ({
    t: (key, def, params) => {
      const text = typeof def === "string" ? def : key;
      const values = typeof def === "object" && def ? def : params || {};
      return text.replace(/\{(\w+)\}/g, (m, k) => values[k] ?? m);
    },
  }),
}));
vi.mock("react-router-dom", () => ({ useNavigate: () => vi.fn() }));
vi.mock("../../services/apiService.js", () => ({
  default: { post: vi.fn() },
}));

const PROJECTS = [
  { id: "p1", code: "MOBILE", name: "모바일" },
  { id: "p2", code: "WEB", name: "웹" },
];

const response = (hasMore) => ({
  ok: true,
  json: async () => ({
    total: 30,
    byProject: [
      {
        projectId: "p1",
        projectCode: "MOBILE",
        projectName: "모바일",
        count: 30,
      },
    ],
    items: [
      {
        id: "c1",
        projectId: "p1",
        projectName: "모바일",
        displayId: "MOBILE-1",
        name: "로그인",
        createdBy: "alice",
        createdAt: "2026-12-14T23:30:00",
        createdDate: "2026-12-14",
      },
    ],
    page: 0,
    size: 20,
    hasMore,
  }),
});

const keyword = () => screen.getByTestId("my-projects-search-keyword");

describe("MyProjectSearch", () => {
  beforeEach(() => {
    apiService.post.mockReset();
  });

  it("다음 쪽은 입력 중인 값이 아니라 마지막으로 검색한 조건으로 읽는다", async () => {
    apiService.post.mockResolvedValue(response(true));
    render(
      <MyProjectSearch
        projects={PROJECTS}
        memberOnly={false}
        onNavigate={vi.fn()}
      />,
    );

    fireEvent.change(keyword(), { target: { value: "로그인" } });
    fireEvent.click(screen.getByTestId("my-projects-search-submit"));
    await screen.findByTestId("my-projects-search-result");

    fireEvent.change(keyword(), { target: { value: "결제" } });
    fireEvent.click(screen.getByText("다음"));

    await waitFor(() => expect(apiService.post).toHaveBeenCalledTimes(2));
    const second = apiService.post.mock.calls[1][1];
    expect(second.keyword).toBe("로그인");
    expect(second.page).toBe(1);
  });

  it("작성일은 서버가 준 KST 날짜를 그대로 보인다", async () => {
    apiService.post.mockResolvedValue(response(false));
    render(<MyProjectSearch projects={PROJECTS} memberOnly={false} />);

    fireEvent.click(screen.getByTestId("my-projects-search-submit"));

    expect(await screen.findByText("2026-12-14")).toBeTruthy();
  });

  it("구성원 필터를 바꾸면 이전 결과를 지운다", async () => {
    apiService.post.mockResolvedValue(response(false));
    const { rerender } = render(
      <MyProjectSearch projects={PROJECTS} memberOnly={false} />,
    );
    fireEvent.click(screen.getByTestId("my-projects-search-submit"));
    await screen.findByTestId("my-projects-search-result");

    rerender(<MyProjectSearch projects={[PROJECTS[0]]} memberOnly={true} />);

    await waitFor(() =>
      expect(screen.queryByTestId("my-projects-search-result")).toBeNull(),
    );
  });
});
