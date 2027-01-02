import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";

const api = vi.hoisted(() => ({ getCompanyDefaults: vi.fn(), saveCompanyDefaults: vi.fn(), applyCompanyDefaults: vi.fn() }));
vi.mock("../api/crm", () => api);
import CompanyDefaultsPanel from "../pages/crm/CompanyDefaultsPanel";

const base = { reminderGapHours: 72, providers: {}, stripeDestinations: [{ id: "d1", name: "Stripe test" }], providerNote: "These choices are only recorded." };
beforeEach(() => { vi.clearAllMocks(); api.getCompanyDefaults.mockResolvedValue(base); });

describe("CompanyDefaultsPanel", () => {
  it("saves the reminder gap and a provider choice", async () => {
    api.saveCompanyDefaults.mockResolvedValue({ ...base, providers: { payments: "STRIPE" } });
    render(<CompanyDefaultsPanel canConfigure />);
    expect(await screen.findByText(/only recorded/)).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText(/Payments/), { target: { value: "STRIPE" } });
    fireEvent.change(screen.getByLabelText(/Stripe \(test mode\) connection/), { target: { value: "d1" } });
    fireEvent.change(screen.getByLabelText(/Hours between/), { target: { value: "48" } });
    fireEvent.submit(screen.getByRole("form", { name: "Company settings" }));
    await waitFor(() => expect(api.saveCompanyDefaults).toHaveBeenCalledWith({ reminderGapHours: 48, providers: { payments: "STRIPE" }, stripeDestinationId: "d1", whatsapp: { destinationId: "", phoneNumberId: "", templateName: "", languageCode: "en", enabled: false, confirmOptIn: false } }));
    expect(await screen.findByText("Saved.")).toBeInTheDocument();
  });
  it("applies starter settings and says what was filled in", async () => {
    api.applyCompanyDefaults.mockResolvedValue({ ...base, applied: ["E-mail footer"], kept: [] });
    render(<CompanyDefaultsPanel canConfigure />);
    fireEvent.click(await screen.findByRole("button", { name: "Apply starter settings" }));
    expect(await screen.findByText(/Applied: E-mail footer/)).toBeInTheDocument();
  });
  it("sends the WhatsApp connection with the opt-in confirmation when switched on", async () => {
    api.getCompanyDefaults.mockResolvedValue({ ...base, whatsapp: { destinations: [{ id: "w1", name: "Meta" }], languageCode: "en" } });
    api.saveCompanyDefaults.mockResolvedValue(base);
    render(<CompanyDefaultsPanel canConfigure />);
    await screen.findByText(/only recorded/);
    await screen.findByRole("option", { name: "Meta" });
    fireEvent.change(screen.getByLabelText("Connection"), { target: { value: "w1" } });
    fireEvent.change(screen.getByLabelText("Phone-number id"), { target: { value: "1029384756" } });
    fireEvent.change(screen.getByLabelText("Approved template name"), { target: { value: "promo_update" } });
    fireEvent.click(screen.getByLabelText(/I confirm the people I message opted in/));
    fireEvent.click(screen.getByLabelText(/Send WhatsApp messages for real/));
    fireEvent.submit(screen.getByRole("form", { name: "Company settings" }));
    await waitFor(() => expect(api.saveCompanyDefaults).toHaveBeenCalledWith(expect.objectContaining({ whatsapp: { destinationId: "w1", phoneNumberId: "1029384756", templateName: "promo_update", languageCode: "en", enabled: true, confirmOptIn: true } })));
  });
  it("is read-only without the right", async () => {
    render(<CompanyDefaultsPanel />);
    await screen.findByText(/only recorded/);
    expect(screen.queryByRole("button", { name: "Apply starter settings" })).toBeNull();
  });
});
