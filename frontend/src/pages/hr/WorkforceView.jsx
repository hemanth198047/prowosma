import { useEffect, useState } from "react";
import { getWorkforce } from "../../api/hr";
import AttritionBreakdown from "./AttritionBreakdown";
import CompetencySection from "./CompetencySection";
import SuccessionSection from "./SuccessionSection";
import TalentPoolsSection from "./TalentPoolsSection";
import ExpiringDocumentsSection from "./ExpiringDocumentsSection";
import ContractsEndingSection from "./ContractsEndingSection";
import AssetRegisterSection from "./AssetRegisterSection";
import ExpiringCertificationsSection from "./ExpiringCertificationsSection";
import ExitSummarySection from "./ExitSummarySection";

/** Headcount, joiners, leavers and attrition. Counts people only, never pay. */
export default function WorkforceView() {
  const [data, setData] = useState(null);
  const [months, setMonths] = useState(12);
  useEffect(() => { setData(null); getWorkforce(months).then(setData).catch(() => setData(false)); }, [months]);
  if (data === false) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load workforce figures.</p></div></div>;
  if (!data) return <div className="crm-page" role="status">Loading…</div>;
  return (
    <div className="crm-page">
      <label>Months<select value={months} onChange={(e) => setMonths(Number(e.target.value))}>{[6, 12, 24, 36].map((m) => <option key={m} value={m}>{m}</option>)}</select></label>
      <table className="crm-table"><thead><tr><th>Month</th><th className="acc-num">Start</th><th className="acc-num">Joined</th><th className="acc-num">Left</th><th className="acc-num">End</th><th className="acc-num">Attrition %</th></tr></thead>
        <tbody>{data.months.map((r) => <tr key={r.month}><td>{r.month}</td><td className="acc-num">{r.openingHeadcount}</td><td className="acc-num">{r.joiners}</td><td className="acc-num">{r.leavers}</td><td className="acc-num">{r.closingHeadcount}</td><td className="acc-num">{r.attritionPercent ?? ""}</td></tr>)}</tbody></table>
      <h3>People now, by department</h3>
      <ul>{Object.entries(data.currentByDepartment).map(([k, v]) => <li key={k}>{k}: {v}</li>)}</ul>
      <h3>Why people left in this period</h3>
      {Object.keys(data.exitReasons).length === 0 ? <p className="muted">Nobody left.</p> : <ul>{Object.entries(data.exitReasons).map(([k, v]) => <li key={k}>{k}: {v}</li>)}</ul>}
      <AttritionBreakdown data={data} />
      <CompetencySection />
      <SuccessionSection />
      <TalentPoolsSection />
      <ExpiringDocumentsSection />
      <ContractsEndingSection />
      <AssetRegisterSection />
      <ExpiringCertificationsSection />
      <ExitSummarySection />
    </div>
  );
}
