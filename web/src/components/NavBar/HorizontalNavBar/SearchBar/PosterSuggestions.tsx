import React, { useEffect, useState } from 'react';

const PosterSuggestions = ({ query, onPick }: { query: string, onPick: () => void }) => {
    const [items, setItems] = useState<any[]>([]);
    useEffect(() => {
        const text = query.trim();
        if (text.length < 2) {
            setItems([]);
            return;
        }
        let stale = false;
        const timer = setTimeout(async () => {
            const get = (type: string) => fetch(`https://v3-cinemeta.strem.io/catalog/${type}/top/search=${encodeURIComponent(text)}.json`)
                .then((r) => r.json())
                .then((j) => j.metas || [])
                .catch(() => []);
            const [movies, series] = await Promise.all([get('movie'), get('series')]);
            if (stale) return;
            const mixed = Array.from({ length: 6 }, (_, i) => [movies[i], series[i]]).flat().filter(Boolean);
            setItems(mixed);
        }, 150);
        return () => { stale = true; clearTimeout(timer); };
    }, [query]);

    return (
        <React.Fragment>
            {items.map((m) => (
                <a key={`${m.type}-${m.id}`} href={`#/detail/${m.type}/${m.id}${m.type === 'movie' ? '/' + m.id : ''}`} onClick={onPick} style={{ display: 'flex', flex: 'none', width: '100%', boxSizing: 'border-box', gap: '0.8rem', alignItems: 'center', padding: '0.4rem 0.5rem', color: '#fff', textDecoration: 'none' }}>
                    {
                        m.poster ?
                            <img src={m.poster} alt={''} style={{ flex: 'none', width: '2.8rem', minWidth: '2.8rem', height: '4.1rem', objectFit: 'cover', borderRadius: '0.3rem' }} />
                            :
                            <div style={{ flex: 'none', width: '2.8rem', minWidth: '2.8rem', height: '4.1rem', borderRadius: '0.3rem', background: 'rgba(255,255,255,0.08)' }} />
                    }
                    <span style={{ flex: 1, minWidth: 0, textAlign: 'left', overflowWrap: 'anywhere' }}>{m.name}<br /><small style={{ opacity: 0.6 }}>{m.type === 'series' ? 'TV • ' : ''}{m.releaseInfo}</small></span>
                </a>
            ))}
        </React.Fragment>
    );
};

export default PosterSuggestions;
