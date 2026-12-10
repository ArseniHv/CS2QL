import { QuestionBuilder } from "./QuestionBuilder";
import { SyntaxGuide } from "./SyntaxGuide";
import { useCallback, useEffect, useState } from "react";
import {
  ApiError,
  loadDatasets,
  loadExamples,
  loadPermalink,
  runQuery,
  type DatasetInfo,
  type Example,
  type ResultJson,
} from "./api";
import { Editor } from "./Editor";
import { MatchList, ShowSql } from "./Evidence";
import { Errors, ResultCard } from "./ResultCard";

const PERMALINK = /^\/r\/([0-9a-f]{64})\/([a-z0-9]+_[0-9a-f]{12})\/?$/;
const FIRST_QUERY = "series bo3\nmeasure winner = map[1].winner";

function HowToRead() {
  return (
    <section className="card about" id="how-to-read">
      <h2>How to read a result</h2>
      <ul>
        <li>The <b>count</b> (35,127 of 43,778) says how many series, maps or team results were counted. Below 30, treat the rate as a rough hint at most.</li>
        <li><b>If maps were coin flips</b> is what pure chance would give. It's often not 50%: the map 1 winner wins a BO3 75% of the time by chance alone, so 80% is a smaller effect than it sounds.</li>
        <li>With <code>control strength</code>, <b>what ratings expect</b> is the rate pre-series Elo ratings predict. A gap from it is more interesting than a gap from chance, since strong teams win more of everything.</li>
        <li>The <b>likely range</b> is the 95% interval: the rates the data is consistent with. Small samples give wide ranges. When both teams of a series or several maps of one series are counted, rows aren't independent, so the range comes from a cluster bootstrap over series and isn't too narrow.</li>
        <li>The <b>verdict</b> says whether the result is clearly higher or lower than the comparison, or shows no clear difference. "Clearly" means chance alone rarely gives a gap that large: the p-value, in the details line, is under 0.05. It never says why. A difference is not a cause.</li>
        <li><b>Excluded</b> rows had missing data, such as no previous series or no rating. They're counted and shown, never silently dropped.</li>
        <li>Every result names its dataset version. The same query on the same version always gives the same answer, and its link keeps working.</li>
      </ul>
      <p className="small">
        The language is documented in the <a href="https://github.com/ArseniHv/CS2QL/blob/main/docs/language.md">language reference</a>.
        It builds on ideas from SDQL, the sports query language.
      </p>
    </section>
  );
}

function Credits({ datasets }: { datasets: DatasetInfo | null }) {
  const current = datasets?.versions.find((v) => v.default);
  return (
    <footer className="credits small">
      <p>
        Match data: <a href="https://liquipedia.net/counterstrike/">Liquipedia</a> contributors, licensed{" "}
        <a href="https://creativecommons.org/licenses/by-sa/3.0/">CC BY-SA 3.0</a>
        {current && current.from && <> · dataset {current.version}, {current.from} to {current.to}</>}.
        {" "}Derived data stays under the same licence. Results can be wrong where the source is.
      </p>
      <p>
        CS2QL is a non-commercial project, MIT-licensed code. No betting features, no predictions.
        If you hold rights to data shown here and want it removed, open an issue on the repository.
      </p>
      <p>
        Privacy: no cookies, no trackers, no accounts. The server counts queries per day, and visitors per day
        by a hash whose key changes daily and is never stored. IP addresses aren't stored.
      </p>
    </footer>
  );
}

export function App() {
  const [text, setText] = useState(FIRST_QUERY);
  const [dataset, setDataset] = useState<string | null>(null);
  const [result, setResult] = useState<ResultJson | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [running, setRunning] = useState(false);
  const [examples, setExamples] = useState<Example[]>([]);
  const [datasets, setDatasets] = useState<DatasetInfo | null>(null);
  const [copied, setCopied] = useState(false);

  const openPath = useCallback(async (path: string) => {
    const m = PERMALINK.exec(path);
    if (!m) return;
    setRunning(true);
    try {
      const r = await loadPermalink(m[1], m[2]);
      setText(r.query.text);
      setDataset(m[2]);
      setResult(r);
      setError(null);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "Couldn't open this link.");
    } finally {
      setRunning(false);
    }
  }, []);

  useEffect(() => {
    loadExamples().then((e) => setExamples(e.examples)).catch(() => setExamples([]));
    loadDatasets().then(setDatasets).catch(() => setDatasets(null));
    openPath(window.location.pathname);
    const onPop = () => openPath(window.location.pathname);
    window.addEventListener("popstate", onPop);
    return () => window.removeEventListener("popstate", onPop);
  }, [openPath]);

  const run = useCallback(async (query: string = text, on: string | null = dataset) => {
    setRunning(true);
    setCopied(false);
    try {
      const r = await runQuery(query, on);
      setResult(r);
      setError(null);
      // The address bar always matches what's shown: a permalink for a result, the start page for errors.
      const path = r.permalink ?? "/";
      if (window.location.pathname !== path) {
        window.history.pushState(null, "", path);
      }
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "Something went wrong.");
    } finally {
      setRunning(false);
    }
  }, [text, dataset]);

  async function share() {
    if (!result?.permalink) return;
    const url = window.location.origin + result.permalink;
    try {
      if (navigator.share && window.matchMedia("(pointer: coarse)").matches) {
        await navigator.share({ title: "CS2QL result", url });
      } else {
        await navigator.clipboard.writeText(url);
        setCopied(true);
      }
    } catch {
      // the visitor closed the share sheet
    }
  }

  const ok = result != null && !result.errors;
  return (
    <div className="page">
      <header className="top">
        <h1><a href="/">CS2QL</a></h1>
        <p className="tagline">Questions about pro CS2 series, answered with sample size, interval, baseline and the matches behind every number.</p>
      </header>

      <main>
        <section className="card query">
          <Editor value={text} dataset={dataset} onChange={setText} onRun={() => run()} />
          <div className="actions">
            <button onClick={() => run()} disabled={running || !text.trim()}>{running ? "Running…" : "Run"}</button>
            <span className="muted small hide-touch">Ctrl+Enter</span>
            <a className="small" href="#build">New here? Build a question</a>
            {ok && <button className="secondary" onClick={share}>{copied ? "Link copied" : "Share link"}</button>}
            {dataset && datasets?.default && dataset !== datasets.default && (
              <span className="small muted">
                Older dataset {dataset}.{" "}
                <button className="link" onClick={() => setDataset(null)}>Use the current one</button>
              </span>
            )}
          </div>
        </section>

        {error && <p className="card error-text" role="alert">{error}</p>}
        {result && (ok ? <ResultCard result={result} onRun={(q) => { setText(q); run(q, dataset); }} /> : <Errors result={result} />)}
        {ok && <MatchList result={result} />}
        {ok && <ShowSql result={result} />}

        <QuestionBuilder
          dataset={dataset}
          onRun={(q) => { setText(q); run(q, dataset); window.scrollTo({ top: 0, behavior: "smooth" }); }}
          onEdit={(q) => { setText(q); window.scrollTo({ top: 0, behavior: "smooth" }); }}
        />
        <SyntaxGuide onTry={(q) => { setText(q); run(q, dataset); window.scrollTo({ top: 0, behavior: "smooth" }); }} />

        <section className="card examples">
          <h2>Try one</h2>
          <ul>
            {examples.map((e) => (
              <li key={e.id}>
                <button className="example" onClick={() => { setText(e.query); setDataset(null); run(e.query, null); }}>
                  {e.title}
                </button>
                <div className="small muted">{e.note}</div>
              </li>
            ))}
          </ul>
        </section>

        <HowToRead />
      </main>
      <Credits datasets={datasets} />
    </div>
  );
}
