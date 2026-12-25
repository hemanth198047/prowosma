import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getSurveys: vi.fn(), saveSurvey: vi.fn(), publishSurvey: vi.fn(), closeSurvey: vi.fn(), respondSurvey: vi.fn(), getSurveyResults: vi.fn(), getRewardItems: vi.fn(), saveRewardItem: vi.fn(), getMyRewards: vi.fn(), grantRewardPoints: vi.fn(), getRewardSettings: vi.fn(), saveRewardSettings: vi.fn(), redeemReward: vi.fn(), getRewardRedemptions: vi.fn(), decideRedemption: vi.fn(), listEmployees: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import SurveysSection from "../../../pages/hr/SurveysSection";
import RewardsSection from "../../../pages/hr/RewardsSection";

const SURVEY = { id: "s1", title: "Pulse", anonymous: true, answered: false, closesOn: null, questions: [
  { id: "q1", text: "Recommend us?", type: "NPS", required: true, options: [] },
  { id: "q2", text: "Best perk", type: "CHOICE", required: true, options: ["Remote", "Meals"] },
  { id: "q3", text: "Anything else", type: "TEXT", required: false, options: [] }] };

describe("SurveysSection", () => {
  beforeEach(() => { vi.clearAllMocks(); api.getSurveys.mockResolvedValue([SURVEY]); });

  it("tells an employee a survey is anonymous and sends what they answered", async () => {
    api.respondSurvey.mockResolvedValue({});
    render(<SurveysSection admin={false} />);
    expect(await screen.findByText(/stored without your name/)).toBeTruthy();
    fireEvent.click(screen.getByLabelText("9"));
    fireEvent.change(screen.getByLabelText("Best perk"), { target: { value: "Meals" } });
    fireEvent.click(screen.getByText("Submit answers"));
    await waitFor(() => expect(api.respondSurvey).toHaveBeenCalledWith("s1", { q1: 9, q2: "Meals" }));
  });

  it("shows thanks instead of the form once answered", async () => {
    api.getSurveys.mockResolvedValue([{ ...SURVEY, answered: true }]);
    render(<SurveysSection admin={false} />);
    expect(await screen.findByText(/you have answered/)).toBeTruthy();
    expect(screen.queryByText("Submit answers")).toBeNull();
  });

  it("says a named survey stores the name", async () => {
    api.getSurveys.mockResolvedValue([{ ...SURVEY, anonymous: false }]);
    render(<SurveysSection admin={false} />);
    expect(await screen.findByText(/Your name is stored with your answers/)).toBeTruthy();
  });

  it("lets HR build a draft with a choice question", async () => {
    api.getSurveys.mockResolvedValue([]);
    api.saveSurvey.mockResolvedValue({});
    render(<SurveysSection admin />);
    fireEvent.change(await screen.findByLabelText("Title"), { target: { value: "Q1 pulse" } });
    fireEvent.change(screen.getByLabelText("Question 1"), { target: { value: "Best perk" } });
    fireEvent.change(screen.getByLabelText("Type"), { target: { value: "CHOICE" } });
    fireEvent.change(screen.getByLabelText("Options (comma separated)"), { target: { value: "Remote, Meals" } });
    fireEvent.click(screen.getByText("Save draft"));
    await waitFor(() => expect(api.saveSurvey).toHaveBeenCalledWith(null, { title: "Q1 pulse", anonymous: true, questions: [{ text: "Best perk", type: "CHOICE", required: true, options: ["Remote", "Meals"] }] }));
  });

  it("publishes only after confirming and shows hidden results honestly", async () => {
    api.getSurveys.mockResolvedValue([{ id: "s1", title: "Pulse", status: "DRAFT", responses: 0, anonymous: true, questions: [] }, { id: "s2", title: "Old", status: "CLOSED", responses: 2, anonymous: true, questions: [] }]);
    api.publishSurvey.mockResolvedValue({});
    api.getSurveyResults.mockResolvedValue({ hidden: true, message: "Results are hidden until at least 5 people have answered.", responses: 2 });
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValueOnce(true);
    render(<SurveysSection admin />);
    fireEvent.click(await screen.findByText("Publish"));
    expect(api.publishSurvey).not.toHaveBeenCalled();
    fireEvent.click(screen.getByText("Publish"));
    await waitFor(() => expect(api.publishSurvey).toHaveBeenCalledWith("s1"));
    fireEvent.click(screen.getByText("Results"));
    expect(await screen.findByText(/hidden until at least 5/)).toBeTruthy();
    confirm.mockRestore();
  });

  it("shows results for each question type", async () => {
    api.getSurveys.mockResolvedValue([{ id: "s2", title: "Old", status: "CLOSED", responses: 5, anonymous: true, questions: [] }]);
    api.getSurveyResults.mockResolvedValue({ hidden: false, responses: 5, eligible: 10, responseRatePercent: 50, questions: [
      { id: "q1", text: "Recommend?", type: "NPS", promoters: 2, passives: 0, detractors: 3, score: -20 },
      { id: "q2", text: "Workload", type: "RATING", average: 2.2, answered: 5, distribution: { 1: 3, 2: 0, 3: 1, 4: 0, 5: 1 } },
      { id: "q3", text: "Heard?", type: "YESNO", counts: { YES: 2, NO: 3 } },
      { id: "q4", text: "Other", type: "TEXT", comments: ["Alpha"] }] });
    render(<SurveysSection admin />);
    fireEvent.click(await screen.findByText("Results"));
    expect(await screen.findByText(/5 of 10 answered \(50%\)/)).toBeTruthy();
    expect(screen.getByText(/Score -20/)).toBeTruthy();
    expect(screen.getByText(/Average 2.2/)).toBeTruthy();
    expect(screen.getByText("Alpha")).toBeTruthy();
  });

  it("says it could not load", async () => {
    api.getSurveys.mockRejectedValue(new Error("x"));
    render(<SurveysSection admin={false} />);
    expect(await screen.findByText(/Couldn't load surveys/)).toBeTruthy();
  });
});

describe("RewardsSection", () => {
  const ITEM = { id: "i1", name: "Mug", pointsCost: 40, stock: 2, active: true };
  beforeEach(() => {
    vi.clearAllMocks();
    api.getRewardItems.mockResolvedValue([ITEM]);
    api.getMyRewards.mockResolvedValue({ balance: 100, ledger: [{ kind: "GRANT", points: 100, reason: "Great launch" }] });
    api.getRewardRedemptions.mockResolvedValue([]);
    api.getRewardSettings.mockResolvedValue({ pointsPerRecognition: 0, monthlyRecognitionCap: 200 });
    api.listEmployees.mockResolvedValue({ items: [{ id: "e1", firstName: "Asha", lastName: "Rao" }] });
  });

  it("shows my points and spends them only after confirmation", async () => {
    api.redeemReward.mockResolvedValue({});
    const confirm = vi.spyOn(window, "confirm").mockReturnValue(true);
    render(<RewardsSection admin={false} />);
    expect(await screen.findByText("100")).toBeTruthy();
    fireEvent.click(screen.getByText("Redeem"));
    await waitFor(() => expect(api.redeemReward).toHaveBeenCalledWith("i1"));
    confirm.mockRestore();
  });

  it("disables a reward I can't afford or that has run out", async () => {
    api.getRewardItems.mockResolvedValue([{ ...ITEM, pointsCost: 500 }, { ...ITEM, id: "i2", name: "Pen", pointsCost: 5, stock: 0 }]);
    render(<RewardsSection admin={false} />);
    await screen.findByText("Mug");
    for (const b of screen.getAllByText("Redeem")) expect(b.disabled).toBe(true);
  });

  it("lets HR fulfil, reject with a reason, grant points and set the recognition rate", async () => {
    api.getRewardRedemptions.mockImplementation(async (s) => (s === "all" ? [{ id: "r1", employee: "Asha Rao", item: "Mug", pointsSpent: 40, status: "PENDING" }] : []));
    api.decideRedemption.mockResolvedValue({}); api.grantRewardPoints.mockResolvedValue({}); api.saveRewardSettings.mockResolvedValue({});
    const prompt = vi.spyOn(window, "prompt").mockReturnValue("Out of stock");
    render(<RewardsSection admin />);
    fireEvent.click(await screen.findByText("Fulfil"));
    await waitFor(() => expect(api.decideRedemption).toHaveBeenCalledWith("r1", true));
    fireEvent.click(screen.getByText("Reject"));
    await waitFor(() => expect(api.decideRedemption).toHaveBeenCalledWith("r1", false, "Out of stock"));
    fireEvent.change(screen.getByLabelText("To"), { target: { value: "e1" } });
    fireEvent.change(screen.getAllByLabelText("Points")[1], { target: { value: "50" } });
    fireEvent.change(screen.getByLabelText("Reason"), { target: { value: "Launch" } });
    fireEvent.click(screen.getByRole("button", { name: "Give points" }));
    await waitFor(() => expect(api.grantRewardPoints).toHaveBeenCalledWith({ employeeId: "e1", points: "50", reason: "Launch" }));
    fireEvent.change(screen.getByLabelText(/Points each time/), { target: { value: "10" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(api.saveRewardSettings).toHaveBeenCalledWith({ pointsPerRecognition: "10", monthlyRecognitionCap: 200 }));
    prompt.mockRestore();
  });

  it("copes with a person who has no employee record", async () => {
    api.getMyRewards.mockRejectedValue({ response: { status: 404 } });
    render(<RewardsSection admin={false} />);
    await screen.findByText("Mug");
    expect(screen.queryByText(/Your points/)).toBeNull();
    expect(screen.queryByText("Redeem")).toBeNull();
  });
});
