import React, { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import SwipeSave from 'stremio/components/SwipeSave';
import { addUnduhan, useUnduhan } from 'stremio/common/unduhan';

const native = () => (window as any).StremioNative;
const chip = (on: boolean) => ({ padding: '0.6rem 1.2rem', borderRadius: '2rem', color: '#fff', background: on ? '#2563eb' : 'rgba(255,255,255,0.1)' });
const size = (b: number) => b >= 1e9 ? (b / 1e9).toFixed(2) + ' GB' : Math.round((b || 0) / 1e6) + ' MB';
const row = { display: 'block', width: '100%', textAlign: 'left' as const, padding: '0.9rem 1rem', color: '#fff', background: 'transparent', wordBreak: 'break-word' as const };

const Last = () => <span style={{ marginLeft: '0.5rem', padding: '0.1rem 0.6rem', borderRadius: '1rem', background: '#22b365', fontSize: '0.8rem', fontWeight: 700 }}>Last</span>;
const recall = (key: string) => { try { return localStorage.getItem(key); } catch (_) { return null; } };
const remember = (key: string, value: string) => { try { localStorage.setItem(key, value); } catch (_) { return; } };

const ExtPanel = ({ serie, onCount }: { serie: boolean, onCount: (counts: number[]) => void }) => {
    const titleKey = 'extLast:' + decodeURIComponent(window.location.hash.split('?')[0].split('/')[3] || '');
    const [last, setLast] = useState(() => recall(titleKey));
    const [status, setStatus] = useState('Membuka Ext.to...');
    const [rows, setRows] = useState<any[]>([]);
    const [web, setWeb] = useState(false);
    const saving = React.useRef<{ name: string, info: string } | null>(null);
    const unduhan = useUnduhan();
    const showWeb = (on: boolean) => { setWeb(on); native().extWeb(on); };

    useEffect(() => {
        const onExt = ({ detail: d }: any) => {
            if (d.t === 'challenge') { setStatus('Cloudflare minta verifikasi, selesaikan di web bawah.'); showWeb(true); }
            if (d.t === 'rows') { setRows(d.rows); onCount([d.rows.filter((r: any) => !r.pack).length, d.rows.filter((r: any) => r.pack).length]); showWeb(false); setStatus(d.rows.length ? '' : 'Tidak ada hasil.'); }
            if (d.t === 'magnet') {
                if (saving.current) {
                    const { name, info } = saving.current;
                    saving.current = null;
                    addUnduhan({ title: 'Ext.to', description: `${name}\n${info}`, magnet: d.m, source: 'ext' });
                    setStatus('Masuk ke Unduhan');
                    setTimeout(() => setStatus(''), 2500);
                } else {
                    setStatus('');
                    openParsed(d.m);
                }
            }
            if (d.t === 'error') { saving.current = null; setStatus(d.m); }
        };
        window.addEventListener('ext', onExt);
        const [, , kind, id] = window.location.hash.split('?')[0].split('/');
        fetch(`https://v3-cinemeta.strem.io/meta/${kind}/${decodeURIComponent(id)}.json`)
            .then((r) => r.json())
            .then((j) => { setStatus(`Mencari "${j.meta.name}" di Ext.to...`); native().extSearch(j.meta.name); })
            .catch(() => setStatus('Judul tidak ditemukan.'));
        return () => { window.removeEventListener('ext', onExt); native().extWeb(false); };
    }, []);

    return (
        <div style={{ paddingBottom: web ? '50vh' : '2rem' }}>
            <div style={{ display: 'flex', gap: '0.5rem', padding: '0.5rem 1rem' }}>
                <button style={{ ...chip(false), marginLeft: 'auto' }} onClick={() => showWeb(!web)}>{web ? 'Hide Web View' : 'Show Web View'}</button>
            </div>
            {status ? <div role={'status'} style={{ padding: '0.5rem 1rem', color: '#aaa' }}>{status}</div> : null}
            {rows.map((r, i) => !!r.pack === serie ?
                <SwipeSave key={i} saved={unduhan.some((u) => u.source === 'ext' && u.description.split('\n')[0] === r.name)} onSave={() => { saving.current = { name: r.name, info: `👤 ${r.seeds} 💾 ${size(r.size)}` }; setStatus('Mengambil magnet untuk Unduhan...'); native().extPick(i); }}>
                    <button style={row} onClick={() => { remember(titleKey, r.name); setLast(r.name); setStatus('Mengambil magnet...'); native().extPick(i); }}>
                        <b>Ext.to</b>{r.name === last ? <Last /> : null}<br />{r.name}<br /><small>👤 {r.seeds} 💾 {size(r.size)} ⚙️ {r.sub || r.cat}</small>
                    </button>
                </SwipeSave>
                : null)}
        </div>
    );
};

const Parsed = ({ magnet }: { magnet: string }) => {
    const [meta, setMeta] = useState<any>(null);
    const [files, setFiles] = useState<any[] | null>(null);
    const [status, setStatus] = useState('Mengambil daftar file dari torrent (mencari peer)...');
    const params = new URLSearchParams(magnet.slice(magnet.indexOf('?') + 1));
    const hash = (params.get('xt') || '').split(':').pop() || '';
    const dn = params.get('dn') || 'Torrent';

    useEffect(() => {
        const onExt = ({ detail: d }: any) => {
            if (d.m !== magnet) return;
            if (d.t === 'files') { setFiles(d.files); setStatus(''); }
            if (d.t === 'perr') setStatus(d.text);
        };
        const previous = (window as any).__stremioNative;
        (window as any).__stremioNative = { event: (e: any) => setStatus(e.type === 'started' ? '' : e.text || e.message || '') };
        window.addEventListener('ext', onExt);
        native().stop();
        native().extFiles(magnet);

        const get = (url: string) => fetch('https://v3-cinemeta.strem.io/' + url + '.json').then((r) => r.json());
        const [, page, kind, id] = window.location.hash.split('?')[0].split('/');
        const load = async () => {
            if (page === 'detail') return setMeta((await get(`meta/${kind}/${decodeURIComponent(id)}`)).meta);
            const q = encodeURIComponent(dn.replace(/[._]/g, ' ').split(/\b(?:19\d\d|20\d\d|S\d+|Season|2160p|1080p|720p)\b/i)[0].replace(/[([\-:\s]+$/, ''));
            const type = /s\d+|season/i.test(dn) ? 'series' : 'movie';
            const hit = (await get(`catalog/${type}/top/search=${q}`)).metas[0];
            if (hit) setMeta((await get(`meta/${type}/${hit.id}`)).meta);
        };
        load().catch(() => null);
        return () => { window.removeEventListener('ext', onExt); (window as any).__stremioNative = previous; };
    }, []);

    const [lastFile, setLastFile] = useState(() => recall('extFile:' + hash));
    const play = (f: any) => {
        remember('extFile:' + hash, String(f.i));
        setLastFile(String(f.i));
        setStatus('Menghubungkan ke torrent...');
        native().play(JSON.stringify({
            infoHash: hash.toLowerCase(),
            fileIdx: f.i,
            title: f.name,
            trackers: [...params.getAll('tr'), 'udp://tracker.opentrackr.org:1337/announce', 'udp://open.demonii.com:1337/announce'],
        }));
    };
    const episode = (f: any) => f.name.match(/s(\d+)\W?e(\d+)/i);
    const videos = (files || []).filter((f) => /\.(mkv|mp4|avi|m4v|ts|mov|webm)$/i.test(f.name));
    const episodes = videos.filter(episode).sort((a, b) => a.name.localeCompare(b.name, undefined, { numeric: true }));
    const big = videos.filter((f) => !episode(f) && f.size >= 300 * 1048576).sort((a, b) => b.size - a.size);
    const main = episodes.length ? null : big[0];
    const others = big.filter((f) => f !== main);
    const seasons = Array.from(new Set(episodes.map((f) => +episode(f)![1]))).sort((a, b) => a - b);
    const [picked, setPicked] = useState<number | null>(null);
    const lastEpisode = episodes.find((f) => String(f.i) === lastFile);
    const season = picked ?? (lastEpisode ? +episode(lastEpisode)![1] : seasons[0]);
    const item = (f: any) => {
        const m = episode(f);
        const v = m && meta?.videos?.find((x: any) => x.season === +m[1] && (x.episode ?? x.number) === +m[2]);
        return (
            <button key={f.i} style={{ ...row, display: 'flex', gap: '1rem' }} onClick={() => play(f)}>
                {v?.thumbnail ? <img src={v.thumbnail} alt={''} style={{ width: '38%', borderRadius: '0.6rem' }} /> : <span>▶</span>}
                <span>{v ? `S${v.season} E${+m![2]}. ${v.name || v.title}` : f.name}{String(f.i) === lastFile ? <Last /> : null}<br /><small>{size(f.size)}</small></span>
            </button>
        );
    };

    return (
        <div style={{ maxWidth: '45rem', margin: '0 auto', padding: '1.5rem 0.5rem', color: '#fff' }}>
            {meta?.background ? <img src={meta.background} alt={''} style={{ width: '100%', borderRadius: '1rem' }} /> : null}
            <div style={{ textAlign: 'center', padding: '1rem' }}>
                {meta?.logo ? <img src={meta.logo} alt={meta.name} style={{ maxWidth: '70%', maxHeight: '7rem' }} /> : <h2>{meta?.name || dn}</h2>}
            </div>
            <div style={{ padding: '0 1rem' }}>
                <p>{[meta?.runtime, meta?.releaseInfo, meta?.imdbRating && 'IMDb ' + meta.imdbRating].filter(Boolean).join('  ')}</p>
                <p>{meta?.description}</p>
                <p>{(meta?.genres || []).map((g: string) => <span key={g} style={{ ...chip(false), display: 'inline-block', marginRight: '0.5rem' }}>{g}</span>)}</p>
                {main ? <button style={chip(true)} onClick={() => play(main)}>▶ Play ({size(main.size)})</button> : null}
                {status ? <p role={'status'} style={{ color: '#aaa' }}>{status}</p> : null}
            </div>
            {seasons.length ?
                <div style={{ position: 'sticky', top: 0, display: 'flex', gap: '0.5rem', overflowX: 'auto', padding: '0.6rem 1rem', background: '#12111a' }}>
                    {seasons.map((n) => <button key={n} style={{ ...chip(n === season), flex: 'none' }} aria-pressed={n === season} onClick={() => setPicked(n)}>Season {n}</button>)}
                </div>
                : null}
            {episodes.filter((f) => +episode(f)![1] === season).map(item)}
            {others.length ? <h3 style={{ padding: '0 1rem' }}>File lain</h3> : null}
            {others.map(item)}
            {files && !main && !episodes.length ? <p style={{ padding: '0 1rem' }}>Tidak ada video 300 MB ke atas.</p> : null}
        </div>
    );
};

function openParsed(magnet: string) {
    (window as any).__extClose?.();
    const el = document.body.appendChild(document.createElement('div'));
    el.style.cssText = 'position:fixed;inset:0;z-index:9999;overflow:auto;background:#12111a';
    const root = createRoot(el);
    const close = () => {
        (window as any).__extClose = null;
        window.removeEventListener('hashchange', close);
        native().stop();
        root.unmount();
        el.remove();
    };
    (window as any).__extClose = close;
    window.addEventListener('hashchange', close);
    root.render(<Parsed magnet={magnet} />);
}

window.addEventListener('extopen', ({ detail }: any) => openParsed(detail));

export default ExtPanel;
