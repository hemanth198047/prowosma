import { describe, it, expect } from "vitest";
import { stripNullItems } from "../../utils/cleanResponse";

describe("lists from the server", () => {
  it("drops null entries from lists of records, at any depth", () => {
    const d = { data: [null, { id: 1, kids: [null, { id: 2 }] }, undefined, { id: 3 }] };
    expect(stripNullItems(d)).toEqual({ data: [{ id: 1, kids: [{ id: 2 }] }, { id: 3 }] });
  });
  it("never changes arrays where the position matters", () => {
    const d = { rows: [["a", null, 3]], series: [1, null, 3], tags: ["x", null], mixed: [{ id: 1 }, 5, null], labels: [null, null] };
    const copy = JSON.parse(JSON.stringify(d));
    expect(stripNullItems(d)).toEqual(copy);
    expect(d.rows[0]).toHaveLength(3); expect(d.series).toHaveLength(3);
  });
  it("returns the same object, and leaves plain values, dates and odd bodies alone", () => {
    const arr = [null, { a: 1 }];
    expect(stripNullItems(arr)).toBe(arr);
    expect(stripNullItems("text")).toBe("text");
    expect(stripNullItems(null)).toBeNull();
    const date = new Date(0); expect(stripNullItems({ d: date }).d).toBe(date);
  });
  it("does not run away on a very deep body", () => {
    let deep = []; for (let i = 0; i < 200; i += 1) deep = [deep, null];
    expect(() => stripNullItems(deep)).not.toThrow();
  });
});
