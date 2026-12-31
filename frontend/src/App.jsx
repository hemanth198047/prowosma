import { useState, useEffect, useRef, Suspense } from "react";
import { lazyWithRetry } from "./utils/lazyWithRetry";
import { BrowserRouter, Routes, Route, Link, Navigate, useLocation } from "react-router-dom";
import Dashboard from "./pages/Dashboard";
import Projects from "./pages/Projects";
const Tasks = lazyWithRetry(() => import("./pages/Tasks"));
const Goals = lazyWithRetry(() => import("./pages/Goals"));
const Categories = lazyWithRetry(() => import("./pages/Categories"));
import Breadcrumb from "./components/Breadcrumb";
import SidebarNav from "./components/shell/SidebarNav";
import TopbarTrail from "./components/shell/TopbarTrail";
import { Menu, X, PanelLeft, Search as SearchIcon } from "lucide-react";
import GlobalLoadingBar from "./components/GlobalLoadingBar";
const Search = lazyWithRetry(() => import("./pages/Search"));
import "./App.css";
import ThemeToggle from "./components/ThemeToggle";
const Calendar = lazyWithRetry(() => import("./pages/Calendar"));
const Kanban = lazyWithRetry(() => import("./pages/Kanban"));
const Sprints = lazyWithRetry(() => import("./pages/Sprints"));
const Portfolio = lazyWithRetry(() => import("./pages/Portfolio"));
const Importer = lazyWithRetry(() => import("./pages/Importer"));
const Automations = lazyWithRetry(() => import("./pages/Automations"));
const KpiTracker = lazyWithRetry(() => import("./pages/KpiTracker"));
const AdminCenter = lazyWithRetry(() => import("./pages/AdminCenter"));
const ExecutiveDashboard = lazyWithRetry(() => import("./pages/ExecutiveDashboard"));
const AIIntelligence = lazyWithRetry(() => import("./pages/AIIntelligence"));
const RoadmapAndRaid = lazyWithRetry(() => import("./pages/RoadmapAndRaid"));
const PortfolioPlus = lazyWithRetry(() => import("./pages/PortfolioPlus"));
const Channels = lazyWithRetry(() => import("./pages/Channels"));
const BpmStudio = lazyWithRetry(() => import("./pages/BpmStudio"));
const RoiEngine = lazyWithRetry(() => import("./pages/RoiEngine"));
const DecisionLog = lazyWithRetry(() => import("./pages/DecisionLog"));
const ChangeRequests = lazyWithRetry(() => import("./pages/ChangeRequests"));
const ScenarioPlanning = lazyWithRetry(() => import("./pages/ScenarioPlanning"));
import Epics               from "./pages/Epics";
const DeploymentAnalytics = lazyWithRetry(() => import("./pages/DeploymentAnalytics"));
import KnowledgeGraph      from "./pages/KnowledgeGraph";
import MagicLogin   from "./pages/MagicLogin";
const Team = lazyWithRetry(() => import("./pages/Team"));
const OrgChart = lazyWithRetry(() => import("./pages/OrgChart"));
import { AuthProvider } from "./context/AuthContext.jsx";
import { useAuth } from "./hooks/useAuth";
const ImportExport = lazyWithRetry(() => import("./pages/ImportExport"));
import { pingPresence } from "./api/team";
import Login from "./pages/Login";
import ProtectedRoute from "./components/ProtectedRoute";
import { useNavigate } from "react-router-dom";
const ActivityLog = lazyWithRetry(() => import("./pages/ActivityLog"));
const Reports = lazyWithRetry(() => import("./pages/Reports"));
import NotificationBell from "./components/NotificationBell";
import LiveClock from "./components/LiveClock";
import ClockWidget from "./components/ClockWidget";
import LiveActivityFeed from "./components/LiveActivityFeed";
import NotificationPrompt from "./components/NotificationPrompt";
import { TimerOrClock, WorkTimerStrip } from "./components/WorkTimer";
import EditorWorkTimer from "./components/EditorWorkTimer";
import MobileTabBar from "./components/shell/MobileTabBar";
import ConnectionStatus from "./components/ConnectionStatus";
import AIStatus from "./components/AIStatus";
import PWAInstallBanner from "./components/PWAInstallBanner";
import CommandPalette from "./components/CommandPalette";
import ShortcutsHelp from "./components/ShortcutsHelp";
import { useKeyboardShortcuts } from "./hooks/useKeyboardShortcuts";
import { getDashboardSummary } from "./api/dashboard";
const CustomFields = lazyWithRetry(() => import("./pages/CustomFields"));
const Integrations = lazyWithRetry(() => import("./pages/Integrations"));
const AiMeetingAssistant = lazyWithRetry(() => import("./pages/AiMeetingAssistant"));
const CrmLayout = lazyWithRetry(() => import("./pages/crm/CrmLayout"));
const CrmHome = lazyWithRetry(() => import("./pages/crm/CrmHome"));
const CrmList = lazyWithRetry(() => import("./pages/crm/CrmList"));
const CrmRecord = lazyWithRetry(() => import("./pages/crm/RecordRouter"));
const DealsBoard = lazyWithRetry(() => import("./pages/crm/DealsBoard"));
const CrmSupportHours = lazyWithRetry(() => import("./pages/crm/SupportHoursView"));
const CrmMktTools = lazyWithRetry(() => import("./pages/crm/MarketingToolsView"));
const LeadFormPage = lazyWithRetry(() => import("./pages/crm/LeadFormPage"));
const UnsubscribePage = lazyWithRetry(() => import("./pages/crm/UnsubscribePage"));
const CrmContractDocs = lazyWithRetry(() => import("./pages/crm/ContractDocsView"));
const ContractSignPage = lazyWithRetry(() => import("./pages/crm/ContractSignPage"));
const HrPerformance = lazyWithRetry(() => import("./pages/hr/PerformanceView"));
const HrLearning = lazyWithRetry(() => import("./pages/hr/LearningView"));
const CrmDesk = lazyWithRetry(() => import("./pages/crm/DeskView"));
const CrmSupportHub = lazyWithRetry(() => import("./pages/crm/SupportHubView"));
const SupportPortalPage = lazyWithRetry(() => import("./pages/crm/SupportPortalPage"));
const CsatPage = lazyWithRetry(() => import("./pages/crm/CsatPage"));
const ApprovalLinkPage = lazyWithRetry(() => import("./pages/crm/ApprovalLinkPage"));
const WebTicketPage = lazyWithRetry(() => import("./pages/crm/WebTicketPage"));
const CareersPage = lazyWithRetry(() => import("./pages/hr/CareersPage"));
const CrmSuccess = lazyWithRetry(() => import("./pages/crm/SuccessView"));
const CrmReports = lazyWithRetry(() => import("./pages/crm/ReportsView"));
const CrmAutomations = lazyWithRetry(() => import("./pages/crm/AutomationView"));
const CrmData = lazyWithRetry(() => import("./pages/crm/DataView"));
const CrmTargets = lazyWithRetry(() => import("./pages/crm/TargetsView"));
const CrmIntegrations = lazyWithRetry(() => import("./pages/crm/IntegrationsView"));
const CrmPriceBooks = lazyWithRetry(() => import("./pages/crm/PriceBooksView"));
const CrmTerritories = lazyWithRetry(() => import("./pages/crm/TerritoriesView"));
const ExpensePage = lazyWithRetry(() => import("./pages/ExpensePage.jsx"));
const AssetsPage = lazyWithRetry(() => import("./pages/AssetsPage.jsx"));
const FormsPage = lazyWithRetry(() => import("./pages/FormsPage.jsx"));
const FormFillPage = lazyWithRetry(() => import("./pages/FormFillPage"));
const BoardPage = lazyWithRetry(() => import("./pages/BoardPage.jsx"));
const CommercePage = lazyWithRetry(() => import("./pages/CommercePage.jsx"));
const PosPage = lazyWithRetry(() => import("./pages/PosPage"));
const ShopPage = lazyWithRetry(() => import("./pages/ShopPage"));
const ManufacturingPage = lazyWithRetry(() => import("./pages/ManufacturingPage.jsx"));
const FieldServicePage = lazyWithRetry(() => import("./pages/FieldServicePage.jsx"));
const PlanningPage = lazyWithRetry(() => import("./pages/PlanningPage.jsx"));
const DevQaPage = lazyWithRetry(() => import("./pages/DevQaPage.jsx"));
const SubscriptionsPage = lazyWithRetry(() => import("./pages/SubscriptionsPage.jsx"));
const LowCodePage = lazyWithRetry(() => import("./pages/LowCodePage.jsx"));
const SecGovPage = lazyWithRetry(() => import("./pages/SecGovPage"));
const CommandCenterPage = lazyWithRetry(() => import("./pages/CommandCenterPage"));
const WorkflowsPage = lazyWithRetry(() => import("./pages/WorkflowsPage"));
const PreferencesPage = lazyWithRetry(() => import("./pages/PreferencesPage"));
const IntegrationHubPage = lazyWithRetry(() => import("./pages/IntegrationHubPage"));
import { RouteTracker } from "./pages/PreferencesPage";
import NoticeBanner from "./components/NoticeBanner";
const PlatformPage = lazyWithRetry(() => import("./pages/PlatformPage"));
const BusinessOverviewPage = lazyWithRetry(() => import("./pages/BusinessOverviewPage"));
const AiGovernancePage = lazyWithRetry(() => import("./pages/AiGovernancePage"));
const MyApprovalsPage = lazyWithRetry(() => import("./pages/MyApprovalsPage"));
const AiActionsPage = lazyWithRetry(() => import("./pages/AiActionsPage"));
const ApprovalHubLinkPage = lazyWithRetry(() => import("./pages/ApprovalHubLinkPage"));
const AutomationHubPage = lazyWithRetry(() => import("./pages/AutomationHubPage"));
const SchedulePage = lazyWithRetry(() => import("./pages/SchedulePage"));
const SupplierPortalPage = lazyWithRetry(() => import("./pages/SupplierPortalPage"));
const BookingPage = lazyWithRetry(() => import("./pages/BookingPage").then((m) => ({ default: m.BookingPage })));
const CancelBookingPage = lazyWithRetry(() => import("./pages/BookingPage").then((m) => ({ default: m.CancelBookingPage })));
const ChatToolsPage = lazyWithRetry(() => import("./pages/ChatToolsPage"));
const FilesPage = lazyWithRetry(() => import("./pages/FilesPage"));
const SharedFilePage = lazyWithRetry(() => import("./pages/SharedFilePage"));
const InventoryPage = lazyWithRetry(() => import("./pages/InventoryPage"));
const ProcurementPage = lazyWithRetry(() => import("./pages/ProcurementPage"));
const HrLayout = lazyWithRetry(() => import("./pages/hr/HrLayout"));
const HrDirectory = lazyWithRetry(() => import("./pages/hr/DirectoryView"));
const HrEmployee = lazyWithRetry(() => import("./pages/hr/EmployeeView"));
const HrSetup = lazyWithRetry(() => import("./pages/hr/SetupView"));
const HrLeave = lazyWithRetry(() => import("./pages/hr/LeaveView"));
const HrLeaveSetup = lazyWithRetry(() => import("./pages/hr/LeaveSetupView"));
const HrTasks = lazyWithRetry(() => import("./pages/hr/TasksView"));
const HrMine = lazyWithRetry(() => import("./pages/hr/MyHrView"));
const HrMyTeam = lazyWithRetry(() => import("./pages/hr/MyTeamView"));
const HrBenefits = lazyWithRetry(() => import("./pages/hr/BenefitsView"));
const HrEngagement = lazyWithRetry(() => import("./pages/hr/EngagementView"));
const HrChecklistSetup = lazyWithRetry(() => import("./pages/hr/ChecklistSetupView"));
const HrPayroll = lazyWithRetry(() => import("./pages/hr/PayrollView"));
const HrPayslips = lazyWithRetry(() => import("./pages/hr/PayrollView").then((m) => ({ default: m.MyPayslipsView })));
const HrClaims = lazyWithRetry(() => import("./pages/hr/PayrollView").then((m) => ({ default: m.MyClaimsView })));
const HrDeclarations = lazyWithRetry(() => import("./pages/hr/PayrollView").then((m) => ({ default: m.MyDeclarationsView })));
const HrAttendance = lazyWithRetry(() => import("./pages/hr/AttendanceView"));
const HrNews = lazyWithRetry(() => import("./pages/hr/NewsView"));
const HrCases = lazyWithRetry(() => import("./pages/hr/CasesView"));
const HrWorkforce = lazyWithRetry(() => import("./pages/hr/WorkforceView"));
const HrPeople = lazyWithRetry(() => import("./pages/hr/PeopleView"));
const HrRecruiting = lazyWithRetry(() => import("./pages/hr/RecruitingView"));
const HrInterviews = lazyWithRetry(() => import("./pages/hr/RecruitingView").then((m) => ({ default: m.MyInterviewsView })));
const HrChart = lazyWithRetry(() => import("./pages/hr/OrgChartView"));
const AccountingLayout = lazyWithRetry(() => import("./pages/accounting/AccountingLayout"));
const AccJournals = lazyWithRetry(() => import("./pages/accounting/JournalsView"));
const AccDrafts = lazyWithRetry(() => import("./pages/accounting/DraftsView"));
const AccCustomers = lazyWithRetry(() => import("./pages/accounting/ReceivablesView").then((m) => ({ default: m.CustomersView })));
const AccInvoices = lazyWithRetry(() => import("./pages/accounting/ReceivablesView").then((m) => ({ default: m.InvoicesView })));
const AccVendors = lazyWithRetry(() => import("./pages/accounting/PayablesView").then((m) => ({ default: m.VendorsView })));
const AccBills = lazyWithRetry(() => import("./pages/accounting/PayablesView").then((m) => ({ default: m.BillsView })));
const AccPayAgeing = lazyWithRetry(() => import("./pages/accounting/PayablesView").then((m) => ({ default: m.PayablesAgeingView })));
const AccTaxCodes = lazyWithRetry(() => import("./pages/accounting/TaxView").then((m) => ({ default: m.TaxCodesView })));
const AccTaxSummary = lazyWithRetry(() => import("./pages/accounting/TaxView").then((m) => ({ default: m.TaxSummaryView })));
const AccReconcile = lazyWithRetry(() => import("./pages/accounting/ReconcileView"));
const AccSchedRev = lazyWithRetry(() => import("./pages/accounting/ScheduledReversalsView"));
const AccForeign = lazyWithRetry(() => import("./pages/accounting/ForeignCurrencyView"));
const AccCashFlow = lazyWithRetry(() => import("./pages/accounting/CashFlowView"));
const AccBudget = lazyWithRetry(() => import("./pages/accounting/BudgetView"));
const AccAgeing = lazyWithRetry(() => import("./pages/accounting/ReceivablesView").then((m) => ({ default: m.AgeingView })));
const AccChart = lazyWithRetry(() => import("./pages/accounting/ChartView"));
const AccLedger = lazyWithRetry(() => import("./pages/accounting/ReportsView").then((m) => ({ default: m.LedgerView })));
const AccTrialBalance = lazyWithRetry(() => import("./pages/accounting/ReportsView").then((m) => ({ default: m.TrialBalanceView })));
const AccPnl = lazyWithRetry(() => import("./pages/accounting/ReportsView").then((m) => ({ default: m.ProfitAndLossView })));
const AccBalanceSheet = lazyWithRetry(() => import("./pages/accounting/ReportsView").then((m) => ({ default: m.BalanceSheetView })));
const AccSetup = lazyWithRetry(() => import("./pages/accounting/SetupView"));
const CrmSign = lazyWithRetry(() => import("./pages/crm/SignPage"));
const AiMeetingGoogleCallback = lazyWithRetry(() => import("./pages/AiMeetingGoogleCallback"));
const Attendance = lazyWithRetry(() => import("./pages/Attendance"));
const MeetingPlatforms = lazyWithRetry(() => import("./pages/MeetingPlatforms"));
const GoogleMeetCallback = lazyWithRetry(() => import("./pages/GoogleMeetCallback"));
const AIAssistant = lazyWithRetry(() => import("./pages/AIAssistant"));
const AISettings = lazyWithRetry(() => import("./pages/AISettings"));
const AccessControl = lazyWithRetry(() => import("./pages/AccessControl"));
// ThemeSwitcher (named color themes), FontSwitcher, and DesignSwitcher (50
// built-in skins + a custom color-picker) removed — a product with a fixed,
// deliberate visual identity doesn't let every viewer swap it out at
// runtime; see the design-system redesign notes. ThemeToggle (real
// light/dark only) is the one appearance control that remains.
import HelpGuide from "./components/HelpGuide";
import ChatBot from "./components/ChatBot";
const Licensing = lazyWithRetry(() => import("./pages/Licensing"));
const WhiteLabel = lazyWithRetry(() => import("./pages/WhiteLabel"));
const JiraBoard          = lazyWithRetry(() => import("./pages/JiraBoard"));
const JiraBoardSettings  = lazyWithRetry(() => import("./pages/JiraBoardSettings"));
const WorkflowGuide = lazyWithRetry(() => import('./pages/WorkflowGuide'));
const WorkspaceSetup = lazyWithRetry(() => import("./pages/WorkspaceSetup"));
const Gantt = lazyWithRetry(() => import("./pages/Gantt"));
const Analytics = lazyWithRetry(() => import("./pages/Analytics"));
const Insights = lazyWithRetry(() => import("./pages/Insights"));
const Spotlight = lazyWithRetry(() => import("./pages/Spotlight"));
const DeveloperPortal = lazyWithRetry(() => import("./pages/DeveloperPortal"));
const TimeTracking = lazyWithRetry(() => import("./pages/TimeTracking"));
import ProfileSettings from "./pages/ProfileSettings";
const WorkspaceSettings = lazyWithRetry(() => import("./pages/WorkspaceSettings"));
import RoleBadge from "./components/RoleBadge";
import { useRole } from "./hooks/useRole";
import AcceptInvite from "./pages/AcceptInvite";
import Auth0Callback from "./pages/Auth0Callback";
import { RoleProvider } from "./context/RoleContext.jsx";
import { AccessProvider } from "./context/AccessContext.jsx";
import { useAccess } from "./hooks/useAccess";
import { isPathAllowedForRestricted, RESTRICTED_LANDING } from "./utils/accessAreas";
import { ToastProvider } from "./components/Toast";
import { ConfirmProvider } from "./components/ConfirmDialog";
import PeopleProvider from "./components/people/PeopleProvider";
const Docs = lazyWithRetry(() => import("./pages/Docs"));
import EarlierMeetings, { MeetingRedirect, OldAssistantRedirect } from "./pages/EarlierMeetings";
import Sops      from "./pages/Sops";

import { usePWA } from "./hooks/usePWA";
import { Gem as IcGem } from "lucide-react";
import { applyDesign, activeDesign, DESIGNS, DESIGN_CHANGED_EVENT } from "./utils/design";
import AppVersion from "./components/AppVersion";
import PageErrorBoundary from "./components/PageErrorBoundary";


/* ── Classic / New design, in the user menu ─────────────────────── */
function DesignChoice() {
  const [design, setDesign] = useState(activeDesign());
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    const on = (e) => setDesign(e.detail);
    window.addEventListener(DESIGN_CHANGED_EVENT, on);
    return () => window.removeEventListener(DESIGN_CHANGED_EVENT, on);
  }, []);
  const pick = async (d) => { if (d === design || busy) return; setBusy(true); await applyDesign(d); setBusy(false); };
  return (
    <div className="design-choice" role="group" aria-label="Design">
      <span className="design-choice-label">Design</span>
      <div className="design-choice-options">
        {[[DESIGNS.NEW, "New"], [DESIGNS.CLASSIC, "Classic"]].map(([d, label]) => (
          <button key={d} type="button" aria-pressed={design === d} disabled={busy}
            className={`design-choice-btn${design === d ? " is-active" : ""}`} onClick={() => pick(d)}>{label}</button>
        ))}
      </div>
    </div>
  );
}

/* ── Upgrade / Licensing CTA — always visible in topbar ────────── */
function UpgradeCTA() {
  const navigate = useNavigate();
  return (
    <button
      className="upgrade-cta-btn"
      onClick={() => navigate("/licensing")}
      title="View plans & pricing"
    >
      <span className="upgrade-cta-icon"><IcGem size={16} strokeWidth={1.5} aria-hidden="true" /></span>
      <span className="upgrade-cta-label">Upgrade</span>
    </button>
  );
}

function UserMenu() {
  const { user, logoutUser } = useAuth();
  const { role, memberRole } = useRole();
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const ref = useRef(null);
  const { isInstalled } = usePWA();

  useEffect(() => {
    if (!open) return;
    const handler = (e) => {
      if (ref.current && !ref.current.contains(e.target)) setOpen(false);
    };
    document.addEventListener("mousedown", handler);
    return () => document.removeEventListener("mousedown", handler);
  }, [open]);

  if (!user) return null;

  const initials = user.name
    ?.split(" ")
    .map((n) => n[0])
    .join("")
    .slice(0, 2)
    .toUpperCase();

  return (
    <div style={{ position: "relative" }} ref={ref}>
      <div className="user-avatar-btn" onClick={() => setOpen((o) => !o)} role="button" tabIndex={0} onKeyDown={(e) => { if (e.target === e.currentTarget && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); (() => setOpen((o) => !o))?.(e); } }}>
        <div className="user-avatar">{initials}</div>
        <span className="user-name">{user.name}</span>
        <RoleBadge role={role} memberRole={memberRole} />
        <span style={{ fontSize: "10px", color: "#aaa" }}>▼</span>
      </div>
      {open && (
        <div className="user-menu-dropdown">
          <div className="user-menu-info">
            <div style={{ fontWeight: 600 }}>{user.name}</div>
            <div style={{ fontSize: "12px", color: "#888" }}>{user.email}</div>
          </div>
          <div className="user-menu-divider" />
          <button
            className="user-menu-item"
            onClick={() => { navigate("/profile"); setOpen(false); }}
          >
            Profile & security
          </button>
          {!isInstalled && (
            <button
              className="user-menu-item"
              onClick={() => {
                setOpen(false);
                window.dispatchEvent(new CustomEvent('prowosma:show-install'));
              }}
            >
              Install app
            </button>
          )}
          {isInstalled && (
            <div className="user-menu-item" style={{ color: "#10b981", cursor: "default" }}>
              App installed
            </div>
          )}
          <div className="user-menu-divider" />
          <DesignChoice />
          <div className="user-menu-divider" />
          <button
            className="user-menu-item"
            onClick={() => { logoutUser(); navigate("/login"); setOpen(false); }}
          >
            Sign out
          </button>
        </div>
      )}
    </div>
  );
}


/* ── Page skeleton — shown while lazy chunks load ────────────── */
function PageSkeleton() {
  return (
    <div style={{
      flex:1, display:"flex", flexDirection:"column", gap:16, padding:"24px 32px",
      background:"var(--bg-page,#f8fafc)"
    }}>
      <div style={{height:28,width:"35%",borderRadius:8,
        background:"#e2e8f0",
        backgroundSize:"200% 100%", animation:"shimmer 1.4s infinite"}}/>
      <div style={{display:"grid",gridTemplateColumns:"repeat(4,1fr)",gap:12}}>
        {[1,2,3,4].map(i=>(
          <div key={i} style={{height:80,borderRadius:12,
            background:"#e2e8f0",
            backgroundSize:"200% 100%", animation:"shimmer 1.4s infinite",
            animationDelay:`${i*0.1}s`}}/>
        ))}
      </div>
      <div style={{display:"grid",gridTemplateColumns:"1fr 300px",gap:16,flex:1}}>
        <div style={{borderRadius:16,background:"#e2e8f0",
          backgroundSize:"200% 100%", animation:"shimmer 1.4s infinite", minHeight:320}}/>
        <div style={{borderRadius:16,background:"#e2e8f0",
          backgroundSize:"200% 100%", animation:"shimmer 1.4s infinite"}}/>
      </div>
      <style>{`@keyframes shimmer{0%{background-position:200% 0}100%{background-position:-200% 0}}`}</style>
    </div>
  );
}

export default function App() {
  return (
    <BrowserRouter>
      <GlobalLoadingBar />
      <AuthProvider>
        <RoleProvider>
          <AccessProvider>
          <ToastProvider>
          <ConfirmProvider>
            <PeopleProvider>
              <AppShell />
            </PeopleProvider>
          </ConfirmProvider>
          </ToastProvider>
          </AccessProvider>
        </RoleProvider>
      </AuthProvider>
    </BrowserRouter>
  );
}


function AppShell() {
  // Global ESC key — close any open modal overlay
  useEffect(() => {
    const handler = (e) => {
      if (e.key !== "Escape") return;
      const overlay = document.querySelector(".modal-overlay");
      if (overlay) overlay.click();
    };
    document.addEventListener("keydown", handler);
    return () => document.removeEventListener("keydown", handler);
  }, []);

  const { user } = useAuth();
  const { restricted, loading: accessLoading, capabilities: accessCapabilities } = useAccess();

  // Pages that render full-screen OUTSIDE the app shell: no sidebar/topbar,
  // and — just as important — none of the shell's authenticated background
  // calls. /invite/accept used to render inside the shell, so a signed-out
  // (or just-signed-out) visitor made the shell's pollers fire unauthenticated
  // requests; the first 401 hard-redirected to /login before the invite page
  // could show anything (e.g. the "you're already a member" message).
  const location = useLocation();
  const isLoginPage  = location.pathname === "/login" || location.pathname === "/auth0/callback";
  const isInvitePage = location.pathname === "/invite/accept";
  const isMagicLinkPage = location.pathname === "/auth/magic";
  const isSignPage = location.pathname.startsWith("/sign/") || location.pathname.startsWith("/shared-file/") || location.pathname.startsWith("/book/") || location.pathname.startsWith("/supplier-portal") || location.pathname.startsWith("/booking/cancel/") || location.pathname.startsWith("/csat/") || location.pathname.startsWith("/support-portal/") || location.pathname.startsWith("/approve/") || location.pathname.startsWith("/approval/") || location.pathname.startsWith("/support/") || location.pathname.startsWith("/lead-form/") || location.pathname.startsWith("/unsubscribe/") || location.pathname.startsWith("/contract-sign/") || location.pathname.startsWith("/f/") || location.pathname.startsWith("/shop/") || location.pathname.startsWith("/careers/");   // customer quote acceptance: no account, no shell
  const isStandalonePage = isLoginPage || isInvitePage || isMagicLinkPage || isSignPage;

  const [menuOpen, setMenuOpen]           = useState(false);
  const [showPalette, setShowPalette]     = useState(false);
  const [showShortcuts, setShowShortcuts] = useState(false);
  const [badges, setBadges] = useState({
    overdue: 0, today: 0, inProgress: 0, overdueProjects: 0,
  });

  // Multi-skin init calls (initTheme/initFont/initDesign) removed along
  // with the switcher components above — nothing to re-apply from
  // localStorage now that there's one fixed visual identity.

  // ── Register service worker (prod) / unregister (dev) ───────
  useEffect(() => {
    if (!('serviceWorker' in navigator)) return;
    // Registered on localhost too: there it caches nothing (see public/sw.js) and only shows desktop notifications.
    navigator.serviceWorker.register('/sw.js')
      .then(reg => console.log('[PWA] SW registered:', reg.scope))
      .catch(err => console.warn('[PWA] SW failed:', err));
  }, []);

  // ── A-10: Presence ping ──────────────────────────────────────
  useEffect(() => {
    if (!user || isStandalonePage) return;
    pingPresence().catch(() => {});
    const interval = setInterval(() => pingPresence().catch(() => {}), 60000);
    return () => clearInterval(interval);
  }, [user, isStandalonePage]);

  // ── Keyboard shortcuts (safe — inside Router) ───────────────
  useKeyboardShortcuts({
    onCommandPalette: () => setShowPalette(p => !p),
    onNewTask: () => {},
  });

  useEffect(() => {
    const handler = () => setShowShortcuts(true);
    window.addEventListener("prowosma:show-shortcuts", handler);
    return () => window.removeEventListener("prowosma:show-shortcuts", handler);
  }, []);

  useEffect(() => {
    // Signed out, or on a public full-screen page: there is nothing to badge,
    // and an unauthenticated call here 401s (see isStandalonePage above).
    // Wait until we know whether this person is restricted; the summary is scoped to what they may see.
    if (!user || isStandalonePage || accessLoading) return;
    const fetchBadges = async () => {
      try {
        const res = await getDashboardSummary();
        const data = res.data;
        setBadges({
          overdue: (data.overdueTasks?.length || 0) + (data.overdueProjects?.length || 0) + (data.overdueGoals?.length || 0),
          overdueTasksOnly: data.overdueTasks?.length || 0,
          today: data.todayTasks?.length || 0,
          inProgress: data.inProgressTasks || 0,
          overdueProjects: data.overdueProjects?.length || 0,
        });
      } catch (e) { console.error(e); }
    };
    fetchBadges();
    const interval = setInterval(fetchBadges, 60000);
    return () => clearInterval(interval);
  }, [user, isStandalonePage, accessLoading]);

  const isDashboard   = location.pathname === "/" || location.pathname === "/dashboard";
  const isDocs        = location.pathname.startsWith("/docs");

  // Set document title based on route
  useEffect(() => {
    const titles = {
      "/docs":             "Docs",
      "/decisions":        "Decision Records",
      "/change-requests":  "Change requests",
      "/meetings":          "Meetings",
      "/crm":               "CRM",
      "/accounting":        "Accounting",
      "/hr":                "HR",
      "/business-overview": "Business overview",
      "/platform": "Platform administration",
      "/integration-hub": "Integration hub",
      "/preferences": "Preferences",
      "/workflows": "Business workflows",
      "/command": "Command centre",
      "/secgov": "Security and governance",
      "/lowcode": "App builder",
      "/subscriptions": "Subscriptions",
      "/devqa": "Development and QA",
      "/planning": "Planning",
      "/fieldservice": "Field service",
      "/manufacturing": "Manufacturing",
      "/pos": "Point of sale",
      "/commerce": "Shop",
      "/board": "Whiteboards",
      "/forms": "Forms",
      "/assets": "Assets and IT",
      "/expense": "Expenses",
      "/ai-governance": "AI governance",
      "/approvals": "My approvals",
      "/ai-actions": "AI actions",
      "/automation-hub":    "Automation hub",
      "/schedule":          "Time and scheduling",
      "/chat-tools":        "Chat tools",
      "/files":             "Files",
      "/inventory":         "Inventory",
      "/procurement":       "Procurement",
      "/meetings/earlier":  "Earlier meetings",
      "/meetings/earlier/assistant": "Earlier meetings",
      "/meeting-assistant": "Meetings",
      "/ai-meeting-assistant": "Meetings",
      "/attendance": "Attendance",
      "/integrations/meeting-platforms": "Meeting platforms",
      "/sops":              "SOPs",
      "/":                  "Dashboard",
      "/tasks":             "Tasks",
      "/projects":          "Projects",
      "/goals":             "Goals",
      "/kanban":      "Kanban board",
      "/jira-board":          "Jira board",
      "/jira-board/settings": "Jira Board Settings",
      "/sprints":           "Sprints",
      "/portfolio":         "Portfolio",
      "/import":            "Import tasks",
      "/automations":       "Automations",
      "/calendar":          "Calendar",
      "/gantt":             "Gantt chart",
      "/analytics":         "Analytics",
      "/insights":          "Reports & Analytics",
      "/spotlight":         "Spotlight",
      "/reports":           "Reports",
      "/search":            "Search",
      "/team":              "Team",
      "/org-chart":         "Org chart",
      "/activity":          "Activity log",
      "/ai-assistant":      "AI assistant",
      "/time-tracking":     "Time & billing",
      "/developer":         "Developer portal",
      "/workspace-settings":"Workspace settings",
      "/profile":           "Profile & security",
      "/login":             "Sign In",
    };
    const path = location.pathname;
    const name = titles[path] || path.replace("/", "").replace(/-/g, " ")
      .replace(/\b\w/g, c => c.toUpperCase());
    document.title = name ? `${name} — Prowosma` : "Prowosma";
  }, [location.pathname]);

  // Login / invite / magic-link pages — render full-screen, bypassing the entire app shell
  if (isStandalonePage) {
    return (
      <Routes>
        <Route path="/login" element={<Login />} />
        <Route path="/auth0/callback" element={<Auth0Callback />} />
        <Route path="/invite/accept" element={<AcceptInvite />} />
        <Route path="/auth/magic" element={<MagicLogin />} />
        <Route path="/f/:key" element={<Suspense fallback={null}><FormFillPage publicMode /></Suspense>} />
        <Route path="/shop/:slug" element={<Suspense fallback={null}><ShopPage /></Suspense>} />
        <Route path="/sign/:token" element={<Suspense fallback={null}><CrmSign /></Suspense>} />
        <Route path="/book/:publicId" element={<Suspense fallback={null}><BookingPage /></Suspense>} />
        <Route path="/supplier-portal" element={<Suspense fallback={null}><SupplierPortalPage /></Suspense>} />
        <Route path="/booking/cancel/:token" element={<Suspense fallback={null}><CancelBookingPage /></Suspense>} />
        <Route path="/lead-form/:key" element={<Suspense fallback={null}><LeadFormPage /></Suspense>} />
        <Route path="/unsubscribe/:token" element={<Suspense fallback={null}><UnsubscribePage /></Suspense>} />
        <Route path="/contract-sign/:token" element={<Suspense fallback={null}><ContractSignPage /></Suspense>} />
        <Route path="/csat/:token" element={<Suspense fallback={null}><CsatPage /></Suspense>} />
        <Route path="/support-portal/:key" element={<Suspense fallback={null}><SupportPortalPage /></Suspense>} />
        <Route path="/approve/:token" element={<Suspense fallback={null}><ApprovalLinkPage /></Suspense>} />
        <Route path="/approval/:token" element={<Suspense fallback={null}><ApprovalHubLinkPage /></Suspense>} />
        <Route path="/careers/:key" element={<Suspense fallback={null}><CareersPage /></Suspense>} />
        <Route path="/support/:key" element={<Suspense fallback={null}><WebTicketPage /></Suspense>} />
        <Route path="/shared-file/:token" element={<Suspense fallback={null}><SharedFilePage /></Suspense>} />
      </Routes>
    );
  }

  return (
    <div className="app">
      {!isLoginPage && <nav className={`sidebar ${menuOpen ? "open" : ""}`} aria-label="Main">
              <div className="sidebar-top sb-brand">
                <Link to="/" className="sb-brand-link" onClick={() => setMenuOpen(false)}>
                  <img src="/logo-icon.png" alt="" className="sb-brand-img" />
                  <span className="sb-brand-name">Prowosma</span>
                </Link>
                <AppVersion />
                <button
                  className="menu-close"
                  onClick={() => setMenuOpen(false)}
                  aria-label="Close menu"
                >
                  <X size={18} aria-hidden="true" />
                </button>
              </div>
              <SidebarNav onNav={() => setMenuOpen(false)} badges={badges} />
            </nav>}

            {!isLoginPage && menuOpen && (
              <div className="overlay" onClick={() => setMenuOpen(false)} role="button" tabIndex={0} onKeyDown={(e) => { if (e.target === e.currentTarget && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); (() => setMenuOpen(false))?.(e); } }} />
            )}

            <div className="content-wrapper">
              {!isLoginPage && <div className="mobile-header">
                <button className="menu-btn" onClick={() => setMenuOpen(true)} aria-label="Open menu">
                  <Menu size={20} aria-hidden="true" />
                </button>
                <div className="mobile-logo">
                  <img src="/logo-icon.png" alt="" className="logo-icon" />
                  <span>Prowosma</span>
                </div>
                <div className="mobile-clock"><ClockWidget mobile /></div>
              </div>}
              {!isLoginPage && <WorkTimerStrip />}
              {!isLoginPage && <EditorWorkTimer />}
              {!isLoginPage && <div className="topbar">
                {/* Left: menu button (narrow screens) + where you are */}
                <button className="topbar-sidebar-toggle" onClick={() => setMenuOpen(o => !o)} aria-label="Toggle sidebar">
                  <PanelLeft size={16} aria-hidden="true" />
                </button>
                <TopbarTrail />
                {/* Search — opens the command palette (⌘K works anywhere) */}
                <div className="topbar-search-wrap">
                  <Link to="/search" className="topbar-search-btn" onClick={() => setShowPalette(true)}>
                    <SearchIcon size={14} aria-hidden="true" />
                    <span className="topbar-search-placeholder">Search anything…</span>
                    <span className="topbar-search-kbd">⌘K</span>
                  </Link>
                </div>
                {/* Right cluster */}
                <div className="topbar-right-cluster">
                  <TimerOrClock><LiveClock /></TimerOrClock>
                  <ClockWidget />
                  <ConnectionStatus />
                  {!restricted && <AIStatus />}
                  <NotificationBell />
                  <HelpGuide />
                  <ThemeToggle />
                  <div className="topbar-divider-v" />
                  <UpgradeCTA />
                  <div className="topbar-divider-v" />
                  <UserMenu />
                </div>
              </div>}
              {!restricted && <ChatBot />}
              {!restricted && <LiveActivityFeed />}
              <PWAInstallBanner />
              {!isStandalonePage && !menuOpen && <MobileTabBar onMenu={() => setMenuOpen(true)} restricted={restricted} />}
              {showPalette && (
                <CommandPalette
                  onClose={() => setShowPalette(false)}
                  onAction={(action) => {
                    if (action === "new-task") window.location.href = "/tasks?new=true";
                    if (action === "new-project") window.location.href = "/projects?new=true";
                    if (action === "new-goal") window.location.href = "/goals?new=true";
                  }}
                />
              )}
              {showShortcuts && (
                <ShortcutsHelp onClose={() => setShowShortcuts(false)} />
              )}
              <main className={`main-content${isDocs ? " no-padding" : isDashboard ? " no-padding db-shell" : " page-scrollable"}`}>
                <Breadcrumb />
                {!isDocs && <NotificationPrompt />}
                <PageErrorBoundary resetKey={location.pathname}>
                <Suspense fallback={<PageSkeleton />}>
              <RouteTracker />
              <NoticeBanner />
              {restricted && location.pathname !== "/" && !isPathAllowedForRestricted(location.pathname, accessCapabilities) ? (
                <div className="empty-state" role="status">
                  <h2>Not part of your access</h2>
                  <p>This area isn't available with your current access level. You can use your tasks, the projects you're on, and the member list.</p>
                  <Link to={RESTRICTED_LANDING}>Go to my tasks</Link>
                </div>
              ) : (
              <Routes>
                  <Route path="/docs" element={<ProtectedRoute><Docs /></ProtectedRoute>} />
                  {/* Meetings: one page (the AI meeting assistant, which took over the old notes page and first assistant) */}
                  <Route path="/expense" element={<ProtectedRoute><ExpensePage /></ProtectedRoute>} />
                  <Route path="/assets" element={<ProtectedRoute><AssetsPage /></ProtectedRoute>} />
                  <Route path="/forms" element={<ProtectedRoute><FormsPage /></ProtectedRoute>} />
                  <Route path="/forms/fill/:id" element={<ProtectedRoute><FormFillPage /></ProtectedRoute>} />
                  <Route path="/board" element={<ProtectedRoute><BoardPage /></ProtectedRoute>} />
                  <Route path="/commerce" element={<ProtectedRoute><CommercePage /></ProtectedRoute>} />
                  <Route path="/pos" element={<ProtectedRoute><PosPage /></ProtectedRoute>} />
                  <Route path="/manufacturing" element={<ProtectedRoute><ManufacturingPage /></ProtectedRoute>} />
                  <Route path="/fieldservice" element={<ProtectedRoute><FieldServicePage /></ProtectedRoute>} />
                  <Route path="/planning" element={<ProtectedRoute><PlanningPage /></ProtectedRoute>} />
                  <Route path="/devqa" element={<ProtectedRoute><DevQaPage /></ProtectedRoute>} />
                  <Route path="/subscriptions" element={<ProtectedRoute><SubscriptionsPage /></ProtectedRoute>} />
                  <Route path="/lowcode" element={<ProtectedRoute><LowCodePage /></ProtectedRoute>} />
                  <Route path="/secgov" element={<ProtectedRoute><SecGovPage /></ProtectedRoute>} />
                  <Route path="/command" element={<ProtectedRoute><CommandCenterPage /></ProtectedRoute>} />
                  <Route path="/workflows" element={<ProtectedRoute><WorkflowsPage /></ProtectedRoute>} />
                  <Route path="/preferences" element={<ProtectedRoute><PreferencesPage /></ProtectedRoute>} />
                  <Route path="/integration-hub" element={<ProtectedRoute><IntegrationHubPage /></ProtectedRoute>} />
                  <Route path="/platform" element={<ProtectedRoute><PlatformPage /></ProtectedRoute>} />
                  <Route path="/business-overview" element={<ProtectedRoute><BusinessOverviewPage /></ProtectedRoute>} />
                  <Route path="/ai-governance" element={<ProtectedRoute><AiGovernancePage /></ProtectedRoute>} />
                  <Route path="/approvals" element={<ProtectedRoute><MyApprovalsPage /></ProtectedRoute>} />
                  <Route path="/ai-actions" element={<ProtectedRoute><AiActionsPage /></ProtectedRoute>} />
                  <Route path="/automation-hub" element={<ProtectedRoute><AutomationHubPage /></ProtectedRoute>} />
                  <Route path="/schedule" element={<ProtectedRoute><SchedulePage /></ProtectedRoute>} />
                  <Route path="/chat-tools" element={<ProtectedRoute><ChatToolsPage /></ProtectedRoute>} />
                  <Route path="/files" element={<ProtectedRoute><FilesPage /></ProtectedRoute>} />
                  <Route path="/inventory" element={<ProtectedRoute><InventoryPage /></ProtectedRoute>} />
                  <Route path="/procurement" element={<ProtectedRoute><ProcurementPage /></ProtectedRoute>} />
                  <Route path="/hr" element={<ProtectedRoute><HrLayout /></ProtectedRoute>}>
                    <Route index element={<HrDirectory />} />
                    <Route path="employees/:id" element={<HrEmployee />} />
                    <Route path="org-chart" element={<HrChart />} />
                    <Route path="setup" element={<HrSetup />} />
                    <Route path="leave" element={<HrLeave />} />
                    <Route path="tasks" element={<HrTasks />} />
                    <Route path="me" element={<HrMine />} />
                    <Route path="my-team" element={<HrMyTeam />} />
                    <Route path="benefits" element={<HrBenefits />} />
                    <Route path="engagement" element={<HrEngagement />} />
                    <Route path="payroll" element={<HrPayroll />} />
                    <Route path="payslips" element={<HrPayslips />} />
                    <Route path="claims" element={<HrClaims />} />
                    <Route path="attendance" element={<HrAttendance />} />
                    <Route path="news" element={<HrNews />} />
                    <Route path="recruiting" element={<HrRecruiting />} />
                    <Route path="interviews" element={<HrInterviews />} />
                    <Route path="people" element={<HrPeople />} />
                    <Route path="cases" element={<HrCases />} />
                    <Route path="workforce" element={<HrWorkforce />} />
                    <Route path="declarations" element={<HrDeclarations />} />
                    <Route path="checklist-setup" element={<HrChecklistSetup />} />
                    <Route path="leave-setup" element={<HrLeaveSetup />} />
                    <Route path="performance" element={<HrPerformance />} />
                    <Route path="learning" element={<HrLearning />} />
                  </Route>
                  <Route path="/accounting" element={<ProtectedRoute><AccountingLayout /></ProtectedRoute>}>
                    <Route index element={<AccJournals />} />
                    <Route path="drafts" element={<AccDrafts />} />
                    <Route path="customers" element={<AccCustomers />} />
                    <Route path="invoices" element={<AccInvoices />} />
                    <Route path="ageing" element={<AccAgeing />} />
                    <Route path="vendors" element={<AccVendors />} />
                    <Route path="cash-flow" element={<AccCashFlow />} />
                    <Route path="budget" element={<AccBudget />} />
                    <Route path="scheduled-reversals" element={<AccSchedRev />} />
                    <Route path="foreign-currency" element={<AccForeign />} />
                    <Route path="reconcile" element={<AccReconcile />} />
                    <Route path="tax-codes" element={<AccTaxCodes />} />
                    <Route path="tax-summary" element={<AccTaxSummary />} />
                    <Route path="bills" element={<AccBills />} />
                    <Route path="payables-ageing" element={<AccPayAgeing />} />
                    <Route path="accounts" element={<AccChart />} />
                    <Route path="ledger" element={<AccLedger />} />
                    <Route path="trial-balance" element={<AccTrialBalance />} />
                    <Route path="profit-and-loss" element={<AccPnl />} />
                    <Route path="balance-sheet" element={<AccBalanceSheet />} />
                    <Route path="setup" element={<AccSetup />} />
                  </Route>
                  <Route path="/crm" element={<ProtectedRoute><CrmLayout /></ProtectedRoute>}>
                    <Route index element={<CrmHome />} />
                    <Route path="leads" element={<CrmList kind="leads" />} />
                    <Route path="companies" element={<CrmList kind="companies" />} />
                    <Route path="contacts" element={<CrmList kind="contacts" />} />
                    <Route path="deals" element={<DealsBoard />} />
                    {["quotes", "contracts", "products", "partners", "campaigns", "tickets", "articles"].map((k) => <Route key={k} path={k} element={<CrmList kind={k} />} />)}
                    <Route path="success" element={<CrmSuccess />} />
                    <Route path="support-hours" element={<CrmSupportHours />} />
                    <Route path="desk" element={<CrmDesk />} />
                    <Route path="support" element={<CrmSupportHub />} />
                    <Route path="contract-docs" element={<CrmContractDocs />} />
                    <Route path="marketing" element={<CrmMktTools />} />
                    <Route path="reports" element={<CrmReports />} />
                    <Route path="automations" element={<CrmAutomations />} />
                    <Route path="data" element={<CrmData />} />
                    <Route path="targets" element={<CrmTargets />} />
                    <Route path="integrations" element={<CrmIntegrations />} />
                    <Route path="price-books" element={<CrmPriceBooks />} />
                    <Route path="territories" element={<CrmTerritories />} />
                    <Route path=":kind/:id" element={<CrmRecord />} />
                  </Route>
                  <Route path="/meetings" element={<ProtectedRoute><AiMeetingAssistant /></ProtectedRoute>} />
                  <Route path="/meetings/earlier" element={<ProtectedRoute><EarlierMeetings /></ProtectedRoute>} />
                  <Route path="/meetings/earlier/assistant" element={<ProtectedRoute><EarlierMeetings /></ProtectedRoute>} />
                  <Route path="/meetings/:id" element={<ProtectedRoute><AiMeetingAssistant /></ProtectedRoute>} />
                  <Route path="/meeting-assistant" element={<OldAssistantRedirect />} />
                  <Route path="/attendance" element={<ProtectedRoute><Attendance /></ProtectedRoute>} />
                  <Route path="/ai-meeting-assistant" element={<MeetingRedirect />} />
                  <Route path="/ai-meeting-assistant/google-callback" element={<ProtectedRoute><AiMeetingGoogleCallback /></ProtectedRoute>} />
                  <Route path="/ai-meeting-assistant/microsoft-callback" element={<ProtectedRoute><AiMeetingGoogleCallback provider="microsoft" /></ProtectedRoute>} />
                  <Route path="/ai-meeting-assistant/:id" element={<MeetingRedirect />} />
                  <Route path="/integrations/meeting-platforms" element={<ProtectedRoute><MeetingPlatforms /></ProtectedRoute>} />
                  <Route path="/integrations/meeting-platforms/google-callback" element={<ProtectedRoute><GoogleMeetCallback /></ProtectedRoute>} />
                  <Route path="/sops"      element={<ProtectedRoute><Sops      /></ProtectedRoute>} />
                  <Route
                    path="/"
                    element={
                      <ProtectedRoute>
                        {restricted ? <Navigate to={RESTRICTED_LANDING} replace /> : <Dashboard />}
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/projects"
                    element={
                      <ProtectedRoute>
                        <Projects />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/tasks"
                    element={
                      <ProtectedRoute>
                        <Tasks />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/goals"
                    element={
                      <ProtectedRoute>
                        <Goals />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/categories"
                    element={
                      <ProtectedRoute>
                        <Categories />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/search"
                    element={
                      <ProtectedRoute>
                        <Search />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/kanban"
                    element={
                      <ProtectedRoute>
                        <Kanban />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/jira-board"
                    element={
                      <ProtectedRoute>
                        <JiraBoard />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/jira-board/settings"
                    element={
                      <ProtectedRoute>
                        <JiraBoardSettings />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/sprints"
                    element={
                      <ProtectedRoute>
                        <Sprints />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/portfolio"
                    element={
                      <ProtectedRoute>
                        <Portfolio />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/automations"
                    element={
                      <ProtectedRoute>
                        <Automations />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/kpis"
                    element={
                      <ProtectedRoute>
                        <KpiTracker />
                      </ProtectedRoute>
                    }
                  />
                  <Route path="/admin" element={<ProtectedRoute adminOnly><AdminCenter /></ProtectedRoute>} />
                  <Route path="/access-control" element={<ProtectedRoute adminOnly><AccessControl /></ProtectedRoute>} />
                  <Route path="/licensing"   element={<ProtectedRoute><Licensing /></ProtectedRoute>} />
                  <Route path="/white-label" element={<ProtectedRoute><WhiteLabel /></ProtectedRoute>} />
                  <Route path="/executive" element={<ProtectedRoute><ExecutiveDashboard /></ProtectedRoute>} />
                  <Route path="/roadmap" element={<ProtectedRoute><RoadmapAndRaid /></ProtectedRoute>} />
                  <Route path="/change-requests" element={<ProtectedRoute><ChangeRequests /></ProtectedRoute>} />
                  <Route path="/portfolio-plus" element={<ProtectedRoute><PortfolioPlus /></ProtectedRoute>} />
                  <Route path="/channels" element={<ProtectedRoute><Channels /></ProtectedRoute>} />
                  <Route path="/bpm"      element={<ProtectedRoute><BpmStudio /></ProtectedRoute>} />
                  <Route path="/roi"      element={<ProtectedRoute><RoiEngine /></ProtectedRoute>} />
                  <Route path="/decisions" element={<ProtectedRoute><DecisionLog /></ProtectedRoute>} />
                  <Route path="/scenarios" element={<ProtectedRoute><ScenarioPlanning /></ProtectedRoute>} />
                  <Route path="/epics"     element={<ProtectedRoute><Epics /></ProtectedRoute>} />
                  <Route path="/deployments" element={<ProtectedRoute><DeploymentAnalytics /></ProtectedRoute>} />
                  <Route path="/knowledge-graph" element={<ProtectedRoute><KnowledgeGraph /></ProtectedRoute>} />
                  <Route path="/ai-intelligence" element={<ProtectedRoute><AIIntelligence /></ProtectedRoute>} />
                  <Route
                    path="/import"
                    element={
                      <ProtectedRoute>
                        <Importer />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/calendar"
                    element={
                      <ProtectedRoute>
                        <Calendar />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/team"
                    element={
                      <ProtectedRoute>
                        <Team />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/org-chart"
                    element={
                      <ProtectedRoute>
                        <OrgChart />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/activity"
                    element={
                      <ProtectedRoute>
                        <ActivityLog />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/reports"
                    element={
                      <ProtectedRoute>
                        <Reports />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/custom-fields"
                    element={
                      <ProtectedRoute>
                        <CustomFields />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/import-export"
                    element={<ProtectedRoute><Suspense fallback={<div className="empty-state">Loading…</div>}><ImportExport /></Suspense></ProtectedRoute>}
                  />
                  <Route
                    path="/integrations"
                    element={
                      <ProtectedRoute>
                        <Integrations />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/ai"
                    element={
                      <ProtectedRoute>
                        <AIAssistant />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/ai-settings"
                    element={
                      <ProtectedRoute>
                        <AISettings />
                      </ProtectedRoute>
                    }
                  />
                  <Route path="/workflow-guide"
                    element={<ProtectedRoute><WorkflowGuide /></ProtectedRoute>}
                  />
                  <Route
                    path="/workspace-setup" element={<WorkspaceSetup />} />
                  <Route
                    path="/gantt"
                    element={
                      <ProtectedRoute>
                        <Gantt />
                      </ProtectedRoute>
                    }
                  />
                  <Route path="/spotlight" element={<ProtectedRoute><Spotlight /></ProtectedRoute>} />
                  <Route path="/insights/:section?" element={<ProtectedRoute><Insights /></ProtectedRoute>} />
                  <Route
                    path="/analytics"
                    element={
                      <ProtectedRoute>
                        <Analytics />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/developer"
                    element={
                      <ProtectedRoute>
                        <DeveloperPortal />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/time-tracking"
                    element={
                      <ProtectedRoute>
                        <TimeTracking />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/profile"
                    element={
                      <ProtectedRoute>
                        <ProfileSettings />
                      </ProtectedRoute>
                    }
                  />
                  <Route
                    path="/workspace-settings"
                    element={
                      <ProtectedRoute>
                        <WorkspaceSettings />
                      </ProtectedRoute>
                    }
                  />
                </Routes>
              )}
              </Suspense>
                </PageErrorBoundary>
              </main>
            </div>
          </div>
  );
}
