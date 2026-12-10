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

/** p-values to 4 places, as the verdict writes them: very small ones as "< 0.0001". */
export function pValue(p: number | null | undefined): string {
  if (p == null) return "–";
  if (p < 0.00005) return "< 0.0001";
  return p.toFixed(4);
}

/** What one row is, in words: "series", "maps", or "team results" when both teams of a series are counted. */
export function unit(grain: "series" | "maps" | undefined, independent: boolean | undefined): string {
  if (grain === "maps") return "maps";
  return independent === false ? "team results" : "series";
}

export type Reading = "higher" | "lower" | "no-difference" | "none";

export interface VerdictText {
  reading: Reading;
  /** Against the strength-expected rate rather than the coin flip. */
  strength: boolean;
  /** A bold headline in plain words. */
  title: string;
  /** One word or two, for a table cell. */
  short: string;
  /** The engine's sentence, capitalised, with a full stop. */
  sentence: string;
}

/**
 * The engine's verdict read for display. The engine writes every verdict from a few fixed openings (engine
 * Statistics.verdict), so this only picks the headline that opening means; it makes no statistical call of its own.
 */
export function readVerdict(verdict: string): VerdictText {
  const v = verdict.trim();
  const strength = v.includes("strength-expected");
  const than = strength ? "what ratings expect" : "chance would give";
  const from = strength ? "what ratings expect" : "chance";
  let reading: Reading;
  let title: string;
  if (v.startsWith("higher than")) {
    reading = "higher";
    title = `Clearly higher than ${than}`;
  } else if (v.startsWith("lower than")) {
    reading = "lower";
    title = `Clearly lower than ${than}`;
  } else if (v.startsWith("consistent with") || v.startsWith("no clear sign")) {
    reading = "no-difference";
    title = `No clear difference from ${from}`;
  } else {
    reading = "none";
    title = "No baseline to compare with";
  }
  const short = { higher: "higher", lower: "lower", "no-difference": "no clear difference", none: "–" }[reading];
  // Warning codes such as "(W111)" mean nothing on the card; the warnings list carries them.
  const plain = v.replace(/\s*\(W\d{3}\)/g, "");
  const sentence = plain.length === 0 ? "" : plain.charAt(0).toUpperCase() + plain.slice(1) + (/[.!?]$/.test(plain) ? "" : ".");
  return { reading, strength, title, short, sentence };
}

const ROLES = /^(any|winner|loser|stronger|weaker|picker|map\[\d+\]\.(winner|loser|picker))$/;

/**
 * The team a query follows when its pov is one named team (`pov t = "MOUZ"`), from the canonical form; null for a
 * role such as `any` or `stronger`, or with no pov. Against a coin flip, such a team's record mostly says how strong
 * the team is, so the card offers the ratings comparison instead of leading with "higher than chance".
 */
export function namedTeamPov(canonical: string | null | undefined): string | null {
  const m = canonical?.match(/^pov \w+ = (.+)$/m);
  if (!m) return null;
  const value = m[1].trim();
  if (ROLES.test(value)) return null;
  return value.startsWith('"') ? value.slice(1, -1).replace(/\\(.)/g, "$1") : value;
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
