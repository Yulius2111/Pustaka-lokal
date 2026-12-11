import type { Entry } from './parse';

// Penyimpanan lokal tab Offline: daftar file hasil scan, cover (Cinemeta), progres tonton.
const FILES_KEY = 'v3OfflineFiles';
const META_KEY = 'v3OfflineMeta';
const PROG_KEY = 'v3OfflineProg';
const PROG_EVENT = 'v3offlineprog';

const read = <T>(key: string, fallback: T): T => {
    try {
        const raw = localStorage.getItem(key);
        return raw ? JSON.parse(raw) as T : fallback;
    } catch (_) {
        return fallback;
    }
};

const write = (key: string, value: unknown) => {
    try { localStorage.setItem(key, JSON.stringify(value)); } catch (_) { return; }
};

export const loadCachedFiles = () => read<any[]>(FILES_KEY, []);
export const saveCachedFiles = (files: any[]) => write(FILES_KEY, files);

export type Meta = { id: string, name: string, poster: string | null, year: string | null, at: number } | { id: null, at: number };

const RETRY_MS = 3 * 24 * 3600 * 1000;
let metas = read<Record<string, Meta>>(META_KEY, {});

export const cachedMeta = (key: string): Meta | undefined => metas[key];

const same = (a: string, b: string) => a.toLowerCase().replace(/[^a-z0-9]+/g, '') === b.toLowerCase().replace(/[^a-z0-9]+/g, '');

// Cari di semua add-on terpasang yang punya katalog pencarian, Cinemeta sebagai cadangan.
const searchAddons = async (addons: any[], type: string, title: string, loose = false): Promise<any> => {
    const sources: string[] = [];
    for (const addon of addons) {
        const cat = addon?.manifest?.catalogs?.find((c: any) => c.type === type && (c.extra?.some((e: any) => e.name === 'search') || c.extraSupported?.includes('search')));
        if (cat) sources.push(`${addon.transportUrl.replace(/\/manifest\.json$/, '')}/catalog/${type}/${cat.id}`);
    }
    sources.push(`https://v3-cinemeta.strem.io/catalog/${type}/top`);
    let failed = 0;
    for (const source of sources) {
        try {
            const list = (await fetch(`${source}/search=${encodeURIComponent(title)}.json`).then((r) => r.json())).metas || [];
            const hits = list.filter((m: any) => loose || same(String(m.name || ''), title));
            if (hits.length) return hits;
        } catch (_) { failed++; }
    }
    if (failed === sources.length) throw new Error('offline');
    return [];
};

export const lookupMeta = async (entry: Entry, addons: any[] = []): Promise<Meta> => {
    const known = metas[entry.key];
    if (known && (known.id !== null || Date.now() - known.at < RETRY_MS)) return known;
    let result: Meta = { id: null, at: Date.now() };
    try {
        const type = entry.kind === 'series' ? 'series' : 'movie';
        const list = await searchAddons(addons, type, entry.title);
        const byYear = entry.year ? list.find((m: any) => String(m.releaseInfo || m.year || '').startsWith(entry.year as string)) : null;
        const hit = byYear || list[0];
        if (hit) {
            result = { id: hit.id, name: hit.name, poster: hit.poster || null, year: String(hit.releaseInfo || hit.year || '') || null, at: Date.now() };
        }
    } catch (_) {
        return { id: null, at: 0 };
    }
    metas = { ...metas, [entry.key]: result };
    write(META_KEY, metas);
    return result;
};

export type Progress = { pos?: number, dur?: number, at?: number };

export const readProgress = (): Record<string, Progress> => read<Record<string, Progress>>(PROG_KEY, {});

export const setProgress = (path: string, patch: Progress) => {
    const all = readProgress();
    all[path] = { ...all[path], ...patch };
    write(PROG_KEY, all);
    window.dispatchEvent(new Event(PROG_EVENT));
};

export const PROGRESS_EVENT = PROG_EVENT;

export const progressRatio = (p?: Progress): number => (p && p.dur && p.dur > 0 && p.pos ? Math.min(1, Math.max(0, p.pos / p.dur)) : 0);

// Putar file lokal lewat player yang sudah ada (NativeBridge.play dengan URL loopback).
export const playFile = (file: { path: string, name: string }, title: string): boolean => {
    const native = (window as any).StremioNative;
    if (!native) return false;
    const prog = readProgress()[file.path];
    const resume = prog && prog.dur && prog.pos && prog.pos > 15000 && prog.pos < prog.dur - 60000 ? prog.pos : 0;
    const previous = (window as any).__stremioNative;
    const mine: any = {
        event: (e: any) => {
            try {
                if (e && (e.type === 'time' || e.type === 'closed')) setProgress(file.path, { pos: e.time, dur: e.duration, at: Date.now() });
            } catch (_) { /* abaikan */ }
            if (e && (e.type === 'closed' || e.type === 'error') && (window as any).__stremioNative === mine) {
                (window as any).__stremioNative = previous;
            }
            try { previous?.event?.(e); } catch (_) { /* abaikan */ }
        },
    };
    (window as any).__stremioNative = mine;
    setProgress(file.path, { at: Date.now() });
    native.play(JSON.stringify({
        url: `${window.location.origin}/localfile?p=${encodeURIComponent(file.path)}`,
        title,
        startMs: resume,
    }));
    return true;
};

// Perbaiki judul manual: cari bebas lalu simpan pilihan pengguna.
export const findTitles = (addons: any[], kind: string, query: string): Promise<any[]> => searchAddons(addons, kind, query, true);

export const chooseMeta = (key: string, hit: any): Meta => {
    const result: Meta = { id: hit.id, name: hit.name, poster: hit.poster || null, year: String(hit.releaseInfo || hit.year || '') || null, at: Date.now() };
    metas = { ...metas, [key]: result };
    write(META_KEY, metas);
    return result;
};
