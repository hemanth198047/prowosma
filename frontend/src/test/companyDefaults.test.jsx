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
    await waitFor(() => expect(api.saveCompanyDefaults).toHaveBeenCalledWith({ reminderGapHours: 48, providers: { payments: "STRIPE" }, stripeDestinationId: "d1" }));
    expect(await screen.findByText("Saved.")).toBeInTheDocument();
  });
  it("applies starter settings and says what was filled in", async () => {
    api.applyCompanyDefaults.mockResolvedValue({ ...base, applied: ["E-mail footer"], kept: [] });
    render(<CompanyDefaultsPanel canConfigure />);
    fireEvent.click(await screen.findByRole("button", { name: "Apply starter settings" }));
    expect(await screen.findByText(/Applied: E-mail footer/)).toBeInTheDocument();
  });
  it("is read-only without the right", async () => {
    render(<CompanyDefaultsPanel />);
    await screen.findByText(/only recorded/);
    expect(screen.queryByRole("button", { name: "Apply starter settings" })).toBeNull();
  });
});
