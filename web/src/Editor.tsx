import { defaultKeymap, history, historyKeymap } from "@codemirror/commands";
import { HighlightStyle, StreamLanguage, syntaxHighlighting } from "@codemirror/language";
import { linter, lintGutter, type Diagnostic as CmDiagnostic } from "@codemirror/lint";
import { EditorState } from "@codemirror/state";
import { EditorView, keymap, placeholder } from "@codemirror/view";
import { tags } from "@lezer/highlight";
import { useEffect, useRef } from "react";
import { checkQuery, type Diagnostic } from "./api";
import { offsetOf } from "./format";

// Highlighting only: the grammar lives in core (ANTLR). Words here are the lexer's keywords.
const KEYWORDS = new Set(
  ("series maps pov any winner loser stronger weaker picker map veto where measure count avg group by control " +
    "strength or and not in contains between true false").split(" "),
);

const cs2ql = StreamLanguage.define({
  name: "cs2ql",
  token(stream) {
    if (stream.eatSpace()) return null;
    if (stream.match("#")) {
      stream.skipToEnd();
      return "comment";
    }
    if (stream.match(/^"(?:[^"\\]|\\.)*"?/)) return "string";
    if (stream.match(/^\d{4}-\d{2}-\d{2}/) || stream.match(/^\d+(?:-\d+)?/)) return "number";
    if (stream.match(/^[A-Za-z_][\w]*/)) {
      return KEYWORDS.has(stream.current().toLowerCase()) ? "keyword" : "variableName";
    }
    stream.next();
    return "operator";
  },
});

const highlight = HighlightStyle.define([
  { tag: tags.keyword, color: "var(--kw)", fontWeight: "600" },
  { tag: tags.string, color: "var(--str)" },
  { tag: tags.number, color: "var(--num)" },
  { tag: tags.comment, color: "var(--muted)", fontStyle: "italic" },
  { tag: tags.operator, color: "var(--muted)" },
]);

/** Maps compiler diagnostics (1-based line and column, end exclusive) to editor ranges. */
export function toEditor(text: string, list: Diagnostic[], severity: "error" | "warning"): CmDiagnostic[] {
  return list.map((d) => {
    const from = d.line == null ? 0 : offsetOf(text, d.line, d.column ?? 1);
    let to = d.end_line != null && d.end_column != null ? offsetOf(text, d.end_line, d.end_column) : from + 1;
    if (to <= from) to = Math.min(text.length, from + 1);
    return {
      from,
      to: Math.max(from, to),
      severity,
      message: `${d.code}: ${d.message}${d.hint ? " " + d.hint : ""}`,
    };
  });
}

interface Props {
  value: string;
  dataset: string | null;
  onChange: (text: string) => void;
  onRun: () => void;
}

/** CodeMirror with inline errors from the compiler (POST /api/check, half a second after typing stops). */
export function Editor({ value, dataset, onChange, onRun }: Props) {
  const host = useRef<HTMLDivElement>(null);
  const view = useRef<EditorView | null>(null);
  const latest = useRef({ onChange, onRun, dataset });
  latest.current = { onChange, onRun, dataset };

  useEffect(() => {
    if (!host.current) return;
    let pending: AbortController | null = null;
    const check = linter(
      async (v) => {
        const text = v.state.doc.toString();
        if (!text.trim()) return [];
        pending?.abort();
        pending = new AbortController();
        try {
          const r = await checkQuery(text, latest.current.dataset, pending.signal);
          return [...toEditor(text, r.errors, "error"), ...toEditor(text, r.warnings, "warning")];
        } catch {
          return []; // a rate limit or a dropped connection shouldn't paint the query red
        }
      },
      { delay: 500 },
    );
    const v = new EditorView({
      parent: host.current,
      state: EditorState.create({
        doc: value,
        extensions: [
          history(),
          keymap.of([
            { key: "Mod-Enter", run: () => (latest.current.onRun(), true) },
            ...defaultKeymap,
            ...historyKeymap,
          ]),
          cs2ql,
          syntaxHighlighting(highlight),
          check,
          lintGutter(),
          placeholder("series bo3\nmeasure winner = map[1].winner"),
          EditorView.lineWrapping,
          EditorView.contentAttributes.of({ "aria-label": "Query", spellcheck: "false", autocapitalize: "off" }),
          EditorView.updateListener.of((u) => {
            if (u.docChanged) latest.current.onChange(u.state.doc.toString());
          }),
        ],
      }),
    });
    view.current = v;
    return () => {
      pending?.abort();
      v.destroy();
      view.current = null;
    };
    // The editor is created once; value changes from outside are applied below.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    const v = view.current;
    if (v && v.state.doc.toString() !== value) {
      v.dispatch({ changes: { from: 0, to: v.state.doc.length, insert: value } });
    }
  }, [value]);

  return <div className="editor" ref={host} />;
}
