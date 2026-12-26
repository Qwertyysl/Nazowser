// Runs at document start in the page's own world, because it has to change
// what the page itself sees.
(() => {
    const config = /*CONFIG*/{};
    const youtube = /(^|\.)youtube(-nocookie)?\.com$/.test(location.hostname);
    const define = (o, k, get) => { try { Object.defineProperty(o, k, { get, configurable: true }); } catch {} };

    // ---- Printing and forms ----------------------------------------------
    // WebView has no print(), and does not tell which form a file came from.
    // content.js hears these events; it shares the document but not `window`.

    const print = w => function print() {
        const detail = w === window ? null : { html: w.document.documentElement.outerHTML, url: location.href };
        document.dispatchEvent(new CustomEvent('nazo-print', { detail: JSON.stringify(detail) }));
    };
    window.print = print(window);
    const open = window.open;
    window.open = function(...a) {
        const w = open.apply(window, a);
        // Windows that are only written into get no scripts of ours.
        try { if (w) w.print = print(w); } catch {}
        return w;
    };
    const submit = HTMLFormElement.prototype.submit;
    HTMLFormElement.prototype.submit = function() {
        this.dispatchEvent(new CustomEvent('nazo-submit', { bubbles: true }));
        return submit.call(this);
    };

    // ---- Prefer video this phone decodes in hardware ---------------------
    // Decoding AV1 or VP9 on the CPU drains the battery and stutters.

    const refuse = [];
    if (config.noAv1) refuse.push(/av01/i);
    if (config.noVp9) refuse.push(/vp0?9/i);
    const bad = t => refuse.some(r => r.test(String(t)));
    if (refuse.length) {
        for (const S of [ self.MediaSource, self.ManagedMediaSource ]) {
            if (!S) continue;
            const f = S.isTypeSupported;
            S.isTypeSupported = function isTypeSupported(t) { return !bad(t) && f.call(S, t); };
        }
        const can = HTMLMediaElement.prototype.canPlayType;
        HTMLMediaElement.prototype.canPlayType = function canPlayType(t) { return bad(t) ? '' : can.call(this, t); };
        const mc = self.MediaCapabilities?.prototype;
        if (mc) {
            const info = mc.decodingInfo;
            mc.decodingInfo = function decodingInfo(c) {
                return bad(c?.video?.contentType)
                    ? Promise.resolve({ supported: false, smooth: false, powerEfficient: false, configuration: c })
                    : info.call(this, c);
            };
        }
    }

    // ---- Data saver ------------------------------------------------------

    if (config.saver) {
        if (self.NetworkInformation) define(NetworkInformation.prototype, 'saveData', () => true);
        // Do not fetch video nobody has asked for.
        document.addEventListener('loadstart', e => {
            const v = e.target;
            if (v instanceof HTMLMediaElement && v.preload === 'auto' && !v.autoplay && v.paused) v.preload = 'metadata';
        }, true);
    }

    if (!youtube) return;

    // ---- YouTube ---------------------------------------------------------

    if (config.background) {
        define(Document.prototype, 'hidden', () => false);
        define(Document.prototype, 'visibilityState', () => 'visible');
        for (const t of [ 'visibilitychange', 'webkitvisibilitychange' ]) {
            window.addEventListener(t, e => e.stopImmediatePropagation(), true);
        }
        // YouTube pauses when it thinks nobody has touched the page for long.
        setInterval(() => { if ('_lact' in window) window._lact = Date.now(); }, 60_000);
    }

    const player = () => document.getElementById('movie_player');
    let qualityFor = '';
    const setQuality = () => {
        const p = player();
        if (!config.maxHeight || !p?.setPlaybackQualityRange) return;
        const id = p.getVideoData?.()?.video_id;
        if (!id || id === qualityFor) return;
        const names = { 144: 'tiny', 240: 'small', 360: 'medium', 480: 'large', 720: 'hd720', 1080: 'hd1080' };
        const name = names[config.maxHeight];
        if (!name) return;
        qualityFor = id;
        // Caps the automatic choice instead of forcing one, so slow networks
        // can still go lower.
        p.setPlaybackQualityRange('tiny', name);
    };

    // The filter lists remove ads from the player's data before it sees them.
    // This is the safety net for the day YouTube changes its format.
    let unmute = false;
    const escapeAd = v => {
        const p = v.closest('.ad-showing, .ad-interrupting');
        if (!p) {
            if (unmute) { v.muted = false; unmute = false; }
            return;
        }
        if (!v.muted) { v.muted = true; unmute = true; }
        p.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, .ytm-skip-ad-button')?.click();
        if (Number.isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.2) v.currentTime = v.duration - 0.1;
    };
    document.addEventListener('playing', e => { if (e.target instanceof HTMLVideoElement) setQuality(); }, true);
    if (config.blocking) {
        document.addEventListener('timeupdate', e => { if (e.target instanceof HTMLVideoElement) escapeAd(e.target); }, true);
    }
})();
