import { Drug } from "@/models/Drug";
import { DrugDetails } from "@/models/DrugDetails";
import InsuranceHistory from "./InsuranceHistory";
import { pdfPageUrl, ProtocolSource, TherapeuticProtocol } from "@/models/Protocol";

interface DrugViewProps {
  drug?: Drug;
  /** additional details, loaded separately after the drug */
  details?: DrugDetails;
  detailsLoading?: boolean;
  detailsError?: boolean;
}

function formatDate(d?: Date | string): string {
  if (!d) return '-';
  const date = d instanceof Date ? d : new Date(d);
  return date.toLocaleDateString();
}

function DrugView(props: Readonly<DrugViewProps>) {
  const { drug, details, detailsLoading, detailsError } = props;

  if (!drug) {
    return (
      <div className="card">
        <div className="card-body">
          <h5 className="card-title">Drug details</h5>
          <div className="text-muted">Select a drug from the results to see details here.</div>
        </div>
      </div>
    );
  }

  return (
    <div className="card" id="drug-card">
      <div className="card-body">
        <div className="d-flex justify-content-between align-items-start">
          <div>
            <h5 className="card-title">{drug.name}</h5>
            <h6 className="card-subtitle mb-2 text-muted">{drug.company} • {drug.country}</h6>
          </div>
          <div className="text-end">
            <div className="small text-muted">Code: {drug.code}</div>
            <div className="small text-muted">ATC: {drug.atc || '-'}</div>
          </div>
        </div>

        <div className="row mt-3">
          <div className="col-6">
            <ul className="list-unstyled small">
              <li><strong>Form:</strong> {drug.pharmaceuticalForm || '-'}</li>
              <li><strong>Presentation:</strong> {drug.presentationMode || '-'}</li>
              <li><strong>Concentration:</strong> {drug.concentration || '-'}</li>
              <li><strong>Active substance:</strong> {drug.activeSubstance || '-'}</li>
            </ul>
          </div>
          <div className="col-6">
            <ul className="list-unstyled small">
              <li><strong>Qty / package:</strong> {drug.qtyPerPackage ?? '-'}</li>
              <li><strong>Price / package:</strong> {drug.pricePerPackage ? drug.pricePerPackage.toFixed(2) + ' RON' : '-'}</li>
              <li><strong>Valid from:</strong> {formatDate(drug.validFrom)}</li>
              <li><strong>Valid to:</strong> {formatDate(drug.validTo)}</li>
            </ul>
          </div>
        </div>

        <div className="mt-3">
          <div className="small text-muted">Flags:</div>
          <div className="mt-1">
            {drug.isNarcotic > 0 ? <span className="badge bg-danger me-1">Narcotic</span> : ''}
            {drug.isSpecial ? <span className="badge bg-warning text-dark me-1">Special</span> : ''}
            {drug.isBrand ? <span className="badge bg-info text-dark me-1">Brand</span> : ''}
            {drug.hasBioEchiv ? <span className="badge bg-success me-1">Bio equiv</span> : ''}
          </div>
        </div>

        {detailsLoading && (
          <div id="drug-details-loading" className="small text-muted mt-3">
            <span className="spinner-border spinner-border-sm me-2" aria-hidden="true"></span>Loading additional details...
          </div>
        )}
        {detailsError && <div id="drug-details-error" className="small text-muted mt-3">Additional details are unavailable.</div>}
        {details && <DrugExtraDetails details={details} />}
      </div>
    </div>
  );
}

function money(value?: number): string {
  return value === undefined || value === null ? '-' : value.toFixed(2) + ' RON';
}

function DrugExtraDetails({ details }: Readonly<{ details: DrugDetails }>) {
  const { atc, restrictions, pricing, insurance, protocols } = details;
  return (
    <div id="drug-extra-details" className="mt-3 border-top pt-3 small">
      <div className="mb-2">
        <strong>ATC:</strong> {atc ? `${atc.code}${atc.description ? ' - ' + atc.description : ''}` : '-'}
      </div>
      <div className="mb-2">
        <strong>Restrictions:</strong>{' '}
        {restrictions.narcotic ? <span className="badge bg-danger me-1">Narcotic / restricted</span> : <span className="badge bg-secondary me-1">Not narcotic</span>}
        {restrictions.special ? <span className="badge bg-warning text-dark me-1">Special</span> : ''}
        {restrictions.needsApproval ? <span className="badge bg-info text-dark me-1">Needs approval</span> : ''}
        {restrictions.prescriptionMode ? <span className="text-muted">Prescription: {restrictions.prescriptionMode}</span> : ''}
      </div>
      <div className="mb-2">
        <strong>Pricing:</strong> package {money(pricing.pricePerPackage)} • wholesale {money(pricing.wholeSalePricePerPackage)}
        {' '}• max {money(pricing.maxPrice)} • reference {money(pricing.referencePrice)}
      </div>
      <InsuranceHistory insurance={insurance} />
      <div>
        <strong>Therapeutic protocols:</strong>
        {protocols.length === 0 ? <span className="text-muted"> none</span> : (
          <ul className="mb-0 mt-2">
            {protocols.map((p, idx) => (
              <li className="mb-3" key={`${p.codeProtocolTherap}-${idx}`}><ProtocolDetails protocol={p} /></li>
            ))}
          </ul>
        )}
        {protocols.length > 0 && <p className="text-muted mt-2 mb-0">Confirm diagnosis, clinical criteria and source date in the official PDFs. A mapping does not guarantee reimbursement eligibility.</p>}
      </div>
    </div>
  );
}

function ProtocolDetails({ protocol }: Readonly<{ protocol: TherapeuticProtocol }>) {
  const sources = new Map<string, ProtocolSource>();
  for (const source of protocol.detailSources ?? []) {
    const existing = sources.get(source.url);
    if (!existing || source.page < existing.page) sources.set(source.url, source);
  }
  for (const url of sources.keys()) {
    const evidence = protocol.mappings?.flatMap(m => m.evidence).map(e => e.source).filter(s => s.url === url);
    if (evidence?.length) sources.set(url, evidence.reduce((first, next) => next.page < first.page ? next : first));
  }
  return <>
    <div><strong>{protocol.codeProtocolTherap}</strong>{protocol.descProtocolTherap ? ` - ${protocol.descProtocolTherap}` : ''}</div>
    {protocol.mappings?.map(m => <div className="text-muted" key={`${m.activeSubstance}-${m.atc}`}>
      {m.activeSubstance} · {m.atc}{!m.currentlyReimbursed ? ' · No current reimbursement package in the resolution catalog' : ''}
    </div>)}
    {Array.from(sources.values()).map(source => <div key={source.url}>
      {pdfPageUrl(source) ? <a href={pdfPageUrl(source)} target="_blank" rel="noopener noreferrer">
        {source.url.split('/').pop()} — page {source.page}
      </a> : <span className="text-danger">Protocol PDF link unavailable</span>}
    </div>)}
    {protocol.indexSource && <div>
      {pdfPageUrl(protocol.indexSource) ? <a href={pdfPageUrl(protocol.indexSource)} target="_blank" rel="noopener noreferrer">Protocol index — page {protocol.indexSource.page}</a>
        : <span className="text-danger">Protocol index link unavailable</span>}
    </div>}
    {protocol.indexSource && sources.size === 0 && <div className="text-muted">Detailed chapter not located; check the official protocol PDFs.</div>}
  </>;
}

export default DrugView;