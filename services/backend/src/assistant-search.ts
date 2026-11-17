export type SearchProvider = "exa" | "brave" | "tavily";
export type ResearchKind = "location" | "item_source" | "quest_objectives" | "other";
export interface SearchResult { title: string; url: string; snippet: string; }
export interface SearchResponse { provider: SearchProvider; query: string; results: SearchResult[]; calls: number; costUsd: number; }

const PRICES: Record<SearchProvider, number> = { exa: 0.004, brave: 0.005, tavily: 0.008 };
const record = (value: unknown): value is Record<string, unknown> => typeof value === "object" && value !== null && !Array.isArray(value);
export class SearchError extends Error {
  constructor(readonly provider: SearchProvider, message: string, readonly httpStatus?: number) { super(message); }
}
export function searchProvider(): SearchProvider {
  const provider = process.env.ASSISTANT_SEARCH_PROVIDER?.trim() || "exa";
  if (provider !== "exa" && provider !== "brave" && provider !== "tavily") throw new Error("Invalid ASSISTANT_SEARCH_PROVIDER");
  return provider;
}
export function searchPriceUsd(provider: SearchProvider = searchProvider()): number { return PRICES[provider]; }

export async function search(query: string, kind: ResearchKind = "other"): Promise<SearchResponse> {
  const provider = searchProvider();
  const trimmed = query.trim();
  if (!trimmed) throw new SearchError(provider, "Empty search query");
  const suffix: Record<ResearchKind, string> = {
    location: "coordinates confirmed UiMapID TomTom /way",
    item_source: "item recipe acquisition sources dropped by enemies contained in chests sold by vendors",
    quest_objectives: "quest objectives required items turn-in NPC",
    other: "",
  };
  const prefix = /^WoW Forever\b/i.test(trimmed) ? "" : "WoW Forever ";
  const typed = `${prefix}${trimmed}${suffix[kind] ? ` ${suffix[kind]}` : ""}`;
  // Brave's q contract is at most 600 characters and 75 words. Keep the full
  // conversational context in the caller; expose the actual submitted query here.
  let providerQuery = typed;
  if (provider === "brave") {
    const words = typed.split(/\s+/);
    const fixedPrefix = prefix.trim() ? ["WoW", "Forever"] : [];
    const fixedSuffix = suffix[kind] ? suffix[kind].split(/\s+/) : [];
    const content = words.slice(fixedPrefix.length, words.length - fixedSuffix.length);
    while ([...fixedPrefix, ...content, ...fixedSuffix].length > 75 || [...fixedPrefix, ...content, ...fixedSuffix].join(" ").length > 600) content.pop();
    providerQuery = [...fixedPrefix, ...content, ...fixedSuffix].join(" ");
  }
  const keyName = { exa: "EXA_API_KEY", brave: "BRAVE_SEARCH_API_KEY", tavily: "TAVILY_API_KEY" }[provider];
  const key = process.env[keyName]?.trim();
  if (!key) throw new SearchError(provider, `Missing ${keyName}`);
  let url: string; let init: RequestInit;
  if (provider === "exa") {
    url = "https://api.exa.ai/search";
    const objective = "Find reliable WoW Forever 1.60.1 evidence answering the query, distinguishing Forever from Classic, Retail and beta. For a location, include the named target, its map and percentage coordinates, and the confirmed UiMapID used by TomTom, never an AreaID. For an item or recipe, establish how it is obtained. For a quest, establish its exact objectives and turn-in NPC. Preserve source attribution and uncertainty.";
    init = { method: "POST", headers: { "x-api-key": key, "Content-Type": "application/json" }, body: JSON.stringify({ query: providerQuery, type: "lite", numResults: 5, objective, contents: { highlights: { query: `${providerQuery}\n${objective}`, maxCharacters: 600 } } }) };
  } else if (provider === "tavily") {
    url = "https://api.tavily.com/search";
    init = { method: "POST", headers: { Authorization: `Bearer ${key}`, "Content-Type": "application/json" }, body: JSON.stringify({ query: providerQuery, search_depth: "basic", max_results: 5, include_answer: false, include_raw_content: false, include_usage: true }) };
  } else {
    url = `https://api.search.brave.com/res/v1/web/search?${new URLSearchParams({ q: providerQuery, count: "5", extra_snippets: "true" })}`;
    init = { headers: { "X-Subscription-Token": key, Accept: "application/json" } };
  }
  let response: Response;
  try { response = await fetch(url, { ...init, signal: AbortSignal.timeout(30000) }); }
  catch { throw new SearchError(provider, "Search request failed"); }
  const data: unknown = await response.json().catch(() => null);
  if (!response.ok) throw new SearchError(provider, "Search provider rejected request", response.status);
  if (!record(data)) throw new SearchError(provider, "Invalid search response", response.status);
  const raw = provider === "brave" ? (record(data.web) ? data.web.results : []) : data.results;
  if (!Array.isArray(raw)) throw new SearchError(provider, "Invalid search results", response.status);
  const results: SearchResult[] = [];
  for (const item of raw.slice(0, 5)) {
    if (!record(item) || typeof item.url !== "string") continue;
    const parts: unknown[] = provider === "exa" ? (Array.isArray(item.highlights) ? item.highlights : [])
      : provider === "brave" ? [item.description, ...(Array.isArray(item.extra_snippets) ? item.extra_snippets : [])] : [item.content];
    results.push({ title: typeof item.title === "string" ? item.title : item.url, url: item.url, snippet: [...new Set(parts.filter((part): part is string => typeof part === "string"))].join("\n") });
  }
  let costUsd = PRICES[provider];
  if (provider === "exa" && record(data.costDollars) && typeof data.costDollars.total === "number" && Number.isFinite(data.costDollars.total) && data.costDollars.total >= 0) costUsd = data.costDollars.total;
  if (provider === "tavily" && record(data.usage) && typeof data.usage.credits === "number" && Number.isFinite(data.usage.credits) && data.usage.credits >= 0) costUsd *= data.usage.credits;
  return { provider, query: providerQuery, results, calls: 1, costUsd };
}
