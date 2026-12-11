import { useEffect, useState } from 'react';

// Daftar "Unduhan": magnet yang disimpan lewat geser-kanan di daftar stream / tab Ext.
export type UnduhanItem = {
    id: string,
    title: string,
    description: string,
    magnet: string,
    source: string,
    addedAt: number,
};

const KEY = 'v3Unduhan';
const EVENT = 'v3unduhan';

const read = (): UnduhanItem[] => {
    try {
        const parsed = JSON.parse(localStorage.getItem(KEY) || '[]');
        return Array.isArray(parsed) ? parsed : [];
    } catch (_) {
        return [];
    }
};

const write = (items: UnduhanItem[]) => {
    try {
        localStorage.setItem(KEY, JSON.stringify(items));
    } catch (_) {
        // penyimpanan penuh / diblokir: abaikan
    }
    window.dispatchEvent(new Event(EVENT));
};

export const magnetHash = (magnet: string): string => {
    const match = /xt=urn:btih:([^&]+)/i.exec(magnet);
    return match ? match[1].toLowerCase() : magnet;
};

// Item baru selalu di paling atas; magnet yang sama dipindah ke atas, tidak dobel.
export const addUnduhan = (item: Omit<UnduhanItem, 'id' | 'addedAt'>) => {
    const id = magnetHash(item.magnet);
    const items = read().filter((existing) => existing.id !== id);
    items.unshift({ ...item, id, addedAt: Date.now() });
    write(items);
};

export const removeUnduhan = (id: string) => {
    write(read().filter((item) => item.id !== id));
};

export const useUnduhan = (): UnduhanItem[] => {
    const [items, setItems] = useState<UnduhanItem[]>(read);
    useEffect(() => {
        const update = () => setItems(read());
        window.addEventListener(EVENT, update);
        window.addEventListener('storage', update);
        return () => {
            window.removeEventListener(EVENT, update);
            window.removeEventListener('storage', update);
        };
    }, []);
    return items;
};

// Ambil magnet dari sebuah stream addon (deep link atau dirakit dari infoHash).
export const magnetFromStream = (stream: any): string | null => {
    const fromLinks = stream?.deepLinks?.externalPlayer?.magnet;
    if (typeof fromLinks === 'string' && fromLinks.startsWith('magnet:')) return fromLinks;
    if (typeof stream?.infoHash === 'string' && stream.infoHash.length > 0) {
        const trackers = (Array.isArray(stream.sources) ? stream.sources : [])
            .filter((source: unknown) => typeof source === 'string' && source.startsWith('tracker:'))
            .map((source: string) => `&tr=${encodeURIComponent(source.slice(8))}`)
            .join('');
        const name = typeof stream.name === 'string' && stream.name.length > 0 ? `&dn=${encodeURIComponent(stream.name)}` : '';
        return `magnet:?xt=urn:btih:${stream.infoHash}${name}${trackers}`;
    }
    return null;
};
