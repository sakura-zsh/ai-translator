import { describe, expect, it } from "vitest";
import {
  hasRichFormatting,
  parseInlineTokens,
  parseResultBlocks,
  stripMarkdownPreview,
} from "./markdown";
import { matchesShortcut } from "./shortcuts";
import {
  DICTIONARY_SCENE_ID,
  MODEL_AUTO,
  MODEL_VISION,
  displayModelLabel,
  likelyReasoningModel,
  truncateLabel,
} from "./types";

describe("types helpers", () => {
  it("formats sentinel model labels and truncates long ids", () => {
    expect(displayModelLabel(MODEL_AUTO)).toBe("自动选择");
    expect(displayModelLabel(MODEL_VISION)).toBe("跟随视觉模型");
    expect(displayModelLabel("gpt-4o-mini")).toBe("gpt-4o-mini");
    expect(truncateLabel("a".repeat(35), 30)).toBe(`${"a".repeat(29)}…`);
  });

  it("detects reasoning model names and dictionary scene constant", () => {
    expect(likelyReasoningModel("deepseek-reasoner")).toBe(true);
    expect(likelyReasoningModel("deepseek-r1")).toBe(true);
    expect(likelyReasoningModel("qvq-max")).toBe(true);
    expect(likelyReasoningModel("o3-mini")).toBe(true);
    expect(likelyReasoningModel("gpt-4o-mini")).toBe(false);
    expect(DICTIONARY_SCENE_ID).toBe("dictionary");
  });
});

describe("markdown and dictionary parser", () => {
  it("parses new markdown dictionary output cleanly", () => {
    const md = [
      "## chinese `/ˈtʃaɪniːz/`",
      "",
      "### 释义",
      "- **n.** 汉语；中文",
      "- **adj.** 中国的；汉语的",
      "",
      "### 例句",
      "- She speaks fluent Chinese.",
      "  她中文说得很流利。",
      "",
      "### 常用搭配",
      "- `Chinese food` — 中餐",
    ].join("\n");

    expect(hasRichFormatting(md)).toBe(true);
    const blocks = parseResultBlocks(md, true);
    expect(blocks[0]).toEqual({
      type: "heading",
      level: 2,
      text: "chinese",
      ipa: "/ˈtʃaɪniːz/",
    });
    expect(blocks[1]).toEqual({ type: "heading", level: 3, text: "释义" });
    expect(blocks[2]).toEqual({
      type: "list",
      ordered: false,
      items: [
        { pos: "n.", text: "汉语；中文", subLines: [] },
        { pos: "adj.", text: "中国的；汉语的", subLines: [] },
      ],
    });
    expect(blocks[3]).toEqual({ type: "heading", level: 3, text: "例句" });
    expect(blocks[4]).toEqual({
      type: "list",
      ordered: false,
      items: [
        {
          pos: undefined,
          text: "She speaks fluent Chinese.",
          subLines: ["她中文说得很流利。"],
        },
      ],
    });
    expect(blocks[6]).toEqual({
      type: "list",
      ordered: false,
      items: [{ pos: undefined, text: "`Chinese food` — 中餐", subLines: [] }],
    });

    const preview = stripMarkdownPreview(md);
    expect(preview).not.toContain("##");
    expect(preview).not.toContain("**");
    expect(preview).toContain("chinese /ˈtʃaɪniːz/");
  });

  it("parses legacy plain-text dictionary entries", () => {
    const legacy = [
      "/'tʃaɪni:z/",
      "n. (1) 汉语；中文",
      "(2) 中国人（复数）",
      "",
      "adj. (1) 中国的；汉语的",
      "",
      "例句:",
      "- She speaks fluent Chinese.",
      "  她中文说得很流利。",
      "",
      "常用搭配: Chinese food（中餐）",
    ].join("\n");

    const blocks = parseResultBlocks(legacy, true);
    expect(blocks[0]).toEqual({
      type: "heading",
      level: 2,
      text: "",
      ipa: "/'tʃaɪni:z/",
    });
    expect(blocks[1]).toEqual({
      type: "list",
      ordered: false,
      items: [
        { pos: "n.", text: "(1) 汉语；中文", subLines: ["(2) 中国人（复数）"] },
      ],
    });
    expect(blocks[2]).toEqual({
      type: "list",
      ordered: false,
      items: [{ pos: "adj.", text: "(1) 中国的；汉语的", subLines: [] }],
    });
    expect(blocks[3]).toEqual({ type: "heading", level: 3, text: "例句" });
    expect(blocks[5]).toEqual({ type: "heading", level: 3, text: "常用搭配" });
    expect(blocks[6]).toEqual({
      type: "paragraph",
      lines: ["Chinese food（中餐）"],
    });
  });

  it("handles plain single-word translations and fenced code blocks", () => {
    expect(hasRichFormatting("中文")).toBe(false);
    expect(parseResultBlocks("中文", false)).toEqual([
      { type: "paragraph", lines: ["中文"] },
    ]);

    const codeMd = "说明如下：\n```ts\nconst x = 1;\n```";
    expect(hasRichFormatting(codeMd)).toBe(true);
    expect(parseResultBlocks(codeMd, false)).toEqual([
      { type: "paragraph", lines: ["说明如下："] },
      { type: "code", lang: "ts", code: "const x = 1;" },
    ]);

    expect(parseInlineTokens("**粗体** 与 `code`", false)).toEqual([
      { type: "bold", value: "粗体" },
      { type: "text", value: " 与 " },
      { type: "code", value: "code" },
    ]);
  });
});

describe("matchesShortcut", () => {
  it("matches Ctrl+Return and Ctrl+Shift+S", () => {
    const enterEv = {
      key: "Enter",
      ctrlKey: true,
      shiftKey: false,
      altKey: false,
      metaKey: false,
    } as KeyboardEvent;
    expect(matchesShortcut(enterEv, "Ctrl+Return")).toBe(true);
    expect(matchesShortcut(enterEv, "Ctrl+Shift+S")).toBe(false);

    const shotEv = {
      key: "s",
      ctrlKey: true,
      shiftKey: true,
      altKey: false,
      metaKey: false,
    } as KeyboardEvent;
    expect(matchesShortcut(shotEv, "Ctrl+Shift+S")).toBe(true);
  });
});
