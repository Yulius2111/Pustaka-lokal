import React, { useState } from 'react';
import { LIBRARY_SORTS, LIBRARY_TYPES, readLibraryPrefs, saveLibrarySort, saveLibraryType } from 'stremio/common/libraryPrefs';

const fieldStyle: React.CSSProperties = { display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: '1rem', padding: '0.75rem 0' };
const selectStyle: React.CSSProperties = {
    minWidth: '10rem',
    height: '2.75rem',
    padding: '0 1rem',
    borderRadius: '1.5rem',
    border: 'none',
    color: 'var(--foreground-color-primary)',
    background: 'var(--surface-background-color)',
    fontSize: '1rem',
};

// Dulu tombol "All" dan "Last Watched" ada di halaman Library; sekarang dipilih di sini.
const LibrarySettings = () => {
    const [prefs, setPrefs] = useState(() => {
        const saved = readLibraryPrefs();
        return { type: saved.type, sort: saved.sort || 'lastwatched' };
    });

    const onType = (event: React.ChangeEvent<HTMLSelectElement>) => {
        saveLibraryType(event.target.value);
        setPrefs((current) => ({ ...current, type: event.target.value }));
    };

    const onSort = (event: React.ChangeEvent<HTMLSelectElement>) => {
        saveLibrarySort(event.target.value);
        setPrefs((current) => ({ ...current, sort: event.target.value }));
    };

    return (
        <div>
            <label style={fieldStyle}>
                <span>Type</span>
                <select style={selectStyle} value={prefs.type} onChange={onType}>
                    {LIBRARY_TYPES.map(({ value, label }) => <option key={value} value={value}>{label}</option>)}
                </select>
            </label>
            <label style={fieldStyle}>
                <span>Sort</span>
                <select style={selectStyle} value={prefs.sort} onChange={onSort}>
                    {LIBRARY_SORTS.map(({ value, label }) => <option key={value} value={value}>{label}</option>)}
                </select>
            </label>
        </div>
    );
};

export default LibrarySettings;
