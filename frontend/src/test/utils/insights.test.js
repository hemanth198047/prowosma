import { describe, it, expect } from "vitest";
import { rangeForPreset, filtersFromSearch, filtersToSearch, toApiParams, hasNarrowing, changeText, rangeDays, bucketLabel, pctOrNone } from "../../utils/insights";

const today = new Date(2026, 10, 29); // 29 Nov 2026 (local)

describe("date presets", () => {
  it("covers N whole days ending today, both ends included", () => {
    expect(rangeForPreset("7d", today)).toEqual({ from: "2026-11-23", to: "2026-11-29" });
    expect(rangeDays("2026-11-23", "2026-11-29")).toBe(7);
    expect(rangeForPreset("30d", today)).toEqual({ from: "2026-10-31", to: "2026-11-29" });
    expect(rangeForPreset("90d", today).to).toBe("2026-11-29");
  });
  it("runs quarter and year from their first day", () => {
    expect(rangeForPreset("quarter", today).from).toBe("2026-10-01");
    expect(rangeForPreset("year", today).from).toBe("2026-01-01");
  });
});

describe("filters in the URL", () => {
  it("defaults to 30 days with nothing narrowed", () => {
    const f = filtersFromSearch(new URLSearchParams(""), today);
    expect(f.preset).toBe("30d");
    expect(hasNarrowing(f)).toBe(false);
  });
  it("round-trips every filter and keeps unrelated params", () => {
    const f = { preset: "custom", from: "2026-01-05", to: "2026-02-01", projectId: "p1", teamId: "g1", priority: ["HIGH"], status: ["TODO", "DONE"] };
    const qs = filtersToSearch(f, new URLSearchParams("other=1"));
    expect(qs.get("other")).toBe("1");
    expect(filtersFromSearch(qs, today)).toEqual(f);
    expect(toApiParams(f)).toEqual({ from: "2026-01-05", to: "2026-02-01", projectId: "p1", teamId: "g1", priority: "HIGH", status: "TODO,DONE" });
  });
  it("ignores junk: bad preset, bad dates, reversed custom range", () => {
    expect(filtersFromSearch(new URLSearchParams("range=bogus"), today).preset).toBe("30d");
    expect(filtersFromSearch(new URLSearchParams("range=custom&from=nope&to=2026-01-01"), today).preset).toBe("30d");
    const r = filtersFromSearch(new URLSearchParams("range=custom&from=2026-03-01&to=2026-02-01"), today);
    expect([r.from, r.to]).toEqual(["2026-02-01", "2026-03-01"]);
  });
  it("leaves defaults out of the URL", () => {
    const qs = filtersToSearch(filtersFromSearch(new URLSearchParams(""), today));
    expect(qs.toString()).toBe("");
  });
});

describe("wording", () => {
  it("says so when there is nothing to compare to, rather than inventing a change", () => {
    expect(changeText({ current: 3, previous: 0, changePct: null }, 30)).toMatch(/Nothing to compare/);
    expect(changeText({ current: 0, previous: 0, changePct: null }, 30)).toMatch(/None/);
    expect(changeText({ current: 5, previous: 4, changePct: 25 }, 30)).toBe("Up 25% on the previous 30 days (4)");
  });
  it("shows No data rather than 0% for a missing rate", () => {
    expect(pctOrNone(null)).toBe("No data");
    expect(pctOrNone(0)).toBe("0%");
  });
  it("labels weeks and months", () => {
    expect(bucketLabel("2026-11-09", "week")).toBe("9 Nov");
    expect(bucketLabel("2026-11-01", "month")).toBe("Nov 2026");
  });
});
