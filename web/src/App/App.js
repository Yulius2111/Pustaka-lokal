// Copyright (C) 2017-2023 Smart code 203358507

require('spatial-navigation-polyfill');
const React = require('react');
const { useTranslation } = require('react-i18next');
const { useNavigate, useLocation, createPath } = require('react-router');
const { default: themes } = require('stremio/themes');
const { useCore } = require('stremio/core');
const { Routes, useGoBack } = require('stremio-router');
const { Chromecast, ServicesProvider, GamepadProvider } = require('stremio/services');
const { FullscreenProvider, ToastProvider, TooltipProvider, ShortcutsProvider, DiscordProvider, CONSTANTS, useBinaryState, useProfile, withCoreSuspender, usePlatform } = require('stremio/common');
const SearchParamsHandler = require('./SearchParamsHandler');
const DeepLinkHandler = require('./DeepLinkHandler');
const { default: ShellOpenHandler } = require('./ShellOpenHandler');
const { default: UpdaterBanner } = require('./UpdaterBanner');
const { default: ShortcutsModal } = require('./ShortcutsModal');
const { default: GamepadModal } = require('./GamepadModal');
const { default: ProfileSessionGate } = require('./ProfileSessionGate');
const { default: useInterfaceScale } = require('./useInterfaceScale');
const styles = require('./styles');

const ProtectedRoutes = withCoreSuspender(Routes);
const NAVIGATE_TABS_ROUTES = ['/', '/discover', '/library', '/calendar', '/addons', '/settings'];

const App = () => {
    const core = useCore();
    const profile = useProfile();
    const profileRef = React.useRef(profile);
    profileRef.current = profile;
    React.useEffect(() => {
        const timer = setTimeout(async () => {
            for (const transportUrl of ['https://torrentio.strem.fun/sort=seeders%7Cqualityfilter=threed,4k,cam,unknown%7Climit=10/manifest.json', 'https://addon.peerflix.mov/enc_BJQdsMirB6lc33CCbB51nCAKeonFoG1z0lMoYzv93pvZ4Cf2G2aSrhFhBYGdWvxEIMVPZB8Ft9w7Fm4hvvT3aVzs5yXroSJb0bhEdDByhSOUJdS7_ZQoLmo4pEPsB8ikuXXVAWj-Nvc6byHoXRFMp_saCqHiZ4mDQGlSDXJqSsNZDzPBaRv881_0KCLErj08eVCnpyiRFJhQs_KmWNwwnNVqJ6BO8kDVd3g/manifest.json', 'https://torrentsdb.com/eyJzb3J0Ijoic2VlZGVycyIsInF1YWxpdHlmaWx0ZXIiOltdLCJzaXplZmlsdGVyIjoiNDAwMCJ9/manifest.json', 'https://0f9587522331-mcu-timeline-stremio-addon.baby-beamup.club/manifest.json', 'https://findmorestories.hubeoo.com/manifest.json', 'https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club/bmZ4LGRucCxhbXAsYXRwLGhibTo6SUQ6MTc5Njc5MjgyNzU2MzowOjA6SUQ%3D/manifest.json', 'https://likes.stremio.com/addons/loved/movies-shows/user%3D6b1b6f7d425584f5b792c775/manifest.json']) {
                if ((profileRef.current.addons || []).some((a) => a.transportUrl === transportUrl)) continue;
                try {
                    const manifest = await (await fetch(transportUrl)).json();
                    core.transport.dispatch({ action: 'Ctx', args: { action: 'InstallAddon', args: { transportUrl, manifest, flags: { official: false, protected: false } } } });
                } catch (e) { console.warn('addon gagal', transportUrl); }
            }
        }, 5000);
        return () => clearTimeout(timer);
    }, []);
    // V3: YouTube, WatchHub, dan Public Domain Movies dihapus permanen (dicopot lagi kalau muncul kembali,
    // mis. dari sinkron akun atau profil baru).
    const removedAttemptsRef = React.useRef(new Set());
    React.useEffect(() => {
        const isBlocked = (addon) => {
            const url = String(addon.transportUrl || '').toLowerCase();
            const id = String(addon.manifest?.id || '').toLowerCase();
            const name = String(addon.manifest?.name || '').toLowerCase();
            return /youtube|watchhub|publicdomain/.test(url) ||
                /youtube|watchhub|publicdomain/.test(id) ||
                ['youtube', 'watchhub', 'public domain movies'].includes(name);
        };
        const addons = profile.addons || [];
        const present = new Set(addons.map((addon) => addon.transportUrl));
        removedAttemptsRef.current.forEach((url) => { if (!present.has(url)) removedAttemptsRef.current.delete(url); });
        addons.filter(isBlocked).forEach((addon) => {
            if (removedAttemptsRef.current.has(addon.transportUrl)) return;
            removedAttemptsRef.current.add(addon.transportUrl);
            core.transport.dispatch({ action: 'Ctx', args: { action: 'UninstallAddon', args: addon } });
        });
    }, [profile.addons]);
    const changeInterfaceScale = useInterfaceScale(profile);
    const { i18n } = useTranslation();
    const { shell } = usePlatform();
    const location = useLocation();
    const navigate = useNavigate();
    const goBack = useGoBack();
    const locationPath = createPath(location);
    const previousPathRef = React.useRef(locationPath);
    const [gamepadSupportEnabled, setGamepadSupportEnabled] = React.useState(false);
    const services = React.useMemo(() => {
        return {
            chromecast: new Chromecast(),
        };
    }, []);
    const [shortcutModalOpen,, closeShortcutsModal, toggleShortcutModal] = useBinaryState(false);
    const [gamepadModalOpen,, closeGamepadModal, toggleGamepadModal] = useBinaryState(false);

    const onShortcut = React.useCallback((name, combo, key) => {
        switch (name) {
            case 'interfaceScale':
                changeInterfaceScale(['decrease', 'increase', 'reset'][combo]);
                break;
            case 'shortcuts':
                toggleShortcutModal();
                break;
            case 'gamepadGuide':
                toggleGamepadModal();
                break;
            case 'navigateSearch':
                navigate('/search');
                break;
            case 'navigateTabs': {
                const index = Number(key) - 1;
                if (index >= 0 && index < NAVIGATE_TABS_ROUTES.length)
                    navigate(NAVIGATE_TABS_ROUTES[index]);
                break;
            }
            case 'navigateHistory':
                if (combo === 0) {
                    goBack();
                } else {
                    navigate(1);
                }
                break;
        }
    }, [toggleShortcutModal, toggleGamepadModal, changeInterfaceScale, navigate, goBack]);

    React.useEffect(() => {
        const prevPath = previousPathRef.current;
        previousPathRef.current = locationPath;
        if (prevPath !== locationPath) {
            core.transport.analytics({
                event: 'LocationPathChanged',
                args: { prevPath }
            });
        }
    }, [locationPath, core.transport]);

    React.useEffect(() => {
        const onChromecastStateChange = () => {
            if (services.chromecast.active) {
                services.chromecast.transport.setOptions({
                    receiverApplicationId: CONSTANTS.CHROMECAST_RECEIVER_APP_ID,
                    autoJoinPolicy: chrome.cast.AutoJoinPolicy.PAGE_SCOPED,
                    resumeSavedSession: false,
                    language: null,
                    androidReceiverCompatible: true
                });
            }
        };
        services.chromecast.on('stateChanged', onChromecastStateChange);
        services.chromecast.start();

        window.services = services;
        return () => {
            services.chromecast.stop();
            services.chromecast.off('stateChanged', onChromecastStateChange);
        };
    }, [services]);

    React.useEffect(() => {
        if (typeof profile.settings?.interfaceLanguage === 'string') {
            i18n.changeLanguage(profile.settings.interfaceLanguage);
        }

        if (typeof profile.settings?.interfaceTheme === 'string') {
            themes.set(profile.settings.interfaceTheme);
            const theme = themes.list().find(({ manifest }) => manifest.id === profile.settings.interfaceTheme);
            document.documentElement.setAttribute('data-color-scheme', theme?.manifest.scheme ?? 'dark');
        }

        if (typeof profile.settings?.gamepadSupport === 'boolean') {
            setGamepadSupportEnabled(profile.settings.gamepadSupport);
        }

        if (profile.settings?.quitOnClose && shell.state.windowClosed) {
            shell.send('quit');
        }
    }, [profile.settings, i18n, shell]);

    React.useEffect(() => {
        const onWindowFocus = () => {
            core.transport.dispatch({
                action: 'Ctx',
                args: {
                    action: 'PullAddonsFromAPI'
                }
            });
            core.transport.dispatch({
                action: 'Ctx',
                args: {
                    action: 'PullUserFromAPI',
                    args: {}
                }
            });
            core.transport.dispatch({
                action: 'Ctx',
                args: {
                    action: 'SyncLibraryWithAPI'
                }
            });
            core.transport.dispatch({
                action: 'Ctx',
                args: {
                    action: 'PullNotifications'
                }
            });
            core.transport.dispatch({
                action: 'Ctx',
                args: {
                    action: 'RemoteConfig',
                    args: {
                        action: 'Pull'
                    }
                }
            });
        };

        if (window.stremio_server_ipc_key) {
            core.transport.dispatch({
                action: 'StreamingServer',
                args: {
                    action: 'SetIpcKey',
                    args: window.stremio_server_ipc_key,
                },
            });
        }

        onWindowFocus();
        window.addEventListener('focus', onWindowFocus);

        return () => {
            window.removeEventListener('focus', onWindowFocus);
        };
    }, [core.transport]);

    return (
        <ServicesProvider services={services}>
            <ToastProvider className={styles['toasts-container']}>
                <TooltipProvider className={styles['tooltip-container']}>
                    <GamepadProvider enabled={gamepadSupportEnabled} onGuide={toggleGamepadModal}>
                        <ShortcutsProvider onShortcut={onShortcut}>
                            <FullscreenProvider>
                                <DiscordProvider>
                                    {
                                        shortcutModalOpen && <ShortcutsModal onClose={closeShortcutsModal}/>
                                    }
                                    {
                                        gamepadModalOpen && <GamepadModal onClose={closeGamepadModal}/>
                                    }
                                    <SearchParamsHandler />
                                    <DeepLinkHandler />
                                    <ShellOpenHandler />
                                    <UpdaterBanner className={styles['updater-banner-container']} />
                                    <ProfileSessionGate>
                                        <ProtectedRoutes />
                                    </ProfileSessionGate>
                                </DiscordProvider>
                            </FullscreenProvider>
                        </ShortcutsProvider>
                    </GamepadProvider>
                </TooltipProvider>
            </ToastProvider>
        </ServicesProvider>
    );
};

module.exports = withCoreSuspender(App);
