import { Version } from "@/models/Version";
import { environment } from "@/environment/environment";
import { FormEvent, useEffect, useRef, useState } from "react";

interface ImportButtonProps {
    buttonText?: string;
    titleText?: string;
    defaultUploadSecret?: string;
    fileChangeCallback?: (file: File, uploadSecret: string) => Promise<Version>;
    urlUploadCallback?: (url: string, uploadSecret: string) => Promise<Version>;
}

function formatSize(bytes: number): string {
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function ImportButton({ buttonText = '+', fileChangeCallback = () => Promise.resolve({ version: new Date(), id: '1' }), urlUploadCallback, titleText = 'Import file', defaultUploadSecret = environment.defaultUploadSecret }: Readonly<ImportButtonProps>) {

    const dialog = useRef<HTMLDialogElement>(null);
    const [loading, setLoading] = useState(false);
    const [uploadCompleted, setUploadCompleted] = useState(false);
    const [selectedFile, setSelectedFile] = useState<File | undefined>(undefined);
    const [uploadSecret, setUploadSecret] = useState(defaultUploadSecret);
    const [uploadError, setUploadError] = useState<string | undefined>(undefined);
    const [source, setSource] = useState('file');
    const [catalogUrl, setCatalogUrl] = useState('');

    useEffect(() => {
        if (!uploadCompleted) return;
        // Wait for React to re-enable the dismiss button before closing the modal.
        document.getElementById('dismiss-modal')?.click();
        setUploadCompleted(false);
    }, [uploadCompleted]);

    function onFileChange(event: FormEvent<HTMLInputElement>): void {
        const input: HTMLInputElement = event.target as HTMLInputElement;
        const files: FileList | null = input.files;

        if (files && files.length > 0) {
            const file = files[0];
            setSelectedFile(file);
            setUploadError(undefined);
        }
    }

    function onSecretChange(event: FormEvent<HTMLInputElement>): void {
        setUploadSecret((event.target as HTMLInputElement).value);
        setUploadError(undefined);
    }

    async function handleUpload(): Promise<void> {
        if (!uploadSecret || (source === 'file' ? !selectedFile : !catalogUrl.trim())) return;
        if (source === 'url') {
            const input = document.getElementById('catalog-url') as HTMLInputElement | null;
            if (!input?.reportValidity()) return;
        }
        setUploadError(undefined);
        setLoading(true);
        try {
            if (source === 'url') {
                if (!urlUploadCallback) throw new Error('URL imports are unavailable');
                await urlUploadCallback(catalogUrl.trim(), uploadSecret);
            } else if (selectedFile) {
                await fileChangeCallback(selectedFile, uploadSecret);
            }
        } catch (e) {
            // keep the dialog and the selected file so the upload can be retried (e.g. with the right secret)
            setUploadError(e instanceof Error ? e.message : String(e));
            return;
        } finally {
            setLoading(false);
        }
        setSelectedFile(undefined);
        setCatalogUrl('');
        // reset file input value so same file can be selected again
        const input = document.getElementById('file-upload') as HTMLInputElement | null;
        if (input) input.value = '';
        setUploadCompleted(true);
    }

    return (
        <>
            <button id="import-button" type="button" className="btn btn-success import-button" onClick={() => dialog.current?.showModal()}>
                <span className="me-2" aria-hidden="true">&#8682;</span>{buttonText}
            </button>

            <dialog ref={dialog} className="import-dialog shadow" id="importFileModal" aria-labelledby="importFileModalLabel"
                onCancel={event => { if (loading) event.preventDefault(); }}>
                <form onSubmit={event => { event.preventDefault(); void handleUpload(); }}>
                        <div className="modal-header">
                            <div>
                                <h5 className="modal-title" id="importFileModalLabel">{titleText}</h5>
                                <div className="small text-muted">Add a monthly catalog (XML or ZIP) as a new version.</div>
                            </div>
                            <button type="button" className="btn-close" aria-label="Close catalog import" onClick={() => dialog.current?.close()} disabled={loading}></button>
                        </div>
                        <div className="modal-body">
                            {urlUploadCallback && (
                                <div className="mb-3">
                                    <label htmlFor="upload-source" className="form-label">Import from</label>
                                    <select id="upload-source" className="form-select" value={source} disabled={loading}
                                        onChange={event => { setSource(event.target.value); setUploadError(undefined); }}>
                                        <option value="file">File</option>
                                        <option value="url">URL</option>
                                    </select>
                                </div>
                            )}
                            {source === 'file' ? (
                            <div className="mb-3">
                                <label htmlFor="file-upload" className="form-label">{titleText}</label>
                                <div className="import-dropzone">
                                    <input className="form-control" type="file" id="file-upload" accept=".zip,.xml" onChange={onFileChange} disabled={loading} />
                                </div>
                                {selectedFile ? (
                                    <div className="small text-muted mt-2">Selected file: <strong>{selectedFile.name}</strong> ({formatSize(selectedFile.size)})</div>
                                ) : (
                                    <div className="small text-muted mt-2">No file selected</div>
                                )}
                            </div>
                            ) : (
                                <div className="mb-3">
                                    <label htmlFor="catalog-url" className="form-label">Catalog URL</label>
                                    <div id="catalog-url-help" className="form-text mb-2">
                                        HTTPS link to XML or ZIP on a server-approved host.
                                    </div>
                                    <input id="catalog-url" className="form-control" type="url" pattern="https://.*" required
                                        aria-describedby="catalog-url-help" value={catalogUrl} disabled={loading}
                                        onChange={event => { setCatalogUrl(event.target.value); setUploadError(undefined); }} />
                                </div>
                            )}
                            <div className="mb-3">
                                <label htmlFor="upload-secret" className="form-label">Upload secret</label>
                                <input className="form-control" type="password" id="upload-secret" autoComplete="off" spellCheck={false}
                                    value={uploadSecret} onChange={onSecretChange} disabled={loading} required
                                    aria-describedby="upload-secret-help" />
                                <div id="upload-secret-help" className="form-text">Required by the server to accept uploads.</div>
                            </div>
                            {loading && (
                                <div role="status" className="mb-3">
                                    <div className="progress mb-2" role="progressbar" aria-label="Import in progress">
                                        <div className="progress-bar progress-bar-striped progress-bar-animated w-100"></div>
                                    </div>
                                    <div className="small text-muted">
                                        Large catalogs can take several minutes. Processing runs in the background;
                                        this dialog checks for completion automatically. Keep it open to see the result.
                                    </div>
                                </div>
                            )}
                            {uploadError && (
                                <div id="upload-error" className="alert alert-danger mb-0" role="alert">
                                    Upload failed: {uploadError}
                                </div>
                            )}
                        </div>
                        <div className="modal-footer">
                            <button id="dismiss-modal" type="button" className="btn btn-secondary" onClick={() => dialog.current?.close()} disabled={loading}>Close</button>
                            <button id="upload-button" type="submit" className="btn btn-primary" disabled={(source === 'file' ? !selectedFile : !catalogUrl.trim()) || !uploadSecret || loading}>
                                {loading ? (
                                    <>
                                        <span id="loading" className="spinner-border spinner-border-sm me-2" aria-hidden="true"></span>{' '}
                                        {source === 'url' ? 'Downloading and importing...' : 'Uploading...'}
                                    </>
                                ) : 'Upload'}
                            </button>
                        </div>
                    </form>
                </dialog>
        </>
    );
}

export default ImportButton;