// Stremio V3: implementasi "video" yang memutar lewat player native KataKlik (LibVLC).
// Dipakai hanya di dalam aplikasi Android (objek window.StremioNative disuntikkan oleh WebView).
// Antarmukanya meniru @stremio/stremio-video: on / dispatch / destroy + event propChanged, propValue, ended, error.
var EventEmitter = require('eventemitter3');
var StremioVideo = require('@stremio/stremio-video');

var MANIFEST = {
    name: 'KataKlik',
    external: false,
    props: ['stream', 'loaded', 'paused', 'time', 'duration', 'buffering', 'buffered', 'volume', 'muted', 'playbackSpeed', 'audioTracks', 'selectedAudioTrackId', 'subtitlesTracks', 'selectedSubtitlesTrackId', 'videoScale'],
    commands: ['load', 'unload', 'destroy'],
    events: ['propValue', 'propChanged', 'ended', 'error']
};

var ERR_PLAY = { code: 85, message: 'KataKlik gagal memutar' };

function NativeVideo() {
    var events = new EventEmitter();
    var observed = {};
    var destroyed = false;
    var stream = null;
    var closedHandled = false;
    var lastKey = null;
    var props = {
        stream: null, loaded: false, paused: true, time: 0, duration: null, buffering: true, buffered: null,
        volume: 100, muted: false, playbackSpeed: 1, audioTracks: [], selectedAudioTrackId: null,
        subtitlesTracks: [], selectedSubtitlesTrackId: null, videoScale: 'contain'
    };

    function set(name, value) {
        if (props[name] === value) return;
        props[name] = value;
        if (observed[name]) events.emit('propChanged', name, value);
    }

    function onNativeEvent(e) {
        if (destroyed || !e) return;
        switch (e.type) {
            case 'status':
                set('buffering', true);
                window.__stremioNativeStatus = e.text;
                try { window.dispatchEvent(new CustomEvent('stremio-native-status', { detail: e.text })); } catch (_) { /* abaikan */ }
                break;
            case 'started':
                set('loaded', true);
                set('buffering', false);
                set('paused', false);
                break;
            case 'time':
                if (typeof e.duration === 'number' && e.duration > 0) set('duration', e.duration);
                if (typeof e.time === 'number') set('time', e.time);
                set('paused', !!e.paused);
                set('buffering', false);
                break;
            case 'closed':
                if (closedHandled) return;
                closedHandled = true;
                if (typeof e.duration === 'number' && e.duration > 0) set('duration', e.duration);
                if (e.ended && typeof e.duration === 'number' && e.duration > 0) set('time', e.duration);
                else if (typeof e.time === 'number') set('time', e.time);
                if (e.ended) {
                    events.emit('ended');
                } else {
                    // pengguna menutup player native: kembali ke halaman sebelumnya setelah progres tersimpan
                    setTimeout(function() { if (!destroyed) window.history.back(); }, 150);
                }
                break;
            case 'error':
                events.emit('error', Object.assign({}, ERR_PLAY, {
                    message: e.message || ERR_PLAY.message,
                    critical: true,
                    stream: stream
                }));
                break;
        }
    }

    window.__stremioNative = { event: onNativeEvent };

    function load(args) {
        var s = args.stream || {};
        var key = (s.infoHash || s.url || '') + '#' + (typeof s.fileIdx === 'number' ? s.fileIdx : '');
        // Player web memuat ulang stream yang sama saat subtitle selesai dimuat; jangan buka player native dua kali.
        if (props.loaded && key === lastKey && !closedHandled) return;
        lastKey = key;
        stream = s;
        closedHandled = false;
        set('stream', s);
        set('loaded', false);
        set('buffering', true);
        set('time', args.time || 0);
        var si = args.seriesInfo || {};
        var hints = s.behaviorHints || {};
        var req = {
            title: args.mediaTitle || (hints && hints.filename) || 'Video',
            startMs: args.time > 3000 ? args.time : 0,
            season: si.season === undefined ? null : si.season,
            episode: si.episode === undefined ? null : si.episode,
            filename: hints.filename || null,
            fileIdx: typeof s.fileIdx === 'number' ? s.fileIdx : null,
            mustInclude: Array.isArray(s.fileMustInclude) ? s.fileMustInclude : []
        };
        if (typeof s.infoHash === 'string') {
            req.infoHash = s.infoHash;
            req.trackers = (Array.isArray(s.sources) ? s.sources : []).filter(function(x) { return typeof x === 'string'; });
        } else if (typeof s.url === 'string') {
            req.url = s.url;
        } else {
            events.emit('error', Object.assign({}, ERR_PLAY, { message: 'Stream tidak didukung', critical: true, stream: s }));
            return;
        }
        window.StremioNative.play(JSON.stringify(req));
    }

    function unload() {
        // Jika player native sudah terbuka, jangan diganggu (unload dikirim sebelum setiap load ulang).
        if (props.loaded && !closedHandled) return;
        try { window.StremioNative.stop(); } catch (_) { /* abaikan */ }
        stream = null;
        set('stream', null);
        set('loaded', false);
        set('time', null);
        set('duration', null);
        set('paused', true);
    }

    this.on = function(name, fn) { events.on(name, fn); };

    this.dispatch = function(action) {
        if (destroyed || !action) return;
        if (action.type === 'command') {
            if (action.commandName === 'load' && action.commandArgs) {
                events.emit('implementationChanged', MANIFEST);
                load(action.commandArgs);
            } else if (action.commandName === 'unload') {
                unload();
            } else if (action.commandName === 'destroy') {
                destroyed = true;
                events.removeAllListeners();
            }
        } else if (action.type === 'observeProp') {
            observed[action.propName] = true;
            if (Object.prototype.hasOwnProperty.call(props, action.propName)) {
                events.emit('propValue', action.propName, props[action.propName]);
            }
        }
        // setProp: tidak ada kontrol dari web, semua kontrol ada di UI KataKlik.
    };

    this.destroy = function() {
        destroyed = true;
        try { window.StremioNative.stop(); } catch (_) { /* abaikan */ }
        events.removeAllListeners();
    };
}

NativeVideo.manifest = MANIFEST;
NativeVideo.ERROR = StremioVideo.ERROR;

// Di luar aplikasi Android: pakai stremio-video asli.
module.exports = (typeof window !== 'undefined' && window.StremioNative && typeof window.StremioNative.play === 'function') ?
    NativeVideo
    :
    StremioVideo;
