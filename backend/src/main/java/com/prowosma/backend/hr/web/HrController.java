package com.prowosma.backend.hr.web;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.app.HrFeature;
import com.prowosma.backend.hr.app.HrService;
import com.prowosma.backend.hr.core.HrException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** REST API of HR core under /api/hr. The workspace comes from the session; bodies never carry it. */
@RestController
@RequestMapping("/api/hr")
public class HrController {
    private final HrContext context;
    private final HrFeature feature;
    private final WorkspaceContext workspace;
    private final HrService hr;
    private final com.prowosma.backend.hr.app.HrLeave leave;
    private final com.prowosma.backend.hr.app.HrAttendanceService att;
    private final com.prowosma.backend.hr.app.HrAnnouncements news;
    private final com.prowosma.backend.hr.app.HrPromotions promos;
    private final com.prowosma.backend.hr.app.HrSkills skills;
    private final com.prowosma.backend.hr.app.HrWorkPlans plans;
    private final com.prowosma.backend.hr.app.HrSuccession succession;
    private final com.prowosma.backend.hr.app.HrGrievances cases;
    private final com.prowosma.backend.hr.app.HrDisciplinaryRecords discipline;
    private final com.prowosma.backend.hr.app.HrAnonymousReports anonymous;
    private final com.prowosma.backend.hr.app.HrOvertimeFromAttendance overtimeAtt;
    private final com.prowosma.backend.hr.payroll.HrPayChanges payChanges;
    private final com.prowosma.backend.hr.payroll.HrPayStructures structures;
    private final com.prowosma.backend.hr.app.HrHelpdesk helpdesk;
    @org.springframework.beans.factory.annotation.Autowired private com.prowosma.backend.hr.app.HrSelfService self;
    @org.springframework.beans.factory.annotation.Autowired private com.prowosma.backend.hr.app.HrBenefits benefits;
    @org.springframework.beans.factory.annotation.Autowired private com.prowosma.backend.hr.app.HrSurveys surveys;
    @org.springframework.beans.factory.annotation.Autowired private com.prowosma.backend.hr.app.HrCompetency competency;
    @org.springframework.beans.factory.annotation.Autowired private com.prowosma.backend.hr.app.HrRewards rewards;
    private final com.prowosma.backend.hr.app.HrExitInterviews exits;
    private final com.prowosma.backend.hr.app.HrWorkforce workforce;
    private final com.prowosma.backend.hr.app.HrPeopleGroups groups;
    private final com.prowosma.backend.hr.app.HrChecklists lists;
    private final com.prowosma.backend.hr.app.HrDocuments docs;
    private final com.prowosma.backend.hr.app.HrContracts contracts;
    private final com.prowosma.backend.hr.app.HrAssets assets;
    private final com.prowosma.backend.hr.app.HrAttendanceLopService attLop;
    private final com.prowosma.backend.hr.payroll.HrPayroll pay;
    @org.springframework.beans.factory.annotation.Autowired private com.prowosma.backend.hr.payroll.PayslipPdf payslipPdf;
    private final com.prowosma.backend.repository.TeamMemberRepository teamMembers;

    public HrController(HrContext context, HrFeature feature, WorkspaceContext workspace, HrService hr, com.prowosma.backend.hr.app.HrLeave leave, com.prowosma.backend.hr.app.HrChecklists lists, com.prowosma.backend.hr.app.HrDocuments docs, com.prowosma.backend.hr.payroll.HrPayroll pay, com.prowosma.backend.repository.TeamMemberRepository teamMembers, com.prowosma.backend.hr.app.HrAttendanceService att, com.prowosma.backend.hr.app.HrAnnouncements news, com.prowosma.backend.hr.app.HrPromotions promos, com.prowosma.backend.hr.app.HrSkills skills, com.prowosma.backend.hr.app.HrGrievances cases, com.prowosma.backend.hr.app.HrDisciplinaryRecords discipline, com.prowosma.backend.hr.app.HrHelpdesk helpdesk, com.prowosma.backend.hr.app.HrExitInterviews exits, com.prowosma.backend.hr.app.HrWorkforce workforce, com.prowosma.backend.hr.app.HrPeopleGroups groups, com.prowosma.backend.hr.app.HrWorkPlans plans, com.prowosma.backend.hr.app.HrSuccession succession, com.prowosma.backend.hr.app.HrContracts contracts, com.prowosma.backend.hr.app.HrAssets assets, com.prowosma.backend.hr.app.HrAttendanceLopService attLop, com.prowosma.backend.hr.app.HrAnonymousReports anonymous, com.prowosma.backend.hr.app.HrOvertimeFromAttendance overtimeAtt, com.prowosma.backend.hr.payroll.HrPayChanges payChanges, com.prowosma.backend.hr.payroll.HrPayStructures structures) { this.structures = structures; this.payChanges = payChanges; this.overtimeAtt = overtimeAtt; this.anonymous = anonymous; this.attLop = attLop; this.assets = assets; this.contracts = contracts; this.succession = succession; this.plans = plans; this.groups = groups; this.skills = skills; this.cases = cases; this.discipline = discipline; this.helpdesk = helpdesk; this.exits = exits; this.workforce = workforce; this.att = att; this.news = news; this.promos = promos; this.lists = lists; this.docs = docs; this.pay = pay; this.teamMembers = teamMembers; this.context = context; this.feature = feature; this.workspace = workspace; this.hr = hr; this.leave = leave; }

    private HrContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new HrException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    /** Never 404s, so the app can decide whether to show the HR menu item. */
    @GetMapping("/status")
    public Map<String, Object> status(Authentication auth) {
        Map<String, Object> out = new LinkedHashMap<>();
        boolean on = feature.isOn(workspace.getWorkspaceId());
        out.put("enabled", on);
        if (on && auth != null) {
            try { HrContext.Ctx c = context.of(auth.getName()); out.put("allowed", true); out.put("admin", c.admin()); out.put("employeeId", c.employeeId()); out.put("payroll", pay.access(c)); }
            catch (HrException e) { out.put("allowed", false); out.put("reason", e.getMessage()); }
        }
        return out;
    }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return hr.me(ctx(a)); }

    @GetMapping("/departments") public List<Map<String, Object>> departments(Authentication a) { return hr.departments(ctx(a)); }
    @PostMapping("/departments") public ResponseEntity<Map<String, Object>> addDepartment(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(hr.saveDepartment(ctx(a), null, b)); }
    @PutMapping("/departments/{id}") public Map<String, Object> editDepartment(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return hr.saveDepartment(ctx(a), id, b); }

    @GetMapping("/designations") public List<Map<String, Object>> designations(Authentication a) { return hr.designations(ctx(a)); }
    @PostMapping("/designations") public ResponseEntity<Map<String, Object>> addDesignation(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(hr.saveDesignation(ctx(a), null, b)); }
    @PutMapping("/designations/{id}") public Map<String, Object> editDesignation(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return hr.saveDesignation(ctx(a), id, b); }

    @GetMapping("/employees")
    public Map<String, Object> employees(Authentication a, @RequestParam(required = false) String q, @RequestParam(required = false) String departmentId,
                                         @RequestParam(required = false) String status, @RequestParam(required = false) String managerId,
                                         @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return hr.list(ctx(a), q, departmentId, status, managerId, page, size);
    }
    @PostMapping("/employees") public ResponseEntity<Map<String, Object>> add(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(hr.create(ctx(a), b)); }
    @GetMapping("/employees/{id}") public Map<String, Object> one(Authentication a, @PathVariable String id) { return hr.get(ctx(a), id); }
    @PutMapping("/employees/{id}") public Map<String, Object> edit(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return hr.update(ctx(a), id, b); }
    @PostMapping("/employees/{id}/confirm") public Map<String, Object> confirm(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return hr.confirm(ctx(a), id, b == null ? Map.of() : b); }
    /** Records the exit. With "offboardingTemplateId" the clearance checklist is started too; if that can't be started the exit still stands and the reason comes back as "checklistError". */
    @PostMapping("/employees/{id}/terminate") public Map<String, Object> terminate(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) {
        HrContext.Ctx c = ctx(a);
        String ground = b.get("disciplinaryId") == null || String.valueOf(b.get("disciplinaryId")).isBlank() ? null : String.valueOf(b.get("disciplinaryId"));
        if (ground != null) discipline.checkCitable(c, id, ground);   // refuse before anything changes
        Map<String, Object> out = new java.util.LinkedHashMap<>(hr.terminate(c, id, b));
        if (ground != null) { discipline.citeInExit(c, id, ground); out.put("exitDisciplinaryId", ground); }
        Object tpl = b.get("offboardingTemplateId");
        if (tpl != null && !String.valueOf(tpl).isBlank()) {
            try {
                Map<String, Object> cl = new java.util.HashMap<>();
                cl.put("templateId", String.valueOf(tpl)); cl.put("startDate", b.get("exitDate"));
                out.put("checklist", lists.start(c, id, cl));
            } catch (com.prowosma.backend.hr.core.HrException e) { out.put("checklistError", e.getMessage()); }
        }
        return out;
    }
    @GetMapping("/employees/{id}/history") public List<Map<String, Object>> history(Authentication a, @PathVariable String id) { return hr.history(ctx(a), id); }

    @GetMapping("/org-chart") public Map<String, Object> chart(Authentication a) { return hr.orgChart(ctx(a)); }

    @GetMapping("/admins") public List<String> admins(Authentication a) { return hr.hrAdmins(ctx(a)); }
    @PutMapping("/admins") public Map<String, Object> admin(Authentication a, @RequestBody Map<String, Object> b) {
        hr.grantHrAdmin(ctx(a), b.get("email") == null ? null : String.valueOf(b.get("email")), Boolean.parseBoolean(String.valueOf(b.get("admin"))));
        return Map.of("ok", true);
    }

    @GetMapping("/leave-types") public List<Map<String, Object>> leaveTypes(Authentication a) { return leave.types(ctx(a)); }
    @PostMapping("/leave-types") public ResponseEntity<Map<String, Object>> addLeaveType(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(leave.saveType(ctx(a), null, b)); }
    @PutMapping("/leave-types/{id}") public Map<String, Object> editLeaveType(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return leave.saveType(ctx(a), id, b); }

    @GetMapping("/leave/settings") public Map<String, Object> leaveSettings(Authentication a) { return leave.settings(ctx(a)); }
    @PutMapping("/leave/settings") public Map<String, Object> saveLeaveSettings(Authentication a, @RequestBody Map<String, Object> b) { return leave.saveSettings(ctx(a), b); }
    @GetMapping("/holidays") public List<Map<String, Object>> holidays(Authentication a, @RequestParam(required = false) Integer year) { return leave.holidays(ctx(a), year == null ? java.time.LocalDate.now().getYear() : year); }
    @PostMapping("/holidays") public ResponseEntity<Map<String, Object>> addHoliday(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(leave.addHoliday(ctx(a), b)); }
    @DeleteMapping("/holidays/{id}") public Map<String, Object> removeHoliday(Authentication a, @PathVariable String id) { leave.removeHoliday(ctx(a), id); return Map.of("ok", true); }

    @GetMapping("/leave/balances") public List<Map<String, Object>> balances(Authentication a, @RequestParam(required = false) String employeeId, @RequestParam(required = false) Integer year) { return leave.balances(ctx(a), employeeId, year == null ? java.time.LocalDate.now().getYear() : year); }
    @PostMapping("/leave/carry-over") public Map<String, Object> carryOver(Authentication a, @RequestBody Map<String, Object> b) { int y; try { y = Integer.parseInt(String.valueOf(b.get("year")).trim()); } catch (RuntimeException e) { throw com.prowosma.backend.hr.core.HrException.invalid("INVALID_YEAR", "Enter a year."); } return leave.carryOver(ctx(a), y); }
    @PostMapping("/leave/adjust") public Map<String, Object> adjust(Authentication a, @RequestBody Map<String, Object> b) { return leave.adjust(ctx(a), b); }
    @GetMapping("/leave/requests") public List<Map<String, Object>> leaveRequests(Authentication a, @RequestParam(defaultValue = "mine") String scope, @RequestParam(required = false) String status) { return leave.list(ctx(a), scope, status); }
    @PostMapping("/leave/requests") public ResponseEntity<Map<String, Object>> requestLeave(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(leave.request(ctx(a), b)); }
    @PostMapping("/leave/requests/{id}/approve") public Map<String, Object> approveLeave(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return leave.decide(ctx(a), id, true, b == null || b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @PostMapping("/leave/requests/{id}/reject") public Map<String, Object> rejectLeave(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return leave.decide(ctx(a), id, false, b == null || b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @PostMapping("/leave/requests/{id}/cancel") public Map<String, Object> cancelLeave(Authentication a, @PathVariable String id) { return leave.cancel(ctx(a), id); }

    @GetMapping("/shifts") public List<Map<String, Object>> shifts(Authentication a) { return att.shifts(ctx(a)); }
    @PostMapping("/shifts") public ResponseEntity<Map<String, Object>> addShift(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(att.saveShift(ctx(a), null, b)); }
    @PutMapping("/shifts/{id}") public Map<String, Object> editShift(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return att.saveShift(ctx(a), id, b); }
    @PostMapping("/employees/{id}/shift") public ResponseEntity<Map<String, Object>> assignShift(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(att.assignShift(ctx(a), id, b)); }
    @GetMapping("/shift-rotations") public List<Map<String, Object>> rotations(Authentication a) { return att.rotations(ctx(a)); }
    @PostMapping("/shift-rotations") public ResponseEntity<Map<String, Object>> addRotation(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(att.saveRotation(ctx(a), null, b)); }
    @PutMapping("/shift-rotations/{id}") public Map<String, Object> editRotation(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return att.saveRotation(ctx(a), id, b); }
    @GetMapping("/attendance/unpaid-days") public Map<String, Object> unpaidProposal(Authentication a, @RequestParam String month) { return attLop.proposal(ctx(a), month); }
    @PutMapping("/attendance/unpaid-days") public Map<String, Object> confirmUnpaid(Authentication a, @RequestBody Map<String, Object> b) { return attLop.confirm(ctx(a), b); }
    @GetMapping("/attendance/today") public Map<String, Object> attendanceToday(Authentication a) { return att.today(ctx(a)); }
    @PostMapping("/attendance/check-in") public Map<String, Object> checkIn(Authentication a) { return att.checkIn(ctx(a)); }
    @PostMapping("/attendance/check-out") public Map<String, Object> checkOut(Authentication a) { return att.checkOut(ctx(a)); }
    @GetMapping("/attendance/month") public Map<String, Object> attendanceMonth(Authentication a, @RequestParam(required = false) String employeeId, @RequestParam String month) { HrContext.Ctx c = ctx(a); return att.month(c, employeeId == null ? c.employeeId() : employeeId, month); }
    @GetMapping("/attendance/board") public Map<String, Object> attendanceBoard(Authentication a, @RequestParam(required = false) String date) { return att.dayBoard(ctx(a), date); }
    @PostMapping("/attendance/fixes") public ResponseEntity<Map<String, Object>> requestFix(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(att.requestFix(ctx(a), b)); }
    @GetMapping("/attendance/fixes") public List<Map<String, Object>> fixes(Authentication a, @RequestParam(defaultValue = "mine") String scope) { return att.fixes(ctx(a), scope); }
    @PostMapping("/attendance/fixes/{id}/approve") public Map<String, Object> approveFix(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return att.decideFix(ctx(a), id, true, b == null || b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @PostMapping("/attendance/fixes/{id}/reject") public Map<String, Object> rejectFix(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return att.decideFix(ctx(a), id, false, b == null || b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @GetMapping("/announcements") public List<Map<String, Object>> announcements(Authentication a, @RequestParam(defaultValue = "false") boolean includeArchived) { return news.list(ctx(a), includeArchived); }
    @PostMapping("/announcements") public ResponseEntity<Map<String, Object>> addAnnouncement(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(news.save(ctx(a), null, b)); }
    @PutMapping("/announcements/{id}") public Map<String, Object> editAnnouncement(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return news.save(ctx(a), id, b); }
    @PostMapping("/announcements/{id}/archive") public Map<String, Object> archiveAnnouncement(Authentication a, @PathVariable String id) { return news.archive(ctx(a), id); }
    @PostMapping("/announcements/{id}/acknowledge") public Map<String, Object> acknowledge(Authentication a, @PathVariable String id) { return news.acknowledge(ctx(a), id); }
    @GetMapping("/announcements/{id}/acknowledgments") public Map<String, Object> acknowledgments(Authentication a, @PathVariable String id) { return news.status(ctx(a), id); }
    @PostMapping("/employees/{id}/promotion-proposals") public ResponseEntity<Map<String, Object>> proposePromotion(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(promos.propose(ctx(a), id, b)); }
    @GetMapping("/promotion-proposals") public List<Map<String, Object>> promotionProposals(Authentication a, @RequestParam(required = false) String status) { return promos.proposals(ctx(a), status); }
    @PostMapping("/promotion-proposals/{id}/withdraw") public Map<String, Object> withdrawProposal(Authentication a, @PathVariable String id) { return promos.withdraw(ctx(a), id); }
    @PostMapping("/promotion-proposals/{id}/approve") public Map<String, Object> approveProposal(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { Map<String, Object> m = b == null ? Map.of() : b; return promos.decide(ctx(a), id, true, m.get("note") == null ? null : String.valueOf(m.get("note")), m.get("newMonthlyBasic"), m.get("payEffectiveMonth"), m.get("payGradeId"), m.get("gradeException")); }
    @PostMapping("/promotion-proposals/{id}/reject") public Map<String, Object> rejectProposal(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return promos.decide(ctx(a), id, false, b == null || b.get("note") == null ? null : String.valueOf(b.get("note")), null, null, null, null); }
    @PostMapping("/promotion-proposals/apply-due") public Map<String, Object> applyDueProposals(Authentication a) { return promos.applyDue(ctx(a)); }
    @GetMapping("/employees/{id}/promotions") public List<Map<String, Object>> promotions(Authentication a, @PathVariable String id) { return promos.list(ctx(a), id); }
    @PostMapping("/employees/{id}/promotions") public ResponseEntity<Map<String, Object>> promote(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(promos.record(ctx(a), id, b)); }
    @GetMapping("/work-plan/mine") public List<Map<String, Object>> myWorkPlan(Authentication a, @RequestParam(required = false) String from, @RequestParam(required = false) String to) { return plans.mine(ctx(a), from, to); }
    @PutMapping("/work-plan/mine/{date}") public Map<String, Object> setMyWorkPlan(Authentication a, @PathVariable String date, @RequestBody Map<String, Object> b) { return plans.setMine(ctx(a), date, b.get("mode") == null ? null : String.valueOf(b.get("mode"))); }
    @GetMapping("/work-plan/settings") public Map<String, Object> workPlanSettings(Authentication a) { return plans.settings(ctx(a).org()); }
    @PutMapping("/work-plan/settings") public Map<String, Object> saveWorkPlanSettings(Authentication a, @RequestBody Map<String, Object> b) { return plans.saveSettings(ctx(a), b); }
    @GetMapping("/work-plan/report") public Map<String, Object> workPlanReport(Authentication a, @RequestParam(required = false) String from, @RequestParam(required = false) String to) { return plans.report(ctx(a), from, to); }
    @GetMapping("/work-plan/team") public List<Map<String, Object>> teamWorkPlan(Authentication a, @RequestParam(required = false) String from, @RequestParam(required = false) String to) { return plans.team(ctx(a), from, to); }
    @GetMapping("/succession") public Map<String, Object> successionPlan(Authentication a) { return succession.plan(ctx(a)); }
    @PostMapping("/succession") public ResponseEntity<Map<String, Object>> addSuccessor(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(succession.add(ctx(a), b.get("designationId") == null ? null : String.valueOf(b.get("designationId")), b.get("employeeId") == null ? null : String.valueOf(b.get("employeeId")), b.get("readiness") == null ? null : String.valueOf(b.get("readiness")), b.get("notes") == null ? null : String.valueOf(b.get("notes")))); }
    @GetMapping("/succession/suggestions") public Map<String, Object> successorSuggestions(Authentication a, @RequestParam String designationId) { return succession.suggest(ctx(a), designationId); }
    @GetMapping("/talent-pools") public List<Map<String, Object>> talentPools(Authentication a) { return succession.pools(ctx(a)); }
    @PostMapping("/talent-pools") public ResponseEntity<Map<String, Object>> createTalentPool(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(succession.createPool(ctx(a), b)); }
    @DeleteMapping("/talent-pools/{id}") public ResponseEntity<Void> deleteTalentPool(Authentication a, @PathVariable String id) { succession.deletePool(ctx(a), id); return ResponseEntity.noContent().build(); }
    @PutMapping("/talent-pools/{id}/members") public Map<String, Object> addToTalentPool(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return succession.addToPool(ctx(a), id, b.get("employeeId") == null ? null : String.valueOf(b.get("employeeId")), b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @DeleteMapping("/talent-pools/{id}/members/{employeeId}") public Map<String, Object> removeFromTalentPool(Authentication a, @PathVariable String id, @PathVariable String employeeId) { return succession.removeFromPool(ctx(a), id, employeeId); }
    @DeleteMapping("/succession/{id}") public ResponseEntity<Void> removeSuccessor(Authentication a, @PathVariable String id) { succession.remove(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/skills") public List<Map<String, Object>> skillCatalogue(Authentication a) { return skills.catalogue(ctx(a)); }
    @PostMapping("/skills") public ResponseEntity<Map<String, Object>> addSkill(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(skills.saveSkill(ctx(a), null, b)); }
    @PutMapping("/skills/{id}") public Map<String, Object> editSkill(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return skills.saveSkill(ctx(a), id, b); }
    @GetMapping("/skills/expiring") public List<Map<String, Object>> expiringCerts(Authentication a, @RequestParam(defaultValue = "90") int days) { return skills.expiringCertifications(ctx(a), days); }
    @GetMapping("/skills/{id}/people") public List<Map<String, Object>> whoHasSkill(Authentication a, @PathVariable String id, @RequestParam(defaultValue = "1") int minLevel) { return skills.whoHas(ctx(a), id, minLevel); }
    @GetMapping("/employees/{id}/skills") public List<Map<String, Object>> employeeSkills(Authentication a, @PathVariable String id) { return skills.forEmployee(ctx(a), id); }
    @PostMapping("/employees/{id}/skills") public Map<String, Object> setSkill(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return skills.setSkill(ctx(a), id, b); }
    @DeleteMapping("/employees/{id}/skills/{skillId}") public Map<String, Object> removeSkill(Authentication a, @PathVariable String id, @PathVariable String skillId) { skills.removeSkill(ctx(a), id, skillId); return Map.of("ok", true); }
    @GetMapping("/exit-interviews/summary") public Map<String, Object> exitSummary(Authentication a) { return exits.summary(ctx(a)); }
    @GetMapping("/employees/{id}/exit-interview") public Map<String, Object> exitInterview(Authentication a, @PathVariable String id) { Map<String, Object> m = exits.get(ctx(a), id); return m == null ? Map.of() : m; }
    @PutMapping("/employees/{id}/exit-interview") public Map<String, Object> saveExitInterview(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return exits.save(ctx(a), id, b); }
    @PostMapping("/helpdesk") public ResponseEntity<Map<String, Object>> raiseHelpdesk(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(helpdesk.raise(ctx(a), b)); }
    @GetMapping("/helpdesk") public List<Map<String, Object>> helpdeskTickets(Authentication a, @RequestParam(defaultValue = "mine") String scope, @RequestParam(required = false) String status) { return helpdesk.list(ctx(a), scope, status); }
    @PostMapping("/helpdesk/{id}/reply") public Map<String, Object> helpdeskReply(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return helpdesk.reply(ctx(a), id, b.get("message") == null ? null : String.valueOf(b.get("message"))); }
    @GetMapping("/benefits/plans") public List<Map<String, Object>> benefitPlans(Authentication a) { return benefits.plans(ctx(a)); }
    @PostMapping("/benefits/plans") public ResponseEntity<Map<String, Object>> addBenefitPlan(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(benefits.savePlan(ctx(a), null, b)); }
    @PutMapping("/benefits/plans/{id}") public Map<String, Object> editBenefitPlan(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return benefits.savePlan(ctx(a), id, b); }
    @PostMapping("/benefits/plans/{id}/enrol") public ResponseEntity<Map<String, Object>> enrolBenefit(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return ResponseEntity.status(201).body(benefits.enrol(ctx(a), id, b == null ? Map.of() : b)); }
    @GetMapping("/benefits/plans/{id}/roster") public Map<String, Object> benefitRoster(Authentication a, @PathVariable String id) { return benefits.roster(ctx(a), id); }
    @GetMapping("/benefits/enrolments") public List<Map<String, Object>> benefitEnrolments(Authentication a, @RequestParam(defaultValue = "mine") String scope, @RequestParam(required = false) String planId) { return benefits.enrolments(ctx(a), scope, planId); }
    @PostMapping("/benefits/enrolments/{id}/end") public Map<String, Object> endBenefit(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return benefits.end(ctx(a), id, b); }
    @GetMapping("/benefits/renewals") public List<Map<String, Object>> benefitRenewals(Authentication a, @RequestParam(defaultValue = "60") int days) { return benefits.renewals(ctx(a), days); }
    @PostMapping("/benefits/claims") public ResponseEntity<Map<String, Object>> fileBenefitClaim(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(benefits.fileClaim(ctx(a), b)); }
    @GetMapping("/benefits/claims") public List<Map<String, Object>> benefitClaims(Authentication a, @RequestParam(defaultValue = "mine") String scope, @RequestParam(required = false) String status) { return benefits.claims(ctx(a), scope, status); }
    @PostMapping("/benefits/claims/{id}/status") public Map<String, Object> decideBenefitClaim(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return benefits.decideClaim(ctx(a), id, b); }
    @GetMapping("/surveys") public List<Map<String, Object>> surveyList(Authentication a) { return surveys.list(ctx(a)); }
    @PostMapping("/surveys") public ResponseEntity<Map<String, Object>> addSurvey(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(surveys.save(ctx(a), null, b)); }
    @PutMapping("/surveys/{id}") public Map<String, Object> editSurvey(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return surveys.save(ctx(a), id, b); }
    @PostMapping("/surveys/{id}/publish") public Map<String, Object> publishSurvey(Authentication a, @PathVariable String id) { return surveys.publish(ctx(a), id); }
    @PostMapping("/surveys/{id}/close") public Map<String, Object> closeSurvey(Authentication a, @PathVariable String id) { return surveys.close(ctx(a), id); }
    @PostMapping("/surveys/{id}/respond") public ResponseEntity<Map<String, Object>> respondSurvey(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(surveys.respond(ctx(a), id, b)); }
    @GetMapping("/surveys/{id}/results") public Map<String, Object> surveyResults(Authentication a, @PathVariable String id) { return surveys.results(ctx(a), id); }
    @GetMapping("/rewards/items") public List<Map<String, Object>> rewardItems(Authentication a) { return rewards.items(ctx(a)); }
    @PostMapping("/rewards/items") public ResponseEntity<Map<String, Object>> addRewardItem(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(rewards.saveItem(ctx(a), null, b)); }
    @PutMapping("/rewards/items/{id}") public Map<String, Object> editRewardItem(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return rewards.saveItem(ctx(a), id, b); }
    @GetMapping("/rewards/me") public Map<String, Object> myRewards(Authentication a) { return rewards.mine(ctx(a)); }
    @PostMapping("/rewards/grant") public Map<String, Object> grantPoints(Authentication a, @RequestBody Map<String, Object> b) { return rewards.grant(ctx(a), b); }
    @GetMapping("/rewards/settings") public Map<String, Object> rewardSettings(Authentication a) { return rewards.getSettings(ctx(a)); }
    @PutMapping("/rewards/settings") public Map<String, Object> saveRewardSettings(Authentication a, @RequestBody Map<String, Object> b) { return rewards.saveSettings(ctx(a), b); }
    @PostMapping("/rewards/items/{id}/redeem") public ResponseEntity<Map<String, Object>> redeemReward(Authentication a, @PathVariable String id) { return ResponseEntity.status(201).body(rewards.redeem(ctx(a), id)); }
    @GetMapping("/rewards/redemptions") public List<Map<String, Object>> rewardRedemptions(Authentication a, @RequestParam(defaultValue = "mine") String scope) { return rewards.redemptions(ctx(a), scope); }
    @PostMapping("/rewards/redemptions/{id}/fulfil") public Map<String, Object> fulfilReward(Authentication a, @PathVariable String id) { return rewards.decide(ctx(a), id, true, null); }
    @PostMapping("/rewards/redemptions/{id}/reject") public Map<String, Object> rejectReward(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return rewards.decide(ctx(a), id, false, b == null || b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @GetMapping("/competency/requirements") public List<Map<String, Object>> roleRequirements(Authentication a, @RequestParam(required = false) String designationId) { return competency.requirements(ctx(a), designationId); }
    @PutMapping("/competency/requirements") public Map<String, Object> setRoleRequirement(Authentication a, @RequestBody Map<String, Object> b) { return competency.setRequirement(ctx(a), b); }
    @DeleteMapping("/competency/requirements/{id}") public ResponseEntity<Void> removeRoleRequirement(Authentication a, @PathVariable String id) { competency.removeRequirement(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/competency/summary") public Map<String, Object> competencySummary(Authentication a) { return competency.summary(ctx(a)); }
    @GetMapping("/employees/{id}/competency-gaps") public Map<String, Object> competencyGaps(Authentication a, @PathVariable String id) { return competency.gapsFor(ctx(a), id); }
    @GetMapping("/self/home") public Map<String, Object> selfHome(Authentication a) { return self.home(ctx(a)); }
    @GetMapping("/self/team") public Map<String, Object> selfTeam(Authentication a, @RequestParam(defaultValue = "all") String view) { return self.team(ctx(a), view); }
    @PostMapping("/self/change-requests") public ResponseEntity<Map<String, Object>> submitChange(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(self.submit(ctx(a), b)); }
    @GetMapping("/self/change-requests") public List<Map<String, Object>> changeRequests(Authentication a, @RequestParam(defaultValue = "mine") String scope, @RequestParam(required = false) String status) { return self.list(ctx(a), scope, status); }
    @PostMapping("/self/change-requests/{id}/cancel") public Map<String, Object> cancelChange(Authentication a, @PathVariable String id) { return self.cancel(ctx(a), id); }
    @PostMapping("/self/change-requests/{id}/approve") public Map<String, Object> approveChange(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return self.decide(ctx(a), id, true, b == null || b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @PostMapping("/self/change-requests/{id}/reject") public Map<String, Object> rejectChange(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return self.decide(ctx(a), id, false, b == null || b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @PutMapping("/helpdesk/{id}/assign") public Map<String, Object> helpdeskAssign(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return helpdesk.assign(ctx(a), id, b.get("assigneeEmail") == null ? null : String.valueOf(b.get("assigneeEmail"))); }
    @GetMapping("/helpdesk-sla") public Map<String, Object> helpdeskSla(Authentication a) { return helpdesk.sla(ctx(a)); }
    @PutMapping("/helpdesk-sla") public Map<String, Object> saveHelpdeskSla(Authentication a, @RequestBody Map<String, Object> b) { return helpdesk.saveSla(ctx(a), b); }
    @PostMapping(value = "/helpdesk/{id}/attachments", consumes = "multipart/form-data") public Map<String, Object> helpdeskAttach(Authentication a, @PathVariable String id, @RequestParam("file") org.springframework.web.multipart.MultipartFile file) { return helpdesk.attach(ctx(a), id, file); }
    @GetMapping("/helpdesk/{id}/attachments/{fileId}")
    public ResponseEntity<org.springframework.core.io.InputStreamResource> helpdeskDownload(Authentication a, @PathVariable String id, @PathVariable String fileId) {
        com.prowosma.backend.hr.app.HrHelpdesk.Download d = helpdesk.download(ctx(a), id, fileId);
        String safe = d.name().replaceAll("[^A-Za-z0-9._ -]", "_");
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + safe + "\"").header("X-Content-Type-Options", "nosniff").header("Cache-Control", "private, no-store")
                .contentType(org.springframework.http.MediaType.parseMediaType(d.contentType())).contentLength(d.size()).body(new org.springframework.core.io.InputStreamResource(d.stream()));
    }
    @PostMapping("/helpdesk/{id}/close") public Map<String, Object> helpdeskClose(Authentication a, @PathVariable String id) { return helpdesk.close(ctx(a), id); }
    @PostMapping("/disciplinary") public ResponseEntity<Map<String, Object>> createDisciplinary(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(discipline.create(ctx(a), b)); }
    @GetMapping("/disciplinary") public List<Map<String, Object>> disciplinary(Authentication a, @RequestParam(required = false) String employeeId) { return discipline.list(ctx(a), employeeId); }
    @GetMapping("/disciplinary/mine") public List<Map<String, Object>> myDisciplinary(Authentication a) { return discipline.mine(ctx(a)); }
    @PostMapping("/disciplinary/{id}/issue") public Map<String, Object> issueDisciplinary(Authentication a, @PathVariable String id) { return discipline.issue(ctx(a), id); }
    @DeleteMapping("/disciplinary/{id}") public Map<String, Object> discardDisciplinary(Authentication a, @PathVariable String id) { discipline.discard(ctx(a), id); return Map.of("ok", true); }
    @PostMapping("/disciplinary/{id}/acknowledge") public Map<String, Object> acknowledgeDisciplinary(Authentication a, @PathVariable String id) { return discipline.acknowledge(ctx(a), id); }
    @PostMapping("/disciplinary/{id}/appeal") public Map<String, Object> appealDisciplinary(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return discipline.appeal(ctx(a), id, b.get("statement") == null ? null : String.valueOf(b.get("statement"))); }
    @PostMapping("/disciplinary/{id}/decision") public Map<String, Object> decideDisciplinary(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return discipline.decide(ctx(a), id, b.get("decision") == null ? null : String.valueOf(b.get("decision")), b.get("reason") == null ? null : String.valueOf(b.get("reason"))); }
    @GetMapping("/disciplinary-settings") public Map<String, Object> disciplinarySettings(Authentication a) { return discipline.settings(ctx(a)); }
    @PutMapping("/disciplinary-settings") public Map<String, Object> saveDisciplinarySettings(Authentication a, @RequestBody Map<String, Object> b) { return discipline.saveSettings(ctx(a), b); }
    @PostMapping("/anonymous-reports") public ResponseEntity<Map<String, Object>> fileAnonymous(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(anonymous.file(ctx(a), b)); }
    @PostMapping("/anonymous-reports/lookup") public Map<String, Object> lookupAnonymous(Authentication a, @RequestBody Map<String, Object> b) { return anonymous.lookup(ctx(a), b.get("code") == null ? null : String.valueOf(b.get("code"))); }
    @PostMapping("/anonymous-reports/reply") public Map<String, Object> replyAnonymous(Authentication a, @RequestBody Map<String, Object> b) { return anonymous.reporterReply(ctx(a), b.get("code") == null ? null : String.valueOf(b.get("code")), b.get("text") == null ? null : String.valueOf(b.get("text"))); }
    @GetMapping("/anonymous-reports") public List<Map<String, Object>> anonymousReports(Authentication a, @RequestParam(required = false) String status) { return anonymous.list(ctx(a), status); }
    @PostMapping("/anonymous-reports/{id}/reply") public Map<String, Object> hrReplyAnonymous(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return anonymous.hrReply(ctx(a), id, b.get("text") == null ? null : String.valueOf(b.get("text"))); }
    @PostMapping("/anonymous-reports/{id}/status") public Map<String, Object> anonymousStatus(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return anonymous.setStatus(ctx(a), id, b); }
    @PostMapping("/grievances") public ResponseEntity<Map<String, Object>> raiseGrievance(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(cases.raise(ctx(a), b)); }
    @GetMapping("/grievances") public List<Map<String, Object>> grievances(Authentication a, @RequestParam(defaultValue = "mine") String scope, @RequestParam(required = false) String status) { return cases.list(ctx(a), scope, status); }
    @GetMapping("/grievances/{id}") public Map<String, Object> grievance(Authentication a, @PathVariable String id) { return cases.get(ctx(a), id); }
    @PostMapping("/grievances/{id}/notes") public Map<String, Object> grievanceNote(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return cases.addNote(ctx(a), id, b.get("text") == null ? null : String.valueOf(b.get("text"))); }
    @PostMapping("/grievances/{id}/status") public Map<String, Object> grievanceStatus(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return cases.setStatus(ctx(a), id, b); }
    @GetMapping("/workforce") public Map<String, Object> workforceAnalytics(Authentication a, @RequestParam(defaultValue = "12") int months) { return workforce.analytics(ctx(a), months); }
    @GetMapping("/teams") public List<Map<String, Object>> teams(Authentication a) { return groups.teams(ctx(a)); }
    @PostMapping("/teams") public ResponseEntity<Map<String, Object>> addTeam(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(groups.saveTeam(ctx(a), null, b)); }
    @PutMapping("/teams/{id}") public Map<String, Object> editTeam(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return groups.saveTeam(ctx(a), id, b); }
    @PutMapping("/teams/{id}/members/{employeeId}") public Map<String, Object> addTeamMember(Authentication a, @PathVariable String id, @PathVariable String employeeId) { return groups.setMember(ctx(a), id, employeeId, true); }
    @DeleteMapping("/teams/{id}/members/{employeeId}") public Map<String, Object> removeTeamMember(Authentication a, @PathVariable String id, @PathVariable String employeeId) { return groups.setMember(ctx(a), id, employeeId, false); }
    @GetMapping("/recognitions") public List<Map<String, Object>> recognitions(Authentication a) { return groups.feed(ctx(a)); }
    @PostMapping("/recognitions") public ResponseEntity<Map<String, Object>> recognise(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(groups.recognise(ctx(a), b)); }
    @GetMapping("/headcount-plans") public List<Map<String, Object>> headcountPlans(Authentication a, @RequestParam(required = false) Integer year) { return groups.plans(ctx(a), year == null ? java.time.LocalDate.now().getYear() : year); }
    @PutMapping("/headcount-plans") public Map<String, Object> setHeadcountPlan(Authentication a, @RequestBody Map<String, Object> b) { return groups.setPlan(ctx(a), b); }
    @GetMapping("/checklist-templates") public List<Map<String, Object>> templates(Authentication a) { return lists.templates(ctx(a)); }
    @PostMapping("/checklist-templates") public ResponseEntity<Map<String, Object>> addTemplate(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(lists.saveTemplate(ctx(a), null, b)); }
    @PutMapping("/checklist-templates/{id}") public Map<String, Object> editTemplate(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return lists.saveTemplate(ctx(a), id, b); }
    @GetMapping("/employees/{id}/checklists") public List<Map<String, Object>> checklists(Authentication a, @PathVariable String id) { return lists.forEmployee(ctx(a), id); }
    @PostMapping("/employees/{id}/checklists") public ResponseEntity<Map<String, Object>> startChecklist(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(lists.start(ctx(a), id, b)); }
    @PostMapping("/checklists/{id}/cancel") public Map<String, Object> cancelChecklist(Authentication a, @PathVariable String id) { return lists.cancel(ctx(a), id); }
    @GetMapping("/tasks") public List<Map<String, Object>> tasks(Authentication a) { return lists.myTasks(ctx(a)); }
    @PostMapping("/tasks/{id}/complete") public Map<String, Object> completeTask(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return lists.complete(ctx(a), id, b == null || b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @PostMapping("/tasks/{id}/reopen") public Map<String, Object> reopenTask(Authentication a, @PathVariable String id) { return lists.reopen(ctx(a), id); }

    @GetMapping("/employees/{id}/documents") public List<Map<String, Object>> documents(Authentication a, @PathVariable String id) { return docs.list(ctx(a), id); }
    @PostMapping(value = "/employees/{id}/documents", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> upload(Authentication a, @PathVariable String id, @RequestParam("file") org.springframework.web.multipart.MultipartFile file,
                                                      @RequestParam(required = false) String category, @RequestParam(required = false) String title, @RequestParam(required = false) String expiresOn) {
        return ResponseEntity.status(201).body(docs.upload(ctx(a), id, file, category, title, expiresOn));
    }
    @PostMapping(value = "/documents/mine", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> uploadOwnDocument(Authentication a, @RequestParam("file") org.springframework.web.multipart.MultipartFile file, @RequestParam(required = false) String category, @RequestParam(required = false) String title, @RequestParam(required = false) String expiresOn) {
        return ResponseEntity.status(201).body(docs.uploadOwn(ctx(a), file, category, title, expiresOn));
    }
    @PostMapping(value = "/documents/{id}/versions", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> newDocumentVersion(Authentication a, @PathVariable String id, @RequestParam("file") org.springframework.web.multipart.MultipartFile file) { return ResponseEntity.status(201).body(docs.newVersion(ctx(a), id, file)); }
    @GetMapping("/documents/{id}/versions") public List<Map<String, Object>> documentVersions(Authentication a, @PathVariable String id) { return docs.versions(ctx(a), id); }
    @PostMapping("/documents/{id}/verify") public Map<String, Object> verifyDocument(Authentication a, @PathVariable String id) { return docs.verify(ctx(a), id); }
    @PostMapping("/documents/expiring/remind") public Map<String, Object> remindExpiring(Authentication a, @RequestParam(defaultValue = "30") int days) { return docs.sendExpiryReminders(ctx(a), days); }
    @GetMapping("/employees/{id}/contracts") public List<Map<String, Object>> contractHistory(Authentication a, @PathVariable String id) { return contracts.history(ctx(a), id); }
    @PostMapping("/employees/{id}/contracts") public ResponseEntity<Map<String, Object>> recordContract(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(contracts.record(ctx(a), id, b)); }
    @GetMapping("/contracts/ending") public List<Map<String, Object>> contractsEnding(Authentication a, @RequestParam(defaultValue = "60") int days) { return contracts.ending(ctx(a), days); }
    @PostMapping("/assets") public ResponseEntity<Map<String, Object>> createAsset(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(assets.create(ctx(a), b)); }
    @GetMapping("/assets") public List<Map<String, Object>> listAssets(Authentication a, @RequestParam(required = false) String status) { return assets.list(ctx(a), status); }
    @GetMapping("/assets/unreturned") public List<Map<String, Object>> unreturnedAssets(Authentication a) { return assets.unreturned(ctx(a)); }
    @GetMapping("/assets/{id}") public Map<String, Object> oneAsset(Authentication a, @PathVariable String id) { return assets.one(ctx(a), id); }
    @PutMapping("/assets/{id}/issue") public Map<String, Object> issueAsset(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return assets.issue(ctx(a), id, b.get("employeeId") == null ? null : String.valueOf(b.get("employeeId")), b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @PutMapping("/assets/{id}/return") public Map<String, Object> returnAsset(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return assets.giveBack(ctx(a), id, b == null || b.get("note") == null ? null : String.valueOf(b.get("note")), b == null || b.get("holderEmployeeId") == null ? null : String.valueOf(b.get("holderEmployeeId"))); }
    @PutMapping("/assets/{id}/retire") public Map<String, Object> retireAsset(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return assets.retire(ctx(a), id, b == null || b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @GetMapping("/employees/{id}/assets") public List<Map<String, Object>> assetsHeld(Authentication a, @PathVariable String id) { return assets.heldBy(ctx(a), id); }
    @GetMapping("/documents/expiring") public List<Map<String, Object>> expiringDocuments(Authentication a, @RequestParam(defaultValue = "60") int days) { return docs.expiring(ctx(a), days); }
    @PutMapping("/documents/{id}/expiry") public Map<String, Object> setDocumentExpiry(Authentication a, @PathVariable String id, @RequestBody Map<String, String> body) { return docs.setExpiry(ctx(a), id, body.get("expiresOn")); }
    @GetMapping("/documents/{id}/download")
    public ResponseEntity<org.springframework.core.io.InputStreamResource> download(Authentication a, @PathVariable String id, @RequestParam(required = false) Integer version) {
        com.prowosma.backend.hr.app.HrDocuments.Download d = docs.download(ctx(a), id, version);
        String safe = d.name().replaceAll("[^A-Za-z0-9._ -]", "_");
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + safe + "\"").header("X-Content-Type-Options", "nosniff").header("Cache-Control", "private, no-store")
                .contentType(org.springframework.http.MediaType.parseMediaType(d.contentType())).contentLength(d.size()).body(new org.springframework.core.io.InputStreamResource(d.stream()));
    }
    @DeleteMapping("/documents/{id}") public Map<String, Object> removeDocument(Authentication a, @PathVariable String id) { docs.remove(ctx(a), id); return Map.of("ok", true); }

    // ── payroll: every one of these answers 404 when the payroll switch is off, and 403/404 to anyone but payroll administrators (employees see only their own approved payslips)
    @GetMapping("/payroll/settings") public Map<String, Object> paySettings(Authentication a) { return pay.getSettings(ctx(a)); }
    @PutMapping("/payroll/settings") public Map<String, Object> savePaySettings(Authentication a, @RequestBody Map<String, Object> b) { return pay.saveSettings(ctx(a), b); }
    @GetMapping("/payroll/admins") public List<String> payAdmins(Authentication a) { return pay.admins(ctx(a)); }
    @PutMapping("/payroll/admins") public Map<String, Object> payAdmin(Authentication a, @RequestBody Map<String, Object> b) {
        HrContext.Ctx c = ctx(a);
        pay.grant(c, b.get("email") == null ? null : String.valueOf(b.get("email")), Boolean.parseBoolean(String.valueOf(b.get("admin"))), e -> teamMembers.findAllByEmailAndOrganizationId(e, c.org()).stream().findAny().isPresent());
        return Map.of("ok", true);
    }
    @GetMapping("/payroll/components") public List<Map<String, Object>> payComponents(Authentication a) { return pay.components(ctx(a)); }
    @PostMapping("/payroll/components") public ResponseEntity<Map<String, Object>> addPayComponent(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.saveComponent(ctx(a), null, b)); }
    @PutMapping("/payroll/components/{id}") public Map<String, Object> editPayComponent(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.saveComponent(ctx(a), id, b); }
    @GetMapping("/payroll/employees/{id}/assignments") public List<Map<String, Object>> payAssignments(Authentication a, @PathVariable String id) { return pay.assignments(ctx(a), id); }
    @PostMapping("/payroll/employees/{id}/assignments") public ResponseEntity<Map<String, Object>> addPayAssignment(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(payChanges.submit(ctx(a), id, b)); }
    @GetMapping("/payroll/grades") public List<Map<String, Object>> payGrades(Authentication a) { return structures.grades(ctx(a)); }
    @PostMapping("/payroll/grades") public ResponseEntity<Map<String, Object>> addPayGrade(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(structures.saveGrade(ctx(a), null, b)); }
    @PutMapping("/payroll/grades/{id}") public Map<String, Object> savePayGrade(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return structures.saveGrade(ctx(a), id, b); }
    @DeleteMapping("/payroll/grades/{id}") public Map<String, Object> deletePayGrade(Authentication a, @PathVariable String id) { return structures.deleteGrade(ctx(a), id); }
    @DeleteMapping("/payroll/structures/{id}") public Map<String, Object> deletePayStructure(Authentication a, @PathVariable String id) { return structures.deleteStructure(ctx(a), id); }
    @GetMapping("/payroll/placement-rules") public List<Map<String, Object>> placementRules(Authentication a) { return structures.placementRules(ctx(a)); }
    @PostMapping("/payroll/placement-rules") public ResponseEntity<Map<String, Object>> addPlacementRule(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(structures.savePlacementRule(ctx(a), null, b)); }
    @PutMapping("/payroll/placement-rules/{id}") public Map<String, Object> savePlacementRule(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return structures.savePlacementRule(ctx(a), id, b); }
    @DeleteMapping("/payroll/placement-rules/{id}") public Map<String, Object> deletePlacementRule(Authentication a, @PathVariable String id) { return structures.deletePlacementRule(ctx(a), id); }
    @GetMapping("/payroll/placement-suggestion") public Map<String, Object> placementSuggestion(Authentication a, @RequestParam String employeeId, @RequestParam(required = false) String month) { return structures.suggestPlacement(ctx(a), employeeId, month); }
    @GetMapping("/payroll/structures") public List<Map<String, Object>> payStructures(Authentication a) { return structures.structures(ctx(a)); }
    @PostMapping("/payroll/structures") public ResponseEntity<Map<String, Object>> addPayStructure(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(structures.saveStructure(ctx(a), null, b)); }
    @PutMapping("/payroll/structures/{id}") public Map<String, Object> savePayStructure(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return structures.saveStructure(ctx(a), id, b); }
    @GetMapping("/payroll/pay-changes") public Map<String, Object> payChangeList(Authentication a, @RequestParam(required = false) String status, @RequestParam(required = false) String batchId) { return payChanges.list(ctx(a), status, batchId); }
    @PostMapping("/payroll/pay-changes/import") public Map<String, Object> payChangeImport(Authentication a, @RequestBody Map<String, Object> b) { return payChanges.importCsv(ctx(a), String.valueOf(b.get("csv"))); }
    @PostMapping("/payroll/pay-changes/{id}/approve") public Map<String, Object> payChangeApprove(Authentication a, @PathVariable String id) { return payChanges.approve(ctx(a), id); }
    @PostMapping("/payroll/pay-changes/{id}/reject") public Map<String, Object> payChangeReject(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return payChanges.reject(ctx(a), id, b.get("reason") == null ? null : String.valueOf(b.get("reason"))); }
    @PostMapping("/payroll/pay-changes/batches/{batchId}/approve") public Map<String, Object> payChangeBatchApprove(Authentication a, @PathVariable String batchId) { return payChanges.approveBatch(ctx(a), batchId); }
    @PostMapping("/payroll/pay-changes/batches/{batchId}/reject") public Map<String, Object> payChangeBatchReject(Authentication a, @PathVariable String batchId, @RequestBody Map<String, Object> b) { return payChanges.rejectBatch(ctx(a), batchId, b.get("reason") == null ? null : String.valueOf(b.get("reason"))); }
    @PostMapping("/payroll/pay-changes/{id}/withdraw") public Map<String, Object> payChangeWithdraw(Authentication a, @PathVariable String id) { return payChanges.withdraw(ctx(a), id); }
    @GetMapping("/payroll/calendars") public List<Map<String, Object>> payCalendars(Authentication a) { return pay.calendarList(ctx(a)); }
    @PostMapping("/payroll/calendars") public ResponseEntity<Map<String, Object>> addPayCalendar(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.createCalendar(ctx(a), b)); }
    @PutMapping("/payroll/calendars/{id}") public Map<String, Object> savePayCalendar(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.saveCalendar(ctx(a), id, b); }
    @GetMapping("/payroll/calendar-members") public List<Map<String, Object>> payCalendarMembers(Authentication a) { return pay.calendarMembers(ctx(a)); }
    @PutMapping("/payroll/employees/{id}/calendar") public Map<String, Object> assignPayCalendar(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.assignCalendar(ctx(a), id, b); }
    @GetMapping("/payroll/runs") public List<Map<String, Object>> payRuns(Authentication a) { return pay.runs(ctx(a)); }
    @GetMapping("/payroll/runs/{month}") public Map<String, Object> payRun(Authentication a, @PathVariable String month) { return pay.run(ctx(a), month); }
    @PostMapping("/payroll/runs/{month}/calculate") public Map<String, Object> calculatePay(Authentication a, @PathVariable String month) { return pay.calculate(ctx(a), month); }
    @PostMapping("/payroll/runs/{month}/approve") public Map<String, Object> approvePay(Authentication a, @PathVariable String month) { return pay.approve(ctx(a), month); }
    @GetMapping("/payroll/runs/{month}/payslips") public List<Map<String, Object>> runPayslips(Authentication a, @PathVariable String month) { return pay.payslips(ctx(a), month); }
    @PostMapping("/payroll/runs/{month}/post") public Map<String, Object> postPay(Authentication a, @PathVariable String month) { return pay.post(ctx(a), month); }
    @GetMapping("/payroll/runs/{month}/reconciliation") public Map<String, Object> payRecon(Authentication a, @PathVariable String month) { return pay.reconciliation(ctx(a), month); }
    @GetMapping("/payroll/runs/{month}/bank-file") public ResponseEntity<byte[]> payBankFile(Authentication a, @PathVariable String month) {
        com.prowosma.backend.hr.payroll.HrPayroll.BankFile f = pay.bankFile(ctx(a), month);
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + f.name() + "\"").header("X-Content-Type-Options", "nosniff").header("Cache-Control", "private, no-store").contentType(org.springframework.http.MediaType.parseMediaType("text/csv; charset=utf-8")).body(f.bytes());
    }
    @GetMapping("/payroll/bank-accounts") public List<Map<String, Object>> payBanks(Authentication a) { return pay.bankAccounts(ctx(a)); }
    @PutMapping("/payroll/employees/{id}/bank") public Map<String, Object> savePayBank(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.saveBank(ctx(a), id, b); }
    @GetMapping("/payroll/adjustments") public List<Map<String, Object>> payAdjustments(Authentication a, @RequestParam String month) { return pay.adjustments(ctx(a), month); }
    @PostMapping("/payroll/employees/{id}/adjustments") public ResponseEntity<Map<String, Object>> addPayAdjustment(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.addAdjustment(ctx(a), id, b)); }
    @PostMapping("/payroll/adjustments/import") public Map<String, Object> importPayAdjustments(Authentication a, @RequestBody Map<String, Object> b) { return pay.importAdjustments(ctx(a), b.get("csv") == null ? null : String.valueOf(b.get("csv"))); }
    @PostMapping("/payroll/adjustments/approve") public Map<String, Object> approvePayAdjustments(Authentication a, @RequestBody Map<String, Object> b) { return pay.approveAdjustments(ctx(a), b.get("ids") instanceof List<?> l ? l : null); }
    @PostMapping("/payroll/adjustments/{id}/approve") public Map<String, Object> approvePayAdjustment(Authentication a, @PathVariable String id) { return pay.approveAdjustment(ctx(a), id); }
    @PostMapping("/payroll/adjustments/{id}/reject") public Map<String, Object> rejectPayAdjustment(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.rejectAdjustment(ctx(a), id, b.get("reason") == null ? null : String.valueOf(b.get("reason"))); }
    @PostMapping("/payroll/adjustments/{id}/void") public Map<String, Object> voidPayAdjustment(Authentication a, @PathVariable String id) { return pay.voidAdjustment(ctx(a), id); }
    @GetMapping("/payroll/loans") public List<Map<String, Object>> payLoans(Authentication a) { return pay.loans(ctx(a)); }
    @PostMapping("/payroll/employees/{id}/loans") public ResponseEntity<Map<String, Object>> addPayLoan(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.addLoan(ctx(a), id, b)); }
    @PostMapping("/payroll/loans/{id}/cancel") public Map<String, Object> cancelPayLoan(Authentication a, @PathVariable String id) { return pay.cancelLoan(ctx(a), id); }
    @PostMapping("/payroll/loan-instalments/{id}/defer") public Map<String, Object> deferPayLoan(Authentication a, @PathVariable String id) { return pay.deferInstalment(ctx(a), id); }
    @PostMapping("/payroll/employees/{id}/arrears/preview") public Map<String, Object> previewArrears(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.arrears(ctx(a), id, b, false); }
    @PostMapping("/payroll/employees/{id}/arrears") public Map<String, Object> applyArrears(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.arrears(ctx(a), id, b, true); }
    @GetMapping("/payroll/employees/{id}/settlement") public Map<String, Object> paySettlement(Authentication a, @PathVariable String id) { return pay.settlementPreview(ctx(a), id); }
    @PostMapping("/payroll/loans/{id}/payout") public Map<String, Object> payLoanOut(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.recordLoanPayout(ctx(a), id, b); }
    @GetMapping("/payroll/employees/{id}/settlement/statement") public ResponseEntity<byte[]> settlementStatement(Authentication a, @PathVariable String id) {
        return ResponseEntity.ok().header("Content-Type", "application/pdf").header("Content-Disposition", "attachment; filename=\"settlement-statement.pdf\"").body(payslipPdf.renderSettlement(pay.settlementStatement(ctx(a), id)));
    }
    @PostMapping("/payroll/employees/{id}/settlement/undo") public Map<String, Object> undoPaySettlement(Authentication a, @PathVariable String id) { return pay.undoSettlement(ctx(a), id); }
    @PostMapping("/payroll/employees/{id}/settlement/preview") public Map<String, Object> previewPaySettlement(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.settlementDryRun(ctx(a), id, b); }
    @PostMapping("/payroll/employees/{id}/settlement/approve") public Map<String, Object> approvePaySettlement(Authentication a, @PathVariable String id) { return pay.approveSettlement(ctx(a), id); }
    @PostMapping("/payroll/employees/{id}/settlement/acknowledge") public Map<String, Object> acknowledgePaySettlement(Authentication a, @PathVariable String id) { return pay.acknowledgeSettlement(ctx(a), id); }
    @PostMapping("/payroll/employees/{id}/settlement") public Map<String, Object> settlePay(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.settle(ctx(a), id, b); }
    @PostMapping(value = "/payroll/runs/{month}/bank-match", consumes = "multipart/form-data")
    public Map<String, Object> bankMatch(Authentication a, @PathVariable String month, @RequestParam("file") org.springframework.web.multipart.MultipartFile file) throws java.io.IOException {
        if (file.isEmpty() || file.getSize() > 2_000_000) throw HrException.invalid("INVALID_STATEMENT", "Choose a CSV statement of at most 2 MB.");
        return pay.bankStatementMatch(ctx(a), month, new String(file.getBytes(), java.nio.charset.StandardCharsets.UTF_8));
    }
    @GetMapping("/payroll/analytics.csv")
    public ResponseEntity<byte[]> payAnalyticsCsv(Authentication a, @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        com.prowosma.backend.hr.payroll.HrPayroll.BankFile f = pay.analyticsCsv(ctx(a), from, to);
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + f.name() + "\"").header("X-Content-Type-Options", "nosniff").header("Cache-Control", "private, no-store").contentType(org.springframework.http.MediaType.parseMediaType("text/csv; charset=utf-8")).body(f.bytes());
    }
    @GetMapping("/payroll/analytics") public Map<String, Object> payAnalytics(Authentication a, @RequestParam(required = false) String from, @RequestParam(required = false) String to) { return pay.analytics(ctx(a), from, to); }
    @PostMapping("/payroll/claims") public ResponseEntity<Map<String, Object>> submitClaim(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.submitClaim(ctx(a), b)); }
    @GetMapping("/payroll/claim-categories") public List<Map<String, Object>> claimCategories(Authentication a) { return pay.claimCategories(ctx(a)); }
    @PostMapping("/payroll/claim-categories") public ResponseEntity<Map<String, Object>> addClaimCategory(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.saveClaimCategory(ctx(a), null, b)); }
    @PutMapping("/payroll/claim-categories/{id}") public Map<String, Object> editClaimCategory(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.saveClaimCategory(ctx(a), id, b); }
    @PostMapping(value = "/payroll/claims/{id}/receipts", consumes = "multipart/form-data") public Map<String, Object> claimReceipt(Authentication a, @PathVariable String id, @RequestParam("file") org.springframework.web.multipart.MultipartFile file) { return pay.attachReceipt(ctx(a), id, file); }
    @GetMapping("/payroll/claims/{id}/receipts/{fileId}")
    public ResponseEntity<org.springframework.core.io.InputStreamResource> claimReceiptDownload(Authentication a, @PathVariable String id, @PathVariable String fileId) {
        com.prowosma.backend.hr.app.HrDocuments.Download d = pay.receipt(ctx(a), id, fileId);
        String safe = d.name().replaceAll("[^A-Za-z0-9._ -]", "_");
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + safe + "\"").header("X-Content-Type-Options", "nosniff").header("Cache-Control", "private, no-store")
                .contentType(org.springframework.http.MediaType.parseMediaType(d.contentType())).contentLength(d.size()).body(new org.springframework.core.io.InputStreamResource(d.stream()));
    }
    @GetMapping("/payroll/my-claims") public List<Map<String, Object>> myClaims(Authentication a) { return pay.myClaims(ctx(a)); }
    @PostMapping("/payroll/claims/{id}/cancel") public Map<String, Object> cancelClaim(Authentication a, @PathVariable String id) { return pay.cancelClaim(ctx(a), id); }
    @GetMapping("/payroll/claims") public List<Map<String, Object>> claims(Authentication a, @RequestParam(required = false) String status) { return pay.claims(ctx(a), status); }
    @PostMapping("/payroll/claims/{id}/approve") public Map<String, Object> approveClaim(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.approveClaim(ctx(a), id, b); }
    @PostMapping("/payroll/claims/{id}/reject") public Map<String, Object> rejectClaim(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.rejectClaim(ctx(a), id, b.get("reason") == null ? null : String.valueOf(b.get("reason"))); }
    @PostMapping("/payroll/leave-encashments") public ResponseEntity<Map<String, Object>> submitEncashment(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.submitEncashment(ctx(a), b)); }
    @GetMapping("/payroll/leave-encashments/options") public List<Map<String, Object>> encashOptions(Authentication a) { return pay.encashOptions(ctx(a)); }
    @GetMapping("/payroll/leave-encashments") public List<Map<String, Object>> encashments(Authentication a, @RequestParam(defaultValue = "mine") String scope, @RequestParam(required = false) String status) { return pay.encashments(ctx(a), scope, status); }
    @PostMapping("/payroll/leave-encashments/{id}/cancel") public Map<String, Object> cancelEncashment(Authentication a, @PathVariable String id) { return pay.cancelEncashment(ctx(a), id); }
    @PostMapping("/payroll/leave-encashments/{id}/approve") public Map<String, Object> approveEncashment(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.approveEncashment(ctx(a), id, b.get("month")); }
    @PostMapping("/payroll/leave-encashments/{id}/reject") public Map<String, Object> rejectEncashment(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.rejectEncashment(ctx(a), id, b.get("reason") == null ? null : String.valueOf(b.get("reason"))); }
    @PostMapping("/payroll/leave-encashments/{id}/reverse") public Map<String, Object> reverseEncashment(Authentication a, @PathVariable String id) { return pay.reverseEncashment(ctx(a), id); }
    @PostMapping("/leave/expire-carried") public Map<String, Object> expireCarried(Authentication a, @RequestBody Map<String, Object> b) { int y; try { y = Integer.parseInt(String.valueOf(b.get("year")).trim()); } catch (RuntimeException e) { throw com.prowosma.backend.hr.core.HrException.invalid("INVALID_YEAR", "Enter a year."); } return leave.expireCarried(ctx(a), y); }
    @GetMapping("/leave/calendar") public Map<String, Object> leaveCalendar(Authentication a, @RequestParam String from, @RequestParam String to) { return leave.calendar(ctx(a), from, to); }
    @PostMapping("/payroll/claims/{id}/reopen") public Map<String, Object> reopenClaim(Authentication a, @PathVariable String id) { return pay.reopenClaim(ctx(a), id); }
    @GetMapping("/payroll/overtime-policy") public Map<String, Object> overtimePolicy(Authentication a) { return overtimeAtt.policy(ctx(a)); }
    @PutMapping("/payroll/overtime-policy") public Map<String, Object> saveOvertimePolicy(Authentication a, @RequestBody Map<String, Object> b) { return overtimeAtt.savePolicy(ctx(a), b); }
    @GetMapping("/payroll/overtime-proposals") public Map<String, Object> overtimeProposals(Authentication a, @RequestParam String month) { return overtimeAtt.proposals(ctx(a), month); }
    @PostMapping("/payroll/overtime-proposals/approve") public ResponseEntity<Map<String, Object>> approveOvertime(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(overtimeAtt.approve(ctx(a), b)); }
    @PostMapping("/payroll/employees/{id}/overtime") public ResponseEntity<Map<String, Object>> addOvertime(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.addOvertime(ctx(a), id, b)); }
    @PostMapping("/payroll/declarations") public ResponseEntity<Map<String, Object>> submitDeclaration(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.submitDeclaration(ctx(a), b)); }
    @PostMapping(value = "/payroll/declarations/{id}/proofs", consumes = "multipart/form-data") public Map<String, Object> declarationProof(Authentication a, @PathVariable String id, @RequestParam("file") org.springframework.web.multipart.MultipartFile file) { return pay.attachDeclarationProof(ctx(a), id, file); }
    @GetMapping("/payroll/declarations/{id}/proofs/{fileId}")
    public ResponseEntity<org.springframework.core.io.InputStreamResource> declarationProofDownload(Authentication a, @PathVariable String id, @PathVariable String fileId) {
        com.prowosma.backend.hr.app.HrDocuments.Download d = pay.declarationProof(ctx(a), id, fileId);
        String safe = d.name().replaceAll("[^A-Za-z0-9._ -]", "_");
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + safe + "\"").header("X-Content-Type-Options", "nosniff").header("Cache-Control", "private, no-store")
                .contentType(org.springframework.http.MediaType.parseMediaType(d.contentType())).contentLength(d.size()).body(new org.springframework.core.io.InputStreamResource(d.stream()));
    }
    @GetMapping("/payroll/my-declarations") public List<Map<String, Object>> myDeclarations(Authentication a) { return pay.myDeclarations(ctx(a)); }
    @GetMapping("/payroll/my-declaration-reminders") public List<Map<String, Object>> myDeclarationReminders(Authentication a) { return pay.declarationReminders(ctx(a), false); }
    @GetMapping("/payroll/declaration-reminders") public List<Map<String, Object>> declarationReminders(Authentication a) { return pay.declarationReminders(ctx(a), true); }
    @PostMapping("/payroll/filings") public ResponseEntity<Map<String, Object>> addFiling(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.addFiling(ctx(a), b)); }
    @GetMapping("/payroll/filings") public List<Map<String, Object>> filings(Authentication a, @RequestParam(required = false) String status) { return pay.filings(ctx(a), status); }
    @PostMapping("/payroll/filings/{id}/filed") public Map<String, Object> markFiled(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.markFiled(ctx(a), id, b); }
    @PostMapping(value = "/payroll/filings/{id}/proofs", consumes = "multipart/form-data") public Map<String, Object> filingProof(Authentication a, @PathVariable String id, @RequestParam("file") org.springframework.web.multipart.MultipartFile file) { return pay.attachFilingProof(ctx(a), id, file); }
    @GetMapping("/payroll/filings/{id}/proofs/{fileId}")
    public ResponseEntity<org.springframework.core.io.InputStreamResource> filingProofDownload(Authentication a, @PathVariable String id, @PathVariable String fileId) {
        com.prowosma.backend.hr.app.HrDocuments.Download d = pay.filingProof(ctx(a), id, fileId);
        String safe = d.name().replaceAll("[^A-Za-z0-9._ -]", "_");
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + safe + "\"").header("X-Content-Type-Options", "nosniff").header("Cache-Control", "private, no-store")
                .contentType(org.springframework.http.MediaType.parseMediaType(d.contentType())).contentLength(d.size()).body(new org.springframework.core.io.InputStreamResource(d.stream()));
    }
    @PostMapping("/payroll/declarations/{id}/cancel") public Map<String, Object> cancelDeclaration(Authentication a, @PathVariable String id) { return pay.cancelDeclaration(ctx(a), id); }
    @GetMapping("/payroll/declarations") public List<Map<String, Object>> declarations(Authentication a, @RequestParam(required = false) String status) { return pay.declarations(ctx(a), status); }
    @PostMapping("/payroll/declarations/{id}/verify") public Map<String, Object> verifyDeclaration(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.decideDeclaration(ctx(a), id, true, b); }
    @PostMapping("/payroll/declarations/{id}/reject") public Map<String, Object> rejectDeclaration(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.decideDeclaration(ctx(a), id, false, b); }
    @GetMapping("/payroll/statutory-rules") public List<Map<String, Object>> statutoryRules(Authentication a) { return pay.rules(ctx(a)); }
    @PostMapping("/payroll/statutory-rules") public ResponseEntity<Map<String, Object>> addStatutoryRule(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.addRule(ctx(a), b)); }
    @GetMapping("/payroll/statutory/catalogue") public List<Map<String, Object>> statCatalogue(Authentication a) { return pay.catalogue(ctx(a)); }
    @PostMapping("/payroll/statutory/catalogue/{key}/adopt") public ResponseEntity<Map<String, Object>> statAdopt(Authentication a, @PathVariable String key, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.adoptCatalogue(ctx(a), key, b)); }
    @GetMapping("/payroll/statutory/kinds") public List<Map<String, Object>> statKinds(Authentication a) { return pay.statKinds(ctx(a)); }
    @GetMapping("/payroll/statutory/profiles") public List<Map<String, Object>> statProfiles(Authentication a) { return pay.statProfiles(ctx(a)); }
    @PutMapping("/payroll/statutory/profiles/{employeeId}") public Map<String, Object> saveStatProfile(Authentication a, @PathVariable String employeeId, @RequestBody Map<String, Object> b) { return pay.saveStatProfile(ctx(a), employeeId, b); }
    @PostMapping("/payroll/statutory/bonus-preview") public Map<String, Object> bonusPreview(Authentication a, @RequestBody Map<String, Object> b) { return pay.bonusPreview(ctx(a), b); }
    @PostMapping("/payroll/bonus-runs/preview") public Map<String, Object> bonusRunPreview(Authentication a, @RequestBody Map<String, Object> b) { return pay.bonusRunPreview(ctx(a), b); }
    @PostMapping("/payroll/bonus-runs") public ResponseEntity<Map<String, Object>> bonusRunApply(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(pay.bonusRunApply(ctx(a), b)); }
    @GetMapping("/payroll/bonus-runs") public List<Map<String, Object>> bonusRuns(Authentication a) { return pay.bonusRuns(ctx(a)); }
    @PostMapping("/payroll/bonus-runs/{id}/void") public Map<String, Object> bonusRunVoid(Authentication a, @PathVariable String id) { return pay.bonusRunVoid(ctx(a), id); }
    @PostMapping("/payroll/statutory/gratuity-preview") public Map<String, Object> gratuityPreview(Authentication a, @RequestBody Map<String, Object> b) { return pay.gratuityPreview(ctx(a), b); }
    @GetMapping("/payroll/statutory/report/{month}") public Map<String, Object> statReport(Authentication a, @PathVariable String month) { return pay.statutoryReport(ctx(a), month); }
    @GetMapping("/payroll/statutory/annual-statement/{employeeId}/{year}") public Map<String, Object> annualStatement(Authentication a, @PathVariable String employeeId, @PathVariable String year) { return pay.annualStatement(ctx(a), employeeId, year); }
    @GetMapping("/payroll/my-payslips") public List<Map<String, Object>> myPayslips(Authentication a) { return pay.mine(ctx(a)); }
    @GetMapping("/payroll/payslips/{id}/pdf") public ResponseEntity<byte[]> payslipPdf(Authentication a, @PathVariable String id) {
        Map<String, Object> v = pay.payslip(ctx(a), id);   // the same access check as the on-screen payslip
        String name = ("Payslip-" + v.get("month") + "-" + (v.get("employeeNumber") == null ? "" : v.get("employeeNumber"))).replaceAll("[^A-Za-z0-9._-]", "_") + ".pdf";
        return ResponseEntity.ok().header("Content-Type", "application/pdf").header("Content-Disposition", "attachment; filename=\"" + name + "\"").body(payslipPdf.render(v));
    }
    @GetMapping("/payroll/payslips/{id}") public Map<String, Object> payslip(Authentication a, @PathVariable String id) { return pay.payslip(ctx(a), id); }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
