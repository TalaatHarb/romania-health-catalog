import { FormEvent, useEffect, useRef, useState } from 'react';
import { Version } from '@/models/Version';
import { parseProtocolUrls, ProtocolImport } from '@/models/Protocol';
import HealthCatalogService from '@/services/HealthCatalogService';

interface Props {
    versions?: Version[];
    onImported: () => void;
}

function today(): string {
    const date = new Date();
    return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}

function ProtocolImportButton({ versions, onImported }: Readonly<Props>) {
    const dialog = useRef<HTMLDialogElement>(null);
    const errorSummary = useRef<HTMLDivElement>(null);
    const callback = useRef(onImported);
    const [versionId, setVersionId] = useState('');
    const [date, setDate] = useState(today);
    const [indexUrl, setIndexUrl] = useState('');
    const [details, setDetails] = useState('');
    const [secret, setSecret] = useState('');
    const [pollSecret, setPollSecret] = useState('');
    const [job, setJob] = useState<ProtocolImport>();
    const [submitting, setSubmitting] = useState(false);
    const [error, setError] = useState<string>();
    const [pollError, setPollError] = useState(false);
    const [linksInvalid, setLinksInvalid] = useState(false);
    const id = job?.id;
    const status = job?.status;
    const running = status === 'RUNNING';
    const selectedVersion = versionId || versions?.[0]?.id || '';

    useEffect(() => { callback.current = onImported; }, [onImported]);
    useEffect(() => { if (error && dialog.current?.open) errorSummary.current?.focus(); }, [error]);

    useEffect(() => {
        if (!id || status !== 'RUNNING' || !pollSecret || pollError) return;
        const importId = id;
        const controller = new AbortController();
        let cancelled = false;
        let timer: ReturnType<typeof setTimeout>;
        async function poll() {
            try {
                const next = await HealthCatalogService.getProtocolImport(importId, pollSecret, controller.signal);
                if (cancelled) return;
                setJob(next);
                if (next.status === 'RUNNING') timer = setTimeout(poll, 2000);
                else if (next.status === 'SUCCEEDED') callback.current();
            } catch (e) {
                if (!cancelled) {
                    setPollError(true);
                    setError(`Could not check import ${id}: ${e instanceof Error ? e.message : String(e)}. It may still be running. Resume monitoring instead of submitting again.`);
                }
            }
        }
        timer = setTimeout(poll, 2000);
        return () => { cancelled = true; clearTimeout(timer); controller.abort(); };
    }, [id, status, pollSecret, pollError]);

    async function submit(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();
        if (running || submitting) return;
        const urls = parseProtocolUrls(details);
        if (urls.length === 0 || urls.length > 8) {
            setLinksInvalid(true);
            setError('Provide between one and eight full protocol PDF links.');
            return;
        }
        setSubmitting(true);
        setLinksInvalid(false);
        setError(undefined);
        setPollError(false);
        try {
            const accepted = await HealthCatalogService.startProtocolImport({
                catalogVersionId: selectedVersion, catalogDate: date, indexUrl: indexUrl.trim(), detailUrls: urls,
            }, secret);
            setJob(accepted);
            setPollSecret(secret);
            if (accepted.status === 'SUCCEEDED') callback.current();
        } catch (e) {
            setError(e instanceof Error ? e.message : String(e));
        } finally {
            setSubmitting(false);
        }
    }

    async function download() {
        if (!job) return;
        setError(undefined);
        try {
            const result = await HealthCatalogService.getProtocolImportResult(job.id, secret);
            const url = URL.createObjectURL(new Blob([JSON.stringify(result, null, 2)], { type: 'application/json' }));
            const link = document.createElement('a');
            link.href = url;
            link.download = `protocol-${job.id}.json`;
            link.hidden = true;
            document.body.appendChild(link);
            link.click();
            link.remove();
            setTimeout(() => URL.revokeObjectURL(url), 0);
        } catch (e) {
            setError(e instanceof Error ? e.message : String(e));
        }
    }

    return <>
        <button type="button" className="btn btn-outline-light protocol-import-trigger" onClick={() => dialog.current?.showModal()}>
            Set drug protocols{running ? ' (update running)' : ''}
        </button>
        <dialog ref={dialog} className="protocol-dialog shadow" aria-labelledby="protocol-import-title"
            onClose={() => { if (!running) { setSecret(''); setPollSecret(''); } }}>
            <form onSubmit={submit}>
                <div className="modal-header">
                    <h2 id="protocol-import-title" className="h5 mb-0">Set drug protocols</h2>
                    <button type="button" className="btn-close" aria-label="Close protocol import" onClick={() => dialog.current?.close()} />
                </div>
                <div className="modal-body">
                    <p>Download and process the index and all detailed PDFs from the <a href="https://cnas.ro/protocoale-terapeutice/" target="_blank" rel="noopener noreferrer">CNAS protocols page</a>.</p>
                    <p className="alert alert-warning small">A successful update replaces all previous global protocol mappings for every drug catalog version. Only confirmed mappings are installed; unresolved candidates stay in the JSON report.</p>
                    {!versions?.length && <p className="text-danger">Import a health catalog first to resolve active substances and ATCs.</p>}
                    <label className="form-label" htmlFor="protocol-catalog">Resolution catalog (required)</label>
                    <select id="protocol-catalog" name="catalogVersionId" className="form-select mb-3" required value={selectedVersion}
                        disabled={submitting || running} onChange={e => setVersionId(e.target.value)}>
                        {!versions?.length && <option value="">No catalog available</option>}
                        {versions?.map(v => <option key={v.id} value={v.id}>{v.version.toLocaleDateString()}</option>)}
                    </select>
                    <label className="form-label" htmlFor="protocol-date">Catalog effective date (required)</label>
                    <div id="protocol-date-help" className="form-text mb-2">Date used to check reimbursement package validity, not the date of clinical protocol coverage.</div>
                    <input id="protocol-date" name="catalogDate" type="date" className="form-control mb-3" required
                        aria-describedby="protocol-date-help" value={date} disabled={submitting || running} onChange={e => setDate(e.target.value)} />
                    <label className="form-label" htmlFor="protocol-index-url">Index PDF URL (required)</label>
                    <input id="protocol-index-url" name="indexUrl" type="url" pattern="[Hh][Tt][Tt][Pp][Ss]://.*" maxLength={2048}
                        className="form-control mb-3" required value={indexUrl} disabled={submitting || running}
                        autoCapitalize="none" spellCheck={false} onChange={e => setIndexUrl(e.target.value)} />
                    <label className="form-label" htmlFor="protocol-detail-urls">Full protocol PDF URLs (required)</label>
                    <div id="protocol-links-help" className="form-text mb-2">Include all volumes. One HTTPS link per line, or paste a paragraph containing the links. Maximum eight files, 100 MiB each; hosts must be server-approved. URLs are published as attribution links: use public URLs without private tokens.</div>
                    <textarea id="protocol-detail-urls" name="detailUrls" className="form-control mb-3" rows={4} required
                        aria-invalid={linksInvalid || undefined}
                        aria-describedby={`protocol-links-help${linksInvalid ? ' protocol-import-error' : ''}`}
                        value={details} disabled={submitting || running}
                        autoCapitalize="none" spellCheck={false} onChange={e => { setDetails(e.target.value); setLinksInvalid(false); setError(undefined); }} />
                    <label className="form-label" htmlFor="protocol-secret">Upload secret (required)</label>
                    <input id="protocol-secret" name="uploadSecret" type="password" className="form-control mb-3" required
                        autoComplete="current-password" value={secret} disabled={submitting || (running && !pollError)}
                        onChange={e => setSecret(e.target.value)} />
                    {job && <div className="small mb-3">
                        <div>Import ID: <code>{job.id}</code></div>
                        {running && <>
                            <progress className="w-100" aria-label="Protocol update in progress" />
                            <div>{job.phase}. Processing runs in the background. You can close this dialog and reopen it to check progress.</div>
                        </>}
                        {status === 'SUCCEEDED' && <div role="status" className="alert alert-success mt-2 mb-0">
                            Updated {job.protocolCount} protocols with {job.mappingCount} confirmed mappings.
                            {' '}{job.candidateCount} candidates and {job.issueCount} issues remain for review in the JSON report.
                        </div>}
                        {status === 'FAILED' && <div role="alert" className="alert alert-danger mt-2 mb-0">
                            Update failed: {job.error}. The last committed protocol dataset remains active.
                        </div>}
                    </div>}
                    {error && <div id="protocol-import-error" ref={errorSummary} tabIndex={-1} className="alert alert-danger mb-0" role="alert">{error}</div>}
                </div>
                <div className="modal-footer">
                    <button type="button" className="btn btn-secondary" onClick={() => dialog.current?.close()}>Close</button>
                    {pollError && running && <button type="button" className="btn btn-primary" disabled={!secret}
                        onClick={() => { setError(undefined); setPollSecret(secret); setPollError(false); }}>Resume monitoring</button>}
                    {status === 'SUCCEEDED' && <button type="button" className="btn btn-outline-primary" disabled={!secret} onClick={download}>Download JSON report</button>}
                    <button type="submit" className="btn btn-primary" disabled={submitting || running || !versions?.length}>
                        {submitting ? 'Starting update...' : 'Replace protocol data'}
                    </button>
                </div>
            </form>
        </dialog>
    </>;
}

export default ProtocolImportButton;
