import { describe, it, expect } from "vitest";
import { addSection, effectiveSections, layoutToSave, moveField, removeSection } from "../../utils/lcLayout";

const obj = { fields: [{ key: "a" }, { key: "b" }, { key: "c" }, { key: "d" }] };

describe("lc layout", () => {
  it("shows every field when there is no layout", () => {
    const s = effectiveSections(obj);
    expect(s).toHaveLength(1);
    expect(s[0].fields).toEqual(["a", "b", "c", "d"]);
  });

  it("puts fields not named by any section after the sections, so a new field is never hidden", () => {
    const s = effectiveSections({ ...obj, layout: { sections: [{ title: "One", columns: 2, fields: ["c", "a"] }] } });
    expect(s[0]).toMatchObject({ title: "One", columns: 2, fields: ["c", "a"] });
    expect(s[1]).toMatchObject({ implicit: true, fields: ["b", "d"] });
  });

  it("ignores fields that no longer exist, repeated fields and bad column counts", () => {
    const s = effectiveSections({ ...obj, layout: { sections: [{ title: "X", columns: 9, fields: ["a", "ghost", "a"] }, { title: "Y", fields: ["a", "b"] }] } });
    expect(s[0]).toMatchObject({ columns: 1, fields: ["a"] });
    expect(s[1].fields).toEqual(["b"]);
  });

  it("moves a field between sections and to a position, without changing the input", () => {
    const start = effectiveSections({ ...obj, layout: { sections: [{ title: "One", columns: 1, fields: ["a", "b"] }, { title: "Two", columns: 1, fields: ["c"] }] } });
    const snapshot = JSON.stringify(start);
    const moved = moveField(start, "a", 1, 0);
    expect(moved[0].fields).toEqual(["b"]);
    expect(moved[1].fields).toEqual(["a", "c"]);
    expect(JSON.stringify(start)).toBe(snapshot);
    expect(moveField(start, "b", 0, 0)[0].fields).toEqual(["b", "a"]);
    expect(moveField(start, "a", 99, 0)).toBe(start);
  });

  it("does not store the implicit bucket, and a field dropped into it makes it real", () => {
    const start = effectiveSections({ ...obj, layout: { sections: [{ title: "One", columns: 1, fields: ["a"] }] } });
    expect(layoutToSave(start)).toEqual({ sections: [{ title: "One", columns: 1, fields: ["a"] }] });
    const moved = moveField(start, "a", 1, 0);
    expect(moved[1].implicit).toBeFalsy();
    expect(layoutToSave(moved).sections).toHaveLength(2);
  });

  it("adds sections before the leftover bucket, stops at 12, and keeps fields when a section is removed", () => {
    let s = effectiveSections({ ...obj, layout: { sections: [{ title: "One", columns: 1, fields: ["a"] }] } });
    s = addSection(s, "Two");
    expect(s.map((x) => x.title)).toEqual(["One", "Two", "Other fields"]);
    const removed = removeSection(s, 0);
    expect(removed.find((x) => x.implicit).fields).toContain("a");
    let many = [];
    for (let i = 0; i < 20; i++) many = addSection(many, `S${i}`);
    expect(many.filter((x) => !x.implicit)).toHaveLength(12);
  });
});
