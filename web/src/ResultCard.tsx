import type { Diagnostic, Numbers, ResultJson } from "./api";
import { barPosition, count, groupLabel, headline, namedTeamPov, pct, pValue, readVerdict, stratumLabel, unit } from "./format";

/** The interval as a bar on 0–100%, with the baselines marked. Rates only. */
function CiBar({ r }: { r: Numbers }) {
  if (r.ci == null || r.rate == null) return null;
  const lo = barPosition(r.ci.low);
  const hi = barPosition(r.ci.high);
  const marks = [
    r.baseline?.coin_flip != null && { at: r.baseline.coin_flip, label: "coin flips", cls: "mark-coin" },
    r.baseline?.strength != null && { at: r.baseline.strength, label: "ratings expect", cls: "mark-strength" },
  ].filter(Boolean) as { at: number; label: string; cls: string }[];
  // Labels sit above the track; one that would touch the previous label moves up a row.
  const labels = [...marks].sort((a, b) => a.at - b.at).map((m, i, all) => {
    const left = barPosition(m.at);
    const row = i > 0 && left - barPosition(all[i - 1].at) < 22 ? 1 : 0;
    const align = left < 12 ? "start" : left > 88 ? "end" : "middle";
    return { ...m, left, row, align };
  });
  const rows = labels.some((l) => l.row === 1) ? 2 : labels.length > 0 ? 1 : 0;
  return (
    <div className="cibar" role="img"
      aria-label={`95% interval ${pct(r.ci.low)} to ${pct(r.ci.high)}` +
        marks.map((m) => `, ${m.label} ${pct(m.at)}`).join("")}>
      {rows > 0 && (
        <div className="cibar-labels" style={{ height: rows * 1.3 + "em" }} aria-hidden="true">
          {labels.map((l) => (
            <span key={l.label} className={`cibar-label ${l.cls} align-${l.align}`}
              style={{ left: l.left + "%", bottom: l.row * 1.3 + "em" }}>
              {l.label} {pct(l.at)}
            </span>
          ))}
        </div>
      )}
      <div className="cibar-track">
        <div className="cibar-range" style={{ left: lo + "%", width: Math.max(0.6, hi - lo) + "%" }} />
        <div className="cibar-point" style={{ left: barPosition(r.rate) + "%" }} />
        {marks.map((m) => (
          <div key={m.label} className={"cibar-mark " + m.cls} style={{ left: barPosition(m.at) + "%" }}
            title={`${m.label}: ${pct(m.at)}`} />
        ))}
      </div>
      <div className="cibar-scale"><span>0%</span><span>50%</span><span>100%</span></div>
    </div>
  );
}

function Interval({ r }: { r: Numbers }) {
  if (r.ci == null) return <span className="muted">no interval</span>;
  const pctOrMean = (x: number) => (r.rate != null ? pct(x) : x.toFixed(2));
  return <span>{pctOrMean(r.ci.low)} to {pctOrMean(r.ci.high)}</span>;
}

/** How the interval was computed, in a few words. */
function method(r: Numbers): string {
  if (r.ci == null) return "no interval";
  return r.ci.method === "wilson"
    ? "95% interval by Wilson score"
    : `95% interval by cluster bootstrap over series (${count(r.ci.resamples)} resamples)`;
}

/** The technical line: interval method, exact p-value and row independence, for readers who want them. */
function Details({ r, result }: { r: Numbers; result: ResultJson }) {
  const parts = [method(r)];
  if (r.baseline?.p_value != null) {
    const against = r.baseline.strength != null ? "the strength rate" : "the coin flip";
    parts.push(`p ${pValue(r.baseline.p_value).startsWith("<") ? "" : "= "}${pValue(r.baseline.p_value)} against ${against}`);
  }
  parts.push(result.rows_independent ? "independent rows" : "rows clustered by series");
  return (
    <p className="details small muted">
      Details: {parts.join(" · ")} · <a href="#how-to-read">What do these mean?</a>
    </p>
  );
}

function Warnings({ list }: { list: Diagnostic[] }) {
  if (list.length === 0) return null;
  return (
    <ul className="warnings">
      {list.map((w, i) => (
        <li key={i}>
          <span className="code">{w.code}</span> {w.message}
          {w.hint && <span className="muted"> {w.hint}</span>}
        </li>
      ))}
    </ul>
  );
}

function Strata({ r }: { r: Numbers }) {
  if (!r.strength_strata || r.strength_strata.length === 0) return null;
  return (
    <details className="strata">
      <summary>Strength check: results by Elo gap</summary>
      <div className="table-wrap">
        <table>
          <thead><tr><th>Elo gap</th><th>n</th><th>Observed</th><th>Expected</th></tr></thead>
          <tbody>
            {r.strength_strata.map((s, i) => (
              <tr key={i}>
                <td>{stratumLabel(s)}</td><td>{count(s.n)}</td><td>{pct(s.rate)}</td><td>{pct(s.expected)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="muted small">Gap is the measured team's pre-series Elo minus its opponent's. Ratings stay hidden; they're only a control.</p>
    </details>
  );
}

/** N, rate, interval, baseline, strength check, warnings and date range: everything a number needs to be read. */
export function ResultCard({ result, onRun }: { result: ResultJson; onRun?: (query: string) => void }) {
  const r = result.result!;
  const kind = result.measure!.kind;
  const range = result.dataset?.date_range;
  const rows = unit(result.grain, result.rows_independent);
  const verdict = r.baseline ? readVerdict(r.baseline.verdict) : null;
  const groupsUseStrength = (result.groups ?? []).some((g) => g.baseline?.strength != null);
  // A named team against a coin flip: "higher than chance" only says the team is good, so ask the better question.
  const team = r.baseline?.strength == null && !groupsUseStrength ? namedTeamPov(result.query.canonical) : null;
  return (
    <section className="card result" aria-live="polite">
      <div className="headline">
        <div className="big">{headline(r, kind)}</div>
        <div className="sub">
          {kind === "rate" && <>{count(r.k)} of {count(r.n)} {rows}</>}
          {kind === "count" && <>matching {rows}</>}
          {kind === "avg" && <>mean over {count(r.n)} {rows}</>}
          <span className="muted"> · measure {result.measure!.text}</span>
        </div>
      </div>

      {kind === "rate" && <CiBar r={r} />}
      {kind !== "count" && (
        <dl className="facts">
          {r.baseline?.coin_flip != null && (<><dt>If maps were coin flips</dt><dd>{pct(r.baseline.coin_flip)}</dd></>)}
          {r.baseline?.strength != null && (<><dt>What ratings expect</dt><dd>{pct(r.baseline.strength)} <span className="muted">(pre-series Elo)</span></dd></>)}
          <dt>Likely range</dt><dd><Interval r={r} /></dd>
        </dl>
      )}
      {verdict && team && (
        <div className="verdict reading-none">
          <p className="verdict-title">{team}'s record. Is it more than its strength explains?</p>
          <p className="verdict-sentence small">
            Good teams beat a coin flip almost by definition, so the 50% line says little about one team.
            Ratings before each series say what a team of that strength usually wins.
          </p>
          {onRun && (
            <button className="secondary" onClick={() => onRun(`${result.query.text.trimEnd()}
control strength`)}>
              Compare with what ratings expect
            </button>
          )}
        </div>
      )}
      {verdict && !team && (
        <div className={`verdict reading-${verdict.reading}`}>
          <p className="verdict-title">{verdict.title}</p>
          <p className="verdict-sentence small">{verdict.sentence}</p>
        </div>
      )}
      {kind !== "count" && <Details r={r} result={result} />}
      <Strata r={r} />

      {result.groups && result.groups.length > 0 && (
        <div className="table-wrap">
          <table className="groups">
            <thead>
              <tr><th>Group</th><th>{rows.charAt(0).toUpperCase() + rows.slice(1)}</th>
                <th>{kind === "avg" ? "Mean" : kind === "count" ? "Count" : "Rate"}</th>
                {kind !== "count" && <th>Likely range</th>}
                {kind === "rate" && <><th>{groupsUseStrength ? "Ratings expect" : "Coin flips give"}</th><th>Reading</th></>}</tr>
            </thead>
            <tbody>
              {result.groups.map((g, i) => (
                <tr key={i} className={g.key == null ? "missing" : undefined}>
                  <td>{groupLabel(g)}</td>
                  <td>{count(g.n)}</td>
                  <td>{headline(g, kind)}</td>
                  {kind !== "count" && <td><Interval r={g} /></td>}
                  {kind === "rate" && (
                    <>
                      <td>{pct(g.baseline?.strength ?? g.baseline?.coin_flip)}</td>
                      <td title={g.baseline?.p_value != null ? `adjusted p ${pValue(g.baseline.p_value).startsWith("<") ? "" : "= "}${pValue(g.baseline.p_value)}` : undefined}
                        className={g.baseline ? `reading-${readVerdict(g.baseline.verdict).reading}` : undefined}>
                        {g.baseline ? readVerdict(g.baseline.verdict).short : "–"}
                      </td>
                    </>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {result.excluded && result.excluded.length > 0 && (
        <p className="small">
          Excluded, not counted as false:{" "}
          {result.excluded.map((e) => `${e.reason} (${count(e.rows)})`).join(", ")}
        </p>
      )}
      <Warnings list={result.warnings} />
      <p className="small muted">
        {range ? <>Played from {range.from} to {range.to}</> : <>No rows</>} · dataset {result.dataset?.version}
      </p>
    </section>
  );
}

export function Errors({ result }: { result: ResultJson }) {
  return (
    <section className="card errors" aria-live="polite">
      <h2>The query doesn't compile</h2>
      <ul>
        {(result.errors ?? []).map((e, i) => (
          <li key={i}>
            <span className="code">{e.code}</span>
            {e.line != null && <span className="muted"> line {e.line}, column {e.column}:</span>} {e.message}
            {e.hint && <div className="muted">{e.hint}</div>}
          </li>
        ))}
      </ul>
      <Warnings list={result.warnings} />
    </section>
  );
}
