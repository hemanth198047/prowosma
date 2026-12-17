import { describe, it, expect } from "vitest";
import { applySuggestion, tabsWithValues, tabsOf, dueFromDay } from "../../utils/taskAutofill";

const blank = () => ({ title: "Send proposal", description: "", projectId: "", status: "TODO", priority: "MEDIUM", dueDate: "", tags: "", recurrence: "NONE", assigneeIds: [] });

describe("applySuggestion", () => {
  it("fills only what is empty or still the default", () => {
    const { form, filled } = applySuggestion(blank(), { projectId: "p1", assigneeIds: ["m1"], priority: "HIGH", dueDate: "2026-12-04", tags: ["sales", "client"], description: "Send it." });
    expect(form).toMatchObject({ projectId: "p1", assigneeIds: ["m1"], priority: "HIGH", tags: "sales, client", description: "Send it." });
    expect(new Date(form.dueDate).getHours()).toBe(17);
    expect(filled.sort()).toEqual(["assigneeIds", "description", "dueDate", "priority", "projectId", "tags"]);
  });

  it("never overwrites what the person chose", () => {
    const f = { ...blank(), projectId: "mine", priority: "LOW", assigneeIds: ["m9"], tags: "x", dueDate: "2026-12-01T10:00:00.000Z", description: "mine" };
    const { form, filled } = applySuggestion(f, { projectId: "p1", assigneeIds: ["m1"], priority: "HIGH", dueDate: "2026-12-04", tags: ["a"], description: "ai" });
    expect(form).toEqual(f);
    expect(filled).toEqual([]);
  });

  it("replaces a long typed sentence with the short title and keeps the sentence as the description", () => {
    const sentence = "Please send the revised proposal deck to Kevin before the client call on Friday afternoon";
    const { form, filled } = applySuggestion({ ...blank(), title: sentence }, { title: "Send revised proposal to Kevin" });
    expect(form.title).toBe("Send revised proposal to Kevin");
    expect(form.description).toBe(sentence);
    expect(filled).toContain("title");
  });

  it("keeps a short typed title", () => {
    expect(applySuggestion(blank(), { title: "Something else" }).form.title).toBe("Send proposal");
  });

  it("does nothing for no suggestions", () => {
    const f = blank();
    expect(applySuggestion(f, {})).toEqual({ form: f, filled: [] });
    expect(applySuggestion(f, null).filled).toEqual([]);
  });
});

describe("tabs", () => {
  it("flags tabs that hold non-default values", () => {
    expect(tabsWithValues(blank())).toEqual({ planning: false, tracking: false });
    expect(tabsWithValues({ ...blank(), recurrence: "WEEKLY" }).planning).toBe(true);
    expect(tabsWithValues({ ...blank(), slaHours: 24 }).tracking).toBe(true);
    expect(tabsWithValues({ ...blank(), customFieldValues: { a: "x" } }).tracking).toBe(true);
  });
  it("maps fields to tabs", () => { expect(tabsOf(["projectId", "tags", "severity", "priority"]).sort()).toEqual(["basics", "planning", "tracking"]); });
  it("builds a local 5 pm instant", () => { expect(new Date(dueFromDay("2026-12-04")).getDate()).toBe(4); });
});
