import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { groupFiles } from './parse';
import type { Entry, ParsedFile } from './parse';
import {
    PROGRESS_EVENT, cachedMeta, chooseMeta, findTitles, loadCachedFiles, lookupMeta, playFile, progressRatio, readProgress, saveCachedFiles,
} from './store';
import type { Meta, Progress } from './store';
import styles from './Offline.less';
import { useProfile } from 'stremio/common';

// EKSPERIMEN: tab Offline. Memindai semua video di HP lalu menampilkannya seperti library Stremio.
const MIN_MB = 1;
const TABS = [['movie', 'Movie'], ['series', 'Series'], ['undefined', 'Undefined']];
const SORTS = ['Terbaru', 'Nama', 'Durasi', 'Ukuran'];
const native = () => (window as any).StremioNative;
const gb = (bytes: number) => (bytes >= 1e9 ? `${(bytes / 1e9).toFixed(2)} GB` : `${Math.round(bytes / 1e6)} MB`);
const pad = (n: number | null) => String(n ?? 0).padStart(2, '0');

const usePositions = () => {
    const [progress, setProgress] = useState<Record<string, Progress>>(readProgress);
    useEffect(() => {
        const update = () => setProgress(readProgress());
        window.addEventListener(PROGRESS_EVENT, update);
        return () => window.removeEventListener(PROGRESS_EVENT, update);
    }, []);
    return progress;
};

const Bar = ({ ratio }: { ratio: number }) => (
    ratio > 0 ? <div className={styles['progress']}><div className={styles['fill']} style={{ width: `${Math.round(ratio * 100)}%` }} /></div> : null
);

const FileRow = ({ file, title, label, progress }: { file: ParsedFile, title: string, label: string, progress: Progress | undefined }) => (
    <button className={styles['file']} onClick={() => playFile(file, title)}>
        <div className={styles['play']}>▶</div>
        <div>
            <div className={styles['file-name']}>{label}</div>
            <div className={styles['file-dir']}>{file.dir}</div>
            <div className={styles['file-meta']}>{gb(file.size)}{progress?.at ? ' • pernah diputar' : ''}</div>
        </div>
        <Bar ratio={progressRatio(progress)} />
    </button>
);

const FixTitle = ({ entry, addons, onPick }: { entry: Entry, addons: any[], onPick: (meta: Meta) => void }) => {
    const [query, setQuery] = useState(entry.title);
    const [hits, setHits] = useState<any[]>([]);
    const [note, setNote] = useState('');
    const search = () => {
        setNote('Mencari…');
        findTitles(addons, entry.kind, query)
            .then((list) => { setHits(list.slice(0, 12)); setNote(list.length ? '' : 'Tidak ketemu'); })
            .catch(() => setNote('Gagal, cek internet'));
    };
    return (
        <div className={styles['fix']}>
            <div className={styles['search']}>
                <input value={query} onChange={(e) => setQuery(e.target.value)} />
                <button onClick={search}>Perbaiki judul</button>
            </div>
            {note}
            <div className={styles['hits']}>
                {hits.map((hit) => (
                    <button key={hit.id} onClick={() => { onPick(chooseMeta(entry.key, hit)); setHits([]); }}>
                        <img src={hit.poster} alt={''} />
                        <span>{hit.name}</span>
                    </button>
                ))}
            </div>
        </div>
    );
};

const Detail = ({ entry, meta, progress, onClose, addons, onPick }: { addons: any[], onPick: (meta: Meta) => void, entry: Entry, meta: Meta | undefined, progress: Record<string, Progress>, onClose: () => void }) => {
    const name = meta && meta.id ? meta.name : entry.title;
    const poster = meta && meta.id ? meta.poster : null;
    const seasons = useMemo(() => Array.from(new Set(entry.files.map((f) => f.season ?? 0))).sort((a, b) => a - b), [entry]);
    const lastSeason = useMemo(() => {
        const watched = entry.files.filter((f) => progress[f.path]?.at).sort((a, b) => (progress[b.path]?.at ?? 0) - (progress[a.path]?.at ?? 0))[0];
        return watched?.season ?? seasons[0];
    }, [entry, progress, seasons]);
    const [season, setSeason] = useState<number>(lastSeason ?? 0);
    const files = entry.kind === 'series' ? entry.files.filter((f) => (f.season ?? 0) === season) : entry.files;

    return (
        <div className={styles['detail']}>
            <button className={styles['back']} onClick={onClose}>← Kembali</button>
            {meta?.id?.startsWith('tt') ? <img className={styles['backdrop']} src={`https://images.metahub.space/background/medium/${meta.id}/img`} alt={''} /> : null}
            <div className={styles['head']}>
                {poster ? <img className={styles['cover']} src={poster} alt={''} /> : null}
                <div>
                    <div className={styles['title']}>{name}</div>
                    <div className={styles['meta']}>
                        {[entry.year ?? (meta && meta.id ? meta.year : null), entry.kind === 'series' ? `${entry.files.length} episode` : null].filter(Boolean).join(' • ')}
                    </div>
                </div>
            </div>
            {
                entry.kind === 'series' ?
                    <div className={styles['seasons']}>
                        {seasons.map((n) => (
                            <button key={n} className={`${styles['chip']} ${n === season ? styles['on'] : ''}`} onClick={() => setSeason(n)}>
                                {n === 0 ? 'Lainnya' : `Season ${n}`}
                            </button>
                        ))}
                    </div>
                    :
                    null
            }
            <button className={styles['watch']} onClick={() => {
                const file = [...files].sort((a, b) => (progress[b.path]?.at ?? 0) - (progress[a.path]?.at ?? 0))[0];
                if (file) playFile(file, name);
            }}>▶ Putar</button>
            <FixTitle key={entry.key} entry={entry} addons={addons} onPick={onPick} />
            {files.map((file) => (
                <FileRow
                    key={file.path}
                    file={file}
                    title={entry.kind === 'series' ? `${name} S${pad(file.season)}E${pad(file.episode)}` : name}
                    label={entry.kind === 'series' ? `E${pad(file.episode)} · ${file.name}` : file.name}
                    progress={progress[file.path]}
                />
            ))}
        </div>
    );
};

const OfflineView = () => {
    const [files, setFiles] = useState<any[]>(loadCachedFiles);
    const [access, setAccess] = useState<boolean>(() => { try { return !!native()?.offlineAccess(); } catch (_) { return false; } });
    const [scanning, setScanning] = useState(false);
    const [error, setError] = useState('');
    const [metas, setMetas] = useState<Record<string, Meta | undefined>>({});
    const [openKey, setOpenKey] = useState<string | null>(null);
    const progress = usePositions();
    const profile: any = useProfile();
    const [tab, setTab] = useState('movie');
    const [sort, setSort] = useState(0);

    const scan = useCallback(() => {
        if (!native()?.offlineScan) return;
        setScanning(true);
        setError('');
        try { native().offlineScan(MIN_MB); } catch (e: any) { setScanning(false); setError(String(e?.message || e)); }
    }, []);

    useEffect(() => {
        const onScan = ({ detail }: any) => {
            setScanning(false);
            if (detail?.error) setError(detail.error);
            if (Array.isArray(detail?.files)) {
                setFiles(detail.files);
                saveCachedFiles(detail.files);
            }
        };
        window.addEventListener('offlinescan', onScan);
        return () => window.removeEventListener('offlinescan', onScan);
    }, []);

    useEffect(() => {
        if (access) scan();
    }, [access, scan]);

    useEffect(() => {
        // Setelah pengguna memberi izin di layar Pengaturan dan kembali ke app.
        const recheck = () => {
            try { setAccess(!!native()?.offlineAccess()); } catch (_) { setAccess(false); }
        };
        window.addEventListener('focus', recheck);
        document.addEventListener('visibilitychange', recheck);
        return () => {
            window.removeEventListener('focus', recheck);
            document.removeEventListener('visibilitychange', recheck);
        };
    }, []);

    const entries = useMemo(() => {
        const list = groupFiles(files);
        const last = (entry: Entry) => Math.max(0, ...entry.files.map((f) => progress[f.path]?.at ?? 0));
        return list.sort((a, b) => (last(b) - last(a)) || a.title.localeCompare(b.title));
    }, [files, progress]);

    useEffect(() => {
        let cancelled = false;
        const queue = entries.filter((entry) => !metas[entry.key]);
        const next = async () => {
            while (!cancelled) {
                const entry = queue.shift();
                if (!entry) return;
                const known = cachedMeta(entry.key);
                const meta = known && (known.id !== null || Date.now() - known.at < 3 * 24 * 3600 * 1000) ? known : await lookupMeta(entry, profile?.addons || []);
                if (!cancelled) setMetas((current) => ({ ...current, [entry.key]: meta }));
            }
        };
        const workers = [next(), next(), next()];
        return () => { cancelled = true; void workers; };
    }, [entries, profile?.addons]);

    const tabOf = (entry: Entry) => (metas[entry.key] && !metas[entry.key]?.id && entry.kind !== 'series' ? 'undefined' : entry.kind);
    const total = (entry: Entry, key: 'size' | 'mtime' | 'duration') => entry.files.reduce((n, f: any) => key === 'mtime' ? Math.max(n, f[key] || 0) : n + (f[key] || 0), 0);
    const shown = entries.filter((entry) => tabOf(entry) === tab).sort((a, b) =>
        sort === 1 ? a.title.localeCompare(b.title) : total(b, (['mtime', 'mtime', 'duration', 'size'] as const)[sort]) - total(a, (['mtime', 'mtime', 'duration', 'size'] as const)[sort]));

    const lastAt = (entry: Entry) => Math.max(0, ...entry.files.map((f) => progress[f.path]?.at ?? 0));
    const recent = entries.filter((entry) => lastAt(entry) > 0).sort((a, b) => lastAt(b) - lastAt(a)).slice(0, 10);

    const opened = openKey ? entries.find((entry) => entry.key === openKey) ?? null : null;
    useEffect(() => {
        if (!opened) return;
        const close = () => { (window as any).__extClose = null; setOpenKey(null); };
        (window as any).__extClose = close;
        return () => { if ((window as any).__extClose === close) (window as any).__extClose = null; };
    }, [opened]);

    if (!native()) {
        return <div className={styles['notice']}>Tab Offline hanya tersedia di aplikasi Android.</div>;
    }

    return (
        <div className={styles['offline']}>
            <div className={styles['bar']}>
                <div className={styles['status']}>
                    {scanning ? 'Memindai penyimpanan…' : `${entries.length} judul • ${files.length} video`}
                    {error ? ` • ${error}` : ''}
                </div>
                <button className={styles['button']} onClick={() => setSort((sort + 1) % SORTS.length)}>{SORTS[sort]}</button>
                {access ? <button className={styles['button']} onClick={scan}>Pindai ulang</button> : null}
            </div>
            <div className={styles['tabs']}>
                {TABS.map(([id, label]) => (
                    <button key={id} className={`${styles['tab']} ${id === tab ? styles['on'] : ''}`} onClick={() => setTab(id)}>
                        {label} ({entries.filter((entry) => tabOf(entry) === id).length})
                    </button>
                ))}
            </div>
            {recent.length > 0 ?
                <div>
                    <div className={styles['heading']}>Lanjutkan menonton</div>
                    <div className={styles['row']}>
                        {recent.map((entry) => {
                            const meta = metas[entry.key];
                            const file = [...entry.files].sort((a, b) => (progress[b.path]?.at ?? 0) - (progress[a.path]?.at ?? 0))[0];
                            return (
                                <button key={entry.key} className={styles['card']} onClick={() => setOpenKey(entry.key)}>
                                    <div className={styles['poster']}>
                                        {meta?.id && meta.poster ? <img src={meta.poster} alt={''} /> : <div className={styles['fallback']}>{entry.title}</div>}
                                        <Bar ratio={progressRatio(progress[file.path])} />
                                    </div>
                                </button>
                            );
                        })}
                    </div>
                </div>
                : null}
            {
                !access ?
                    <div className={styles['notice']}>
                        Untuk menampilkan video yang ada di HP, app perlu akses ke semua file.
                        <br /><br />
                        <button className={styles['button']} onClick={() => { try { native().offlineRequest(); } catch (_) { setError('Gagal membuka pengaturan izin'); } }}>
                            Beri akses semua file
                        </button>
                    </div>
                    :
                    entries.length === 0 && !scanning ?
                        <div className={styles['notice']}>Tidak ada video ditemukan.</div>
                        :
                        <div className={styles['grid']}>
                            {shown.map((entry) => {
                                const meta = metas[entry.key];
                                const name = meta && meta.id ? meta.name : entry.title;
                                const poster = meta && meta.id ? meta.poster : null;
                                const latest = entry.files
                                    .filter((f) => progress[f.path]?.at)
                                    .sort((a, b) => (progress[b.path]?.at ?? 0) - (progress[a.path]?.at ?? 0))[0];
                                return (
                                    <button key={entry.key} className={styles['card']} onClick={() => setOpenKey(entry.key)}>
                                        <div className={styles['poster']}>
                                            {poster ? <img src={poster} alt={''} loading={'lazy'} /> : <div className={styles['fallback']}>{name}</div>}
                                            {entry.kind === 'series' ? <div className={styles['badge']}>{entry.files.length} eps</div> : null}
                                            <Bar ratio={latest ? progressRatio(progress[latest.path]) : 0} />
                                        </div>
                                        <div className={styles['name']}>{name}</div>
                                        <div className={styles['sub']}>{entry.year ?? (meta && meta.id ? meta.year : '') ?? ''}</div>
                                    </button>
                                );
                            })}
                        </div>
            }
            {opened ? <Detail entry={opened} meta={metas[opened.key]} progress={progress} onClose={() => setOpenKey(null)} addons={profile?.addons || []} onPick={(meta) => setMetas((current) => ({ ...current, [opened.key]: meta }))} /> : null}
        </div>
    );
};

export default OfflineView;
