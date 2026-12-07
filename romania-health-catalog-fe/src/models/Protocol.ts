export interface ProtocolSource {
    url: string;
    page: number;
}

export interface ProtocolMapping {
    activeSubstance: string;
    atc: string;
    currentlyReimbursed: boolean;
    evidence: { kind: string; source: ProtocolSource; text: string }[];
}

export interface TherapeuticProtocol {
    codeProtocolTherap?: string;
    descProtocolTherap?: string;
    copaymentListType?: string;
    mfPrescription?: string;
    indexSource?: ProtocolSource;
    detailSources?: ProtocolSource[];
    mappings?: ProtocolMapping[];
}

export interface ProtocolImportRequest {
    catalogVersionId: string;
    catalogDate: string;
    indexUrl: string;
    detailUrls: string[];
}

export interface ProtocolImport {
    id: string;
    status: 'RUNNING' | 'SUCCEEDED' | 'FAILED';
    phase: string;
    error?: string;
    protocolCount: number;
    mappingCount: number;
    candidateCount: number;
    issueCount: number;
}

export interface ProtocolDataset {
    installed: boolean;
    updatedAt?: string;
    catalogVersionId?: string;
    catalogDate?: string;
    indexUrl?: string;
    detailUrls: string[];
    protocolCount: number;
    mappingCount: number;
    issueCount: number;
}

export interface ProtocolExtraction {
    catalogDate: string;
    protocols: {
        code: string;
        description: string;
        list: string;
        mfPrescription: string;
        indexSource: ProtocolSource;
        detailSources: ProtocolSource[];
        mappings: ProtocolMapping[];
        candidates: ProtocolMapping[];
        atcCode: string;
    }[];
    issues: { protocolCode: string; message: string }[];
}

export function parseProtocolUrls(text: string): string[] {
    return (text.match(/https?:\/\/[^\s<>"']+/gi) ?? []).map(url => url.replace(/[),.;]+$/, ''));
}

export function pdfPageUrl(source: ProtocolSource): string | undefined {
    try {
        const url = new URL(source.url);
        if (url.protocol !== 'https:' || !Number.isInteger(source.page) || source.page < 1) return undefined;
        url.hash = `page=${source.page}`;
        return url.href;
    } catch {
        return undefined;
    }
}
