// Brings up the number pad for number fields that do not say they are, as in
// most business systems, and keeps what a scanner types as it was scanned.
// A small button by the keyboard switches between the pad and the letters;
// the choice is kept for that field.
// Also tells the app what the user types again and again in a field, and puts
// in what they pick. The app keeps it and shows it; the page never gets a list.
(() => {
    const config = /*CONFIG*/{};
    const port = globalThis.nazoKeys;
    try { delete globalThis.nazoKeys; } catch {}
    if (document.documentElement?.hasAttribute('data-nazo-keys')) return;

    // What the page itself does with the value is the best evidence.
    const decimals = /\b(?:mfz?|float|parseFloat|round2?|toFixed|number_format|positive_check)\s*\(/i;
    const integers = /\b(?:miz?|int|parseInt|is_?(?:num(?:ber|eric)?|int(?:eger)?|digit)(?:Key)?|(?:only|allow)_?(?:num(?:ber|eric)?|digit)s?|(?:num(?:ber|eric)?|digit)s?_?only)\s*\(/i;
    const digits = /^\^?(?:\[0-9\]|\\d)/;
    const words = s => new Set(String(s ?? '').replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase().split(/[^a-z]+/).filter(Boolean));
    const amounts = [ 'qty', 'quantity', 'kuantiti', 'pcs', 'ctn', 'carton', 'cartons', 'price', 'harga', 'amount', 'amt', 'jumlah', 'cost', 'kos', 'total', 'weight', 'berat' ];
    const others = [ 'code', 'kod', 'barcode', 'sku', 'disc', 'discount', 'diskaun', 'date', 'tarikh', 'time', 'remark', 'remarks', 'note', 'name', 'nama', 'type', 'uom', 'desc', 'description', 'reason' ];
    const codes = [ 'barcode', 'code', 'kod', 'sku', 'scan', 'imbas', 'imei', 'serial', 'item', 'artno', 'mcode', 'plu', 'batch', 'lot', 'grn', 'doc', 'invoice' ];
    const personal = [ 'user', 'username', 'login', 'email', 'search', 'cari', 'address', 'alamat', 'q', 'query', 'url' ];
    const some = (set, list) => list.some(w => set.has(w));

    const store = 'nazowser-keyboard';
    // Kept, as the first look at the store may wait for the disk.
    let kept = null;
    const chosen = () => { try { return kept = kept ?? JSON.parse(localStorage.getItem(store)) ?? {}; } catch { return kept = {}; } };
    window.addEventListener('storage', e => { if (e.key === store || e.key === null) kept = null; });
    // Rows of a table are one kind of field: qty[12][3] and qty[40][1].
    const keyOf = e => (e.name || e.id).replace(/\d+/g, '#');

    // Fields the page has set itself are left alone.
    const ours = new WeakSet();
    const look = e => {
        if (!(e instanceof HTMLInputElement) || e.type !== 'text' || e.readOnly || e.disabled) return null;
        if (e.hasAttribute('inputmode') && !ours.has(e)) return null;
        const hint = [ e.name, e.id, e.placeholder, e.getAttribute('aria-label') ].join(' ');
        const label = [ ...(e.labels ?? []) ].map(l => l.textContent.trim()).filter(t => t.length < 40).join(' ');
        const named = words(hint), all = words(hint + ' ' + label);
        const handlers = [ 'onchange', 'onblur', 'onkeyup', 'onkeydown', 'onkeypress', 'oninput' ].map(n => e.getAttribute(n) ?? '').join(' ');
        const code = some(all, codes);
        let mode = 'text';
        if (/\p{L}/u.test(e.value) || some(named, [ 'date', 'tarikh' ])) mode = 'text';
        else if (decimals.test(handlers)) mode = 'decimal';
        else if (integers.test(handlers) || digits.test(e.pattern)) mode = 'numeric';
        else if (some(all, amounts) && !some(all, others)) mode = 'decimal';
        const saved = keyOf(e) ? chosen()[keyOf(e)] : null;
        if (saved) mode = saved === 'text' ? 'text' : mode === 'text' ? 'decimal' : mode;
        const work = mode !== 'text' || code || !!saved || !!handlers.trim();
        return { mode, code, offer: work && !some(all, personal) };
    };
    const set = (e, mode) => {
        ours.add(e);
        if (mode === 'text') e.removeAttribute('inputmode');
        else if (e.getAttribute('inputmode') !== mode) e.setAttribute('inputmode', mode);
    };
    const prepare = e => {
        const r = look(e);
        if (!r) return null;
        if (r.mode !== 'text' || ours.has(e)) set(e, r.mode);
        if (r.code || r.mode !== 'text') {
            // The keyboard must not capitalise or correct a code.
            for (const [ n, v ] of [ [ 'autocapitalize', 'none' ], [ 'autocorrect', 'off' ], [ 'autocomplete', 'off' ], [ 'spellcheck', 'false' ] ]) if (!e.hasAttribute(n)) e.setAttribute(n, v);
        }
        return r;
    };

    // ---- The switch ------------------------------------------------------

    let host = null, button = null, field = null;
    const place = () => {
        if (!host || !field) return;
        const v = visualViewport, s = Math.max(1, v.width / screen.width);
        host.style.transform = `scale(${s})`;
        host.style.left = `${v.offsetLeft + v.width - 60 * s}px`;
        host.style.top = `${v.offsetTop + v.height - 44 * s}px`;
    };
    const caption = mode => { button.textContent = mode === 'text' ? '123' : 'ABC'; button.setAttribute('aria-label', mode === 'text' ? (config.malay ? 'Papan nombor' : 'Number pad') : config.malay ? 'Papan huruf' : 'Letters'); };
    const swap = ev => {
        // Without this the field would lose the focus, and the keyboard with it.
        ev.preventDefault();
        ev.stopImmediatePropagation();
        if (ev.type !== 'pointerdown' || !field) return;
        const mode = field.getAttribute('inputmode') ? 'text' : 'decimal';
        set(field, mode);
        caption(mode);
        const key = keyOf(field);
        // Another tab of the site may have added its own.
        kept = null;
        if (key) kept = { ...chosen(), [key]: mode === 'text' ? 'text' : 'number' };
        if (key) try { localStorage.setItem(store, JSON.stringify(kept)); } catch {}
    };
    const build = () => {
        host = document.createElement('div');
        host.style.cssText = 'all:initial;position:fixed;z-index:2147483647;transform-origin:0 0';
        button = document.createElement('button');
        button.tabIndex = -1;
        button.type = 'button';
        button.style.cssText = 'all:initial;box-sizing:border-box;width:52px;height:36px;border-radius:18px;background:#1b1b1f;color:#fff;font:600 14px sans-serif;text-align:center;box-shadow:0 1px 6px #0006;opacity:.92';
        host.attachShadow({ mode: 'closed' }).append(button);
        for (const t of [ 'pointerdown', 'mousedown', 'touchstart', 'touchend', 'click' ]) button.addEventListener(t, swap, { passive: false });
        visualViewport.addEventListener('resize', place);
        visualViewport.addEventListener('scroll', place);
    };
    const show = (e, mode) => {
        field = e;
        if (!host) build();
        caption(mode);
        if (!host.isConnected) document.documentElement.append(host);
        place();
    };
    const hide = () => { field = null; host?.remove(); };

    if (config.keyboard) {
        // Before the focus arrives where possible, so the right keyboard is first.
        document.addEventListener('pointerdown', e => { if (e.target instanceof HTMLInputElement) prepare(e.target); }, true);
        document.addEventListener('focusin', e => {
            const r = prepare(e.target);
            if (r?.offer) show(e.target, r.mode); else hide();
        }, true);
        // From one field to the next the button stays; what gets the focus decides.
        document.addEventListener('focusout', e => { if (!e.relatedTarget) hide(); }, true);
        // All that takes time is done before the first touch, while the page rests.
        const warm = () => {
            const e = document.querySelector('input:not([type]),input[type=text]');
            if (!e) return;
            look(e);
            if (!host) build();
            if (port && config.usual) usable(e);
        };
        const rest = () => (globalThis.requestIdleCallback ?? setTimeout)(warm);
        if (document.readyState === 'complete') rest(); else window.addEventListener('load', rest, { once: true });
        if (document.activeElement instanceof HTMLInputElement) prepare(document.activeElement);
    }

    // ---- What is usually typed here --------------------------------------

    const secrets = [ 'pass', 'pin', 'otp', 'tac', 'card', 'kad', 'csc', 'ic', 'nric', 'mykad', 'passport', 'pasport', 'ssn', 'secret', 'token', 'captcha' ];
    const secret = /passw|passcode|passphrase|pwd|laluan|cvv|cvc|one-?time|creditcard|cardn/i;
    // Once a password, always one: pages turn the type to text to show it.
    const hidden = new WeakSet();
    const labels = e => [ ...(e.labels ?? []) ].map(l => l.textContent.trim()).filter(t => t && t.length < 40).join(' ');
    const hints = e => [ e.name, e.id, e.placeholder, e.getAttribute('aria-label'), labels(e) ].join(' ');
    const usable = e => {
        if (e instanceof HTMLInputElement) {
            if (e.type === 'password') hidden.add(e);
            if (hidden.has(e) || !/^(?:text|email|url|tel)$/.test(e.type)) return false;
        } else if (!(e instanceof HTMLTextAreaElement)) return false;
        if (e.readOnly || e.disabled) return false;
        if (/\bcc-|one-time-code|password/.test(e.getAttribute('autocomplete') ?? '')) return false;
        if ((getComputedStyle(e).webkitTextSecurity || 'none') !== 'none') return false;
        const text = hints(e);
        return !secret.test(text) && !some(words(text), secrets);
    };
    const named = e => (e.name || labels(e) || e.getAttribute('aria-label') || e.placeholder || e.id || '').trim().replace(/\d+/g, '#').slice(0, 80);
    // Codes and amounts differ each time, and a wrong one is easily tapped.
    // Only what stands for "none" is worth offering there: "-", "tiada".
    const numbered = [ 'do', 'po', 'inv', 'ref', 'rujukan' ];
    const exact = e => {
        const r = look(e);
        if (some(words(hints(e)), numbered)) return true;
        return r ? r.code || r.mode !== 'text' : e.type === 'tel' || /numeric|decimal|tel/.test(e.inputMode) || some(words(hints(e)), codes);
    };
    const worth = (e, value) => {
        if (!value || value.length > 100 || /[\r\n]/.test(value)) return false;
        const digits = value.replace(/[\s-]/g, '');
        // Cards, identity cards, accounts.
        if (/^\d{9,}$/.test(digits)) return false;
        return !(/\d/.test(value) && (e.maxLength === 1 || exact(e)));
    };

    // Pictures of a site the user signs in to are nobody else's business.
    if (port) window.addEventListener('input', function told(e) {
        if (!e.isTrusted || e.target?.type !== 'password') return;
        window.removeEventListener('input', told, true);
        port.postMessage('{"t":"secret"}');
    }, true);

    if (port && config.usual) {
        let now = null, count = 0;
        const send = m => port.postMessage(JSON.stringify({ ...m, id: now.id }));
        const tell = () => { if (now.known) send({ t: 'text', text: now.e.value.slice(0, 101), typed: now.typed }); };
        const learn = () => {
            if (!now?.edited) return;
            now.edited = false;
            const value = now.e.value.trim();
            if (usable(now.e) && worth(now.e, value)) send({ t: 'learn', key: now.key, value });
        };
        const leave = () => {
            if (!now) return;
            learn();
            send({ t: 'gone' });
            now = null;
        };
        const enter = e => {
            if (now?.e === e) return;
            leave();
            if (!usable(e)) return;
            const key = named(e);
            if (!key) return;
            now = { e, key, id: `${Math.random()}/${++count}`, known: false, typed: false, edited: false };
            send({ t: 'at', key });
        };
        // The app shows its row at the foot of the page, by the switch above.
        const clear = () => {
            if (!now?.known) return;
            const v = visualViewport, at = now.e.getBoundingClientRect();
            if (at.bottom > v.offsetTop + v.height - 48 * Math.max(1, v.width / screen.width)) now.e.scrollIntoView({ block: 'center' });
        };
        const fill = text => {
            const { e } = now;
            if (document.activeElement !== e) e.focus();
            // As typing does, so that the page takes notice.
            e.select();
            if (!document.execCommand('insertText', false, text)) return;
            now.edited = true;
            now.typed = true;
            tell();
        };
        window.addEventListener('pointerdown', e => { if (e.target?.type === 'password') hidden.add(e.target); }, true);
        window.addEventListener('focusin', e => enter(e.target), true);
        window.addEventListener('focusout', leave, true);
        window.addEventListener('input', e => {
            if (!e.isTrusted || e.target !== now?.e) return;
            now.edited = now.typed = true;
            tell();
        }, true);
        // Before the page's own handlers, which may empty the field.
        window.addEventListener('keydown', e => { if (e.key === 'Enter' && e.isTrusted) learn(); }, true);
        window.addEventListener('submit', learn, true);
        window.addEventListener('pagehide', leave);
        visualViewport?.addEventListener('resize', clear);
        port.onmessage = e => {
            const m = JSON.parse(e.data);
            if (!now || m.id !== now.id) return;
            if (m.t === 'known') { now.known = true; tell(); clear(); } else if (m.t === 'fill') fill(m.text);
        };
        if (document.activeElement) enter(document.activeElement);
    }
    // ---- The field in the middle of the screen ---------------------------

    // The engine only brings a field just into view, often right above the
    // keyboard. It is moved once, when the room that is left is known.
    const typed = e => e instanceof HTMLTextAreaElement || e instanceof HTMLInputElement && !/^(?:button|submit|reset|image|checkbox|radio|range|color|file|hidden)$/.test(e.type);
    const wanted = () => { const e = document.activeElement; return e && typed(e) && !e.readOnly && !e.disabled ? e : null; };
    // Without the zoom of two fingers, which is no keyboard.
    const room = () => visualViewport.height * visualViewport.scale;
    let tall = 0, wide = 0, last = 0, timers = [], touched = false, spare = null;
    const measure = () => {
        last = room();
        if (wide !== innerWidth) { wide = innerWidth; tall = 0; }
        tall = Math.max(tall, last);
    };
    const later = (job, ...times) => { timers.forEach(clearTimeout); timers = times.map(t => setTimeout(job, t)); };
    // What stays on the screen by itself has its place.
    const stuck = e => { for (; e && e !== document.documentElement; e = e.parentElement) if (/fixed|sticky/.test(getComputedStyle(e).position)) return true; return false; };
    const middle = () => {
        const e = wanted();
        if (!e || stuck(e)) return;
        // A frame does not know what of it is on the screen; the engine does.
        if (globalThis.top !== globalThis) return e.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
        const v = visualViewport;
        const off = () => { const r = e.getBoundingClientRect(); return r.top + r.height / 2 - v.offsetTop - v.height / 2; };
        // Big ones the engine has to follow the caret in; near enough is no reason to move.
        if (e.getBoundingClientRect().height > v.height * .6 || Math.abs(off()) < v.height * .08) return;
        e.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
        // The last fields of a page have nothing below them to scroll to.
        const missing = Math.ceil(off());
        if (missing < v.height * .08) return;
        if (!spare) { spare = document.createElement('div'); spare.style.cssText = 'all:initial;display:block;width:1px;pointer-events:none'; spare.setAttribute('aria-hidden', 'true'); }
        spare.style.height = `${(parseFloat(spare.style.height) || 0) + missing}px`;
        if (!spare.isConnected) document.documentElement.append(spare);
        e.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
    };
    const leaveRoom = () => { if (spare) { spare.remove(); spare.style.height = '0'; } };
    if (globalThis.visualViewport) {
        measure();
        // A page that picks a field by itself as it opens stays at its top.
        for (const t of [ 'pointerdown', 'keydown' ]) window.addEventListener(t, e => { touched = touched || e.isTrusted; }, true);
        // A finger that scrolls knows better.
        window.addEventListener('touchmove', () => later(() => {}), { capture: true, passive: true });
        window.addEventListener('focusin', e => {
            if (!touched || !typed(e.target)) return;
            // After the tap has reached the page, or it would hit something else.
            // With no keyboard yet one is on its way; a scanner brings none, and
            // a frame is not told when it comes.
            if (tall - last > 120) later(middle, 80); else if (globalThis.top === globalThis) later(middle, 500); else later(middle, 500, 1000);
        }, true);
        window.addEventListener('focusout', () => setTimeout(() => { if (!wanted()) leaveRoom(); }, 400), true);
        visualViewport.addEventListener('resize', () => {
            const before = last;
            measure();
            if (touched && last < before - 40) later(middle, 60);
            else if (last > before + 40) later(leaveRoom, 60);
        });
    }

    if (config.late) document.documentElement.setAttribute('data-nazo-keys', '');
})();
