// Pilihan tampilan Library (dulu tombol All / Last Watched di halaman Library), kini diatur dari Settings.
const TYPE_KEY = 'v3LibType';
const SORT_KEY = 'v3LibSort';

export const LIBRARY_TYPES = [
    { value: '', label: 'All' },
    { value: 'movie', label: 'Movies' },
    { value: 'series', label: 'Series' },
    { value: 'channel', label: 'Channels' },
];

export const LIBRARY_SORTS = [
    { value: 'lastwatched', label: 'Last Watched' },
    { value: 'name', label: 'A-Z' },
    { value: 'timeswatched', label: 'Most Watched' },
];

const get = (key: string): string => {
    try { return localStorage.getItem(key) || ''; } catch (_) { return ''; }
};

const set = (key: string, value: string) => {
    try { localStorage.setItem(key, value); } catch (_) { return; }
};

export const readLibraryPrefs = () => ({ type: get(TYPE_KEY), sort: get(SORT_KEY) });
export const saveLibraryType = (value: string) => set(TYPE_KEY, value);
export const saveLibrarySort = (value: string) => set(SORT_KEY, value);
