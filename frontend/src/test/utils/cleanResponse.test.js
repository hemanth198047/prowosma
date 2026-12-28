import { describe, it, expect } from "vitest";
import { stripNullItems } from "../../utils/cleanResponse";

describe("lists from the server", () => {
  it("drops null entries at any depth and keeps everything else as it is", () => {
    const d = { data: [null, { id: 1, tags: ["a", null, "b"], kids: [null, { id: 2 }] }, undefined, 0, "", false] };
    expect(stripNullItems(d)).toEqual({ data: [{ id: 1, tags: ["a", "b"], kids: [{ id: 2 }] }, 0, "", false] });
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
