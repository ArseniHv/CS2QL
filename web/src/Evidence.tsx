import { useEffect, useState } from "react";
import { ApiError, loadRows, type EvidenceRow, type ResultJson } from "./api";
import { count, unit } from "./format";

const PAGE = 25;

function Score({ row }: { row: EvidenceRow }) {
  const s = row.series;
  const maps = s.maps
    .filter((m) => m.played)
    .map((m) => `${m.name} ${m.rounds_a ?? "?"}–${m.rounds_b ?? "?"}`)
    .join(", ");
  return (
    <>
      <div className="match-teams">
        <span className={s.winner === s.team_a ? "won" : undefined}>{s.team_a}</span>{" "}
        <span className="score">{s.maps_a}–{s.maps_b}</span>{" "}
        <span className={s.winner === s.team_b ? "won" : undefined}>{s.team_b}</span>
      </div>
      <div className="muted small">{maps}</div>
    </>
  );
}

function Counted({ row }: { row: EvidenceRow }) {
  const who = [row.team && `for ${row.team}`, row.map != null && `map ${row.map}`].filter(Boolean).join(", ");
  const what = row.hit != null ? (row.hit ? "yes" : "no") : row.value != null ? String(row.value) : "";
  return (
    <span className={row.hit === true ? "hit" : row.hit === false ? "miss" : undefined}>
      {what}{who && <span className="muted"> ({who})</span>}
    </span>
  );
}

/** The matches behind the number, newest first, a page at a time. */
export function MatchList({ result }: { result: ResultJson }) {
  const [rows, setRows] = useState<EvidenceRow[]>([]);
  const [total, setTotal] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const permalink = result.permalink!;
  const available = result.evidence?.rows.sql != null;

  useEffect(() => {
    setRows([]);
    setTotal(null);
    setError(null);
  }, [permalink]);

  async function more() {
    setLoading(true);
    try {
      const page = await loadRows(permalink, rows.length, PAGE);
      setRows((r) => [...r, ...page.rows]);
      setTotal(page.total);
      setError(null);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "Couldn't load the matches.");
    } finally {
      setLoading(false);
    }
  }

  if (!available) {
    return <p className="small muted">A count has no per-row list. Change the measure to a rate to list the matches.</p>;
  }
  return (
    <details className="card evidence" onToggle={(e) => (e.currentTarget.open && total == null && !loading ? more() : undefined)}>
      <summary>Matches behind the number ({count(result.evidence!.rows.count)} {unit(result.grain, result.rows_independent)})</summary>
      {rows.length > 0 && (
        <ol className="matches">
          {rows.map((row, i) => (
            <li key={i}>
              <div className="match-meta small muted">
                {row.series.date} · {row.series.format.toUpperCase()}
                {row.series.event && <> · {row.series.event}</>}
                {row.series.tier && <> · {row.series.tier}-tier</>}
                {row.series.lan != null && <> · {row.series.lan ? "LAN" : "online"}</>}
              </div>
              <Score row={row} />
              <div className="small">Counted: <Counted row={row} /></div>
            </li>
          ))}
        </ol>
      )}
      {error && <p className="error-text">{error}</p>}
      {total != null && rows.length < total && (
        <button className="secondary" onClick={more} disabled={loading}>
          {loading ? "Loading…" : `Show ${Math.min(PAGE, total - rows.length)} more`}
        </button>
      )}
      {loading && rows.length === 0 && <p className="muted">Loading…</p>}
    </details>
  );
}

/** The generated SQL as users see it, its parameters, and the per-row query the statistics came from. */
export function ShowSql({ result }: { result: ResultJson }) {
  const ev = result.evidence!;
  return (
    <details className="card sql">
      <summary>Show SQL</summary>
      <p className="small muted">User values are bind parameters ($1, $2, …), never part of the SQL text.</p>
      <pre><code>{ev.sql}</code></pre>
      <p className="small">Parameters: {ev.params.length === 0 ? "none" : ev.params.map((p, i) => `$${i + 1} = ${JSON.stringify(p)}`).join(", ")}</p>
      {ev.rows.sql && (
        <>
          <p className="small">Per-row query (the interval and baseline are computed from its rows):</p>
          <pre><code>{ev.rows.sql}</code></pre>
        </>
      )}
      <p className="small muted">Canonical query, hash {result.query.hash?.slice(7, 19)}…:</p>
      <pre><code>{result.query.canonical}</code></pre>
    </details>
  );
}
