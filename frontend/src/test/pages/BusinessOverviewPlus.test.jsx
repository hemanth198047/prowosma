import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  getOverview: vi.fn(), getMetricHistory: vi.fn(), getMetricAnalysis: vi.fn(), setThreshold: vi.fn(), clearThreshold: vi.fn(), downloadOverviewCsv: vi.fn(), downloadOverviewPdf: vi.fn(),
  getOverviewSubscription: vi.fn(), setOverviewSubscription: vi.fn(), clearOverviewSubscription: vi.fn(),
  getBiDashboards: vi.fn(), createBiDashboard: vi.fn(), updateBiDashboard: vi.fn(), deleteBiDashboard: vi.fn(), runBiDashboard: vi.fn(),
}));
vi.mock("../../api/ops", () => api);
vi.mock("../../components/PageHeader", () => ({ default: ({ title }) => <h1>{title}</h1> }));
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
const saveBlob = vi.hoisted(() => vi.fn());
vi.mock("../../pages/crm/download", () => ({ saveBlob }));

import BusinessOverviewPage from "../../pages/BusinessOverviewPage";

const rows = [{ key: "hr.headcount", label: "Headcount", module: "HR", unit: "count", value: 3, definition: "People employed.", source: "HR", threshold: { op: "GT", value: 2 }, breached: true }];

beforeEach(() => {
  vi.clearAllMocks();
  api.getOverview.mockResolvedValue(rows);
  api.getOverviewSubscription.mockResolvedValue({ frequency: null });
  api.getBiDashboards.mockResolvedValue([]);
  api.getMetricHistory.mockResolvedValue([{ day: "2027-01-01", value: 1 }, { day: "2027-01-02", value: 3 }]);
  api.getMetricAnalysis.mockResolvedValue({ days: 2, trendNote: "Needs at least 7 recorded days for a trend; there are 2.", anomalyNote: "Needs at least 10 recorded days to judge what is unusual; there are 2." });
});

describe("business overview, more", () => {
  it("downloads the PDF and sets an e-mailed schedule", async () => {
    api.downloadOverviewPdf.mockResolvedValue(new Blob(["x"])); api.setOverviewSubscription.mockResolvedValue({ frequency: "WEEKLY" });
    render(<BusinessOverviewPage />);
    fireEvent.click(await screen.findByRole("button", { name: "Download as PDF" }));
    await waitFor(() => expect(saveBlob).toHaveBeenCalledWith(expect.anything(), "business-overview.pdf"));
    fireEvent.change(screen.getByLabelText(/E-mail me this overview/), { target: { value: "WEEKLY" } });
    await waitFor(() => expect(api.setOverviewSubscription).toHaveBeenCalledWith("WEEKLY"));
    fireEvent.change(screen.getByLabelText(/E-mail me this overview/), { target: { value: "" } });
    await waitFor(() => expect(api.clearOverviewSubscription).toHaveBeenCalled());
  });

  it("shows a line chart and the trend and unusual-value text with their limits stated", async () => {
    render(<BusinessOverviewPage />);
    fireEvent.click(await screen.findByRole("listitem", { name: /Headcount/ }));
    expect(await screen.findByRole("img", { name: /from 1 to 3 over 2 days/ })).toBeInTheDocument();
    expect(await screen.findByText(/Needs at least 7 recorded days/)).toBeInTheDocument();
    expect(screen.getByText(/Needs at least 10 recorded days/)).toBeInTheDocument();
    expect(screen.getByText(/gets one e-mail each time/)).toBeInTheDocument();
  });

  it("builds a dashboard from the numbers, and shows a number the viewer can't see as unavailable", async () => {
    api.createBiDashboard.mockResolvedValue({ id: "d1", name: "Monday", shared: false, mine: true, widgets: [{ metric: "hr.headcount", view: "GAUGE" }, { metric: "x.y", view: "CARD" }] });
    api.runBiDashboard.mockResolvedValue({ id: "d1", name: "Monday", widgets: [
      { title: "Headcount", view: "GAUGE", available: true, value: 3, unit: "count", threshold: { op: "GT", value: 2 }, breached: true },
      { title: "x.y", view: "CARD", available: false, reason: "You can't see this number, or its module is off." }] });
    render(<BusinessOverviewPage />);
    fireEvent.click(await screen.findByRole("button", { name: "New dashboard" }));
    fireEvent.change(screen.getByLabelText("Dashboard name"), { target: { value: "Monday" } });
    fireEvent.click(screen.getByRole("button", { name: "Add a number" }));
    fireEvent.change(screen.getByLabelText("View for widget 1"), { target: { value: "GAUGE" } });
    fireEvent.click(screen.getByRole("button", { name: "Save dashboard" }));
    await waitFor(() => expect(api.createBiDashboard).toHaveBeenCalledWith({ name: "Monday", shared: false, widgets: [{ metric: "hr.headcount", view: "GAUGE" }] }));
    expect(await screen.findByRole("img", { name: /Headcount: 3, limit above 2, limit passed/ })).toBeInTheDocument();
    expect(screen.getByText("You can't see this number, or its module is off.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Edit" })).toBeInTheDocument();
  });

  it("a gauge without a limit says so instead of inventing a range", async () => {
    api.getBiDashboards.mockResolvedValue([{ id: "d1", name: "B", shared: false, mine: true, widgets: [] }]);
    api.runBiDashboard.mockResolvedValue({ id: "d1", name: "B", widgets: [{ title: "People", view: "GAUGE", available: true, value: 3, unit: "count" }] });
    render(<BusinessOverviewPage />);
    fireEvent.click(await screen.findByRole("button", { name: "B" }));
    expect(await screen.findByText(/set a limit above zero to draw a gauge/)).toBeInTheDocument();
  });
});
