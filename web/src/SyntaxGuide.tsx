interface Props {
  /** Puts an example query in the editor and runs it. */
  onTry: (query: string) => void;
}

interface Block {
  part: string;
  meaning: string;
  examples: string[];
  tryQuery: string;
}

// Each building block of a query, with one runnable example. Every example query is checked to compile against
// the live dataset (docs/verification.md).
const BLOCKS: Block[] = [
  {
    part: "series · maps",
    meaning: "What to count: whole series, or single maps. Add a format to narrow it.",
    examples: ["series", "series bo3", "maps"],
    tryQuery: "series bo3\nmeasure winner = map[1].winner",
  },
  {
    part: "where …",
    meaning: "Which ones: dates, scores, tiers, LAN, events, maps. Join conditions with and, or, not.",
    examples: ["date >= 2025-01-01", "score = 2-1", "tier = S and lan", 'event contains "Major"', "name = Mirage"],
    tryQuery: "series bo3 where tier = S and lan\nmeasure winner = map[1].winner",
  },
  {
    part: "pov t = …",
    meaning: "Whose side the question is from: a team, any team, the higher-rated team, or a map's winner.",
    examples: ['pov t = "Vitality"', "pov t = any", "pov t = stronger", "pov t = map[1].winner"],
    tryQuery: 'series pov t = "Vitality"\nwhere date >= 2025-01-01\nmeasure winner = t',
  },
  {
    part: "measure …",
    meaning: "The question: a true-or-false rate, a count, or an average.",
    examples: ["winner = t", "winner = map[1].winner", "count", "avg maps_played", "overtime"],
    tryQuery: "series\nmeasure avg maps_played\ngroup by format",
  },
  {
    part: "History",
    meaning: "A team's past before this series: the previous series, streaks, and win/loss patterns (W and L).",
    examples: ["prev(t).lost", "days_since(prev(t)) <= 3", "streak(t) >= 3", 'series(t, 5) ~ "W*"', 'maps(t) ~ "LWW"'],
    tryQuery: 'series bo3 pov t = any\nwhere maps(t) ~ "LWW"\nmeasure count',
  },
  {
    part: "group by …",
    meaning: "Split the answer into groups, each with its own interval.",
    examples: ["group by name", "group by format", "group by tier"],
    tryQuery: "maps\nmeasure overtime\ngroup by name",
  },
  {
    part: "control strength",
    meaning: "Compare with what pre-series Elo ratings expect, so strong teams don't pass for streaks or momentum.",
    examples: ["control strength"],
    tryQuery: "series pov t = any\nwhere streak(t) >= 3\nmeasure winner = t\ncontrol strength",
  },
];

interface Recipe {
  question: string;
  query: string;
}

// Questions that join two building blocks: a team with a situation, a matchup with a map, two teams side by side.
// The builder's templates cover one idea each; these show that combining them is just more conditions.
const RECIPES: Recipe[] = [
  {
    question: "Vitality after losing map 1",
    query: 'series bo3\npov t = "Vitality"\nwhere map[1].winner != t\nmeasure winner = t',
  },
  {
    question: "Vitality against Spirit, on Mirage only",
    query: 'maps where teams = {"Vitality", "Spirit"} and name = Mirage\nmeasure winner = "Vitality"',
  },
  {
    question: "Vitality and Spirit side by side since 2025",
    query: 'series pov t = any\nwhere t in {"Vitality", "Spirit"} and date >= 2025-01-01\nmeasure winner = t\ngroup by t',
  },
  {
    question: "Underdogs that win map 1, against what ratings expect",
    query: "series bo3\npov t = weaker\nwhere map[1].winner = t\nmeasure winner = t\ncontrol strength",
  },
];

interface Word {
  code: string;
  meaning: string;
}

// The vocabulary, grouped by where it applies. Kept to what a visitor reaches for; docs/language.md has the rest.
const WORDS: Array<{ title: string; words: Word[] }> = [
  {
    title: "A series",
    words: [
      { code: "date, year", meaning: "when it was played" },
      { code: "format", meaning: "bo1, bo3 or bo5" },
      { code: "score", meaning: "2-1 matches either team winning 2-1" },
      { code: "maps_played", meaning: "how many maps were played" },
      { code: "winner, loser, teams", meaning: '"Vitality" in teams' },
      { code: "event, tier, lan", meaning: 'event contains "Cologne"' },
      { code: "decider_map", meaning: "the map left after the veto" },
      { code: "map[1].name", meaning: "any map field, by play order" },
    ],
  },
  {
    title: "A map: in maps queries, or as map[2].margin",
    words: [
      { code: "name", meaning: "Mirage, Inferno, …" },
      { code: "winner, loser", meaning: "who took the map" },
      { code: "margin", meaning: "round difference: 13-11 is 2" },
      { code: "overtime", meaning: "more than 24 rounds" },
      { code: "rounds(t)", meaning: "rounds won by t" },
      { code: "decider", meaning: "the last possible map" },
    ],
  },
  {
    title: "A team t (from pov)",
    words: [
      { code: "score(t)", meaning: "from t's side: score(t) = 2-0" },
      { code: "opponent(t)", meaning: "the other team" },
      { code: "maps(t)", meaning: 'map results: maps(t) ~ "LWW"' },
      { code: "prev(t).won, .lost", meaning: "t's previous series" },
      { code: "prev(t).score, .maps, .opponent", meaning: "prev(t).score = 0-2" },
      { code: "days_since(prev(t))", meaning: "rest days since then" },
      { code: "series(t, 5)", meaning: 'last 5 results, up to 20: "W*"' },
      { code: "streak(t)", meaning: "3 = three wins in a row, -3 = three losses" },
      { code: "elo(t)", meaning: "pre-series rating, only for comparing" },
    ],
  },
  {
    title: "Operators",
    words: [
      { code: "= != < <= > >=", meaning: "compare" },
      { code: "between … and …", meaning: "date between 2026-01-01 and 2026-06-30" },
      { code: "in", meaning: 'name in {Mirage, Nuke}' },
      { code: "and, or, not", meaning: "not lan" },
      { code: '~ "pattern"', meaning: "W, L, . (either), *, +, ?, {2,}" },
      { code: 'contains "text"', meaning: "event names, any case" },
    ],
  },
];

// What visitors try that v1 can't answer, so they don't hunt for it. Each line says why or what to do instead.
const NOT_YET: string[] = [
  "Map picks and bans: no public source records them.",
  "Players, rounds, sides, pistols and economy: the data holds series and map results only.",
  "Rankings and top-N, such as the best team of 2025: there's no ordering. Use group by and read the groups.",
  "Arithmetic, such as an Elo difference: control strength already splits the result by Elo gap.",
  "Two measures in one query: run two queries, or group by.",
  "Event stages, such as grand finals: only the event name, tier and LAN are known.",
  "History longer than 20 series, predictions and odds.",
];

/** The language's building blocks, each with examples and a query to try. */
export function SyntaxGuide({ onTry }: Props) {
  return (
    <details className="card syntax">
      <summary>How queries are written</summary>
      <p className="small muted">
        A query names what to count, which ones, from whose side, and what to measure. Lines can be in any layout;
        a mistake is underlined with a hint. The full reference is{" "}
        <a href="https://github.com/ArseniHv/CS2QL/blob/main/docs/language.md">docs/language.md</a>.
      </p>
      <dl className="blocks">
        {BLOCKS.map((b) => (
          <div key={b.part} className="block">
            <dt className="code">{b.part}</dt>
            <dd>
              <div>{b.meaning}</div>
              <div className="chips">
                {b.examples.map((e) => <code key={e}>{e}</code>)}
              </div>
              <button className="link" onClick={() => onTry(b.tryQuery)}>Try an example</button>
            </dd>
          </div>
        ))}
      </dl>

      <h3>Combine them</h3>
      <p className="small muted">A template asks one thing. To ask more, add conditions with and.</p>
      <ul className="recipes">
        {RECIPES.map((r) => (
          <li key={r.question}>
            <button className="link" onClick={() => onTry(r.query)}>{r.question}</button>
            <pre className="query-preview">{r.query}</pre>
          </li>
        ))}
      </ul>

      <h3>Words you can use</h3>
      <div className="words">
        {WORDS.map((g) => (
          <section key={g.title}>
            <h4>{g.title}</h4>
            <dl>
              {g.words.map((w) => (
                <div key={w.code}>
                  <dt className="code">{w.code}</dt>
                  <dd className="small muted">{w.meaning}</dd>
                </div>
              ))}
            </dl>
          </section>
        ))}
      </div>

      <h3>Not in the language yet</h3>
      <ul className="small not-yet">
        {NOT_YET.map((n) => <li key={n}>{n}</li>)}
      </ul>
    </details>
  );
}
