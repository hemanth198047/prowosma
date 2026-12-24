import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({ getLeadForm: vi.fn(), submitLeadForm: vi.fn() }));
vi.mock("../../../api/crm", () => api);
import LeadFormPage from "../../../pages/crm/LeadFormPage";

const page = () => render(<MemoryRouter initialEntries={["/lead-form/abc"]}><Routes><Route path="/lead-form/:key" element={<LeadFormPage />} /></Routes></MemoryRouter>);
beforeEach(() => { Object.values(api).forEach((f) => f.mockReset()); });

describe("LeadFormPage as a landing page", () => {
  it("shows the headline, paragraphs and button text, and shows page text as plain text", async () => {
    api.getLeadForm.mockResolvedValue({ name: "Spring form", pageHeadline: "Get a free demo", pageBody: "<b>Bold?</b>\n\nSecond paragraph", buttonText: "Book now", requireConsent: true, consentText: "I agree" });
    page();
    expect(await screen.findByRole("heading", { name: "Get a free demo" })).toBeInTheDocument();
    expect(screen.getByText("<b>Bold?</b>")).toBeInTheDocument();     // shown literally, never turned into HTML
    expect(screen.getByText("Second paragraph")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Book now" })).toBeInTheDocument();
  });
  it("a plain form still shows its name and the default button", async () => {
    api.getLeadForm.mockResolvedValue({ name: "Contact us", requireConsent: false, consentText: "I agree" });
    page();
    expect(await screen.findByRole("heading", { name: "Contact us" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Send" })).toBeInTheDocument();
  });
});
