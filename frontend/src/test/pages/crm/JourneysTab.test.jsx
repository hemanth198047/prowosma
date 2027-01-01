import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ mktJourneys: vi.fn(), mktSaveJourney: vi.fn(), mktDeleteJourney: vi.fn(), mktJourneyStatus: vi.fn(), mktRunJourney: vi.fn(), mktJourneyPeople: vi.fn(), mktLists: vi.fn() }));
vi.mock("../../../api/crm", () => api);
vi.mock("../../../api/crmEmailing", () => ({ emTemplates: vi.fn().mockResolvedValue([{ id: "t1", name: "Welcome mail" }]) }));
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import JourneysTab from "../../../pages/crm/JourneysTab";

const J = (over = {}) => ({ id: "j1", name: "Nurture", status: "PAUSED", listId: "l1", people: { active: 2, done: 1, exited: 0 }, steps: [{ type: "ADD_TAG", params: { tag: "warm" } }, { type: "WAIT", params: { days: "3" } }], ...over });
beforeEach(() => {
  Object.values(api).forEach((f) => f.mockReset());
  api.mktJourneys.mockResolvedValue([J()]);
  api.mktLists.mockResolvedValue([{ id: "l1", name: "Warm leads" }]);
  api.mktSaveJourney.mockResolvedValue({}); api.mktJourneyStatus.mockResolvedValue({}); api.mktDeleteJourney.mockResolvedValue({}); api.mktRunJourney.mockResolvedValue({ enrolled: 1, processed: 2 }); api.mktJourneyPeople.mockResolvedValue([]);
});

describe("JourneysTab", () => {
  it("shows each journey's steps and how many people are where", async () => {
    render(<JourneysTab />);
    expect(await screen.findByText(/2 in progress, 1 finished, 0 left/)).toBeInTheDocument();
    expect(screen.getByText(/Add a tag: warm/)).toBeInTheDocument();
    expect(screen.getByText(/Wait: 3/)).toBeInTheDocument();
  });
  it("builds a journey from steps and saves it", async () => {
    render(<JourneysTab />);
    await screen.findByText("Nurture");
    fireEvent.change(screen.getByLabelText("Journey name"), { target: { value: "Welcome" } });
    await waitFor(() => expect(screen.getByRole("option", { name: "Warm leads" })).toBeInTheDocument());
    fireEvent.change(screen.getByLabelText("List"), { target: { value: "l1" } });
    fireEvent.change(screen.getByLabelText("Step 1 Tag"), { target: { value: "new" } });
    fireEvent.click(screen.getByRole("button", { name: "Add a step" }));
    fireEvent.change(screen.getByLabelText("Step 2 type"), { target: { value: "WAIT" } });
    fireEvent.change(screen.getByLabelText("Step 2 Days to wait"), { target: { value: "5" } });
    fireEvent.submit(screen.getByRole("form", { name: "New journey" }));
    await waitFor(() => expect(api.mktSaveJourney).toHaveBeenCalledWith(null, { name: "Welcome", listId: "l1", steps: [{ type: "ADD_TAG", params: { tag: "new" } }, { type: "WAIT", params: { days: "5" } }] }));
  });
  it("starts a paused journey and can only delete it while it isn't running", async () => {
    render(<JourneysTab />);
    const start = await screen.findByRole("button", { name: "Start Nurture" });
    api.mktJourneys.mockResolvedValue([J({ status: "ACTIVE" })]);
    fireEvent.click(start);
    await waitFor(() => expect(api.mktJourneyStatus).toHaveBeenCalledWith("j1", "ACTIVE"));
    fireEvent.click(await screen.findByRole("button", { name: "Run Nurture now" }));
    await waitFor(() => expect(api.mktRunJourney).toHaveBeenCalledWith("j1"));
    await waitFor(() => expect(screen.queryByRole("button", { name: "Delete Nurture" })).not.toBeInTheDocument());
  });
  it("says plainly that people in the list are never e-mailed", async () => {
    render(<JourneysTab />);
    expect(await screen.findByText(/only people who agreed to marketing/)).toBeInTheDocument();
  });
});

describe("JourneysTab template step", () => {
  it("offers the template e-mail step with the saved templates", async () => {
    render(<JourneysTab />);
    await screen.findByText("Nurture");
    fireEvent.change(screen.getByLabelText("Step 1 type"), { target: { value: "SEND_TEMPLATE" } });
    await waitFor(() => expect(screen.getByRole("option", { name: "Welcome mail" })).toBeInTheDocument());
    expect(screen.getByLabelText("Step 1 template")).toBeInTheDocument();
  });
});
