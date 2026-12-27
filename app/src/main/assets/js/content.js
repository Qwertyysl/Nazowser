// Runs at document start in every frame, in an isolated world when WebView
// supports it. Talks to the app through the injected `nazo` port.
(() => {
    const port = globalThis.nazo;
    if (!port) return;
    // Without isolated worlds the page shares our globals; do not leave the
    // port lying around for it.
    try { delete globalThis.nazo; } catch {}
    const config = /*CONFIG*/{};
    const send = m => port.postMessage(JSON.stringify(m));
    const top = window === window.top;

    // ---- Hiding page elements ------------------------------------------

    let sheet = null;
    const rules = new Set();
    const addCss = css => {
        if (!css) return;
        // Constructed sheets are not subject to the page's CSP.
        sheet = sheet ?? new CSSStyleSheet();
        for (const rule of css.split('\n')) {
            if (rule && !rules.has(rule)) try { rules.add(rule); sheet.insertRule(rule, sheet.cssRules.length); } catch {}
        }
        if (!document.adoptedStyleSheets.includes(sheet)) {
            document.adoptedStyleSheets = [ ...document.adoptedStyleSheets, sheet ];
        }
    };

    const toRegex = s => {
        const m = /^\/(.+)\/([imu]*)$/s.exec(s);
        return m ? new RegExp(m[1], m[2]) : new RegExp(s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
    };
    const operators = {
        'has-text': (els, a) => { const r = toRegex(a); return els.filter(e => r.test(e.textContent)); },
        'min-text-length': (els, a) => els.filter(e => e.textContent.length >= +a),
        'matches-path': (els, a) => toRegex(a).test(location.pathname + location.search) ? els : [],
        'matches-attr': (els, a) => {
            const [ n, v ] = a.split('=').map(x => x.replace(/^"|"$/g, ''));
            const rn = toRegex(n), rv = v === undefined ? null : toRegex(v);
            return els.filter(e => [ ...e.attributes ].some(x => rn.test(x.name) && (!rv || rv.test(x.value))));
        },
        'matches-css': (els, a) => {
            const i = a.indexOf(':'), p = a.slice(0, i).trim(), r = toRegex(a.slice(i + 1).trim());
            return els.filter(e => r.test(getComputedStyle(e).getPropertyValue(p)));
        },
        'upward': (els, a) => els.map(e => {
            if (!/^\d+$/.test(a)) return e.parentElement?.closest(a);
            for (let n = +a; n > 0 && e; n--) e = e.parentElement;
            return e;
        }).filter(Boolean),
        'xpath': (els, a) => els.flatMap(e => {
            const r = document.evaluate(a, e, null, XPathResult.ORDERED_NODE_SNAPSHOT_TYPE, null);
            return Array.from({ length: r.snapshotLength }, (_, i) => r.snapshotItem(i)).filter(n => n.nodeType === 1);
        }),
    };
    const select = ops => {
        let els = null;
        for (const { type, arg } of ops) {
            if (type === 'css-selector') {
                els = els === null ? [ ...document.querySelectorAll(arg) ]
                    : /^\s*[>+~]/.test(arg) || arg.startsWith(' ') ? els.flatMap(e => [ ...e.querySelectorAll(':scope ' + arg) ])
                    : els.filter(e => e.matches(arg));
            } else {
                if (!operators[type]) return [];
                els = operators[type](els ?? [ ...document.querySelectorAll('*') ], arg);
            }
            if (!els.length) return [];
        }
        return els ?? [];
    };
    const act = (e, action) => {
        const { type, arg } = action ?? {};
        if (type === 'remove') e.remove();
        else if (type === 'style') e.style.cssText += ';' + arg;
        else if (type === 'remove-attr') e.removeAttribute(arg);
        else if (type === 'remove-class') e.classList.remove(arg);
        else e.style.setProperty('display', 'none', 'important');
    };

    let procedural = [], generic = false, exceptions = [], longest = 0;
    const seen = new Set(), starts = [ 'href', 'title', 'alt' ];
    const marked = '[class],[id],' + starts.map(a => `[${a}]`).join();
    // What has not been looked at yet, and whether that goes for all it holds.
    let fresh = new Map([ [ document, true ] ]);
    let queued = false, sentAt = -1000;
    const scan = () => {
        queued = false;
        sentAt = performance.now();
        for (const f of procedural) {
            try { for (const e of select(f.selector)) act(e, f.action); } catch {}
        }
        const roots = fresh;
        fresh = new Map();
        if (!generic) return;
        const classes = [], ids = [], begins = [ [], [], [] ];
        const note = (key, list, value) => { if (!seen.has(key)) { seen.add(key); list.push(value); } };
        const look = e => {
            if (e.id) note('#' + e.id, ids, e.id);
            for (const c of e.classList) note(c, classes, c);
            for (let i = 0; i < 3; i++) {
                const v = e.getAttribute(starts[i])?.slice(0, longest);
                if (v?.length > 2) note(i + ' ' + v, begins[i], v);
            }
        };
        for (const [ root, deep ] of roots) {
            if (root !== document) {
                // Its parent, new as well, brings it along.
                if (!root.isConnected || roots.get(root.parentNode)) continue;
                look(root);
            }
            if (deep && root.firstElementChild) root.querySelectorAll(marked).forEach(look);
        }
        if (seen.size > 50000) seen.clear();
        if (classes.length || ids.length || begins.some(b => b.length)) send({ t: 'generic', classes, ids, starts: begins, exceptions });
    };
    // Changes are batched: often while the page is coming in, so that nothing
    // shows that is hidden a moment later, then at most once per second.
    const queue = () => {
        if (queued) return;
        queued = true;
        const gap = document.readyState === 'loading' ? 200 : 1000;
        setTimeout(() => requestIdleCallback(scan, { timeout: 200 }), Math.max(50, gap - (performance.now() - sentAt)));
    };
    const changed = records => {
        for (const r of records) {
            if (r.type === 'attributes') { if (!fresh.has(r.target)) fresh.set(r.target, false); }
            else for (const n of r.addedNodes) if (n.nodeType === 1) fresh.set(n, true);
        }
        // A page rewritten from end to end is faster to go through once.
        if (fresh.size > 5000) fresh = new Map([ [ document, true ] ]);
        if (fresh.size || procedural.length) queue();
    };

    const onCosmetics = m => {
        addCss(m.css);
        ({ procedural, generic, exceptions, longest } = m);
        if (!generic && !procedural.length) return;
        new MutationObserver(changed).observe(document, { childList: true, subtree: true, attributes: true, attributeFilter: [ 'class', 'id', ...starts ] });
        scan();
    };

    // ---- Media state for the notification and background playback -------

    let media = null, lastSent = '';
    const artwork = () => {
        const a = navigator.mediaSession?.metadata?.artwork;
        const src = a?.length ? a[a.length - 1].src : document.querySelector('meta[property="og:image"]')?.content;
        return src && /^https:/.test(src) ? src : '';
    };
    const report = () => {
        if (!media) return;
        const meta = navigator.mediaSession?.metadata;
        const m = {
            t: 'media',
            playing: !media.paused && !media.ended,
            loud: audible(media),
            title: meta?.title || document.title || location.hostname,
            artist: meta?.artist || location.hostname,
            art: artwork(),
            position: Math.round(media.currentTime * 1000),
            duration: Number.isFinite(media.duration) ? Math.round(media.duration * 1000) : 0,
            rate: media.playbackRate,
            width: media.videoWidth || 0,
            height: media.videoHeight || 0,
        };
        // The position moves by itself; only report real changes.
        const key = JSON.stringify({ ...m, position: 0 });
        if (key === lastSent) return;
        lastSent = key;
        send(m);
    };
    const audible = e => !e.muted && e.volume > 0;
    for (const type of [ 'play', 'playing', 'pause', 'ended', 'seeked', 'ratechange', 'loadedmetadata', 'volumechange' ]) {
        document.addEventListener(type, ev => {
            const e = ev.target;
            if (!(e instanceof HTMLMediaElement)) return;
            // Muted autoplay clips must not take over the notification.
            if (e !== media && (e.paused || !audible(e))) return;
            media = e;
            if (type === 'seeked') lastSent = '';
            report();
        }, true);
    }
    window.addEventListener('pagehide', () => { if (media) { media = null; lastSent = ''; send({ t: 'media-gone' }); } });
    const control = m => {
        if (!media) return;
        if (m.cmd === 'play') media.play().catch(() => {});
        else if (m.cmd === 'pause') media.pause();
        else if (m.cmd === 'seek') media.currentTime = m.to / 1000;
        else if (m.cmd === 'skip') media.currentTime += m.by / 1000;
    };

    // ---- SponsorBlock ----------------------------------------------------

    const youtube = /(^|\.)youtube(-nocookie)?\.com$/.test(location.hostname);
    let videoId = null, segments = [];
    const skipped = new Set();
    const currentId = () => {
        const u = new URL(location.href);
        return u.searchParams.get('v') || /^\/(?:shorts|embed|live)\/([\w-]{11})/.exec(u.pathname)?.[1] || null;
    };
    const watchId = () => {
        const id = currentId();
        if (id === videoId) return;
        videoId = id;
        segments = [];
        skipped.clear();
        if (id) send({ t: 'segments', id });
    };
    let timer = 0;
    const trySkip = v => {
        clearTimeout(timer);
        if (v.paused || v.closest('.ad-showing')) return;
        for (const s of segments) {
            const key = s.start + s.category;
            // Skipped once already: the viewer went back on purpose.
            if (skipped.has(key)) continue;
            const wait = s.start - v.currentTime;
            if (wait > 0.02) {
                // timeupdate fires every 250 ms or so; be exact near the edge.
                if (wait < 0.5) timer = setTimeout(() => trySkip(v), wait * 1000 / v.playbackRate);
                return;
            }
            if (v.currentTime < s.end - 0.3) {
                skipped.add(key);
                v.currentTime = Number.isFinite(v.duration) ? Math.min(s.end, v.duration) : s.end;
                send({ t: 'skipped', category: s.category, seconds: Math.round(s.end - s.start) });
                return;
            }
        }
    };
    if (youtube && config.sponsor) {
        document.addEventListener('timeupdate', e => {
            if (!(e.target instanceof HTMLVideoElement)) return;
            watchId();
            if (segments.length) trySkip(e.target);
        }, true);
        document.addEventListener('loadstart', watchId, true);
    }

    // ---- Printing --------------------------------------------------------

    document.addEventListener('nazo-print', e => {
        const other = JSON.parse(e.detail);
        if (other) send({ t: 'print', ...other });
        else if (top) send({ t: 'print' });
        // Only a whole view can be printed, so a frame goes separately.
        else send({ t: 'print', html: document.documentElement.outerHTML, url: location.href });
    });

    // ---- Files that answer a form ----------------------------------------

    let form = null;
    const remember = (f, button) => {
        if (!(f instanceof HTMLFormElement)) return;
        const method = button?.getAttribute('formmethod') || f.getAttribute('method') || '';
        if (method.toLowerCase() !== 'post') return;
        let body;
        try { body = new FormData(f, button); } catch { body = new FormData(f); }
        // Older engines ignore the button.
        if (button?.name && !body.has(button.name)) body.append(button.name, button.value);
        const action = new URL(button?.getAttribute('formaction') || f.getAttribute('action') || location.href, document.baseURI).href.split('#')[0];
        form = { action, body: /multipart/i.test(f.getAttribute('enctype') ?? '') ? body : new URLSearchParams([ ...body ].map(([ k, v ]) => [ k, typeof v === 'string' ? v : v.name ])) };
        send({ t: 'form', action });
    };
    // On window, so that the page's own handlers have filled in the form.
    window.addEventListener('submit', e => { if (!e.defaultPrevented) remember(e.target, e.submitter); });
    window.addEventListener('nazo-submit', e => remember(e.target));

    // ---- Saving files the page made itself -------------------------------

    const saveBlob = async ({ url, token }) => {
        try {
            const reply = await (url ? fetch(url) : fetch(form.action, { method: 'POST', body: form.body, credentials: 'include' }));
            if (!reply.ok) throw 0;
            const blob = await reply.blob();
            const step = 600_000;
            for (let at = 0; at === 0 || at < blob.size; at += step) {
                const bytes = new Uint8Array(await blob.slice(at, at + step).arrayBuffer());
                let s = '';
                for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
                send({ t: 'blob', token, data: btoa(s), last: at + step >= blob.size });
            }
        } catch { send({ t: 'blob', token, failed: true }); }
    };

    port.onmessage = e => {
        const m = JSON.parse(e.data);
        if (m.t === 'cosmetics') onCosmetics(m);
        else if (m.t === 'css') addCss(m.css);
        else if (m.t === 'control') control(m);
        else if (m.t === 'blob' || m.t === 'resend') saveBlob(m);
        else if (m.t === 'picture') again(m.id);
        else if (m.t === 'segments' && m.id === videoId) segments = m.list;
    };

    // ---- Pictures ------------------------------------------------------

    // The data saver promised a picture and could not get it: ask once more,
    // and the engine gets it itself.
    const missing = new Map();
    const again = id => {
        const m = missing.get(id);
        missing.delete(id);
        if (!m?.img.isConnected) return;
        // As it was: the page may have put something else there meanwhile.
        if (m.srcset) m.img.srcset = m.srcset;
        if (m.src) m.img.src = m.src;
    };
    if (config.saver) {
        let id = 0;
        const tried = new WeakSet();
        const full = u => { try { return new URL(u, document.baseURI).href; } catch { return ''; } };
        addEventListener('error', e => {
            const img = e.target;
            if (!(img instanceof HTMLImageElement) || tried.has(img)) return;
            tried.add(img);
            // The engine does not tell which one of several it took.
            const sets = [ img, ...(img.parentNode?.localName === 'picture' ? img.parentNode.querySelectorAll('source') : []) ].map(n => n.srcset).filter(Boolean);
            const urls = [ img.currentSrc, img.src, ...sets.flatMap(s => s.split(/,\s+|\s+/).map(full)) ].filter(u => /^https?:/.test(u));
            if (!urls.length) return;
            missing.set(++id, { img, src: img.src, srcset: img.srcset });
            send({ t: 'picture', id, urls: [ ...new Set(urls) ].slice(0, 30) });
        }, true);
    }

    // The engine comes for pictures a few at a time. Told of all it waits for,
    // the core gets them together. Not those that load only when scrolled to.
    if (config.ahead) {
        const told = new Set();
        let due = 0;
        const look = () => {
            due = 0;
            const urls = [];
            for (const img of document.images) {
                const url = img.src;
                // Which one of several the engine takes cannot be told yet.
                if (img.complete || img.loading === 'lazy' || img.srcset || told.has(url) || !url.startsWith('https:') || img.parentNode?.localName === 'picture') continue;
                told.add(url);
                if (urls.length < 100) urls.push(url);
            }
            if (urls.length) send({ t: 'ahead', urls });
        };
        const watch = new MutationObserver(() => { due = due || setTimeout(look, 20); });
        watch.observe(document, { childList: true, subtree: true });
        addEventListener('load', () => watch.disconnect(), { once: true });
    }

    // ---- Links ---------------------------------------------------------

    // A finger rests on a link for a tenth of a second before it opens: time
    // to connect to the site it leads to.
    addEventListener('pointerdown', e => {
        const a = e.isTrusted && e.composedPath().find(n => n.localName === 'a' && typeof n.href === 'string');
        if (a && /^https?:$/.test(a.protocol) && a.origin !== location.origin) send({ t: 'near', url: a.origin });
    }, { capture: true, passive: true });

    if (config.cosmetics) send({ t: 'page', url: location.href, top });
    else send({ t: 'hello' });
})();
