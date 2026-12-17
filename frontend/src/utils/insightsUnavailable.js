// Reports Prowosma can't produce yet, and why. Shown on the page so a missing chart is never a mystery.
export const DELIVERY_UNAVAILABLE = [
  { name: "Cumulative flow diagram", why: "Needs a complete status history for every task. Prowosma only keeps the changes it logged, and not every way of changing a status logs one. The snapshot below shows where work sits today." },
  { name: "Blocker causes and how long work was blocked", why: "Blockers are recorded only as dependencies between tasks, with no reason and no start date." },
  { name: "Planned versus completed work", why: "Tasks have no 'committed on' date, so what was planned for a period can't be derived reliably." },
  { name: "Estimated versus actual effort", why: "Tasks carry story points but no hour estimates, so only logged hours (actuals) can be shown." },
];

export const WORKLOAD_UNAVAILABLE = [
  { name: "Capacity versus assigned effort", why: "Needs each person's availability and an effort estimate in hours. Neither is recorded." },
  { name: "Workload forecast", why: "Without capacity and estimates there is no defensible way to project next period's load." },
];

export const GOALS_UNAVAILABLE = [
  { name: "Goal completion forecast", why: "Goals record progress as a number entered by the owner, not a delivery history, so a forecast would be a guess. Confidence trends are shown instead." },
];
