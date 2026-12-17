import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

import { MemoryRouter } from "react-router-dom";

const get = vi.fn();
const explain = vi.fn();
vi.mock("../../api/overdue", () => ({ getOverdueImpact: (p) => get(p), explainOverdueImpact: (p) => explain(p) }));
import OverdueImpactCard from "../../components/OverdueImpactCard";
import { checkInLink, headline, lateLabel } from "../../utils/overdueImpact";

const renderCard = () => render(<MemoryRouter><OverdueImpactCard /></MemoryRouter>);
const item = (o = {}) => ({ taskId: "t1", title: "Ship invoices", projectId: "p1", projectName: "Billing", assignees: ["Asha"], daysLate: 3, level: "HIGH",
  facts: [{ kind: "LATE", text: "Due 27 Nov" }, { kind: "BLOCKS", text: "Work is waiting on it: Pay run" }], impactRecorded: true, explanation: null,
  explanationState: "NONE", raiseIn: null, ...o });
const data = (o = {}) => ({ scope: "mine", canSeeTeam: false, total: 1, counts: { blocking: 1 }, items: [item()], projects: [], pendingExplanations: 0, ai: { available: false }, ...o });

describe("OverdueImpactCard", () => {
  beforeEach(() => { get.mockReset(); explain.mockReset(); });

  it("renders nothing when nothing is overdue", async () => {
    get.mockResolvedValue({ data: data({ total: 0, items: [] }) });
    const { container } = renderCard();
    await waitFor(() => expect(get).toHaveBeenCalled());
    expect(container).toBeEmptyDOMElement();
  });

  it("shows the recorded facts, and a check-in link", async () => {
    get.mockResolvedValue({ data: data() });
    renderCard();
    expect(await screen.findByText("Ship invoices")).toBeInTheDocument();
    expect(screen.getByText("Work is waiting on it: Pay run")).toBeInTheDocument();
    expect(screen.getByText("3 days late")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /Schedule a check-in/ })).toHaveAttribute("href", expect.stringContaining("add=schedule"));
  });

  it("says plainly when no impact is recorded", async () => {
    get.mockResolvedValue({ data: data({ items: [item({ impactRecorded: false, facts: [{ kind: "LATE", text: "Due 27 Nov" }] })] }) });
    renderCard();
    expect(await screen.findByText("No other impact is recorded for this task.")).toBeInTheDocument();
  });

  it("offers to raise it in the next meeting and shows the AI sentence labelled", async () => {
    get.mockResolvedValue({ data: data({ items: [item({ explanation: "Pay run cannot start.", raiseIn: { id: "m1", title: "Weekly sync", at: "2026-12-01T10:00:00Z" } })] }) });
    renderCard();
    expect(await screen.findByText(/Pay run cannot start\./)).toBeInTheDocument();
    expect(screen.getByText("AI summary of the facts above")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /Raise it in “Weekly sync”/ })).toHaveAttribute("href", "/meetings/m1");
  });

  it("asks for the missing AI sentences once and shows them", async () => {
    get.mockResolvedValue({ data: data({ pendingExplanations: 1, ai: { available: true } }) });
    explain.mockResolvedValue({ data: data({ items: [item({ explanation: "Pay run cannot start." })] }) });
    renderCard();
    expect(await screen.findByText(/Pay run cannot start\./)).toBeInTheDocument();
    expect(explain).toHaveBeenCalledTimes(1);
  });

  it("lets an admin switch to the team", async () => {
    get.mockResolvedValue({ data: data({ canSeeTeam: true }) });
    renderCard();
    fireEvent.click(await screen.findByRole("button", { name: "Team" }));
    await waitFor(() => expect(get).toHaveBeenLastCalledWith(expect.objectContaining({ scope: "team" })));
  });

  it("lists projects past their deadline", async () => {
    get.mockResolvedValue({ data: data({ total: 0, items: [], projects: [{ id: "p1", name: "Billing", daysLate: 4, percentDone: 60, openTasks: 5, raiseIn: null }] }) });
    renderCard();
    expect(await screen.findByText("Billing")).toBeInTheDocument();
    expect(screen.getByText(/4 days past its deadline · 60% done · 5 open/)).toBeInTheDocument();
  });
});

describe("overdueImpact helpers", () => {
  it("labels days", () => { expect(lateLabel(0)).toBe("Due today"); expect(lateLabel(1)).toBe("1 day late"); expect(lateLabel(5)).toBe("5 days late"); });
  it("builds the check-in link", () => {
    const l = checkInLink({ title: "A & B", projectId: "p9" });
    expect(l).toContain("add=schedule"); expect(l).toContain("projectId=p9"); expect(l).toContain("title=Check-in%3A+A+%26+B");
  });
  it("headlines only what is known", () => {
    expect(headline(null)).toBe("");
    expect(headline({ total: 1, counts: {} })).toBe("1 task overdue");
    expect(headline({ total: 4, counts: { blocking: 2 } })).toBe("4 tasks overdue · 2 holding up other work");
  });
});
