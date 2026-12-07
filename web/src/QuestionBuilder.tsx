import { useEffect, useId, useMemo, useRef, useState } from "react";
import { loadCatalog, searchTeams, type CatalogInfo, type TeamHit } from "./api";
import { buildQuery, initialValues, questionParts, TEMPLATES, type Slot, type Template } from "./builder";

interface Props {
  dataset: string | null;
  /** Runs the query (and shows the result). */
  onRun: (query: string) => void;
  /** Puts the query in the editor without running it. */
  onEdit: (query: string) => void;
}

/** Fill-in-the-blank questions that become CS2QL queries, shown before they run. */
export function QuestionBuilder({ dataset, onRun, onEdit }: Props) {
  const [chosen, setChosen] = useState<Template>(TEMPLATES[0]);
  const [values, setValues] = useState<Record<string, string>>(() => initialValues(TEMPLATES[0]));
  const [catalog, setCatalog] = useState<CatalogInfo | null>(null);

  useEffect(() => {
    loadCatalog(dataset).then(setCatalog).catch(() => setCatalog(null));
  }, [dataset]);

  function choose(t: Template) {
    // Keep values the new question shares with the old one (the same team, say).
    setValues((old) => ({ ...initialValues(t), ...Object.fromEntries(t.slots.filter((s) => old[s.key]).map((s) => [s.key, old[s.key]])) }));
    setChosen(t);
  }

  const query = useMemo(() => buildQuery(chosen, values), [chosen, values]);
  const set = (key: string) => (v: string) => setValues((old) => ({ ...old, [key]: v }));

  return (
    <section className="card builder" id="build">
      <h2>Build a question</h2>
      <p className="small muted">
        Pick a question and fill in the blanks. The query it becomes is shown below, so you can see how it's
        written and change it yourself.
      </p>
      <ul className="templates">
        {TEMPLATES.map((t) => (
          <li key={t.id}>
            <button className={t.id === chosen.id ? "template chosen" : "template"} aria-pressed={t.id === chosen.id}
              onClick={() => choose(t)}>
              {t.question.replace(/\{\w+\}/g, "…")}
            </button>
          </li>
        ))}
      </ul>

      <select className="template-select" aria-label="Question" value={chosen.id}
        onChange={(e) => choose(TEMPLATES.find((t) => t.id === e.target.value) ?? TEMPLATES[0])}>
        {TEMPLATES.map((t) => <option key={t.id} value={t.id}>{t.question.replace(/\{\w+\}/g, "…")}</option>)}
      </select>

      <div className="question" aria-live="polite">
        {questionParts(chosen).map((p, i) =>
          "text" in p
            ? <span key={i}>{p.text}</span>
            : <SlotInput key={p.slot.key + chosen.id} slot={p.slot} value={values[p.slot.key] ?? p.slot.initial}
                onChange={set(p.slot.key)} catalog={catalog} dataset={dataset} />)}
      </div>
      <pre className="query-preview" aria-label="The query this question becomes">{query}</pre>
      <p className="small muted">{chosen.note}</p>
      <div className="actions">
        <button onClick={() => onRun(query)}>Run this question</button>
        <button className="secondary" onClick={() => onEdit(query)}>Put it in the editor</button>
      </div>
    </section>
  );
}

interface SlotProps {
  slot: Slot;
  value: string;
  onChange: (v: string) => void;
  catalog: CatalogInfo | null;
  dataset: string | null;
}

function SlotInput({ slot, value, onChange, catalog, dataset }: SlotProps) {
  const label = `${slot.label} for this question`;
  switch (slot.kind) {
    case "team":
      return <TeamInput value={value} onChange={onChange} dataset={dataset} label={label} />;
    case "map":
      return (
        <select className="slot" aria-label={label} value={value} onChange={(e) => onChange(e.target.value)}>
          {(catalog?.maps ?? [value]).map((m) => <option key={m}>{m}</option>)}
        </select>
      );
    case "tier":
      return (
        <select className="slot" aria-label={label} value={value} onChange={(e) => onChange(e.target.value)}>
          {(catalog?.tiers ?? [value]).map((t) => <option key={t}>{t}</option>)}
        </select>
      );
    case "format":
      return (
        <select className="slot" aria-label={label} value={value} onChange={(e) => onChange(e.target.value)}>
          {(slot.formats ?? ["bo3"]).map((f) => <option key={f} value={f}>{f.toUpperCase()}</option>)}
        </select>
      );
    case "number":
      return (
        <input className="slot number" type="number" inputMode="numeric" aria-label={label} min={slot.min}
          max={slot.max} value={value} onChange={(e) => onChange(e.target.value)} />
      );
    case "date":
      return (
        <input className="slot" type="date" aria-label={label} value={value}
          min={catalog?.from ?? undefined} max={catalog?.to ?? undefined} onChange={(e) => onChange(e.target.value)} />
      );
  }
}

/** A team box with suggestions from the server, most-played teams first. */
function TeamInput({ value, onChange, dataset, label }: { value: string; onChange: (v: string) => void;
  dataset: string | null; label: string }) {
  const listId = useId();
  const [hits, setHits] = useState<TeamHit[]>([]);
  const pending = useRef<AbortController | null>(null);

  useEffect(() => {
    const q = value.trim();
    if (q.length < 2) {
      setHits([]);
      return;
    }
    const timer = window.setTimeout(() => {
      pending.current?.abort();
      const controller = new AbortController();
      pending.current = controller;
      searchTeams(q, dataset, controller.signal).then(setHits).catch(() => {});
    }, 200);
    return () => window.clearTimeout(timer);
  }, [value, dataset]);

  return (
    <>
      <input className="slot team" type="text" list={listId} aria-label={label} value={value} autoComplete="off"
        spellCheck={false} onChange={(e) => onChange(e.target.value)} />
      <datalist id={listId}>
        {hits.map((h) => (
          <option key={h.name} value={h.name}>
            {(h.alias ? h.alias + " · " : "") + h.series + " series"}
          </option>
        ))}
      </datalist>
    </>
  );
}
