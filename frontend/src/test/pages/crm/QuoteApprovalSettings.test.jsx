import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getQuoteSettings: vi.fn(), setQuoteSettings: vi.fn() }));
vi.mock("../../../api/crm", () => api);
import QuoteApprovalSettings from "../../../pages/crm/QuoteApprovalSettings";

beforeEach(() => {
  Object.values(api).forEach((f) => f.mockReset());
  api.getQuoteSettings.mockResolvedValue({ firstApprovalDiscountPct: 15, secondApprovalDiscountPct: null });
});

describe("QuoteApprovalSettings", () => {
  it("saves a threshold typed by an administrator", async () => {
    api.setQuoteSettings.mockResolvedValue({ firstApprovalDiscountPct: 15, secondApprovalDiscountPct: 30 });
    render(<QuoteApprovalSettings canConfigure />);
    fireEvent.change(await screen.findByLabelText(/Second approver above/), { target: { value: "30" } });
    fireEvent.submit(screen.getByRole("form", { name: "Second approver" }));
    await waitFor(() => expect(api.setQuoteSettings).toHaveBeenCalledWith("30"));
    expect(await screen.findByText(/above 30% need two different approvers/)).toBeInTheDocument();
  });
  it("a blank box turns the second approver off", async () => {
    api.getQuoteSettings.mockResolvedValue({ firstApprovalDiscountPct: 15, secondApprovalDiscountPct: 30 });
    api.setQuoteSettings.mockResolvedValue({ firstApprovalDiscountPct: 15, secondApprovalDiscountPct: null });
    render(<QuoteApprovalSettings canConfigure />);
    fireEvent.change(await screen.findByLabelText(/Second approver above/), { target: { value: "" } });
    fireEvent.submit(screen.getByRole("form", { name: "Second approver" }));
    await waitFor(() => expect(api.setQuoteSettings).toHaveBeenCalledWith(null));
    expect(await screen.findByText(/One approval is enough/)).toBeInTheDocument();
  });
  it("shows the server's reason when the value is refused", async () => {
    api.setQuoteSettings.mockRejectedValue({ response: { data: { message: "The second approver threshold must be above 15%." } } });
    render(<QuoteApprovalSettings canConfigure />);
    fireEvent.change(await screen.findByLabelText(/Second approver above/), { target: { value: "10" } });
    fireEvent.submit(screen.getByRole("form", { name: "Second approver" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("must be above 15%");
  });
  it("someone without permission can read but not change it", async () => {
    render(<QuoteApprovalSettings canConfigure={false} />);
    expect(await screen.findByLabelText(/Second approver above/)).toBeDisabled();
    expect(screen.queryByRole("button", { name: "Save" })).not.toBeInTheDocument();
  });
});
