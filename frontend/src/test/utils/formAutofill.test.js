import { describe, it, expect } from "vitest";
import { applyProject, applyGoal, otherTabs, PROJECT_TAB } from "../../utils/formAutofill";

const proj = () => ({ name: "Website redesign", description: "", categoryId: "", parentProjectId: "", linkedGoalId: "", dueDate: "", status: "ACTIVE", projectType: "DEFAULT" });
const goal = () => ({ title: "Grow revenue", description: "", level: "COMPANY", quarter: "", owner: "", parentGoalId: "", targetDate: "" });

describe("applyProject", () => {
  it("fills what is empty, including the team", () => {
    const r = applyProject(proj(), [], { description: "New site.", categoryId: "c1", linkedGoalId: "g1", team: ["kevin@x.com"], dueDate: "2026-12-31", projectType: "KANBAN" });
    expect(r.form).toMatchObject({ description: "New site.", categoryId: "c1", linkedGoalId: "g1", projectType: "KANBAN" });
    expect(r.team).toEqual(["kevin@x.com"]);
    expect(r.filled.sort()).toEqual(["categoryId", "description", "dueDate", "linkedGoalId", "projectType", "team"]);
  });
  it("never overwrites choices, a chosen team, or 'No date'", () => {
    const f = { ...proj(), categoryId: "mine", projectType: "SCRUM", noDate: true };
    const r = applyProject(f, ["a@x.com"], { categoryId: "c1", projectType: "KANBAN", team: ["b@x.com"], dueDate: "2026-12-31" });
    expect(r.form).toEqual(f);
    expect(r.team).toEqual(["a@x.com"]);
    expect(r.filled).toEqual([]);
  });
  it("moves a long typed sentence to the description", () => {
    const sentence = "Redesign the company website with a new home page, pricing page and blog";
    const r = applyProject({ ...proj(), name: sentence }, [], { name: "Website redesign" });
    expect(r.form).toMatchObject({ name: "Website redesign", description: sentence });
  });
  it("copes with no suggestions", () => { expect(applyProject(proj(), [], null).filled).toEqual([]); });
});

describe("applyGoal", () => {
  it("fills empty fields and moves off the default level", () => {
    const r = applyGoal(goal(), { description: "More.", level: "TEAM", quarter: "Q1 2026", owner: "Asha Rao", parentGoalId: "g1", targetDate: "2027-03-31" });
    expect(r.form).toMatchObject({ description: "More.", level: "TEAM", quarter: "Q1 2026", owner: "Asha Rao", parentGoalId: "g1" });
    expect(r.filled).toHaveLength(6);
  });
  it("keeps what the person chose", () => {
    const f = { ...goal(), level: "INDIVIDUAL", quarter: "Q2 2026", owner: "Me", description: "mine" };
    expect(applyGoal(f, { level: "TEAM", quarter: "Q1 2026", owner: "Asha Rao", description: "ai" })).toEqual({ form: f, filled: [] });
  });
});

describe("otherTabs", () => { it("lists tabs other than the first", () => { expect(otherTabs(["name", "categoryId", "projectType"], PROJECT_TAB).sort()).toEqual(["advanced", "organise"]); }); });
