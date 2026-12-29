import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";

const api = vi.hoisted(() => ({ getSlaTiers: vi.fn(), saveSlaTiers: vi.fn(), listRecords: vi.fn() }));
vi.mock("../../api/crm", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import SlaTiersPanel from "../../pages/crm/SlaTiersPanel";

describe("Support tiers panel", () => {
  beforeEach(() => {
    api.getSlaTiers.mockReset().mockResolvedValue({ tiers: [{ name: "Gold", targets: { HIGH: { responseHours: 1, resolutionHours: 8 } } }], assignments: { c1: "Gold" } });
    api.saveSlaTiers.mockReset().mockImplementation((b) => Promise.resolve(b));
    api.listRecords.mockReset().mockResolvedValue({ items: [{ id: "c1", name: "Acme" }, { id: "c2", name: "Beta" }] });
  });
  it("shows the tiers and who is on them", async () => {
    render(<SlaTiersPanel />);
    expect(await screen.findByLabelText("Tier 1 name")).toHaveValue("Gold");
    expect(screen.getByLabelText("Tier 1 HIGH response hours")).toHaveValue(1);
    expect(await screen.findByLabelText("Tier for Acme")).toHaveValue("Gold");
    expect(screen.getByLabelText("Tier for Beta")).toHaveValue("");
  });
  it("saves whole-hour numbers, drops empty priorities, and keeps the assignments", async () => {
    render(<SlaTiersPanel />);
    fireEvent.change(await screen.findByLabelText("Tier 1 URGENT response hours"), { target: { value: "1" } });
    fireEvent.change(screen.getByLabelText("Tier 1 URGENT resolution hours"), { target: { value: "2" } });
    fireEvent.change(await screen.findByLabelText("Tier for Beta"), { target: { value: "Gold" } });
    fireEvent.click(screen.getByRole("button", { name: "Save support tiers" }));
    await waitFor(() => expect(api.saveSlaTiers).toHaveBeenCalledTimes(1));
    const sent = api.saveSlaTiers.mock.calls[0][0];
    expect(sent.tiers[0].targets).toEqual({ HIGH: { responseHours: 1, resolutionHours: 8 }, URGENT: { responseHours: 1, resolutionHours: 2 } });
    expect(sent.assignments).toEqual({ c1: "Gold", c2: "Gold" });
  });
  it("removing a tier also takes its companies off it", async () => {
    render(<SlaTiersPanel />);
    fireEvent.click(await screen.findByRole("button", { name: "Remove tier" }));
    fireEvent.click(screen.getByRole("button", { name: "Save support tiers" }));
    await waitFor(() => expect(api.saveSlaTiers).toHaveBeenCalledWith({ tiers: [], assignments: {} }));
  });
  it("says so when it cannot load", async () => {
    api.getSlaTiers.mockRejectedValue(new Error("x"));
    render(<SlaTiersPanel />);
    expect(await screen.findByRole("alert")).toHaveTextContent("Couldn't load");
  });
});
