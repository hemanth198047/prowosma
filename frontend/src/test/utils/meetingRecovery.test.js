import { describe, it, expect } from "vitest";
import { recoveryOptions, possibleCauses, closedNote } from "../../utils/meetingRecovery";

describe("recoveryOptions", () => {
  it("never depends on a recording or transcript existing", () => {
    const ids = recoveryOptions({ provider: "ZOOM" }).map((o) => o.id);
    expect(ids).toEqual(expect.arrayContaining(["change-details", "write-notes", "no-record", "not-held"]));
  });
  it("offers a Google re-check only for Google Meet, and Fireflies only when connected", () => {
    expect(recoveryOptions({ provider: "GOOGLE_MEET" }).map((o) => o.id)).toContain("check-google");
    expect(recoveryOptions({ provider: "ZOOM" }).map((o) => o.id)).not.toContain("check-google");
    expect(recoveryOptions({}, { ffConnected: true }).map((o) => o.id)).toContain("fireflies");
    expect(recoveryOptions({}).map((o) => o.id)).not.toContain("fireflies");
  });
  it("always ends with ways to close the meeting", () => {
    expect(recoveryOptions({}).slice(-2).map((o) => o.id)).toEqual(["no-record", "not-held"]);
  });
});

describe("possibleCauses / closedNote", () => {
  it("lists possible causes only for known codes, as possibilities", () => {
    expect(possibleCauses("NO_MEET_SESSION").length).toBeGreaterThan(1);
    expect(possibleCauses("SOMETHING_ELSE")).toEqual([]);
  });
  it("describes a meeting closed by hand, and nothing else", () => {
    expect(closedNote({ status: "CANCELLED", closedReason: "NOT_HELD" })).toMatch(/didn't take place/);
    expect(closedNote({ status: "CANCELLED", closedReason: "NO_RECORD" })).toMatch(/nothing was captured/);
    expect(closedNote({ status: "CANCELLED" })).toBeNull();
    expect(closedNote({ status: "FAILED", closedReason: "NOT_HELD" })).toBeNull();
  });
});
