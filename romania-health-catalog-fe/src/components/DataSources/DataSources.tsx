import { useEffect, useState } from 'react';
import { ProtocolDataset } from '@/models/Protocol';
import HealthCatalogService from '@/services/HealthCatalogService';

function DataSources({ revision }: Readonly<{ revision: number }>) {
    const [dataset, setDataset] = useState<ProtocolDataset>();
    const [error, setError] = useState<string>();
    useEffect(() => {
        let cancelled = false;
        setError(undefined);
        setDataset(undefined);
        HealthCatalogService.getProtocolSources()
            .then(data => { if (!cancelled) setDataset(data); })
            .catch(e => { if (!cancelled) setError(`Could not load protocol sources: ${e instanceof Error ? e.message : String(e)}`); });
        return () => { cancelled = true; };
    }, [revision]);
    return <footer className="container mb-4 small data-sources">
        <h2 className="h6">Official data sources</h2>
        <p>
            <a href="https://www.casmb.ro/casmb_nomenclatoare_siui.php" target="_blank" rel="noopener noreferrer">Health catalog nomenclatures (CASMB / SIUI)</a>
            {' \u00b7 '}<a href="https://cnas.ro/protocoale-terapeutice/" target="_blank" rel="noopener noreferrer">Therapeutic protocols (CNAS)</a>
        </p>
        {error && <p role="alert">{error}</p>}
        {dataset && (dataset.installed ? <>
            <p>Global protocols updated {dataset.updatedAt ? new Date(dataset.updatedAt).toLocaleString() : ''};
                {' '}resolution catalog date: {dataset.catalogDate}. This dataset applies across catalog versions.</p>
            <ul>
                <li><a href={dataset.indexUrl} target="_blank" rel="noopener noreferrer">Installed protocol index PDF</a></li>
                {dataset.detailUrls.map(url => <li key={url}><a href={url} target="_blank" rel="noopener noreferrer">{url.split('/').pop()}</a></li>)}
            </ul>
        </> : <p>No global PDF protocol dataset has been installed yet.</p>)}
        <p>Protocol links are provided to verify clinical criteria in the official PDFs. Extracted mappings are not prescribing advice and do not guarantee reimbursement eligibility.</p>
    </footer>;
}

export default DataSources;
