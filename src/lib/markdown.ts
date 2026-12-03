export interface ListItem {
  pos?: string;
  text: string;
  subLines: string[];
}

export type ResultBlock =
  | { type: "heading"; level: 1 | 2 | 3 | 4; text: string; ipa?: string }
  | { type: "code"; lang: string; code: string }
  | { type: "list"; ordered: boolean; items: ListItem[] }
  | { type: "blockquote"; lines: string[] }
  | { type: "divider" }
  | { type: "paragraph"; lines: string[] };

export type InlineToken =
  | { type: "text"; value: string }
  | { type: "bold"; value: string }
  | { type: "italic"; value: string }
  | { type: "code"; value: string }
  | { type: "ipa"; value: string };

const POS_PREFIX_RE =
  /^\*\*([a-zA-Z]{1,6}\.(?:\s*\/\s*[a-zA-Z]{1,6}\.)?)\*\*\s*(.+)$|^([a-zA-Z]{1,6}\.(?:\s*\/\s*[a-zA-Z]{1,6}\.)?)\s+(.+)$/;
const KNOWN_POS_RE =
  /^(?:n|v|vt|vi|adj|adv|prep|conj|pron|det|art|int|interj|aux|num|phr|abbr|pl|pref|suff)\.?$/i;
const LEGACY_SECTION_RE =
  /^(例句|常用搭配|常见搭配|用法说明|用法|释义|词义|同义词|反义词|Examples?|Collocations?|Usage(?:\s+notes?)?|Definitions?)\s*[:：]\s*(.*)$/i;
const STANDALONE_IPA_RE = /^`?(\/[^/\n]{1,80}\/)`?$/;
const HEADING_IPA_RE = /^(.*?)\s+`?(\/[^/\n]{1,80}\/)`?\s*$/;

function isKnownPos(candidate: string): boolean {
  const parts = candidate.split("/").map((p) => p.trim());
  return parts.length > 0 && parts.every((p) => KNOWN_POS_RE.test(p));
}

function extractPosFromText(raw: string): { pos?: string; text: string } {
  const m = raw.match(POS_PREFIX_RE);
  if (!m) return { text: raw };
  const pos = (m[1] ?? m[3] ?? "").trim();
  const rest = (m[2] ?? m[4] ?? "").trim();
  if (!pos || !rest || !isKnownPos(pos)) {
    return { text: raw };
  }
  return { pos, text: rest };
}

export function hasRichFormatting(text: string): boolean {
  const t = text.trim();
  if (!t) return false;
  return (
    /^#{1,4}\s+\S/m.test(t) ||
    /^(?:[-*+]|\d+\.)\s+\S/m.test(t) ||
    /\*\*[^*\n]+\*\*/.test(t) ||
    /`[^`\n]+`/.test(t) ||
    /```/.test(t) ||
    /^>\s+\S/m.test(t)
  );
}

export function stripMarkdownPreview(text: string): string {
  return text
    .replace(/```[^\n]*\n?/g, "")
    .replace(/^#{1,6}\s+/gm, "")
    .replace(/^>\s+/gm, "")
    .replace(/\*\*([^*\n]+)\*\*/g, "$1")
    .replace(/\*([^*\n]+)\*/g, "$1")
    .replace(/`([^`\n]+)`/g, "$1")
    .replace(/\n{2,}/g, " · ")
    .replace(/\s*\n\s*/g, " ")
    .trim();
}

export function parseInlineTokens(text: string, isDict: boolean): InlineToken[] {
  const tokens: InlineToken[] = [];
  const pattern = isDict
    ? /(`[^`\n]+`|\*\*[^*\n]+\*\*|\*[^*\n]+\*|(?<!\S)\/[^/\s\n][^/\n]{0,60}\/(?!\S))/g
    : /(`[^`\n]+`|\*\*[^*\n]+\*\*|\*[^*\n]+\*)/g;

  let lastIdx = 0;
  let match: RegExpExecArray | null;
  while ((match = pattern.exec(text)) !== null) {
    if (match.index > lastIdx) {
      tokens.push({ type: "text", value: text.slice(lastIdx, match.index) });
    }
    const raw = match[0];
    if (raw.startsWith("`") && raw.endsWith("`")) {
      const inner = raw.slice(1, -1);
      if (isDict && /^\/[^/\n]+\/$/.test(inner)) {
        tokens.push({ type: "ipa", value: inner });
      } else {
        tokens.push({ type: "code", value: inner });
      }
    } else if (raw.startsWith("**") && raw.endsWith("**")) {
      tokens.push({ type: "bold", value: raw.slice(2, -2) });
    } else if (raw.startsWith("*") && raw.endsWith("*")) {
      tokens.push({ type: "italic", value: raw.slice(1, -1) });
    } else if (isDict && raw.startsWith("/") && raw.endsWith("/")) {
      tokens.push({ type: "ipa", value: raw });
    } else {
      tokens.push({ type: "text", value: raw });
    }
    lastIdx = match.index + raw.length;
  }
  if (lastIdx < text.length) {
    tokens.push({ type: "text", value: text.slice(lastIdx) });
  }
  return tokens;
}

function isBlockStart(line: string, isDict: boolean): boolean {
  const trimmed = line.trim();
  if (!trimmed) return true;
  if (/^```/.test(trimmed)) return true;
  if (/^#{1,4}\s+/.test(trimmed)) return true;
  if (/^[-*_]{3,}$/.test(trimmed)) return true;
  if (/^>\s?/.test(trimmed)) return true;
  if (/^(?:[-*+]|\d+\.)\s+/.test(trimmed)) return true;
  if (isDict) {
    if (STANDALONE_IPA_RE.test(trimmed)) return true;
    if (LEGACY_SECTION_RE.test(trimmed)) return true;
    const { pos } = extractPosFromText(trimmed);
    if (pos) return true;
  }
  return false;
}

export function parseResultBlocks(text: string, isDict: boolean): ResultBlock[] {
  const lines = text.replace(/\r\n/g, "\n").split("\n");
  const blocks: ResultBlock[] = [];
  let i = 0;

  while (i < lines.length) {
    const rawLine = lines[i];
    const trimmed = rawLine.trim();

    if (!trimmed) {
      i++;
      continue;
    }

    // Fenced code block (tolerates unclosed fences during streaming)
    if (trimmed.startsWith("```")) {
      const lang = trimmed.slice(3).trim();
      const codeLines: string[] = [];
      i++;
      while (i < lines.length && !lines[i].trim().startsWith("```")) {
        codeLines.push(lines[i]);
        i++;
      }
      if (i < lines.length && lines[i].trim().startsWith("```")) {
        i++;
      }
      blocks.push({ type: "code", lang, code: codeLines.join("\n") });
      continue;
    }

    // Markdown headings (# to ####)
    const headingMatch = trimmed.match(/^(#{1,4})\s+(.*)$/);
    if (headingMatch) {
      const level = headingMatch[1].length as 1 | 2 | 3 | 4;
      const rawTitle = headingMatch[2].trim();
      if (isDict && level <= 2) {
        const ipaMatch = rawTitle.match(HEADING_IPA_RE);
        if (ipaMatch) {
          blocks.push({
            type: "heading",
            level,
            text: ipaMatch[1].trim(),
            ipa: ipaMatch[2].trim(),
          });
          i++;
          continue;
        }
      }
      blocks.push({ type: "heading", level, text: rawTitle });
      i++;
      continue;
    }

    // Horizontal divider
    if (/^(?:-{3,}|\*{3,}|_{3,})$/.test(trimmed)) {
      blocks.push({ type: "divider" });
      i++;
      continue;
    }

    // Legacy standalone IPA line in dictionary mode
    if (isDict) {
      const ipaOnly = trimmed.match(STANDALONE_IPA_RE);
      if (ipaOnly) {
        blocks.push({
          type: "heading",
          level: 2,
          text: "",
          ipa: ipaOnly[1],
        });
        i++;
        continue;
      }

      // Legacy section labels like "例句:" or "常用搭配: ..."
      const secMatch = trimmed.match(LEGACY_SECTION_RE);
      if (secMatch) {
        const label = secMatch[1].trim();
        const rest = secMatch[2].trim();
        blocks.push({ type: "heading", level: 3, text: label });
        if (rest) {
          blocks.push({ type: "paragraph", lines: [rest] });
        }
        i++;
        continue;
      }

      // Legacy POS line like "n. (1) 汉语；中文"
      const posCheck = extractPosFromText(trimmed);
      if (posCheck.pos) {
        const items: ListItem[] = [];
        while (i < lines.length) {
          const cur = lines[i].trim();
          if (!cur) break;
          const nextPos = extractPosFromText(cur);
          if (!nextPos.pos) break;
          const item: ListItem = {
            pos: nextPos.pos,
            text: nextPos.text,
            subLines: [],
          };
          i++;
          while (i < lines.length) {
            const subTrimmed = lines[i].trim();
            if (!subTrimmed) break;
            if (isBlockStart(lines[i], true)) break;
            item.subLines.push(subTrimmed);
            i++;
          }
          items.push(item);
        }
        blocks.push({ type: "list", ordered: false, items });
        continue;
      }
    }

    // Blockquote
    if (/^>\s?/.test(trimmed)) {
      const quoteLines: string[] = [];
      while (i < lines.length) {
        const cur = lines[i].trim();
        if (!cur || !/^>\s?/.test(cur)) break;
        quoteLines.push(cur.replace(/^>\s?/, ""));
        i++;
      }
      blocks.push({ type: "blockquote", lines: quoteLines });
      continue;
    }

    // Unordered or ordered list
    const ulMatch = rawLine.match(/^\s*[-*+]\s+(.+)$/);
    const olMatch = rawLine.match(/^\s*\d+\.\s+(.+)$/);
    if (ulMatch || olMatch) {
      const ordered = Boolean(olMatch);
      const items: ListItem[] = [];
      while (i < lines.length) {
        const curRaw = lines[i];
        const m = ordered
          ? curRaw.match(/^\s*\d+\.\s+(.+)$/)
          : curRaw.match(/^\s*[-*+]\s+(.+)$/);
        if (!m) break;
        const body = m[1].trim();
        const extracted = isDict ? extractPosFromText(body) : { text: body };
        const item: ListItem = {
          pos: extracted.pos,
          text: extracted.text,
          subLines: [],
        };
        i++;
        while (i < lines.length) {
          const nextRaw = lines[i];
          const nextTrimmed = nextRaw.trim();
          if (!nextTrimmed) break;
          const indented = /^\s{2,}|\t/.test(nextRaw);
          if (
            ordered
              ? /^\s*\d+\.\s+/.test(nextRaw)
              : /^\s*[-*+]\s+/.test(nextRaw)
          ) {
            break;
          }
          if (indented) {
            item.subLines.push(nextTrimmed);
            i++;
            continue;
          }
          if (isDict && !isBlockStart(nextRaw, true)) {
            item.subLines.push(nextTrimmed);
            i++;
            continue;
          }
          break;
        }
        items.push(item);
      }
      blocks.push({ type: "list", ordered, items });
      continue;
    }

    // Paragraph (preserve single line breaks inside paragraph)
    const paraLines: string[] = [];
    while (i < lines.length) {
      const curRaw = lines[i];
      if (!curRaw.trim()) break;
      if (paraLines.length > 0 && isBlockStart(curRaw, isDict)) break;
      paraLines.push(curRaw);
      i++;
    }
    if (paraLines.length > 0) {
      blocks.push({ type: "paragraph", lines: paraLines });
    }
  }

  return blocks;
}
