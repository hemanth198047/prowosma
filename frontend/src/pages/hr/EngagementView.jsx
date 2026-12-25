import { useOutletContext } from "react-router-dom";
import SurveysSection from "./SurveysSection";
import RewardsSection from "./RewardsSection";

/** Surveys and reward points. */
export default function EngagementView() {
  const admin = !!useOutletContext()?.admin;
  return <div className="crm-page"><SurveysSection admin={admin} /><RewardsSection admin={admin} /></div>;
}
