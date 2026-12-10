// The question builder's templates: fill-in-the-blank questions that turn into CS2QL queries. The query is always
// shown before it runs, so a visitor learns the language by changing the blanks. Everything here is pure, so the
// tests can check each template's query text.

export type SlotKind = "team" | "map" | "format" | "number" | "date" | "tier";

export interface Slot {
  key: string;
  kind: SlotKind;
  label: string;
  initial: string;
  /** For "number": the allowed range. For "format": the formats offered. */
  min?: number;
  max?: number;
  formats?: string[];
}

export interface Template {
  id: string;
  /** The question as text with {slot} placeholders, e.g. "How often does {team} win on {map}?" */
  question: string;
  slots: Slot[];
  /** What the answer is compared with, in one line. */
  note: string;
  build: (v: Record<string, string>) => string;
}

/**
 * A team name as a CS2QL string literal, with backslashes and double quotes escaped. Always quoted: a bare name
 * that happens to be a field or keyword ("Date", "Any") would be read as that instead of the team.
 */
export function team(name: string): string {
  return '"' + name.trim().replace(/\\/g, "\\\\").replace(/"/g, '\\"') + '"';
}

/** A whole number within the slot's range, or the slot's starting value when the input isn't one. */
export function whole(value: string, slot: Slot): string {
  const n = Number.parseInt(value, 10);
  if (!Number.isFinite(n)) return slot.initial;
  const lo = slot.min ?? Number.MIN_SAFE_INTEGER;
  const hi = slot.max ?? Number.MAX_SAFE_INTEGER;
  return String(Math.min(hi, Math.max(lo, n)));
}

/** An ISO date (yyyy-mm-dd), or the slot's starting value. */
export function isoDate(value: string, slot: Slot): string {
  return /^\d{4}-\d{2}-\d{2}$/.test(value) ? value : slot.initial;
}

const TEAM: Slot = { key: "team", kind: "team", label: "team", initial: "Vitality" };
const RIVAL: Slot = { key: "rival", kind: "team", label: "opponent", initial: "Spirit" };
const MAP: Slot = { key: "map", kind: "map", label: "map", initial: "Mirage" };
const SINCE: Slot = { key: "since", kind: "date", label: "since", initial: "2025-01-01" };
const BO35: Slot = { key: "format", kind: "format", label: "format", initial: "bo3", formats: ["bo3", "bo5"] };
const ANY_FORMAT: Slot = { key: "format", kind: "format", label: "format", initial: "bo3", formats: ["bo1", "bo3", "bo5"] };

export const TEMPLATES: Template[] = [
  // Questions other stats sites can't answer come first; plain records and head-to-heads follow.
  {
    id: "team-record",
    question: "Does {team} win more series than its ratings expect, since {since}?",
    slots: [TEAM, SINCE],
    note: "Compared with what pre-series Elo expects for each opponent, not with a coin flip: good teams beat 50% by definition.",
    build: (v) => `series pov t = ${team(v.team)}
where date >= ${v.since}
measure winner = t
control strength`,
  },
  {
    id: "team-vs-stronger",
    question: "How does {team} do against higher-rated opponents since {since}?",
    slots: [TEAM, SINCE],
    note: "Higher-rated means a higher pre-series Elo. Ratings stay hidden; they're only a control.",
    build: (v) => `series pov t = ${team(v.team)}
where elo(opponent(t)) > elo(t) and date >= ${v.since}
measure winner = t
control strength`,
  },
  {
    id: "team-comeback",
    question: "How often does {team} win a BO3 after losing map 1?",
    slots: [TEAM],
    note: "A coin flip gives 25%; the ratings line says what a team of its strength usually manages.",
    build: (v) => `series bo3 pov t = ${team(v.team)}
where map[1].loser = t
measure winner = t
control strength`,
  },
  {
    id: "map-one",
    question: "Does the team that wins map 1 win the {format}?",
    slots: [BO35],
    note: "A coin flip already gives 75% in a BO3 and 69% in a BO5, not 50%.",
    build: (v) => `series ${v.format}\nmeasure winner = map[1].winner`,
  },
  {
    id: "momentum",
    question: "Does the team that forces a decider by winning map 2 also win map 3?",
    slots: [],
    note: "Against what strength expects, so stronger teams don't pass for momentum.",
    build: () => "series bo3\npov t = map[2].winner\nwhere score = 2-1\nmeasure map[3].winner = t\ncontrol strength",
  },
  {
    id: "streak",
    question: "Do teams on a winning streak of {streak}+ series win more than their strength says?",
    slots: [{ key: "streak", kind: "number", label: "streak", initial: "3", min: 2, max: 15 }],
    note: "Hot teams are usually strong teams; the strength baseline separates the two.",
    build: (v) => `series\npov t = any\nwhere streak(t) >= ${v.streak}\nmeasure winner = t\ncontrol strength`,
  },
  {
    id: "fatigue",
    question: "Do teams that lost a series in the last {days} days win their next BO3 less often?",
    slots: [{ key: "days", kind: "number", label: "days", initial: "3", min: 1, max: 30 }],
    note: "Compared with what their ratings expect.",
    build: (v) => `series bo3\npov t = any\nwhere prev(t).lost and days_since(prev(t)) <= ${v.days}\nmeasure winner = t\ncontrol strength`,
  },
  {
    id: "comeback",
    question: "How often does a team that loses map 1 still win the BO3?",
    slots: [],
    note: "A coin flip gives 25%.",
    build: () => "series bo3\npov t = any\nwhere map[1].winner != t\nmeasure winner = t",
  },
  {
    id: "favourite",
    question: "How often does the higher-rated team win a {format}?",
    slots: [ANY_FORMAT],
    note: "Compared with what pre-series Elo ratings expect. Ratings stay hidden; they're only a control.",
    build: (v) => `series ${v.format}\npov t = stronger\nmeasure winner = t\ncontrol strength`,
  },
  {
    id: "big-events",
    question: "Does the map 1 winner win more often at {tier}-tier LAN events?",
    slots: [{ key: "tier", kind: "tier", label: "tier", initial: "S" }],
    note: "Liquipedia's event tiers, S highest.",
    build: (v) => `series bo3 where tier = ${v.tier} and lan\nmeasure winner = map[1].winner`,
  },
  {
    id: "head-to-head",
    question: "How often does {team} beat {rival}?",
    slots: [TEAM, RIVAL],
    note: "Every series between the two since CS2's release; the match list shows each one.",
    build: (v) => `series where teams = {${team(v.team)}, ${team(v.rival)}}\nmeasure winner = ${team(v.team)}`,
  },
  {
    id: "team-map",
    question: "How often does {team} win on {map} since {since}?",
    slots: [TEAM, MAP, SINCE],
    note: "Counted per map played, so it's a cluster bootstrap over series.",
    build: (v) => `maps where ${team(v.team)} in teams and name = ${v.map} and date >= ${v.since}\nmeasure winner = ${team(v.team)}`,
  },
  {
    id: "map-pool",
    question: "How does {team} do on each map since {since}?",
    slots: [TEAM, SINCE],
    note: "One row per map, each with its own interval.",
    build: (v) => `maps where ${team(v.team)} in teams and date >= ${v.since}\nmeasure winner = ${team(v.team)}\ngroup by name`,
  },
  {
    id: "overtime",
    question: "How often does each map go to overtime?",
    slots: [],
    note: "Overtime means more than 24 rounds (MR12).",
    build: () => "maps\nmeasure overtime\ngroup by name",
  },
];

/** The starting value of every slot of a template. */
export function initialValues(t: Template): Record<string, string> {
  return Object.fromEntries(t.slots.map((s) => [s.key, s.initial]));
}

/** The query for a template, with numbers and dates cleaned first. */
export function buildQuery(t: Template, values: Record<string, string>): string {
  const clean: Record<string, string> = {};
  for (const s of t.slots) {
    const v = values[s.key] ?? s.initial;
    clean[s.key] = s.kind === "number" ? whole(v, s) : s.kind === "date" ? isoDate(v, s) : v.trim() || s.initial;
  }
  return t.build(clean);
}

/** The question split into text and slot parts, for rendering the blanks in place. */
export function questionParts(t: Template): Array<{ text: string } | { slot: Slot }> {
  const parts: Array<{ text: string } | { slot: Slot }> = [];
  const re = /\{(\w+)\}/g;
  let last = 0;
  for (let m = re.exec(t.question); m; m = re.exec(t.question)) {
    if (m.index > last) parts.push({ text: t.question.slice(last, m.index) });
    const slot = t.slots.find((s) => s.key === m![1]);
    parts.push(slot ? { slot } : { text: m[0] });
    last = m.index + m[0].length;
  }
  if (last < t.question.length) parts.push({ text: t.question.slice(last) });
  return parts;
}
