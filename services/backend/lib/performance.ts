import { createHash } from "node:crypto";

export const canonical = (v: any): string => Array.isArray(v) ? `[${v.map(canonical).join(",")}]` : v !== null && typeof v === "object" ? `{${Object.keys(v).sort().map(k => `${JSON.stringify(k)}:${canonical(v[k])}`).join(",")}}` : JSON.stringify(v);
export const digest = (v: any): string => createHash("sha256").update(canonical(v)).digest("hex");
const known = (v: any): boolean => v !== undefined && v !== null && v !== "" && (typeof v !== "string" || v.toLowerCase() !== "unknown") && (typeof v !== "object" || Object.values(v).every(known));
export function configuration(r: any): { known: boolean; value: string } {
  const game = Object.fromEntries(Object.entries(r.context.game).filter(([k]) => !/driver/i.test(k)));
  const value = { app: r.context.app, build: r.context.build, source: r.metrics.source, device: r.context.device, game };
  return { value: canonical(value), known: known(value) && ["clientBuild", "gpu", "config"].every(k => k in game) };
}
export function driver(r: any): any { return Object.fromEntries(Object.entries(r.context.game).filter(([k]) => /driver/i.test(k))); }
export function driverKnown(r: any): boolean { const d = driver(r); return Object.keys(d).length > 0 && known(d); }
export function percentile(h: number[], p: number): number {
  const count = h.reduce((a, b) => a + b, 0);
  if (!count) return 0;
  let sum = 0;
  for (let i = 0; i < h.length; i++) { sum += h[i]!; if (sum >= Math.ceil(count * p)) return i === 1001 ? 1001 : i + 1; }
  return 1001;
}
export function combine(reports: any[]): any {
  const histogram = Array<number>(1002).fill(0);
  let durationMs = 0, frameCount = 0, intervalCount = 0, totalFrameTimeNs = 0, stuttersOver50ms = 0, stuttersOver100ms = 0, samples = 0, fpsSum = 0, fpsSquaredSum = 0;
  for (const r of reports) {
    const m = r.metrics;
    for (let i = 0; i < 1002; i++) histogram[i] = histogram[i]! + m.histogram[i];
    durationMs += m.durationMs; frameCount += m.frameCount; intervalCount += m.intervalCount; totalFrameTimeNs += m.totalFrameTimeNs;
    stuttersOver50ms += m.stuttersOver50ms; stuttersOver100ms += m.stuttersOver100ms;
    samples += m.samples ?? 1; fpsSum += m.fpsSum ?? m.fps; fpsSquaredSum += m.fpsSquaredSum ?? m.fps * m.fps;
  }
  return { source: reports[0]?.metrics.source ?? "unknown", durationMs, frameCount, intervalCount, totalFrameTimeNs, histogram, stuttersOver50ms, stuttersOver100ms, fps: totalFrameTimeNs ? intervalCount * 1e9 / totalFrameTimeNs : 0, p50Ms: percentile(histogram, .5), p95Ms: percentile(histogram, .95), p99Ms: percentile(histogram, .99), samples, fpsSum, fpsSquaredSum, intervalFpsStdDev: samples ? Math.sqrt(Math.max(0, fpsSquaredSum / samples - (fpsSum / samples) ** 2)) : 0, hours: durationMs / 3600000, percentileOverflowLowerBoundMs: 1001 };
}
export function comparison(current: any[], reference: any[], complete: boolean): any {
  const groups = new Map<string, { current: any[]; reference: any[] }>();
  for (const [side, reports] of [["current", current], ["reference", reference]] as const) for (const r of reports) {
    const key = configuration(r).value;
    if (!groups.has(key)) groups.set(key, { current: [], reference: [] });
    groups.get(key)![side].push(r);
  }
  return { complete, note: "Observational application-update timing, not GPU presentation or causal A/B proof. Percentiles are histogram upper-bin estimates; overflow is a lower bound. Variability is across uploaded intervals.", groups: [...groups].map(([config, g]) => {
    const summarize = (rs: any[]) => [...new Set(rs.map(r => canonical(driver(r))))].map(d => { const selected = rs.filter(r => canonical(driver(r)) === d); return { driver: JSON.parse(d), metrics: combine(selected), sessions: new Set(selected.flatMap(r => r.sessionKeys ?? [r.sessionId])).size }; });
    const a = summarize(g.current), b = summarize(g.reference);
    const comparable = complete && [...g.current, ...g.reference].every(r => configuration(r).known && driverKnown(r));
    return { configuration: JSON.parse(config), current: a, reference: b, status: comparable && a.length && b.length ? "descriptive" : "inconclusive", directions: comparable ? a.flatMap(now => b.map(before => ({ currentDriver: now.driver, referenceDriver: before.driver, status: now.sessions >= 2 && before.sessions >= 2 && now.metrics.durationMs >= 1200000 && before.metrics.durationMs >= 1200000 ? now.metrics.fps > before.metrics.fps && now.metrics.p95Ms <= before.metrics.p95Ms && now.metrics.p99Ms <= before.metrics.p99Ms ? "possible-improvement" : now.metrics.fps < before.metrics.fps && now.metrics.p95Ms >= before.metrics.p95Ms && now.metrics.p99Ms >= before.metrics.p99Ms ? "possible-regression" : "inconclusive" : "inconclusive" }))) : [], directionalMinimum: { sessionsPerSide: 2, durationMsPerSide: 1200000 } };
  }) };
}
