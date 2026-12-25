import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getHrDesignations: vi.fn(), getSkillCatalogue: vi.fn(), getRoleRequirements: vi.fn(), getCompetencySummary: vi.fn(), setRoleRequirement: vi.fn(), removeRoleRequirement: vi.fn(), getCompetencyGaps: vi.fn(), getEmployeeSkills: vi.fn(), setEmployeeSkill: vi.fn(), removeEmployeeSkill: vi.fn(), saveSkill: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import CompetencySection from "../../../pages/hr/CompetencySection";
import SkillsSection from "../../../pages/hr/SkillsSection";

const REQ = { id: "r1", designationId: "d1", role: "Engineer", skillId: "s1", skill: "Java", kind: "SKILL", requiredLevel: 4 };

describe("CompetencySection", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    api.getHrDesignations.mockResolvedValue([{ id: "d1", title: "Engineer" }]);
    api.getSkillCatalogue.mockResolvedValue([{ id: "s1", name: "Java", kind: "SKILL", active: true }]);
    api.getRoleRequirements.mockResolvedValue([REQ]);
    api.getCompetencySummary.mockResolvedValue({ rows: [{ role: "Engineer", skill: "Java", requiredLevel: 4, people: 3, met: 1, below: 1, missing: 1, expired: 0 }], biggestGaps: [{ skill: "Java", peopleShort: 2 }] });
  });

  it("shows requirements, how many people meet them and the biggest shortfall", async () => {
    render(<CompetencySection />);
    expect(await screen.findByText("Biggest shortfalls")).toBeTruthy();
    expect(screen.getByText("Java: 2 people short")).toBeTruthy();
    expect(screen.getAllByText("Engineer").length).toBeGreaterThan(0);
  });

  it("saves a requirement with a numeric level", async () => {
    api.setRoleRequirement.mockResolvedValue({});
    render(<CompetencySection />);
    await screen.findByText("Biggest shortfalls");
    fireEvent.change(screen.getByLabelText("Role"), { target: { value: "d1" } });
    fireEvent.change(screen.getByLabelText("Skill or certification"), { target: { value: "s1" } });
    fireEvent.change(screen.getByLabelText("Level needed (1 to 5)"), { target: { value: "5" } });
    fireEvent.click(screen.getByText("Save requirement"));
    await waitFor(() => expect(api.setRoleRequirement).toHaveBeenCalledWith({ designationId: "d1", skillId: "s1", requiredLevel: 5 }));
  });

  it("removes a requirement", async () => {
    api.removeRoleRequirement.mockResolvedValue({});
    render(<CompetencySection />);
    fireEvent.click(await screen.findByLabelText("Remove Java for Engineer"));
    await waitFor(() => expect(api.removeRoleRequirement).toHaveBeenCalledWith("r1"));
  });

  it("says so when it can't load", async () => {
    api.getRoleRequirements.mockRejectedValue(new Error("x"));
    render(<CompetencySection />);
    expect(await screen.findByRole("alert")).toBeTruthy();
  });
});

describe("SkillsSection gaps", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    api.getEmployeeSkills.mockResolvedValue([]);
    api.getSkillCatalogue.mockResolvedValue([]);
  });

  it("lists each requirement as met, short, expired or not recorded", async () => {
    api.getCompetencyGaps.mockResolvedValue({ role: "Engineer", met: 1, required: 4, rows: [
      { skill: "Java", requiredLevel: 4, status: "MET", currentLevel: 4, gap: 0 },
      { skill: "SQL", requiredLevel: 3, status: "BELOW", currentLevel: 1, gap: 2 },
      { skill: "First aid", requiredLevel: 1, status: "EXPIRED", currentLevel: 5, gap: 1 },
      { skill: "Go", requiredLevel: 2, status: "MISSING", currentLevel: null, gap: 2 }] });
    render(<SkillsSection employeeId="e1" admin={false} canEdit={false} />);
    expect(await screen.findByText(/1 of 4 met/)).toBeTruthy();
    expect(screen.getByText(/SQL: needs level 3, has level 1, 2 short/)).toBeTruthy();
    expect(screen.getByText(/First aid: needs level 1, certificate has expired/)).toBeTruthy();
    expect(screen.getByText(/Go: needs level 2, not recorded/)).toBeTruthy();
  });

  it("explains when the person has no role", async () => {
    api.getCompetencyGaps.mockResolvedValue({ role: null, rows: [], message: "This person has no role set, so there is nothing to compare against." });
    render(<SkillsSection employeeId="e1" admin={false} canEdit={false} />);
    expect(await screen.findByText(/no role set/)).toBeTruthy();
  });

  it("still shows skills when the gap lookup fails", async () => {
    api.getEmployeeSkills.mockResolvedValue([{ id: "k1", skillId: "s1", name: "Java", level: 3 }]);
    api.getCompetencyGaps.mockRejectedValue(new Error("x"));
    render(<SkillsSection employeeId="e1" admin={false} canEdit={false} />);
    expect(await screen.findByText(/Java, level 3/)).toBeTruthy();
  });
});
