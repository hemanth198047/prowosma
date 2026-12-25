import { describe, it, expect, vi } from "vitest";
import { treeLayout } from "../../utils/boardLayout";
import { svgToPng } from "../../utils/svgToPng";

const node = (id, x, y) => ({ id, type: "STICKY", x, y, w: 100, h: 60 });
const link = (id, from, to) => ({ id, type: "CONNECTOR", from, to });
const els = (...l) => Object.fromEntries(l.map((e) => [e.id, e]));

describe("treeLayout", () => {
  it("puts children to the right of their parent, one column per level, and never moves the root", () => {
    const e = els(node("r", 0, 0), node("a", 500, 500), node("b", 9, 9), node("c", 1, 1), link("1", "r", "a"), link("2", "r", "b"), link("3", "a", "c"));
    const m = Object.fromEntries(treeLayout(e, "r").map((p) => [p.id, p]));
    expect(m.r).toBeUndefined();
    expect(m.a.x).toBe(180); expect(m.b.x).toBe(180); expect(m.c.x).toBe(360);
    expect(m.a.y).toBeLessThan(m.b.y);                                    // siblings are stacked, not on top of each other
    expect(Math.abs(m.b.y - m.a.y)).toBeGreaterThanOrEqual(60 + 24);
  });
  it("leaves unconnected items alone and survives loops and a node reached twice", () => {
    const e = els(node("r", 0, 0), node("a", 5, 5), node("lonely", 700, 700), link("1", "r", "a"), link("2", "a", "r"), link("3", "r", "a"));
    const ids = treeLayout(e, "r").map((p) => p.id);
    expect(ids).toEqual(["a"]);
  });
  it("returns nothing for a missing root or a connector as root", () => {
    const e = els(node("r", 0, 0), link("1", "r", "r"));
    expect(treeLayout(e, "nope")).toEqual([]);
    expect(treeLayout(e, "1")).toEqual([]);
  });
  it("returns nothing when everything is already in place", () => {
    const e = els(node("r", 0, 0), node("a", 180, 0), link("1", "r", "a"));
    expect(treeLayout(e, "r")).toEqual([]);
  });
});

describe("svgToPng", () => {
  it("draws the picture at double size on a background and returns the PNG, releasing the temporary address", async () => {
    document.body.innerHTML = '<svg id="s"><rect width="10" height="10"/></svg>';
    const svgEl = document.getElementById("s"); svgEl.getBoundingClientRect = () => ({ width: 300, height: 200 });
    const calls = []; const ctx = { fillRect: (...a) => calls.push(["fill", ...a]), drawImage: (...a) => calls.push(["draw", a[1], a[2], a[3], a[4]]), set fillStyle(v) { calls.push(["style", v]); } };
    const canvas = { getContext: () => ctx, toBlob: (cb) => cb(new Blob(["png"], { type: "image/png" })) };
    const img = {}; const urlApi = { createObjectURL: vi.fn(() => "blob:x"), revokeObjectURL: vi.fn() };
    const p = svgToPng(svgEl, { makeImage: () => img, makeCanvas: () => canvas, urlApi });
    await Promise.resolve(); img.onload();
    const blob = await p;
    expect(blob.type).toBe("image/png");
    expect(canvas.width).toBe(600); expect(canvas.height).toBe(400);
    expect(calls).toContainEqual(["draw", 0, 0, 600, 400]);
    expect(urlApi.revokeObjectURL).toHaveBeenCalledWith("blob:x");
  });
  it("reports a clear error when the picture cannot be drawn", async () => {
    document.body.innerHTML = '<svg id="s"></svg>'; const svgEl = document.getElementById("s"); svgEl.getBoundingClientRect = () => ({ width: 10, height: 10 });
    const img = {}; const urlApi = { createObjectURL: () => "blob:y", revokeObjectURL: vi.fn() };
    const p = svgToPng(svgEl, { makeImage: () => img, makeCanvas: () => ({}), urlApi });
    await Promise.resolve(); img.onerror();
    await expect(p).rejects.toThrow("could not be drawn");
    expect(urlApi.revokeObjectURL).toHaveBeenCalled();
  });
});
