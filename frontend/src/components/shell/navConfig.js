// The app's navigation in one place: the sidebar renders it and the top bar
// uses it to name the current page ("Work / Projects"). Every route the old
// emoji sidebar linked to is still here; only the grouping and icons changed.
import {
  LayoutDashboard, Bot, FolderKanban, SquareCheckBig, Columns3, CalendarDays,
  GanttChart, ClipboardList, Rocket, Target, Timer, Layers, Map, Briefcase,
  GitPullRequest, FileText, Mic, BookOpen, Lightbulb, Network, LineChart,
  FileStack, Gauge, Presentation, PiggyBank, Shuffle, Clock, Users, Building2,
  MessageSquare, History, Workflow, Zap, ArrowLeftRight, Plug, Download,
  Sparkles, Brain, Wand2, Tag, SlidersHorizontal, Building, ShieldCheck,
  KeyRound, Palette, Wrench, Code2, UserCircle, Settings, AlarmClock, Award, Handshake, Calculator, Contact, Boxes, ShoppingCart, FolderOpen, MessagesSquare, CalendarClock,
  Sparkles as AiGovIcon,
  Receipt,
  Laptop,
  PenTool,
  Store,
  Factory,
  Bug,
  Repeat,
  Hammer,
} from "lucide-react";

// gate: { can: "<capability>" } (access context) or { cando: "<action>" } (role)
export const NAV_TOP = [
  { to: "/", label: "Dashboard", icon: LayoutDashboard, end: true },
  // One place for meetings: notes, recordings, transcripts and links, with summaries, decisions and action items.
  // (It took over the old Meetings notes page and the first Meeting assistant; an admin can still turn it off.)
  { to: "/meetings", label: "Meetings", icon: Mic, gate: { can: "USE_MEETING_ASSISTANT", flag: "aiMeetingAssistant" } },
  // The CRM page checks its own switch (Admin Centre → Feature flags: crm) and the person's CRM role, and says so plainly when either is off.
  { to: "/crm", label: "CRM", icon: Handshake },
  // Accounting checks its own switch (Feature flags: accounting) and the person's accounting role, and says so plainly when either is off.
  { to: "/accounting", label: "Accounting", icon: Calculator },
  // HR checks its own switch (Feature flags: hr) and says so plainly when it is off.
  { to: "/hr", label: "HR", icon: Contact },
  // Inventory and Procurement check their own switches (Feature flags: inventory, procurement) and say so plainly when off.
  { to: "/business-overview", label: "Business overview", icon: Gauge },
  { to: "/schedule", label: "Time and scheduling", icon: CalendarClock },
  { to: "/chat-tools", label: "Chat tools", icon: MessagesSquare },
  { to: "/files", label: "Files", icon: FolderOpen },
  { to: "/approvals", label: "My approvals", icon: SquareCheckBig },
  { to: "/ai-actions", label: "AI actions", icon: Bot },
  { to: "/ai-governance", label: "AI governance", icon: AiGovIcon },
  { to: "/inventory", label: "Inventory", icon: Boxes },
  { to: "/procurement", label: "Procurement", icon: ShoppingCart },
  { to: "/integration-hub", label: "Integration hub", icon: Plug },
  { to: "/preferences", label: "Preferences", icon: SlidersHorizontal },
  { to: "/workflows", label: "Business workflows", icon: Workflow },
  { to: "/command", label: "Command centre", icon: LayoutDashboard },
  { to: "/secgov", label: "Security and governance", icon: ShieldCheck },
  { to: "/lowcode", label: "App builder", icon: Hammer },
  { to: "/subscriptions", label: "Subscriptions", icon: Repeat },
  { to: "/devqa", label: "Development and QA", icon: Bug },
  { to: "/planning", label: "Planning", icon: Target },
  { to: "/fieldservice", label: "Field service", icon: Wrench },
  { to: "/manufacturing", label: "Manufacturing", icon: Factory },
  { to: "/commerce", label: "Shop", icon: Store },
  { to: "/board", label: "Whiteboards", icon: PenTool },
  { to: "/forms", label: "Forms", icon: ClipboardList },
  { to: "/expense", label: "Expenses", icon: Receipt },
];

export const NAV_GROUPS = [
  { id: "work", label: "Work", icon: FolderKanban, defaultOpen: true, items: [
    { to: "/projects", label: "Projects", icon: FolderKanban, badge: "overdueProjects" },
    { to: "/tasks", label: "Tasks", icon: SquareCheckBig, badge: "overdueTasksOnly" },
    { to: "/kanban", label: "Kanban", icon: Columns3 },
    { to: "/calendar", label: "Calendar", icon: CalendarDays },
    { to: "/gantt", label: "Gantt", icon: GanttChart },
    { to: "/jira-board", label: "Jira board", icon: ClipboardList, end: true },
    { to: "/deployments", label: "Deployments", icon: Rocket },
  ] },
  { id: "plan", label: "Plan", icon: Target, items: [
    { to: "/goals", label: "Goals", icon: Target },
    { to: "/sprints", label: "Sprints", icon: Timer },
    { to: "/epics", label: "Epics", icon: Layers },
    { to: "/roadmap", label: "Roadmap & RAID", icon: Map },
    { to: "/portfolio", label: "Portfolio", icon: Briefcase },
    { to: "/portfolio-plus", label: "Portfolio+", icon: Briefcase },
    { to: "/change-requests", label: "Change requests", icon: GitPullRequest },
  ] },
  { id: "knowledge", label: "Knowledge", icon: BookOpen, items: [
    { to: "/docs", label: "Docs", icon: FileText },
    { to: "/sops", label: "SOPs", icon: BookOpen },
    { to: "/decisions", label: "Decisions", icon: Lightbulb },
    { to: "/knowledge-graph", label: "Knowledge graph", icon: Network },
  ] },
  { id: "insights", label: "Insights", icon: LineChart, items: [
    { to: "/insights", label: "Reports & Analytics", icon: LineChart },
    { to: "/analytics", label: "Analytics", icon: LineChart },
    { to: "/reports", label: "Reports", icon: FileStack },
    { to: "/kpis", label: "KPI tracker", icon: Gauge },
    { to: "/executive", label: "Executive", icon: Presentation },
    { to: "/roi", label: "ROI engine", icon: PiggyBank },
    { to: "/scenarios", label: "Scenarios", icon: Shuffle },
    { to: "/time-tracking", label: "Time & billing", icon: Clock },
  ] },
  { id: "people", label: "People", icon: Users, items: [
    { to: "/team", label: "Members", icon: Users },
    // Attendance: only listed when the workspace's "attendance" flag is on.
    { to: "/attendance", label: "Attendance", icon: AlarmClock, gate: { flag: "attendance" } },
    { to: "/spotlight", label: "Spotlight", icon: Award },
    { to: "/org-chart", label: "Org chart", icon: Building2 },
    { to: "/channels", label: "Channels", icon: MessageSquare },
    { to: "/activity", label: "Activity log", icon: History },
  ] },
  { id: "automate", label: "Automate", icon: Workflow, items: [
    { to: "/bpm", label: "BPM studio", icon: Workflow },
    { to: "/automations", label: "Automations", icon: Zap },
    { to: "/automation-hub", label: "Automation hub", icon: Zap },
    { to: "/import-export", label: "Import / Export", icon: ArrowLeftRight },
    { to: "/integrations", label: "Integrations", icon: Plug },
    { to: "/import", label: "Import", icon: Download, end: true },
  ] },
  { id: "ai", label: "AI", icon: Sparkles, items: [
    { to: "/ai", label: "AI assistant", icon: Sparkles, end: true },
    { to: "/ai-intelligence", label: "AI intelligence", icon: Brain },
    { to: "/ai-settings", label: "AI settings", icon: Wand2 },
  ] },
  { id: "settings", label: "Settings", icon: Settings, items: [
    { to: "/categories", label: "Categories", icon: Tag },
    { to: "/custom-fields", label: "Custom fields", icon: SlidersHorizontal },
    { to: "/workspace-settings", label: "Workspace", icon: Building, gate: { cando: "manageSettings" } },
    { to: "/admin", label: "Admin centre", icon: ShieldCheck, gate: { cando: "adminOnly" } },
    { to: "/access-control", label: "Access control", icon: KeyRound, gate: { cando: "adminOnly" } },
    { to: "/white-label", label: "White-label", icon: Palette },
    { to: "/jira-board/settings", label: "Jira settings", icon: Wrench },
    { to: "/developer", label: "Developer", icon: Code2 },
  ] },
];

export const NAV_BOTTOM = [
  { to: "/profile", label: "Profile", icon: UserCircle },
];

// Restricted (department / assigned-work) access: the same short list as before.
export const NAV_RESTRICTED = [
  { to: "/tasks", label: "My tasks", icon: SquareCheckBig },
  { to: "/kanban", label: "Kanban", icon: Columns3 },
  { to: "/calendar", label: "Calendar", icon: CalendarDays },
  { to: "/projects", label: "Projects", icon: FolderKanban },
  { to: "/meetings", label: "Meetings", icon: Mic, gate: { can: "USE_MEETING_ASSISTANT", flag: "aiMeetingAssistant" } },
  { to: "/gantt", label: "Gantt", icon: GanttChart },
  { to: "/goals", label: "Goals", icon: Target },
  { to: "/sprints", label: "Sprints", icon: Timer },
  { to: "/epics", label: "Epics", icon: Layers },
  { to: "/roadmap", label: "Roadmap & RAID", icon: Map },
  { to: "/change-requests", label: "Change requests", icon: GitPullRequest },
  { to: "/portfolio-plus", label: "Portfolio+", icon: Briefcase },
  { to: "/docs", label: "Docs", icon: FileText },
  { to: "/sops", label: "SOPs", icon: BookOpen },
  { to: "/decisions", label: "Decisions", icon: Lightbulb },
  { to: "/channels", label: "Channels", icon: MessageSquare },
  { to: "/reports", label: "Reports", icon: FileStack },
  { to: "/analytics", label: "Analytics", icon: LineChart },
  { to: "/time-tracking", label: "Time", icon: Clock },
  { to: "/ai", label: "AI assistant", icon: Sparkles, end: true },
  { to: "/team", label: "Members", icon: Users },
  { to: "/org-chart", label: "Org chart", icon: Building2 },
  { to: "/attendance", label: "Attendance", icon: AlarmClock, gate: { flag: "attendance" } },
];

/** Does a nav item's route cover this pathname? (`end` items match exactly.) */
export function matchesPath(item, pathname) {
  if (item.to === "/" || item.end) return pathname === item.to;
  return pathname === item.to || pathname.startsWith(item.to + "/");
}

// Pages reached from inside other pages, so they have no sidebar link of their own.
const EXTRA_TITLES = {
  "/search": "Search",
  "/integrations/meeting-platforms": "Meeting platforms",
  "/workspace-setup": "Workspace setup",
  "/workflow-guide": "Workflow guide",
};

/**
 * Where the current page sits in the navigation, for the top bar:
 * { section: "Work", label: "Projects" }. The most specific match wins, so
 * /jira-board/settings reads "Settings / Jira Settings", not "Work / Jira Board".
 */
export function locate(pathname) {
  let best = null;
  const consider = (item, section) => {
    if (!matchesPath(item, pathname)) return;
    if (!best || item.to.length > best.to.length) best = { to: item.to, section, label: item.label };
  };
  NAV_TOP.forEach(i => consider(i, null));
  NAV_GROUPS.forEach(g => g.items.forEach(i => consider(i, g.label)));
  NAV_BOTTOM.forEach(i => consider(i, null));
  if (best) return { section: best.section, label: best.label };
  if (EXTRA_TITLES[pathname]) return { section: null, label: EXTRA_TITLES[pathname] };
  const first = pathname.split("/").filter(Boolean)[0] || "";
  const label = first.replace(/-/g, " ").replace(/\b\w/g, c => c.toUpperCase());
  return { section: null, label: label || "Dashboard" };
}

