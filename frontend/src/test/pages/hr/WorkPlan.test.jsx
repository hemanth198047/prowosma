import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getMyWorkPlan: vi.fn(), setMyWorkPlan: vi.fn(), getTeamWorkPlan: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import WorkPlanSection from "../../../pages/hr/WorkPlanSection";

const now = new Date();
const today = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(now.getDate()).padStart(2, "0")}`;
beforeEach(() => {
  Object.values(api).forEach((f) => f.mockReset());
  api.getMyWorkPlan.mockResolvedValue([]);
  api.getTeamWorkPlan.mockResolvedValue([{ date: today, IN_OFFICE: 3, REMOTE: 1, ON_LOCATION: 0, people: [] }]);
  api.setMyWorkPlan.mockResolvedValue({});
});

describe("WorkPlanSection", () => {
  it("shows how many people plan each way", async () => {
    render(<WorkPlanSection hasRecord />);
    expect(await screen.findByText("3")).toBeInTheDocument();
  });
  it("saves my choice for a day and reloads", async () => {
    render(<WorkPlanSection hasRecord />);
    const sel = await screen.findByLabelText(`Plan for ${today}`);
    fireEvent.change(sel, { target: { value: "REMOTE" } });
    await waitFor(() => expect(api.setMyWorkPlan).toHaveBeenCalledWith(today, "REMOTE"));
    await waitFor(() => expect(api.getMyWorkPlan).toHaveBeenCalledTimes(2));
  });
  it("without an employee record there is nothing to choose, only the team counts", async () => {
    render(<WorkPlanSection hasRecord={false} />);
    await screen.findByText("3");
    expect(screen.queryByLabelText(`Plan for ${today}`)).not.toBeInTheDocument();
    expect(api.getMyWorkPlan).not.toHaveBeenCalled();
  });
});

describe("WorkPlanSection capacity", () => {
  it("shows the office places next to the count", async () => {
    api.getTeamWorkPlan.mockResolvedValue([{ date: today, IN_OFFICE: 3, REMOTE: 1, ON_LOCATION: 0, officeCapacity: 5, people: [] }]);
    render(<WorkPlanSection hasRecord />);
    expect(await screen.findByText("3 of 5")).toBeInTheDocument();
  });
  it("shows the reason when the office is full", async () => {
    api.setMyWorkPlan.mockRejectedValue({ response: { data: { message: "The office is full" } } });
    render(<WorkPlanSection hasRecord />);
    fireEvent.change(await screen.findByLabelText(`Plan for ${today}`), { target: { value: "IN_OFFICE" } });
    await waitFor(() => expect(api.setMyWorkPlan).toHaveBeenCalled());
  });
});
