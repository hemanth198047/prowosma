import { describe, it, expect, beforeEach } from "vitest";
import client from "../../api/client";

// Drives the real axios client (interceptors included) with a fake network.
function network(script) {
  const calls = [];
  client.defaults.adapter = async (config) => {
    const step = script[Math.min(calls.length, script.length - 1)];
    calls.push(`${config.method} ${config.url}`);
    if (step === "drop") { const e = new Error("Network Error"); e.code = "ERR_NETWORK"; e.config = config; throw e; }
    if (step !== 200) { const e = new Error(`status ${step}`); e.config = config; e.response = { status: step, data: {}, headers: {}, config }; throw e; }
    return { data: { ok: true }, status: 200, statusText: "OK", headers: { "content-type": "application/json" }, config };
  };
  return calls;
}
let n = 0;
const url = () => `/retry-test-${(n += 1)}`;

describe("reads are tried again while the server restarts or the connection drops", () => {
  beforeEach(() => { sessionStorage.clear(); });
  it("503, 503, then 200: the page gets its data and never sees an error", async () => {
    const calls = network([503, 503, 200]);
    const res = await client.get(url());
    expect(res.data).toEqual({ ok: true });
    expect(calls).toHaveLength(3);
  });
  it("a dropped connection is tried again too", async () => {
    const calls = network(["drop", 200]);
    await expect(client.get(url())).resolves.toBeTruthy();
    expect(calls).toHaveLength(2);
  });
  it("gives up after two retries and then reports the failure", async () => {
    const calls = network([502]);
    await expect(client.get(url())).rejects.toMatchObject({ response: { status: 502 } });
    expect(calls).toHaveLength(3);
  });
  it("never repeats a write by itself", async () => {
    const calls = network([503]);
    await expect(client.post(url(), { a: 1 })).rejects.toBeTruthy();
    expect(calls).toHaveLength(1);
    const calls2 = network(["drop"]);
    await expect(client.put(url(), {})).rejects.toBeTruthy();
    expect(calls2).toHaveLength(1);
  });
  it("does not retry an answer that will not change (404, 403, 500)", async () => {
    for (const status of [404, 403, 500]) {
      const calls = network([status]);
      await expect(client.get(url())).rejects.toMatchObject({ response: { status } });
      expect(calls).toHaveLength(1);
    }
  });
});

describe("what pages receive", () => {
  it("a null entry inside a list never reaches the page", async () => {
    client.defaults.adapter = async (config) => ({ data: { data: [null, { id: 1 }, null] }, status: 200, statusText: "OK", headers: { "content-type": "application/json" }, config });
    const res = await client.get(`/null-list-${Date.now()}`);
    expect(res.data.data).toEqual([{ id: 1 }]);
  });
  it("a table row with an empty cell keeps its columns", async () => {
    client.defaults.adapter = async (config) => ({ data: { rows: [["Jan", null, 300]], series: [5, null, 7] }, status: 200, statusText: "OK", headers: { "content-type": "application/json" }, config });
    const res = await client.get(`/rows-${Date.now()}`);
    expect(res.data.rows).toEqual([["Jan", null, 300]]);
    expect(res.data.series).toEqual([5, null, 7]);
  });
});
