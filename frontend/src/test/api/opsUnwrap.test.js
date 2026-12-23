import { describe, it, expect } from "vitest";
import { unwrap } from "../../api/ops";

describe("ops unwrap", () => {
  it("leaves a Blob and an ArrayBuffer alone", () => {
    const b = new Blob(["x"]); expect(unwrap({ data: b })).toBe(b);
    const a = new ArrayBuffer(4); expect(unwrap({ data: a })).toBe(a);
  });
  it("turns an empty object into an empty list and keeps normal data", () => {
    expect(unwrap({ data: {} })).toEqual([]);
    expect(unwrap({ data: { a: 1 } })).toEqual({ a: 1 });
    expect(unwrap({ data: [1] })).toEqual([1]);
    expect(unwrap({ data: "a,b" })).toBe("a,b");
  });
  it("refuses null and a rate-limit body, but not a result that has an error field", () => {
    expect(() => unwrap({ data: null })).toThrow();
    expect(() => unwrap({ data: { error: "Too many requests", retryAfterSeconds: 60 } })).toThrow();
    expect(unwrap({ data: { ok: true, error: "partial warning" } })).toEqual({ ok: true, error: "partial warning" });
  });
});
