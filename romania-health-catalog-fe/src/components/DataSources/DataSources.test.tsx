import { render, screen } from '@testing-library/react';
import DataSources from './DataSources';
import HealthCatalogService from '@/services/HealthCatalogService';

afterEach(() => jest.restoreAllMocks());

test('shows source pages and installed PDF attribution', async () => {
    jest.spyOn(HealthCatalogService, 'getProtocolSources').mockResolvedValue({
        installed: true, updatedAt: '2026-12-07T12:00:00Z', catalogDate: '2026-12-01',
        indexUrl: 'https://cnas.ro/index.pdf', detailUrls: ['https://cnas.ro/D-L.pdf'],
        protocolCount: 441, mappingCount: 519, issueCount: 65,
    });
    render(<DataSources revision={0} />);
    const link = await screen.findByRole('link', { name: 'Installed protocol index PDF' });
    expect(link.getAttribute('href')).toBe('https://cnas.ro/index.pdf');
    expect(screen.getByRole('link', { name: 'D-L.pdf' }).getAttribute('href')).toBe('https://cnas.ro/D-L.pdf');
    expect(screen.getByRole('link', { name: 'Health catalog nomenclatures (CASMB / SIUI)' })).toBeDefined();
});

test('surfaces metadata fetch errors', async () => {
    jest.spyOn(HealthCatalogService, 'getProtocolSources').mockRejectedValue(new Error('offline'));
    render(<DataSources revision={0} />);
    expect((await screen.findByRole('alert')).textContent).toContain('Could not load protocol sources: offline');
});
