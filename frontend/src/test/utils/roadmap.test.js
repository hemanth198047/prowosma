import { describe, it, expect } from "vitest";
import { roadmapRows } from "../../utils/roadmap";

describe("roadmapRows", () => {
  it("places sprints and releases on one scale, earliest first, as percentages of the whole span", () => {
    const r = roadmapRows({ sprints: [{ name: "S2", startsOn: "2027-01-11", endsOn: "2027-01-20", status: "PLANNED" }, { name: "S1", startsOn: "2027-01-01", endsOn: "2027-01-10", status: "CLOSED" }], releases: [{ version: "1.0", targetOn: "2027-01-20", status: "PLANNED" }] });
    expect(r.rows.map((x) => x.label)).toEqual(["S1", "S2", "1.0"]);
    expect(r.rows[0].left).toBe(0);
    expect(r.rows[1].left).toBeCloseTo(50, 5);                 // day 10 of 20
    expect(r.rows[1].left + r.rows[1].width).toBeCloseTo(100, 5);
    expect(r.from).toBe("2027-01-01"); expect(r.to).toBe("2027-01-20");
  });
  it("lists items without usable dates instead of guessing a place for them", () => {
    const r = roadmapRows({ sprints: [{ name: "Odd", startsOn: "2027-02-10", endsOn: "2027-02-01" }, { name: "None" }], releases: [{ version: "2.0" }] });
    expect(r.rows).toEqual([]); expect(r.undated.map((u) => u.label).sort()).toEqual(["2.0", "None", "Odd"]);
  });
  it("keeps a single-day release visible", () => {
    const r = roadmapRows({ releases: [{ version: "1.1", targetOn: "2027-03-01" }, { version: "1.2", targetOn: "2027-06-01" }] });
    expect(r.rows[0].width).toBeGreaterThanOrEqual(1.5);
  });
});
