import { describe, it, expect } from "vitest";
import { seriesText, repeatPayload, MAX_REPEATS } from "../../utils/meetingRepeat";

describe("repeatPayload", () => {
  it("sends nothing when the meeting doesn't repeat", () => {
    expect(repeatPayload("NONE", 5)).toEqual({});
    expect(repeatPayload(undefined, 5)).toEqual({});
  });
  it("sends the pattern and a count kept within limits", () => {
    expect(repeatPayload("WEEKLY", 6)).toEqual({ repeat: "WEEKLY", occurrences: 6 });
    expect(repeatPayload("WEEKLY", 1000).occurrences).toBe(MAX_REPEATS);
    expect(repeatPayload("WEEKLY", 1).occurrences).toBe(2);
    expect(repeatPayload("MONTHLY", "abc").occurrences).toBe(4);
  });
});

describe("seriesText", () => {
  it("says where a meeting is in its series", () => {
    expect(seriesText({ seriesId: "s", seriesFrequency: "BIWEEKLY", seriesIndex: 2, seriesSize: 5 })).toBe("Repeats every two weeks · 2 of 5");
  });
  it("reads a list row too, and says nothing for a one-off meeting", () => {
    expect(seriesText({ seriesId: "s", repeats: "weekly", seriesIndex: 1, seriesSize: 4 })).toBe("Repeats weekly · 1 of 4");
    expect(seriesText({ provider: "GOOGLE_MEET" })).toBeNull();
  });
});
