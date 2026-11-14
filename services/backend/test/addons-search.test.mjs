import assert from "node:assert/strict";
import test from "node:test";
import { routeAddonSearch } from "../dist/src/addons.js";

async function invoke(request, fetcher, apiKey = "test-key") {
  const calls = [];
  const response = {
    code: undefined,
    body: undefined,
    status(code) { this.code = code; return this; },
    setHeader() {},
    json(body) { this.body = body; },
  };
  await routeAddonSearch(request, response, {
    apiKey,
    fetcher: async (url, init) => {
      calls.push({ url, init });
      return fetcher(url, init);
    },
  });
  return { code: response.code, body: response.body, calls };
}

function unexpectedFetch() {
  throw new Error("Unexpected upstream request");
}

test("search trims and encodes query, reports install availability and preserves pagination", async () => {
  const result = await invoke({ method: "GET", query: { query: "  bags & bank  ", index: "20" } }, () => Response.json({
    data: [
      { id: 1, name: "Allowed", allowModDistribution: true },
      { id: 2, name: "Not distributed", allowModDistribution: false },
    ],
    pagination: { index: 20, pageSize: 20, resultCount: 2, totalCount: 50 },
  }));
  assert.equal(result.code, 200);
  assert.deepEqual(result.body, {
    projects: [
      { id: 1, name: "Allowed", summary: "", authors: [], websiteUrl: "", canAutoInstall: true, downloadCount: null, updatedAt: null, rating: null },
      { id: 2, name: "Not distributed", summary: "", authors: [], websiteUrl: "", canAutoInstall: false, downloadCount: null, updatedAt: null, rating: null },
    ],
    index: 20,
    nextIndex: 22,
  });
  assert.equal(result.calls.length, 1);
  assert.equal(result.calls[0].url, "https://api.curseforge.com/v1/mods/search?gameId=1&searchFilter=bags%20%26%20bank&sortField=1&sortOrder=desc&index=20&pageSize=20");
  assert.equal(result.calls[0].init.headers.get("x-api-key"), "test-key");
});

test("search rejects unsupported methods without calling upstream", async () => {
  const result = await invoke({ method: "POST", query: { query: "bags" } }, unexpectedFetch);
  assert.equal(result.code, 405);
  assert.deepEqual(result.body, { error: "method-not-allowed" });
  assert.equal(result.calls.length, 0);
});

test("search rejects an empty query without calling upstream", async () => {
  const result = await invoke({ method: "GET", query: { query: "  " } }, unexpectedFetch);
  assert.equal(result.code, 400);
  assert.deepEqual(result.body, { error: "invalid-query" });
  assert.equal(result.calls.length, 0);
});

test("search rejects a negative index without calling upstream", async () => {
  const result = await invoke({ method: "GET", query: { query: "bags", index: "-1" } }, unexpectedFetch);
  assert.equal(result.code, 400);
  assert.deepEqual(result.body, { error: "invalid-index" });
  assert.equal(result.calls.length, 0);
});

test("search reports missing configuration without reading a real key or calling upstream", async () => {
  const result = await invoke({ method: "GET", query: { query: "bags" } }, unexpectedFetch, "");
  assert.equal(result.code, 503);
  assert.deepEqual(result.body, { error: "service-not-configured" });
  assert.equal(result.calls.length, 0);
});

test("search translates a transport failure to the existing upstream error", async () => {
  const result = await invoke({ method: "GET", query: { query: "bags" } }, () => {
    throw new Error("Simulated transport failure");
  });
  assert.equal(result.code, 502);
  assert.deepEqual(result.body, { error: "upstream-unavailable" });
  assert.equal(result.calls.length, 1);
});

test("search rejects upstream pagination inconsistent with the request", async () => {
  const result = await invoke({ method: "GET", query: { query: "bags" } }, () => Response.json({
    data: [],
    pagination: { index: 1, pageSize: 20, resultCount: 0, totalCount: 0 },
  }));
  assert.equal(result.code, 502);
  assert.deepEqual(result.body, { error: "upstream-invalid-response" });
  assert.equal(result.calls.length, 1);
});
