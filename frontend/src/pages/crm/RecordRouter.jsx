import { useParams } from "react-router-dom";
import CrmRecord from "./CrmRecord";
import { QuoteRecord } from "./QuoteViews";
import { ArticleRecord, CampaignRecord, ContractRecord, TicketRecord } from "./ServiceViews";

const BY_KIND = { quotes: QuoteRecord, tickets: TicketRecord, contracts: ContractRecord, campaigns: CampaignRecord, articles: ArticleRecord };

/** Picks the page for a record by its kind; kinds without a special page use the general record page. */
export default function RecordRouter() {
  const { kind } = useParams();
  const Page = BY_KIND[kind] || CrmRecord;
  return <Page />;
}
