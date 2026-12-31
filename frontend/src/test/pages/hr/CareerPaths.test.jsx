import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ cpApply: vi.fn(), cpEmployee: vi.fn(), cpFamilies: vi.fn(), cpGrowthPlan: vi.fn(), cpLevels: vi.fn(), cpMatrix: vi.fn(), cpMe: vi.fn(), cpOpenings: vi.fn(), cpSaveFamily: vi.fn(), cpSaveLevel: vi.fn(), cpSaveMe: vi.fn(), cpWithdraw: vi.fn(), getSkillCatalogue: vi.fn(), listEmployees: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
let admin = false;
vi.mock("react-router-dom", () => ({ useOutletContext: () => ({ admin }) }));
import CareerPaths from "../../../pages/hr/CareerPaths";

const ME = { employeeId: "e1", name: "Lee", currentLevel: { id: "l1", title: "Engineer I" }, note: "These are pointers for a conversation, not a promotion decision.", shareWithManager: false, shareWithHr: false, aspirations: { targetLevelIds: [], interests: "" },
  paths: [{ levelId: "l2", title: "Engineer II", why: "The next step in your track", metCount: 0, totalCount: 1, competencies: [{ skillId: "s1", skill: "Java", needed: 4, recorded: 3, gap: 1 }] }] };

describe("CareerPaths", () => {
  beforeEach(() => {
    vi.clearAllMocks(); admin = false;
    api.cpMe.mockResolvedValue(ME); api.cpLevels.mockResolvedValue([{ id: "l2", title: "Engineer II" }]);
    api.cpOpenings.mockResolvedValue([{ id: "j1", title: "Engineer II", internalOnly: true, location: "Pune", level: "Engineer II", metCount: 0, totalCount: 1, applied: false }]);
    api.cpFamilies.mockResolvedValue([{ id: "f1", name: "Engineering" }]); api.cpMatrix.mockResolvedValue({ levels: [], skills: [] }); api.getSkillCatalogue.mockResolvedValue([{ id: "s1", name: "Java", active: true }]);
    api.listEmployees.mockResolvedValue({ items: [{ id: "e2", firstName: "Rep", lastName: "T" }] });
  });

  it("shows my current level, the gap to the next level and says it is guidance, and starts a growth plan", async () => {
    api.cpGrowthPlan.mockResolvedValue({});
    render(<CareerPaths />);
    expect(await screen.findByText("Engineer I")).toBeTruthy();
    expect(screen.getAllByText(/not a promotion decision/).length).toBeGreaterThan(0);
    expect(screen.getByText("1 below")).toBeTruthy();
    fireEvent.click(screen.getByText("Start a growth plan towards Engineer II"));
    await waitFor(() => expect(api.cpGrowthPlan).toHaveBeenCalledWith({ employeeId: "e1", targetLevelId: "l2" }));
  });

  it("lets me choose what to share and saves it", async () => {
    api.cpSaveMe.mockResolvedValue({ ...ME, shareWithManager: true });
    render(<CareerPaths />);
    fireEvent.click(await screen.findByLabelText("Share with my manager"));
    await waitFor(() => expect(api.cpSaveMe).toHaveBeenCalledWith({ shareWithManager: true }));
  });

  it("applies to an internal opening", async () => {
    api.cpApply.mockResolvedValue({}); render(<CareerPaths />);
    fireEvent.click(await screen.findByText("Internal openings"));
    fireEvent.click(await screen.findByText("Apply"));
    await waitFor(() => expect(api.cpApply).toHaveBeenCalledWith("j1"));
    expect(screen.getByText("(employees only)")).toBeTruthy();
  });

  it("hides the setup tab from people who are not HR, and lets HR add a family", async () => {
    const { unmount } = render(<CareerPaths />);
    await screen.findByText("Engineer I");
    expect(screen.queryByText("Families and levels")).toBeNull();
    unmount(); admin = true; api.cpSaveFamily.mockResolvedValue({});
    render(<CareerPaths />);
    fireEvent.click(await screen.findByText("Families and levels"));
    fireEvent.change(await screen.findByLabelText("New job family"), { target: { value: "Sales" } });
    fireEvent.click(screen.getByText("Add family"));
    await waitFor(() => expect(api.cpSaveFamily).toHaveBeenCalledWith(null, { name: "Sales" }));
  });

  it("shows a manager only what the person has shared", async () => {
    api.cpEmployee.mockResolvedValue({ ...ME, employeeId: "e2", aspirationsVisible: false, aspirations: null });
    render(<CareerPaths />);
    fireEvent.click(await screen.findByText("My team"));
    fireEvent.change(await screen.findByLabelText("Person"), { target: { value: "e2" } });
    expect(await screen.findByText("They haven't shared their aspirations.")).toBeTruthy();
  });
});
