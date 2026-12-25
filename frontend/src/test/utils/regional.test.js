import { describe, it, expect } from "vitest";
import { checkPhone, checkPostal, formatAddress } from "../../utils/regional";

describe("checkPhone", () => {
  it("accepts well-formed numbers and gives the international form", () => {
    expect(checkPhone("+91 98765 43210")).toMatchObject({ ok: true, country: "IN", e164: "+919876543210" });
    expect(checkPhone("+1 (415) 555-0100")).toMatchObject({ ok: true, country: "US", e164: "+14155550100" });
    expect(checkPhone("098765 43210", "IN")).toMatchObject({ ok: true, e164: "+919876543210" });
  });
  it("explains what is wrong", () => {
    expect(checkPhone("+91 11 2345 6789")).toMatchObject({ ok: true, e164: "+911123456789" });   // landline codes start with 1-5
    expect(checkPhone("+91 98765").message).toContain("10 digits");
    expect(checkPhone("98765 43210").message).toContain("Start with +");
    expect(checkPhone("+91 98765 4321x").message).toContain("digits");
  });
  it("falls back to the general rule for other countries and says so", () => {
    const r = checkPhone("+81 3 1234 5678"); expect(r.ok).toBe(true); expect(r.note).toContain("not recognised");
    expect(checkPhone("+999 12").ok).toBe(false);
  });
  it("treats an empty field as fine", () => { expect(checkPhone("  ").ok).toBe(true); });
});

describe("checkPostal", () => {
  it("checks the shape per country", () => {
    expect(checkPostal("IN", "560001").ok).toBe(true); expect(checkPostal("IN", "060001").ok).toBe(false); expect(checkPostal("IN", "56001").ok).toBe(false);
    expect(checkPostal("US", "94105-1234").ok).toBe(true); expect(checkPostal("GB", "SW1A 1AA").ok).toBe(true); expect(checkPostal("CA", "K1A 0B1").ok).toBe(true);
    expect(checkPostal("AE", "12345").ok).toBe(false); expect(checkPostal("AE", "").ok).toBe(true);
    expect(checkPostal("ZZ", "anything")).toEqual({ ok: true, known: false });
  });
});

describe("formatAddress", () => {
  it("writes each country's order", () => {
    expect(formatAddress("IN", { line1: "12 MG Road", city: "Bengaluru", state: "Karnataka", postal: "560001" })).toBe("12 MG Road\nBengaluru\nKarnataka\n560001\nIndia");
    expect(formatAddress("US", { line1: "1 Main St", city: "Austin", state: "TX", postal: "78701" })).toBe("1 Main St\nAustin, TX 78701\nUnited States");
    expect(formatAddress("DE", { line1: "Hauptstr. 1", city: "Berlin", postal: "10115" })).toBe("Hauptstr. 1\n10115 Berlin\nGermany");
  });
  it("copes with missing parts and unknown countries", () => {
    expect(formatAddress("ZZ", { line1: "x", city: "y" })).toBe("x\ny");
    expect(formatAddress("US", { city: "Austin" })).toBe("Austin\nUnited States");
  });
});
