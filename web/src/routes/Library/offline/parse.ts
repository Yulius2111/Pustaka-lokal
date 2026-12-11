// EKSPERIMEN tab Offline: membaca nama file video lalu mengelompokkannya per film / serial.

export type OfflineFile = { path: string, name: string, size: number, mtime: number };
export type ParsedFile = OfflineFile & { season: number | null, episode: number | null, dir: string };
export type Entry = {
    key: string,
    kind: 'movie' | 'series',
    title: string,
    year: string | null,
    files: ParsedFile[],
};

const QUALITY = /\b(2160p|1080p|720p|480p|576p|4k|uhd|blu-?ray|brrip|bdrip|web-?dl|web-?rip|hdrip|hdtv|dvdrip|x264|x265|h\.?264|h\.?265|hevc|remux|extended|repack|proper|dual[ ._-]?audio|multi|aac|ddp?5|10bit)\b/i;
const EP_SXE = /(?:^|[^a-z0-9])s(\d{1,2})[ ._-]?e(\d{1,3})/i;
const EP_NXM = /(?:^|[^0-9])(\d{1,2})x(\d{2,3})(?![0-9])/i;
const YEAR = /(?:^|[ ([._-])((?:19|20)\d{2})(?=$|[ )\]._-])/;

const tidy = (text: string): string => text
    .replace(/\[[^\]]*\]/g, ' ')
    .replace(/[._]/g, ' ')
    .replace(/\s+/g, ' ')
    .replace(/[\s\-–(]+$/, '')
    .replace(/^[\s\-–)]+/, '')
    .trim();

const cutAtQuality = (text: string): string => {
    const hit = QUALITY.exec(text);
    return hit ? text.slice(0, hit.index) : text;
};

const dirOf = (path: string): string => path.slice(0, Math.max(path.lastIndexOf('/'), 0));

const folderTitle = (path: string): { title: string, year: string | null } => {
    const parts = dirOf(path).split('/').filter(Boolean);
    for (let i = parts.length - 1; i >= 0; i--) {
        const raw = parts[i];
        const year = YEAR.exec(raw)?.[1] ?? null;
        let text = cutAtQuality(raw);
        text = text.replace(/\bseason\b.*$/i, '').replace(/\bs\d{1,2}\b.*$/i, '');
        if (year) text = text.slice(0, text.indexOf(year) > 0 ? text.indexOf(year) : text.length);
        text = tidy(text);
        if (text.length >= 2 && !/^(movies?|videos?|download|downloads|film|films|series|tv|dcim|sdcard|storage|emulated)$/i.test(text)) {
            return { title: text, year };
        }
    }
    return { title: '', year: null };
};

export const normalize = (text: string): string => text.toLowerCase().replace(/[^a-z0-9]+/g, '');

export const parseFile = (file: OfflineFile): { file: ParsedFile, title: string, year: string | null, kind: 'movie' | 'series' } => {
    const base = file.name.replace(/\.[^.]+$/, '');
    const dir = dirOf(file.path);
    const episodeHit = EP_SXE.exec(base) || EP_NXM.exec(base);

    if (episodeHit) {
        const season = parseInt(episodeHit[1], 10);
        const episode = parseInt(episodeHit[2], 10);
        let title = tidy(cutAtQuality(base.slice(0, episodeHit.index)));
        if (title.length < 2) title = folderTitle(file.path).title;
        return { file: { ...file, season, episode, dir }, title: title || base, year: null, kind: 'series' };
    }

    const year = YEAR.exec(base)?.[1] ?? null;
    let head = year ? base.slice(0, base.indexOf(year)) : cutAtQuality(base);
    head = tidy(cutAtQuality(head));
    let title = head;
    let finalYear = year;
    if (title.length < 2) {
        const folder = folderTitle(file.path);
        title = folder.title || tidy(base);
        finalYear = finalYear ?? folder.year;
    }
    return { file: { ...file, season: null, episode: null, dir }, title, year: finalYear, kind: 'movie' };
};

export const groupFiles = (files: OfflineFile[]): Entry[] => {
    const map = new Map<string, Entry>();
    for (const file of files) {
        const parsed = parseFile(file);
        const key = (parsed.kind === 'series' ? 'tv:' : 'mv:') + normalize(parsed.title) + (parsed.kind === 'movie' ? (parsed.year ?? '') : '');
        const existing = map.get(key);
        if (existing) {
            existing.files.push(parsed.file);
            if (!existing.year && parsed.year) existing.year = parsed.year;
        } else {
            map.set(key, { key, kind: parsed.kind, title: parsed.title, year: parsed.year, files: [parsed.file] });
        }
    }
    const entries = Array.from(map.values());
    for (const entry of entries) {
        entry.files.sort((a, b) => ((a.season ?? 0) - (b.season ?? 0)) || ((a.episode ?? 0) - (b.episode ?? 0)) || a.name.localeCompare(b.name));
    }
    return entries;
};
