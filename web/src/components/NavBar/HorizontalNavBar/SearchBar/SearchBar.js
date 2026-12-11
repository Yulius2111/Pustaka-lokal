// Copyright (C) 2017-2023 Smart code 203358507

const React = require('react');
const { useNavigate } = require('react-router');
const PropTypes = require('prop-types');
const classnames = require('classnames');
const { useTranslation } = require('react-i18next');
const { default: Icon } = require('@stremio/stremio-icons/react');
const Button = require('stremio/components/Button').default;
const TextInput = require('stremio/components/TextInput').default;
const { default: useNavbarSearch } = require('stremio/common/useNavbarSearch');
const { withCoreSuspender } = require('stremio/common/CoreSuspender');
const styles = require('./styles');
const { default: PosterSuggestions } = require('./PosterSuggestions');

const SearchBar = React.memo(({ className, query, active }) => {
    const { t } = useTranslation();
    const navigate = useNavigate();
    const containerRef = React.useRef(null);
    const { inputRef, currentQuery, historyOpen, openHistory, closeHistory, searchHistory, localSearch, onChange, onPaste, onSubmit, onClear } = useNavbarSearch({ query, active, containerRef });
    const searchBarOnClick = React.useCallback(() => {
        if (!active) navigate('/search');
    }, [active, navigate]);
    const menuVisible = !!(historyOpen && (searchHistory?.items?.length || localSearch?.items?.length || currentQuery.length > 1));
    const [menuBox, setMenuBox] = React.useState(null);
    // Panel saran selalu lebar cukup (min ~26rem, maks selebar layar) dan tidak keluar layar, di HP maupun tablet.
    React.useLayoutEffect(() => {
        if (!menuVisible) return;
        const place = () => {
            const el = containerRef.current;
            if (!el) return;
            const rect = el.getBoundingClientRect();
            const rem = parseFloat(getComputedStyle(document.documentElement).fontSize) || 16;
            const vw = document.documentElement.clientWidth;
            const vh = window.visualViewport ? window.visualViewport.height : window.innerHeight;
            const margin = 12;
            const width = Math.min(Math.max(rect.width, 26 * rem), vw - margin * 2);
            const left = Math.min(Math.max(rect.left, margin), vw - margin - width);
            setMenuBox({ left: left - rect.left, width, maxHeight: Math.max(vh - rect.bottom - 24, 160) });
        };
        place();
        window.addEventListener('resize', place);
        if (window.visualViewport) window.visualViewport.addEventListener('resize', place);
        return () => {
            window.removeEventListener('resize', place);
            if (window.visualViewport) window.visualViewport.removeEventListener('resize', place);
        };
    }, [menuVisible, active]);

    return (
        <div className={classnames(className, styles['search-bar-container'], { 'active': active })} onClick={searchBarOnClick} ref={containerRef}>
            {
                active ?
                    <TextInput
                        ref={inputRef}
                        className={styles['search-input']}
                        type={'text'}
                        placeholder={t('SEARCH_OR_PASTE_LINK')}
                        value={currentQuery}
                        onChange={onChange}
                        onPaste={onPaste}
                        onSubmit={onSubmit}
                        onClick={openHistory}
                    />
                    :
                    <Button className={styles['search-input']}>
                        <div className={styles['placeholder-label']}>{ t('SEARCH_OR_PASTE_LINK') }</div>
                    </Button>
            }
            <Button className={styles['submit-button-container']} title={currentQuery.length > 0 ? t('CLEAR') : undefined} onClick={currentQuery.length > 0 ? onClear : undefined}>
                <Icon className={styles['icon']} name={currentQuery.length > 0 ? 'close' : 'search'} />
            </Button>
            {
                menuVisible ?
                    <div className={styles['menu-container']} style={{ left: menuBox ? menuBox.left : 0, width: menuBox ? menuBox.width : '100%', maxHeight: menuBox ? menuBox.maxHeight : '60vh', boxSizing: 'border-box', overflowY: 'auto', overflowX: 'hidden', justifyContent: 'flex-start', alignItems: 'stretch', marginTop: '0.5rem', gap: '0.5rem' }}>
                        <PosterSuggestions query={currentQuery} onPick={closeHistory} />
                        {
                            searchHistory?.items?.length > 0 ?
                                <div className={styles['items']}>
                                    <div className={styles['title']}>
                                        <div className={styles['label']}>{ t('STREMIO_TV_SEARCH_HISTORY_TITLE') }</div>
                                        <button className={styles['search-history-clear']} onClick={searchHistory.clear}>
                                            { t('CLEAR_HISTORY') }
                                        </button>
                                    </div>
                                    {
                                        searchHistory.items.slice(0, 8).map(({ query, deepLinks }, index) => (
                                            <Button key={index} className={styles['item']} href={deepLinks.search} onClick={closeHistory}>
                                                {query}
                                            </Button>
                                        ))
                                    }
                                </div>
                                :
                                null
                        }
                        {
                            localSearch?.items?.length ?
                                <div className={styles['items']}>
                                    <div className={styles['title']}>
                                        <div className={styles['label']}>{ t('SEARCH_SUGGESTIONS') }</div>
                                    </div>
                                    {
                                        localSearch.items.map(({ query, deepLinks }, index) => (
                                            <Button key={index} className={styles['item']} href={deepLinks.search} onClick={closeHistory}>
                                                {query}
                                            </Button>
                                        ))
                                    }
                                </div>
                                :
                                null
                        }
                    </div>
                    :
                    null
            }
        </div>
    );
});

SearchBar.displayName = 'SearchBar';

SearchBar.propTypes = {
    className: PropTypes.string,
    query: PropTypes.string,
    active: PropTypes.bool
};

const SearchBarFallback = ({ className }) => {
    const { t } = useTranslation();
    return (
        <label className={classnames(className, styles['search-bar-container'])}>
            <div className={styles['search-input']}>
                <div className={styles['placeholder-label']}>{ t('SEARCH_OR_PASTE_LINK') }</div>
            </div>
            <Button className={styles['submit-button-container']} tabIndex={-1}>
                <Icon className={styles['icon']} name={'search'} />
            </Button>
        </label>
    );
};

SearchBarFallback.propTypes = SearchBar.propTypes;

module.exports = withCoreSuspender(SearchBar, SearchBarFallback);
