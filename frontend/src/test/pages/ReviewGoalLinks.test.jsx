import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";

const m = vi.hoisted(() => ({ pfLinkGoals: vi.fn(), fetchGoals: vi.fn() }));
vi.mock("../../api/hr", () => ({ pfLinkGoals: m.pfLinkGoals }));
vi.mock("../../api/goals", () => ({ fetchGoals: m.fetchGoals }));
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import ReviewGoalLinks from "../../pages/hr/ReviewGoalLinks";

const base = { id: "c:e", status: "SELF_DONE", canManage: true, isSelf: false, goals: [{ id: "g1", title: "Ship v2", progress: 40, status: "ACTIVE", quarter: "Q1 2027" }] };

describe("Goals linked to a review", () => {
  beforeEach(() => { m.pfLinkGoals.mockReset().mockResolvedValue({ criteria: [], goals: [] }); m.fetchGoals.mockReset().mockResolvedValue([{ id: "g1", title: "Ship v2" }, { id: "g2", title: "Hire two" }]); });
  it("shows the linked goals with progress", () => {
    render(<ReviewGoalLinks review={{ ...base, canManage: false }} />);
    expect(screen.getByText(/Ship v2 · 40% · active · Q1 2027/)).toBeInTheDocument();
    expect(screen.queryByLabelText("Goals to link")).toBeNull();
  });
  it("shows nothing at all when nothing is linked and the viewer cannot link", () => {
    const { container } = render(<ReviewGoalLinks review={{ ...base, canManage: false, goals: [] }} />);
    expect(container).toBeEmptyDOMElement();
  });
  it("the person reviewed cannot edit, and nobody can once it is shared", () => {
    render(<ReviewGoalLinks review={{ ...base, isSelf: true }} />);
    expect(screen.queryByLabelText("Goals to link")).toBeNull();
    render(<ReviewGoalLinks review={{ ...base, status: "SHARED" }} />);
    expect(screen.queryByLabelText("Goals to link")).toBeNull();
  });
  it("lets the manager save a different set", async () => {
    render(<ReviewGoalLinks review={base} />);
    const sel = await screen.findByLabelText("Goals to link");
    await waitFor(() => expect(sel.querySelectorAll("option")).toHaveLength(2));
    sel.querySelectorAll("option").forEach((o) => { o.selected = o.value === "g2"; });
    fireEvent.change(sel);
    fireEvent.click(screen.getByRole("button", { name: "Save linked goals" }));
    await waitFor(() => expect(m.pfLinkGoals).toHaveBeenCalledWith("c:e", ["g2"]));
  });
  it("copes with missing data", () => {
    const { container } = render(<ReviewGoalLinks review={undefined} />);
    expect(container).toBeEmptyDOMElement();
  });
});
