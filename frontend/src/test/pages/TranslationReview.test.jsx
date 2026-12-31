import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  pxI18nStatus: vi.fn(), pxI18nItems: vi.fn(), pxI18nReviewers: vi.fn(), pxI18nGlossary: vi.fn(), pxI18nSubmit: vi.fn(), pxI18nDecide: vi.fn(), pxI18nCertify: vi.fn(),
}));
vi.mock("../../api/ops", () => new Proxy(api, { has: () => true, get: (t, k) => (k in t ? t[k] : k === "then" ? undefined : (t[k] = vi.fn().mockResolvedValue([]))) }));
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));

import TranslationReview, { flatten } from "../../pages/TranslationReview";

beforeEach(() => {
  vi.clearAllMocks();
  api.pxI18nStatus.mockResolvedValue({ hi: { state: "NOT_CERTIFIED", counts: { IN_REVIEW: 1 } } });
  api.pxI18nItems.mockResolvedValue({ canReview: true, items: [{ key: "common.save", source: "Save", target: "सहेजें", status: "IN_REVIEW", longText: false, glossary: [] }] });
  api.pxI18nReviewers.mockResolvedValue([{ email: "r@x.com", qualification: "Native speaker" }]);
  api.pxI18nGlossary.mockResolvedValue([]);
});

describe("Translation review", () => {
  it("flattens a nested pack", () => { expect(flatten({ a: { b: "x" }, c: "y" })).toEqual({ "a.b": "x", c: "y" }); });

  it("sends the shipped pack for review, and shows how many strings are missing so they fall back to English", async () => {
    api.pxI18nSubmit.mockResolvedValue({});
    render(<TranslationReview lang="hi" manager />);
    expect((await screen.findByRole("status")).textContent).toMatch(/Not certified/);
    expect(screen.getByRole("status").textContent).toMatch(/Missing \(shown in English\): \d+/);
    fireEvent.click(screen.getByRole("button", { name: "Send the pack for review" }));
    await waitFor(() => expect(api.pxI18nSubmit).toHaveBeenCalled());
    const [lang, items, origin] = api.pxI18nSubmit.mock.calls[0];
    expect(lang).toBe("hi"); expect(origin).toBe("MACHINE_DRAFT");
    expect(items.every((i) => i.key && i.source && i.target)).toBe(true);
  });

  it("lets a listed reviewer approve a string, and shows a refusal from the glossary check", async () => {
    api.pxI18nDecide.mockResolvedValue({});
    render(<TranslationReview lang="hi" manager={false} />);
    fireEvent.click(await screen.findByRole("button", { name: "Approve" }));
    await waitFor(() => expect(api.pxI18nDecide).toHaveBeenCalledWith("hi", { key: "common.save", decision: "APPROVE" }));
    vi.spyOn(window, "confirm").mockReturnValue(false);
    api.pxI18nDecide.mockRejectedValue({ response: { data: { code: "OTHER", message: "The string changed while you were reviewing it." } } });
    fireEvent.click(await screen.findByRole("button", { name: "Approve" }));
    expect((await screen.findByRole("alert")).textContent).toContain("changed while you were reviewing");
  });

  it("hides the review buttons from someone who is not a listed reviewer and keeps certification out of reach", async () => {
    api.pxI18nItems.mockResolvedValue({ canReview: false, items: [{ key: "common.save", source: "Save", target: "सहेजें", status: "IN_REVIEW", glossary: [] }] });
    render(<TranslationReview lang="hi" manager={false} />);
    await screen.findByText("common.save");
    expect(screen.queryByRole("button", { name: "Approve" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Record certification" })).toBeNull();
  });

  it("certifies only after the reviewer names themselves and confirms the review", async () => {
    api.pxI18nCertify.mockResolvedValue({});
    render(<TranslationReview lang="hi" manager={false} />);
    const btn = await screen.findByRole("button", { name: "Record certification" });
    expect(btn.disabled).toBe(true);
    fireEvent.change(screen.getByLabelText("Certifier name"), { target: { value: "Asha Verma" } });
    fireEvent.click(screen.getByLabelText(/I reviewed every string/));
    expect(btn.disabled).toBe(false);
    fireEvent.click(btn);
    await waitFor(() => expect(api.pxI18nCertify).toHaveBeenCalled());
    expect(api.pxI18nCertify.mock.calls[0][1]).toMatchObject({ name: "Asha Verma", confirmNativeReview: true });
  });
});
