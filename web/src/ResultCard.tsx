import type { Diagnostic, Numbers, ResultJson } from "./api";
import { barPosition, count, groupLabel, headline, pct, pValue, stratumLabel } from "./format";

/** The interval as a bar on 0–100%, with the baselines marked. Rates only. */
function CiBar({ r }: { r: Numbers }) {
  if (r.ci == null || r.rate == null) return null;
  const lo = barPosition(r.ci.low);
  const hi = barPosition(r.ci.high);
  const marks = [
    r.baseline?.coin_flip != null && { at: r.baseline.coin_flip, label: "coin flip", cls: "mark-coin" },
    r.baseline?.strength != null && { at: r.baseline.strength, label: "strength", cls: "mark-strength" },
  ].filter(Boolean) as { at: number; label: string; cls: string }[];
  return (
    <div className="cibar" role="img"
      aria-label={`95% interval ${pct(r.ci.low)} to ${pct(r.ci.high)}` +
        marks.map((m) => `, ${m.label} ${pct(m.at)}`).join("")}>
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
  return (
    <span>
      {pctOrMean(r.ci.low)} to {pctOrMean(r.ci.high)}{" "}
      <span className="muted">({r.ci.method === "wilson" ? "Wilson" : `cluster bootstrap, ${count(r.ci.resamples)} resamples`})</span>
    </span>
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
export function ResultCard({ result }: { result: ResultJson }) {
  const r = result.result!;
  const kind = result.measure!.kind;
  const range = result.dataset?.date_range;
  return (
    <section className="card result" aria-live="polite">
      <div className="headline">
        <div className="big">{headline(r, kind)}</div>
        <div className="sub">
          {kind === "rate" && <>{count(r.k)} of {count(r.n)} {result.grain === "maps" ? "maps" : "rows"}</>}
          {kind === "count" && <>matching {result.grain === "maps" ? "maps" : "rows"}</>}
          {kind === "avg" && <>mean over {count(r.n)} rows</>}
          <span className="muted"> · measure {result.measure!.text}</span>
        </div>
      </div>

      {kind === "rate" && <CiBar r={r} />}
      {kind !== "count" && (
        <dl className="facts">
          <dt>95% interval</dt><dd><Interval r={r} /></dd>
          {r.baseline && (
            <>
              <dt>Coin-flip baseline</dt><dd>{r.baseline.coin_flip == null ? <span className="muted">none</span> : pct(r.baseline.coin_flip)}</dd>
              {r.baseline.strength != null && (<><dt>Strength baseline</dt><dd>{pct(r.baseline.strength)} <span className="muted">(from pre-series Elo)</span></dd></>)}
              <dt>p-value</dt><dd>{pValue(r.baseline.p_value)}</dd>
            </>
          )}
        </dl>
      )}
      {r.baseline && <p className="verdict">{r.baseline.verdict}</p>}
      <Strata r={r} />

      {result.groups && result.groups.length > 0 && (
        <div className="table-wrap">
          <table className="groups">
            <thead>
              <tr><th>Group</th><th>n</th><th>{kind === "avg" ? "Mean" : kind === "count" ? "Count" : "Rate"}</th>
                {kind !== "count" && <th>95% interval</th>}{kind === "rate" && <><th>Baseline</th><th>p (BH)</th></>}</tr>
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
                      <td>{pValue(g.baseline?.p_value)}</td>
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
        {range ? <>Rows from {range.from} to {range.to}</> : <>No rows</>} · dataset {result.dataset?.version}
        {" · "}{result.rows_independent ? "independent rows" : "rows clustered by series"}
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
