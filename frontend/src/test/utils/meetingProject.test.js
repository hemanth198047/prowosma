import { describe, it, expect } from "vitest";
import { suggestProject } from "../../utils/meetingProject";

const projects = [{ id: "1", name: "Sales and Marketing" }, { id: "2", name: "Website" }, { id: "3", name: "QA" }];

describe("suggestProject", () => {
  it("suggests the one project the title names", () => {
    expect(suggestProject("Sales and Marketing - Team Meeting", projects)?.id).toBe("1");
    expect(suggestProject("website relaunch weekly", projects)?.id).toBe("2");
  });
  it("suggests nothing when the title names none, several, or only a very short name", () => {
    expect(suggestProject("Weekly sync", projects)).toBeNull();
    expect(suggestProject("Website and Sales and Marketing review", projects)).toBeNull();
    expect(suggestProject("QA sync", projects)).toBeNull();
    expect(suggestProject("", projects)).toBeNull();
  });
  it("doesn't match inside another word", () => {
    expect(suggestProject("Websites we like", projects)).toBeNull();
  });
});
