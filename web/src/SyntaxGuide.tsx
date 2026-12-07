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
    </details>
  );
}
