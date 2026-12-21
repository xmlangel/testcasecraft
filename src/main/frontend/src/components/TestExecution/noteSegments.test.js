import { describe, it, expect } from "vitest";
import { splitNoteSegments, notesTextOnly } from "./noteSegments.js";

describe("splitNoteSegments", () => {
  it("returns empty array for empty notes", () => {
    expect(splitNoteSegments("")).toEqual([]);
    expect(splitNoteSegments(null)).toEqual([]);
  });

  it("keeps plain text as a single text segment", () => {
    expect(splitNoteSegments("로그인 실패")).toEqual([
      { type: "text", value: "로그인 실패" },
    ]);
  });

  it("replaces markdown image with an image segment carrying alt text", () => {
    expect(
      splitNoteSegments("before ![2026-12-16 09 15](/api/test/a.png) after"),
    ).toEqual([
      { type: "text", value: "before " },
      { type: "image", value: "2026-12-16 09 15" },
      { type: "text", value: " after" },
    ]);
  });

  it("replaces html img tag with an image segment", () => {
    expect(
      splitNoteSegments('<img src="/api/test/a.png" alt="shot" width="300">'),
    ).toEqual([{ type: "image", value: "shot" }]);
  });

  it("handles several images in a row", () => {
    const segments = splitNoteSegments(
      '![image](/api/a.png)<img src="/api/b.png">',
    );
    expect(segments.map((s) => s.type)).toEqual(["image", "image"]);
  });

  it("leaves normal markdown links as text", () => {
    expect(splitNoteSegments("[doc](https://x.y)")).toEqual([
      { type: "text", value: "[doc](https://x.y)" },
    ]);
  });
});

describe("notesTextOnly", () => {
  it("drops images and keeps only the text", () => {
    expect(
      notesTextOnly(
        '![2026-12-16 09 27](/api/a.png)\n로그인 버튼을 누르면 <img src="/api/b.png"> 오류 창이 뜬다',
      ),
    ).toBe("로그인 버튼을 누르면 오류 창이 뜬다");
  });

  it("returns empty string when notes hold only images", () => {
    expect(notesTextOnly("![image](/api/a.png)\n\n<img src='/b.png'>")).toBe(
      "",
    );
  });

  it("keeps line breaks between text paragraphs", () => {
    expect(notesTextOnly("첫 줄\n![x](/a.png)\n\n\n둘째 줄")).toBe(
      "첫 줄\n\n둘째 줄",
    );
  });
});
