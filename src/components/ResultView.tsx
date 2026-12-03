import { Fragment, useMemo } from "react";
import {
  parseInlineTokens,
  parseResultBlocks,
  type InlineToken,
} from "../lib/markdown";

interface ResultViewProps {
  text: string;
  mode?: string;
  busy?: boolean;
  rawMode?: boolean;
  compact?: boolean;
  placeholder?: string;
}

function renderTokens(tokens: InlineToken[], compact: boolean) {
  return tokens.map((tok, idx) => {
    switch (tok.type) {
      case "bold":
        return (
          <strong key={idx} className="font-semibold text-[var(--md-sys-color-on-surface)]">
            {tok.value}
          </strong>
        );
      case "italic":
        return (
          <em key={idx} className="italic">
            {tok.value}
          </em>
        );
      case "code":
        return (
          <code
            key={idx}
            className={`rounded-md bg-[var(--md-sys-color-surface-container-highest)] px-1.5 py-0.5 font-mono-editor text-[var(--md-sys-color-on-surface)] ${
              compact ? "text-[12px]" : "text-[13px]"
            }`}
          >
            {tok.value}
          </code>
        );
      case "ipa":
        return (
          <span
            key={idx}
            className={`inline-block rounded-full bg-[var(--md-sys-color-secondary-container)]/75 px-2.5 py-0.5 font-mono-editor text-[var(--md-sys-color-on-secondary-container)] ${
              compact ? "text-[11px]" : "text-[12px]"
            }`}
          >
            {tok.value}
          </span>
        );
      default:
        return <Fragment key={idx}>{tok.value}</Fragment>;
    }
  });
}

export function ResultView({
  text,
  mode = "text",
  busy = false,
  rawMode = false,
  compact = false,
  placeholder = "译文将显示在此处…",
}: ResultViewProps) {
  const isDict = mode === "dict";
  const blocks = useMemo(
    () => (rawMode || !text ? [] : parseResultBlocks(text, isDict)),
    [rawMode, text, isDict],
  );

  if (!text) {
    return (
      <div
        className={`text-[var(--md-sys-color-outline)] ${
          compact ? "text-[13px] leading-relaxed" : "text-[15px] leading-[1.75]"
        }`}
      >
        {busy ? "正在生成译文…" : placeholder}
      </div>
    );
  }

  if (rawMode) {
    return (
      <pre
        className={`selectable m-0 whitespace-pre-wrap break-words font-mono-editor text-[var(--md-sys-color-on-surface)] ${
          compact ? "text-[13px] leading-relaxed" : "text-[14.5px] leading-[1.7]"
        }`}
      >
        {text}
      </pre>
    );
  }

  return (
    <div
      className={`selectable break-words text-[var(--md-sys-color-on-surface)] ${
        compact
          ? "space-y-2.5 text-[13px] leading-[1.65]"
          : "space-y-3 text-[15px] leading-[1.75]"
      }`}
    >
      {blocks.map((block, bIdx) => {
        switch (block.type) {
          case "heading": {
            if (block.level <= 2) {
              return (
                <div
                  key={bIdx}
                  className="flex flex-wrap items-baseline gap-2.5 border-b border-[var(--md-sys-color-outline-variant)]/45 pb-2"
                >
                  {block.text && (
                    <span
                      className={`font-semibold tracking-tight text-[var(--md-sys-color-on-surface)] ${
                        compact ? "text-[16px]" : "text-[19px]"
                      }`}
                    >
                      {renderTokens(parseInlineTokens(block.text, isDict), compact)}
                    </span>
                  )}
                  {block.ipa && (
                    <span
                      className={`rounded-full bg-[var(--md-sys-color-secondary-container)]/80 px-2.5 py-0.5 font-mono-editor text-[var(--md-sys-color-on-secondary-container)] ${
                        compact ? "text-[11px]" : "text-[12.5px]"
                      }`}
                    >
                      {block.ipa}
                    </span>
                  )}
                </div>
              );
            }
            return (
              <div
                key={bIdx}
                className={`border-b border-[var(--md-sys-color-outline-variant)]/35 pb-1 pt-1 font-semibold tracking-wide text-[var(--md-sys-color-primary)] ${
                  compact ? "text-[12px]" : "text-[13px]"
                }`}
              >
                {renderTokens(parseInlineTokens(block.text, isDict), compact)}
              </div>
            );
          }

          case "code":
            return (
              <div
                key={bIdx}
                className="overflow-x-auto rounded-2xl border border-[var(--md-sys-color-outline-variant)]/50 bg-[var(--md-sys-color-surface-container-highest)]/75 p-3"
              >
                {block.lang && (
                  <div className="mb-1.5 font-mono-editor text-[11px] text-[var(--md-sys-color-on-surface-variant)]">
                    {block.lang}
                  </div>
                )}
                <pre
                  className={`m-0 whitespace-pre font-mono-editor text-[var(--md-sys-color-on-surface)] ${
                    compact ? "text-[12px] leading-snug" : "text-[13px] leading-relaxed"
                  }`}
                >
                  {block.code}
                </pre>
              </div>
            );

          case "list":
            return block.ordered ? (
              <ol
                key={bIdx}
                className="m-0 list-decimal space-y-1.5 pl-5 marker:text-[var(--md-sys-color-primary)]"
              >
                {block.items.map((item, idx) => (
                  <li key={idx} className="pl-0.5">
                    <div className="flex flex-wrap items-baseline gap-2">
                      {item.pos && (
                        <span className="shrink-0 rounded-md bg-[var(--md-sys-color-primary-container)] px-1.5 py-0.5 font-mono-editor text-[11px] font-semibold text-[var(--md-sys-color-on-primary-container)]">
                          {item.pos}
                        </span>
                      )}
                      <span>
                        {renderTokens(parseInlineTokens(item.text, isDict), compact)}
                      </span>
                    </div>
                    {item.subLines.length > 0 && (
                      <div className="mt-0.5 space-y-0.5 text-[var(--md-sys-color-on-surface-variant)]">
                        {item.subLines.map((sub, sIdx) => (
                          <div key={sIdx}>
                            {renderTokens(parseInlineTokens(sub, isDict), compact)}
                          </div>
                        ))}
                      </div>
                    )}
                  </li>
                ))}
              </ol>
            ) : (
              <ul key={bIdx} className="m-0 list-none space-y-2 pl-0">
                {block.items.map((item, idx) => (
                  <li key={idx} className="flex items-start gap-2">
                    {item.pos ? (
                      <span className="mt-1 shrink-0 rounded-md bg-[var(--md-sys-color-primary-container)] px-1.5 py-0.5 font-mono-editor text-[11px] font-semibold text-[var(--md-sys-color-on-primary-container)]">
                        {item.pos}
                      </span>
                    ) : (
                      <span className="mt-[0.58em] h-1.5 w-1.5 shrink-0 rounded-full bg-[var(--md-sys-color-primary)]/80" />
                    )}
                    <div className="min-w-0 flex-1">
                      <div>
                        {renderTokens(parseInlineTokens(item.text, isDict), compact)}
                      </div>
                      {item.subLines.length > 0 && (
                        <div className="mt-0.5 space-y-0.5 text-[var(--md-sys-color-on-surface-variant)]">
                          {item.subLines.map((sub, sIdx) => (
                            <div key={sIdx}>
                              {renderTokens(parseInlineTokens(sub, isDict), compact)}
                            </div>
                          ))}
                        </div>
                      )}
                    </div>
                  </li>
                ))}
              </ul>
            );

          case "blockquote":
            return (
              <blockquote
                key={bIdx}
                className="m-0 rounded-r-xl border-l-[3px] border-[var(--md-sys-color-primary)] bg-[var(--md-sys-color-surface-container)] px-3.5 py-2 text-[var(--md-sys-color-on-surface-variant)]"
              >
                {block.lines.map((line, lIdx) => (
                  <div key={lIdx}>
                    {renderTokens(parseInlineTokens(line, isDict), compact)}
                  </div>
                ))}
              </blockquote>
            );

          case "divider":
            return (
              <hr
                key={bIdx}
                className="my-2 border-0 border-t border-[var(--md-sys-color-outline-variant)]/50"
              />
            );

          case "paragraph":
            return (
              <p key={bIdx} className="m-0">
                {block.lines.map((line, lIdx) => (
                  <Fragment key={lIdx}>
                    {lIdx > 0 && <br />}
                    {renderTokens(parseInlineTokens(line, isDict), compact)}
                  </Fragment>
                ))}
              </p>
            );
        }
      })}
    </div>
  );
}
