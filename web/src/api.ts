// Types for the Result JSON (docs/result-json.md) and the API calls (docs/api.md). The browser never computes a
// number itself: everything shown comes from these responses.

export interface Diagnostic {
  code: string;
  message: string;
  hint: string | null;
  line: number | null;
  column: number | null;
  end_line?: number | null;
  end_column?: number | null;
}

export interface Ci {
  level: number;
  low: number;
  high: number;
  method: "wilson" | "cluster_bootstrap";
  resamples?: number;
  seed?: string;
}

export interface Baseline {
  coin_flip: number | null;
  strength: number | null;
  p_value: number | null;
  verdict: string;
}

export interface Stratum {
  elo_gap: { from: number | null; to: number | null };
  n: number;
  k: number;
  rate: number | null;
  expected: number | null;
}

export interface Numbers {
  n: number;
  k: number | null;
  rate: number | null;
  mean: number | null;
  ci: Ci | null;
  baseline: Baseline | null;
  strength_strata: Stratum[] | null;
}

export interface Group extends Numbers {
  key: Record<string, string | number | boolean> | null;
}

export interface Source {
  name: string;
  licence: string | null;
}

export interface ResultJson {
  cs2ql: string;
  query: { text: string; canonical: string | null; hash: string | null };
  errors?: Diagnostic[];
  dataset?: {
    version: string;
    date_range: { from: string; to: string } | null;
    sources: Source[];
  };
  grain?: "series" | "maps";
  rows_independent?: boolean;
  measure?: { kind: "rate" | "count" | "avg"; text: string };
  result?: Numbers;
  groups?: Group[];
  excluded?: { reason: string; rows: number }[];
  warnings: Diagnostic[];
  evidence?: {
    sql: string;
    params: (string | number)[];
    rows: { count: number; url: string; sql: string | null };
  };
  permalink?: string;
  computed_at?: string;
}

export interface MapRow {
  number: number;
  name: string;
  played: boolean;
  winner: string | null;
  rounds_a: number | null;
  rounds_b: number | null;
}

export interface EvidenceRow {
  series_id: number;
  team: string | null;
  map: number | null;
  hit: boolean | null;
  value: number | null;
  series: {
    date: string;
    event: string | null;
    tier: string | null;
    lan: boolean | null;
    format: string;
    team_a: string;
    team_b: string;
    maps_a: number;
    maps_b: number;
    winner: string;
    maps: MapRow[];
  };
}

export interface EvidencePage {
  available: boolean;
  total: number;
  offset: number;
  limit: number;
  rows: EvidenceRow[];
}

export interface Example {
  id: string;
  title: string;
  query: string;
  note: string;
}

export interface DatasetInfo {
  default: string | null;
  versions: {
    version: string;
    loaded_at: string;
    default: boolean;
    from: string | null;
    to: string | null;
    sources: Record<string, string | null>[];
  }[];
}

/** A refusal from the API (rate limit, too long, timeout...), with its message for the visitor. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

async function call<T>(path: string, init?: RequestInit, okStatuses: number[] = [200]): Promise<T> {
  let res: Response;
  try {
    res = await fetch(path, init);
  } catch {
    throw new ApiError(0, "network", "Can't reach the server. Check your connection and try again.");
  }
  const body = await res.json().catch(() => null);
  if (okStatuses.includes(res.status)) {
    return body as T;
  }
  const err = body?.error;
  throw new ApiError(res.status, err?.code ?? "http_" + res.status, err?.message ?? "The server answered " + res.status);
}

function post<T>(path: string, query: string, dataset: string | null, ok?: number[]): Promise<T> {
  return call<T>(
    path,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ query, dataset }),
    },
    ok,
  );
}

/** Runs a query. A query with errors comes back as 422 with a Result JSON holding them, which is not a failure. */
export const runQuery = (query: string, dataset: string | null) =>
  post<ResultJson>("/api/query", query, dataset, [200, 422]);

export const checkQuery = (query: string, dataset: string | null, signal?: AbortSignal) =>
  call<{ errors: Diagnostic[]; warnings: Diagnostic[] }>("/api/check", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ query, dataset }),
    signal,
  });

export const loadPermalink = (hash: string, version: string) =>
  call<ResultJson>(`/api/r/${encodeURIComponent(hash)}/${encodeURIComponent(version)}`);

export const loadRows = (permalink: string, offset: number, limit: number) =>
  call<EvidencePage>(`/api${permalink}/rows?offset=${offset}&limit=${limit}`);

export const loadExamples = () => call<{ examples: Example[] }>("/api/examples");

export const loadDatasets = () => call<DatasetInfo>("/api/datasets");

export interface TeamHit {
  name: string;
  alias?: string;
  series: number;
}

export interface CatalogInfo {
  version: string;
  maps: string[];
  tiers: string[];
  formats: string[];
  from: string | null;
  to: string | null;
}

const withDataset = (dataset: string | null, sep: string) =>
  dataset ? `${sep}dataset=${encodeURIComponent(dataset)}` : "";

/** Teams whose name or alias contains q, most-played first, for the question builder. */
export const searchTeams = (q: string, dataset: string | null, signal?: AbortSignal) =>
  call<TeamHit[]>(`/api/teams?q=${encodeURIComponent(q)}${withDataset(dataset, "&")}`, { signal });

/** The maps, tiers, formats and date range the question builder offers. */
export const loadCatalog = (dataset: string | null) =>
  call<CatalogInfo>(`/api/catalog${withDataset(dataset, "?")}`);
