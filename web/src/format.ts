// Formatting only. Every number arrives rounded from the API; nothing here computes a statistic.

import type { Group, Numbers, Stratum } from "./api";

/** 0.7831 -> "78.3%". */
export function pct(x: number | null | undefined, digits = 1): string {
  return x == null ? "–" : (x * 100).toFixed(digits) + "%";
}

/** 21299 -> "21,299". */
export function count(x: number | null | undefined): string {
  return x == null ? "–" : x.toLocaleString("en-US");
}

/** p-values: very small ones as "< 0.001", others to 3 places. */
export function pValue(p: number | null | undefined): string {
  if (p == null) return "–";
  if (p < 0.001) return "< 0.001";
  return p.toFixed(3);
}

/** A group key as a short label: {"lan": true, "tier": "S"} -> "lan = true, tier = S". The missing-key group is null. */
export function groupLabel(g: Pick<Group, "key">): string {
  if (g.key == null) return "key missing in the data";
  return Object.entries(g.key)
    .map(([k, v]) => `${k} = ${v}`)
    .join(", ");
}

/** An Elo-gap stratum: from inclusive, to exclusive, null is open. */
export function stratumLabel(s: Pick<Stratum, "elo_gap">): string {
  const { from, to } = s.elo_gap;
  const signed = (x: number) => (x > 0 ? "+" + x : String(x));
  if (from == null && to != null) return `below ${signed(to)}`;
  if (to == null && from != null) return `${signed(from)} or more`;
  if (from != null && to != null) return `${signed(from)} to ${signed(to)}`;
  return "all";
}

/** The headline figure of a result: a rate, a mean or a count. */
export function headline(r: Numbers, kind: "rate" | "count" | "avg"): string {
  if (kind === "count") return count(r.n);
  if (kind === "avg") return r.mean == null ? "–" : r.mean.toFixed(2);
  return pct(r.rate);
}

/**
 * Position of a value on a 0..1 bar, clamped, for the interval bar. Averages are drawn on their own scale, so this
 * is only used for rates.
 */
export function barPosition(x: number | null | undefined): number {
  if (x == null || Number.isNaN(x)) return 0;
  return Math.min(1, Math.max(0, x)) * 100;
}

/** Converts a 1-based line and column to an offset in text; columns past the line's end stop at its end. */
export function offsetOf(text: string, line: number, column: number): number {
  const lines = text.split("\n");
  let offset = 0;
  for (let i = 0; i < line - 1 && i < lines.length; i++) {
    offset += lines[i].length + 1;
  }
  const current = lines[Math.min(line, lines.length) - 1] ?? "";
  return Math.min(offset + Math.max(0, column - 1), offset + current.length, text.length);
}
