import { act, fireEvent, render, screen } from '@testing-library/react';
import ProtocolImportButton from './ProtocolImportButton';
import HealthCatalogService from '@/services/HealthCatalogService';
import { ProtocolImport } from '@/models/Protocol';

const running: ProtocolImport = {
    id: 'job-1', status: 'RUNNING', phase: 'EXTRACTING',
    protocolCount: 0, mappingCount: 0, candidateCount: 0, issueCount: 0,
};
const versions = [{ id: 'v1', version: new Date('2026-12-01') }];

beforeEach(() => {
    jest.useFakeTimers();
    HTMLDialogElement.prototype.showModal = function () { this.open = true; };
    HTMLDialogElement.prototype.close = function () { this.open = false; };
});
afterEach(() => { jest.useRealTimers(); jest.restoreAllMocks(); });

function openAndFill() {
    fireEvent.click(screen.getByRole('button', { name: 'Set drug protocols' }));
    fireEvent.change(screen.getByLabelText('Index PDF URL (required)'), { target: { value: 'https://cnas.ro/index.pdf' } });
    fireEvent.change(screen.getByLabelText('Full protocol PDF URLs (required)'), {
        target: { value: 'See https://cnas.ro/A-C.pdf and https://cnas.ro/D-L.pdf.' },
    });
    fireEvent.change(screen.getByLabelText('Upload secret (required)'), { target: { value: 'secret' } });
}

test('submits URLs and polls the job until the replacement succeeds', async () => {
    const start = jest.spyOn(HealthCatalogService, 'startProtocolImport').mockResolvedValue(running);
    const status = jest.spyOn(HealthCatalogService, 'getProtocolImport').mockResolvedValue({
        ...running, status: 'SUCCEEDED', phase: 'COMPLETE', protocolCount: 441, mappingCount: 519, candidateCount: 68, issueCount: 65,
    });
    const imported = jest.fn();
    render(<ProtocolImportButton versions={versions} onImported={imported} />);
    openAndFill();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Replace protocol data' })); });
    expect(start).toHaveBeenCalledWith({
        catalogVersionId: 'v1', catalogDate: expect.stringMatching(/^\d{4}-\d{2}-\d{2}$/),
        indexUrl: 'https://cnas.ro/index.pdf', detailUrls: ['https://cnas.ro/A-C.pdf', 'https://cnas.ro/D-L.pdf'],
    }, 'secret');
    expect(screen.getByRole('progressbar')).toBeDefined();
    await act(async () => { await jest.advanceTimersByTimeAsync(2000); });
    expect(status).toHaveBeenCalledWith('job-1', 'secret', expect.any(AbortSignal));
    expect(screen.getByRole('status').textContent).toContain('Updated 441 protocols with 519 confirmed mappings');
    expect(imported).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('button', { name: 'Download JSON report' })).toBeDefined();
});

test('keeps a failed status check attached to the same job and permits resuming', async () => {
    const start = jest.spyOn(HealthCatalogService, 'startProtocolImport').mockResolvedValue(running);
    const status = jest.spyOn(HealthCatalogService, 'getProtocolImport')
        .mockRejectedValueOnce(new Error('network unavailable'))
        .mockResolvedValueOnce({ ...running, status: 'FAILED', error: 'PDF cannot be parsed' });
    const imported = jest.fn();
    render(<ProtocolImportButton versions={versions} onImported={imported} />);
    openAndFill();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Replace protocol data' })); });
    await act(async () => { await jest.advanceTimersByTimeAsync(2000); });
    expect(screen.getByRole('alert').textContent).toContain('It may still be running');
    expect((screen.getByRole('button', { name: 'Replace protocol data' }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(screen.getByRole('button', { name: 'Resume monitoring' }));
    await act(async () => { await jest.advanceTimersByTimeAsync(2000); });
    expect(screen.getByRole('alert').textContent).toContain('The last committed protocol dataset remains active');
    expect(start).toHaveBeenCalledTimes(1);
    expect(status).toHaveBeenCalledTimes(2);
    expect(imported).not.toHaveBeenCalled();
});

test('reports submission errors and does not poll or announce a successful update', async () => {
    jest.spyOn(HealthCatalogService, 'startProtocolImport').mockRejectedValue(new Error('Missing or invalid upload secret'));
    const status = jest.spyOn(HealthCatalogService, 'getProtocolImport');
    const imported = jest.fn();
    render(<ProtocolImportButton versions={versions} onImported={imported} />);
    openAndFill();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Replace protocol data' })); });
    expect(screen.getByRole('alert').textContent).toContain('Missing or invalid upload secret');
    expect(status).not.toHaveBeenCalled();
    expect(imported).not.toHaveBeenCalled();
});

test('marks missing PDF links invalid without submitting and clears the error on editing', () => {
    const start = jest.spyOn(HealthCatalogService, 'startProtocolImport');
    render(<ProtocolImportButton versions={versions} onImported={jest.fn()} />);
    openAndFill();
    const links = screen.getByLabelText('Full protocol PDF URLs (required)');
    fireEvent.change(links, { target: { value: 'No PDF links here' } });
    fireEvent.click(screen.getByRole('button', { name: 'Replace protocol data' }));
    expect(links.getAttribute('aria-invalid')).toBe('true');
    expect(screen.getByRole('alert').textContent).toContain('Provide between one and eight');
    expect(start).not.toHaveBeenCalled();
    fireEvent.change(links, { target: { value: 'https://cnas.ro/details.pdf' } });
    expect(links.getAttribute('aria-invalid')).toBeNull();
    expect(screen.queryByRole('alert')).toBeNull();
});
