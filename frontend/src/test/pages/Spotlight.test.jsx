// SIMULATED: the API is mocked. These tests check what Spotlight shows and sends; who may do what, and who becomes Star, is covered by the backend tests.
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor, within } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

const api = vi.hoisted(() => ({
  getAIStatus: vi.fn(), polishKudos: vi.fn(),
  getSpotlightSummary: vi.fn(), getSpotlightFeed: vi.fn(), getSpotlightStar: vi.fn(), getSpotlightPeople: vi.fn(), giveKudos: vi.fn(),
  deleteKudos: vi.fn(), reactToKudos: vi.fn(), getSpotlightSettings: vi.fn(), setSpotlightEnabled: vi.fn(), setSpotlightOptOut: vi.fn(), getContributions: vi.fn(),
  role: { isAdmin: false }, toast: vi.fn(),
}));
vi.mock("../../api/spotlight", () => ({ ...api }));
vi.mock("../../api/ai", () => ({ getAIStatus: api.getAIStatus }));
vi.mock("../../hooks/useRole", () => ({ useRole: () => api.role }));
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: api.toast }) }));

import Spotlight from "../../pages/Spotlight";
import SpotlightCard from "../../components/spotlight/SpotlightCard";

const kudos = { id: "k1", fromName: "Amy", toName: "Bob", toEmail: "bob@x.com", value: "HELPED", valueLabel: "Helped a teammate", message: "Stayed late to unblock my release", taskId: "t7", createdAt: "2026-11-18T09:00:00", reactions: [{ emoji: "🎉", count: 2, mine: false }], mine: false, toMe: false, canDelete: false };
const star = { month: "2026-11", enabled: true, minGivers: 2, stars: [{ email: "bob@x.com", name: "Bob", title: "Engineer", kudos: 3, givers: 3, values: [{ value: "HELPED", label: "Helped a teammate", count: 3 }], highlights: [{ from: "Amy", message: "Unblocked my release" }] }] };
const settings = { enabled: true, optedOut: false, isAdmin: false, dailyLimit: 5, emoji: ["👏", "🎉", "❤️", "🚀"], values: [] };
const wrap = (ui) => render(<MemoryRouter>{ui}</MemoryRouter>);

beforeEach(() => {
  api.role.isAdmin = false;
  Object.values(api).forEach((f) => f.mockReset?.());
  api.getSpotlightFeed.mockResolvedValue({ data: { enabled: true, total: 1, rows: [kudos] } });
  api.getSpotlightStar.mockResolvedValue({ data: star });
  api.getSpotlightSettings.mockResolvedValue({ data: settings });
  api.getSpotlightPeople.mockResolvedValue({ data: [{ email: "bob@x.com", name: "Bob", title: "Engineer" }, { email: "cat@x.com", name: "Cat" }] });
  api.getAIStatus.mockResolvedValue({ data: { state: "OFF" } });
  api.reactToKudos.mockResolvedValue({ data: kudos });
  api.giveKudos.mockResolvedValue({ data: kudos });
  api.getSpotlightSummary.mockResolvedValue({ data: { enabled: true, month: "2026-11", star: star.stars, recent: [kudos], receivedThisWeek: 2, canGive: true, dailyLimit: 5 } });
});

describe("Spotlight page", () => {
  it("shows the star, what teammates said, and the wall", async () => {
    wrap(<Spotlight />);
    expect(await screen.findByText(/Star of November 2026/)).toBeInTheDocument();
    expect(screen.getAllByText("Bob").length).toBeGreaterThan(0);
    expect(screen.getByText("3 kudos from 3 teammates")).toBeInTheDocument();
    expect(await screen.findByText("Stayed late to unblock my release")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "View task" })).toHaveAttribute("href", "/tasks?highlight=t7");
  });

  it("explains an empty month instead of inventing a star", async () => {
    api.getSpotlightStar.mockResolvedValue({ data: { ...star, stars: [] } });
    wrap(<Spotlight />);
    expect(await screen.findByText(/No star yet for November 2026/)).toBeInTheDocument();
    expect(screen.getByText(/at least 2 different teammates/)).toBeInTheDocument();
  });

  it("filters by what it was for and reacts with the chosen emoji", async () => {
    wrap(<Spotlight />);
    await screen.findByText("Stayed late to unblock my release");
    fireEvent.click(screen.getByRole("button", { name: "Great collaboration" }));
    await waitFor(() => expect(api.getSpotlightFeed.mock.calls.at(-1)[0]).toEqual(expect.objectContaining({ value: "COLLAB", page: 0 })));
    fireEvent.click(await screen.findByRole("button", { name: "React 🎉, 2" }));
    await waitFor(() => expect(api.reactToKudos).toHaveBeenCalledWith("k1", "🎉"));
  });

  it("shows an error with retry, and an empty wall", async () => {
    api.getSpotlightFeed.mockRejectedValueOnce(new Error("x"));
    wrap(<Spotlight />);
    fireEvent.click(await screen.findByRole("button", { name: "Try again" }));
    expect(await screen.findByText("Stayed late to unblock my release")).toBeInTheDocument();
    api.getSpotlightFeed.mockResolvedValue({ data: { enabled: true, total: 0, rows: [] } });
    fireEvent.click(screen.getByRole("button", { name: "Helped a teammate" }));
    expect(await screen.findByText(/No kudos for this yet/)).toBeInTheDocument();
  });

  it("only shows the remove button on kudos you can delete, and the contribution view only to admins", async () => {
    wrap(<Spotlight />);
    await screen.findByText("Stayed late to unblock my release");
    expect(screen.queryByRole("button", { name: "Remove this kudos" })).toBeNull();
    expect(screen.queryByRole("tab", { name: "Contribution view" })).toBeNull();
  });

  it("gives admins the contribution view with its warning, listed without scores", async () => {
    api.role.isAdmin = true;
    api.getContributions.mockResolvedValue({ data: { note: "Never a score or a ranking.", rows: [{ name: "Amy", tasksCompleted: 4, tasksOpen: 1, kudosReceived: 0, kudosGiven: 2 }] } });
    wrap(<Spotlight />);
    fireEvent.click(await screen.findByRole("tab", { name: "Contribution view" }));
    expect(await screen.findByText("Never a score or a ranking.")).toBeInTheDocument();
    expect(screen.getByRole("table")).toBeInTheDocument();
    expect(screen.queryByText(/rank #|score:/i)).toBeNull();
  });

  it("lets anyone opt out of being picked, and tells a switched-off workspace why it's empty", async () => {
    wrap(<Spotlight />);
    fireEvent.click(await screen.findByRole("tab", { name: "Settings" }));
    api.setSpotlightOptOut.mockResolvedValue({});
    fireEvent.click(screen.getByLabelText(/Don't pick me as Star/));
    await waitFor(() => expect(api.setSpotlightOptOut).toHaveBeenCalledWith(true));
  });

  it("says when Spotlight is switched off", async () => {
    api.getSpotlightSettings.mockResolvedValue({ data: { ...settings, enabled: false } });
    wrap(<Spotlight />);
    expect(await screen.findByText(/switched off for this workspace/)).toBeInTheDocument();
  });
});

describe("Give kudos form", () => {
  it("needs a person, a reason and a message before it sends, then sends exactly that", async () => {
    wrap(<Spotlight />);
    fireEvent.click(await screen.findByRole("button", { name: "Give kudos" }));
    const dlg = await screen.findByRole("dialog");
    const send = within(dlg).getByRole("button", { name: "Send kudos" });
    expect(send).toBeDisabled();
    await within(dlg).findByRole("option", { name: "Bob, Engineer" });
    fireEvent.change(within(dlg).getByRole("combobox"), { target: { value: "bob@x.com" } });
    fireEvent.click(within(dlg).getByLabelText("Shipped it"));
    fireEvent.change(within(dlg).getByLabelText(/What did they do/), { target: { value: "  Shipped the launch  " } });
    expect(send).toBeEnabled();
    fireEvent.click(send);
    await waitFor(() => expect(api.giveKudos).toHaveBeenCalledWith({ toEmail: "bob@x.com", value: "SHIPPED", message: "Shipped the launch", taskId: undefined, projectId: undefined }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  });

  it("shows the server's reason, such as the daily limit, and keeps what was typed", async () => {
    api.giveKudos.mockRejectedValue({ response: { status: 429, data: { message: "You've given 5 kudos today. That's the daily limit." } } });
    wrap(<Spotlight />);
    fireEvent.click(await screen.findByRole("button", { name: "Give kudos" }));
    const dlg = await screen.findByRole("dialog");
    await within(dlg).findByRole("option", { name: "Cat" });
    fireEvent.change(within(dlg).getByRole("combobox"), { target: { value: "cat@x.com" } });
    fireEvent.click(within(dlg).getByLabelText("Great collaboration"));
    fireEvent.change(within(dlg).getByLabelText(/What did they do/), { target: { value: "Thanks" } });
    fireEvent.click(within(dlg).getByRole("button", { name: "Send kudos" }));
    expect(await within(dlg).findByRole("alert")).toHaveTextContent("daily limit");
    expect(within(dlg).getByLabelText(/What did they do/)).toHaveValue("Thanks");
    fireEvent.keyDown(window, { key: "Escape" });
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  });
});

describe("Dashboard card", () => {
  it("shows the star, the latest kudos and a recognised-you banner", async () => {
    wrap(<SpotlightCard />);
    expect(await screen.findByText("You were thanked 2 times this week.")).toBeInTheDocument();
    expect(screen.getByText(/Star of November 2026/)).toBeInTheDocument();
    expect(screen.getByText(/“Stayed late to unblock my release”/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "See all" })).toHaveAttribute("href", "/spotlight");
  });

  it("renders nothing when Spotlight is off, fails, or sends junk", async () => {
    api.getSpotlightSummary.mockResolvedValue({ data: { enabled: false } });
    const a = wrap(<SpotlightCard />);
    await waitFor(() => expect(api.getSpotlightSummary).toHaveBeenCalled());
    expect(a.container).toBeEmptyDOMElement();
    a.unmount();
    api.getSpotlightSummary.mockRejectedValue(new Error("x"));
    const b = wrap(<SpotlightCard />);
    await waitFor(() => expect(api.getSpotlightSummary).toHaveBeenCalledTimes(2));
    expect(b.container).toBeEmptyDOMElement();
    b.unmount();
    api.getSpotlightSummary.mockResolvedValue({ data: [] });
    const c = wrap(<SpotlightCard />);
    await waitFor(() => expect(api.getSpotlightSummary).toHaveBeenCalledTimes(3));
    expect(c.container).toBeEmptyDOMElement();
  });

  it("hides the give button for someone who isn't a member", async () => {
    api.getSpotlightSummary.mockResolvedValue({ data: { enabled: true, month: "2026-11", star: [], recent: [], canGive: false } });
    wrap(<SpotlightCard />);
    expect(await screen.findByText(/No star yet/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Give kudos" })).toBeNull();
  });
});

describe("AI help with the wording", () => {
  const open = async () => {
    wrap(<Spotlight />);
    fireEvent.click(await screen.findByRole("button", { name: "Give kudos" }));
    return await screen.findByRole("dialog");
  };
  const write = (dlg, text) => fireEvent.change(within(dlg).getByLabelText(/What did they do/), { target: { value: text } });

  it("has no AI button when AI is off or not set up", async () => {
    const dlg = await open();
    await within(dlg).findByRole("option", { name: "Cat" });
    expect(within(dlg).queryByRole("button", { name: /Improve with AI/ })).toBeNull();
  });

  it("needs a few words first, then shows a suggestion you can accept without sending anything", async () => {
    api.getAIStatus.mockResolvedValue({ data: { state: "ON" } });
    api.polishKudos.mockResolvedValue({ data: { text: "Amy stayed late to unblock the release, which let the team ship on time." } });
    const dlg = await open();
    const btn = await within(dlg).findByRole("button", { name: /Improve with AI/ });
    expect(btn).toBeDisabled();
    write(dlg, "amy stayed late fixing the release");
    fireEvent.click(btn);
    expect(await within(dlg).findByText("Amy stayed late to unblock the release, which let the team ship on time.")).toBeInTheDocument();
    expect(api.polishKudos).toHaveBeenCalledWith("amy stayed late fixing the release", "");
    expect(within(dlg).getByLabelText(/What did they do/)).toHaveValue("amy stayed late fixing the release");   // not replaced until you choose
    fireEvent.click(within(dlg).getByRole("button", { name: "Use this" }));
    expect(within(dlg).getByLabelText(/What did they do/)).toHaveValue("Amy stayed late to unblock the release, which let the team ship on time.");
    expect(within(dlg).queryByText("Suggested wording")).toBeNull();
    expect(api.giveKudos).not.toHaveBeenCalled();
  });

  it("keeps the person's text on 'Keep mine', and sends the chosen reason as context", async () => {
    api.getAIStatus.mockResolvedValue({ data: { state: "ON" } });
    api.polishKudos.mockResolvedValue({ data: { text: "Better wording." } });
    const dlg = await open();
    fireEvent.click(within(dlg).getByLabelText("Shipped it"));
    write(dlg, "shipped the whole launch alone");
    fireEvent.click(await within(dlg).findByRole("button", { name: /Improve with AI/ }));
    await within(dlg).findByText("Better wording.");
    expect(api.polishKudos).toHaveBeenCalledWith("shipped the whole launch alone", "SHIPPED");
    fireEvent.click(within(dlg).getByRole("button", { name: "Keep mine" }));
    expect(within(dlg).getByLabelText(/What did they do/)).toHaveValue("shipped the whole launch alone");
  });

  it("explains a failure and leaves the text alone; editing clears an old suggestion", async () => {
    api.getAIStatus.mockResolvedValue({ data: { state: "ON" } });
    api.polishKudos.mockRejectedValueOnce({ response: { status: 502, data: { message: "The AI couldn't help with this right now. Your text is unchanged." } } });
    const dlg = await open();
    write(dlg, "great job on the migration");
    fireEvent.click(await within(dlg).findByRole("button", { name: /Improve with AI/ }));
    expect(await within(dlg).findByRole("alert")).toHaveTextContent("Your text is unchanged");
    expect(within(dlg).getByLabelText(/What did they do/)).toHaveValue("great job on the migration");
    api.polishKudos.mockResolvedValueOnce({ data: { text: "Nice wording." } });
    fireEvent.click(within(dlg).getByRole("button", { name: /Improve with AI/ }));
    await within(dlg).findByText("Nice wording.");
    write(dlg, "great job on the migration!");
    expect(within(dlg).queryByText("Nice wording.")).toBeNull();
  });
});
