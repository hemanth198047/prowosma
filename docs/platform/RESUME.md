# RESUME (checkpoint 2026-12-23, after B2)
Phase: batch build, code only. B1-B31 and B2 written. Next: test batches T1-T3 (Part 52), then fix what they find. No PR to main until all features are done.
Last feature IDs: PAY-020..027 (statutory payroll).
B2 backend (hr/payroll): StatutoryCalc (pure arithmetic), PayStatutory (applies rules to a payslip), PayStatCatalogue (sourced figures, read 2026-12-23), PayStatProfile (collection pay_stat_profiles); PayStatutoryRule gained effectiveTo and origin; PayComponent.wageClass; PaySettings epfOn/esiOn/ptOn/tdsOn and employerContribExpenseAccountId; Payslip employerLines, employerTotal, statutoryWage, taxableGross, tdsAmount, rulesUsed; PayrollRun.totalEmployerContrib. Journal: employer contributions debited to expense and credited to deductions payable; reconciliation updated.
Endpoints under /api/hr/payroll/statutory: catalogue, catalogue/{key}/adopt, profiles, bonus-preview, gratuity-preview, report/{month}, annual-statement/{employeeId}/{year}.
Frontend: pages/hr/StatutorySection.jsx (mounted in PayrollView), api/hr.js wrappers.
Also fixed: FlowService.limits() and FLW-010 no longer claim recruitment, payroll, performance, desk and contract modules don't exist.
Tests: StatutoryCalcTest 10/10 (arithmetic only), plus existing HrPayrollApiTest 16/16 and HrPayrollPostingApiTest 11/11 re-run after the B2 changes. The statutory payslip integration itself (PayStatutory against MongoDB) has no test yet. Frontend src/test/pages/hr/Payroll.test.jsx fails 18 of 23 because its api mock predates B1 (no getPayDeclarations); that is not from B2 and is unfixed. Nothing else has been run for B1-B31; the app was never started. Backend compileJava and vite build pass.
Defects: KI-043 to KI-092. Not sourced (refuse with RULE_MISSING): state professional tax, TDS slabs/rebate/cess for tax year 2026-27, Form 16 format, EPFO September 2026 treatment.
Still open: ACC-011 multi-currency, CRM remainders, Part 15 meetings audit (KI-054), Part 48 review; set app.platform.owners.
Immediate task: T1 (unit tests for money and rules code, including PayStatutory integration with a mocked MongoTemplate), once the user wants testing.
