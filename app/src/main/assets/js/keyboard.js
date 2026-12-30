// Brings up the number pad for number fields that do not say they are, as in
// most business systems, and keeps what a scanner types as it was scanned.
// A small button by the keyboard switches between the pad and the letters;
// the choice is kept for that field.
// On the pages a business system has for hand-held scanners (`/pda/`) all that is
// typed becomes capitals, but not what one signs in with.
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

    const handheld = () => /(?:^|\/)pda(?:\/|$)/i.test(location.pathname);
    // Numbers of receiving notes, receiving records and return advices: digits only.
    // As the page calls the field, alone or two together, but with no number after it yet.
    const record = /^(?:gr[nra]\s*(?:no|num|number|id)\.?\s*(?:\/|,|or|atau)?\s*)+[:*\s]*$/i;
    const recordName = /^(?:(?:find|search|open|by|cari)[\s_-]*)*gr[nra](?:[\s_.-]*(?:no|num|number|id))?(?:\[.*\])?$/i;
    const recordPage = /\bby\s+gr[nra]\s*(?:no|num|number|id)\b/i;
    /** What stands right before `e`, where such pages have its name: the cell or column to the left. */
    const before = e => {
        for (let n = e, up = 0; n && up < 4; n = n.parentElement, up++) for (let b = n.previousSibling; b; b = b.previousSibling) {
            if (b.nodeType !== 1 && b.nodeType !== 3 || /^(?:SCRIPT|STYLE)$/.test(b.nodeName)) continue;
            // That belongs to another field.
            if (b.nodeType === 1 && (b.matches('input:not([type=hidden]),select,textarea') || b.querySelector('input:not([type=hidden]),select,textarea'))) return '';
            const text = b.textContent.trim().replace(/\s+/g, ' ');
            if (text) return text.length < 40 ? text : '';
        }
        return '';
    };
    /** The last of the text to be seen above `e`, however the page is built. */
    const above = e => {
        const walk = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
        walk.currentNode = e;
        let text = '';
        for (let n; text.length < 400 && (n = walk.previousNode());) if (n.data.trim() && n.parentNode.getClientRects().length) text = n.data.replace(/\s+/g, ' ') + ' ' + text;
        return text.replace(/\s+/g, ' ');
    };
    const recordField = (e, label) => {
        if (!handheld()) return false;
        if ([ e.name, e.id ].some(n => recordName.test(n)) || [ e.placeholder, e.getAttribute('aria-label') ?? '', label, before(e) ].some(t => record.test(t.trim()))) return true;
        // The only field of a page that says what it opens by.
        return [ ...document.querySelectorAll('input:not([type]),input[type=text]') ].filter(i => i.getClientRects().length).length === 1 && recordPage.test(above(e));
    };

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
        const code = some(all, codes), number = recordField(e, label);
        let mode = 'text';
        if (/\p{L}/u.test(e.value) || some(named, [ 'date', 'tarikh' ])) mode = 'text';
        else if (number) mode = 'numeric';
        else if (decimals.test(handlers)) mode = 'decimal';
        else if (integers.test(handlers) || digits.test(e.pattern)) mode = 'numeric';
        else if (some(all, amounts) && !some(all, others)) mode = 'decimal';
        const saved = keyOf(e) ? chosen()[keyOf(e)] : null;
        if (saved) mode = saved === 'text' ? 'text' : mode === 'text' ? 'decimal' : mode;
        const work = mode !== 'text' || code || !!saved || !!handlers.trim();
        return { mode, code, offer: work && (number || !some(all, personal)) };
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
        button.style.cssText = 'all:initial;box-sizing:border-box;width:52px;height:36px;border-radius:18px;background:' + (config.accent || '#1b1b1f') + ';color:#fff;font:600 14px sans-serif;text-align:center;box-shadow:0 1px 6px #0006;opacity:.92';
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
    const account = /user[\s_-]?(?:name|id)|log[\s_-]?in|nama pengguna/i;
    const isWord = e => e instanceof HTMLInputElement && (e.type === 'password' || hidden.has(e));
    const seen = e => e.isConnected && e.getClientRects().length > 0 && getComputedStyle(e).visibility !== 'hidden';
    // Fields of a form or, for `null`, those that are in none.
    const inputs = form => form ? [ ...form.elements ].filter(e => e instanceof HTMLInputElement) : [ ...document.querySelectorAll('input') ].filter(e => !e.form);
    const beside = e => inputs(e.form).some(i => isWord(i) && seen(i));
    const usable = e => {
        if (e instanceof HTMLInputElement) {
            if (e.type === 'password') hidden.add(e);
            if (hidden.has(e) || !/^(?:text|email|url|tel)$/.test(e.type)) return false;
        } else if (!(e instanceof HTMLTextAreaElement)) return false;
        if (e.readOnly || e.disabled) return false;
        if (/\bcc-|one-time-code|password/.test(e.getAttribute('autocomplete') ?? '')) return false;
        if ((getComputedStyle(e).webkitTextSecurity || 'none') !== 'none') return false;
        const text = hints(e);
        // Who signs in is not for the list either, which is in the phone's backup.
        if (account.test(text) || /\busername\b/.test(e.getAttribute('autocomplete') ?? '') || beside(e)) return false;
        return !secret.test(text) && !some(words(text), secrets);
    };

    // ---- Capitals on the pages for hand-held scanners --------------------

    // Letter by letter, so that none becomes two and the caret stays where it was.
    const upper = s => [ ...s ].map(c => { const u = c.toUpperCase(); return u.length === c.length ? u : c; }).join('');
    const capital = e => {
        if (!handheld() || e.readOnly || e.disabled) return false;
        if (e instanceof HTMLInputElement ? !/^(?:text|search)$/.test(e.type) || hidden.has(e) || beside(e) : !(e instanceof HTMLTextAreaElement)) return false;
        const text = (e.getAttribute('autocomplete') ?? '') + ' ' + hints(e);
        return !account.test(text) && !secret.test(text) && !/\busername\b|captcha/i.test(text) && (getComputedStyle(e).webkitTextSecurity || 'none') === 'none';
    };
    /** Whether the page was told of the capitals, and need not be told of what was typed. */
    const raise = e => {
        const value = e.value, up = upper(value);
        if (up === value || !capital(e)) return false;
        const from = e.selectionStart, to = e.selectionEnd;
        let told = false;
        if (document.activeElement === e) {
            e.select();
            // As typing does: else the page would not hear of a change when the field is left.
            told = document.execCommand('insertText', false, up);
        }
        if (!told) Object.getOwnPropertyDescriptor(Object.getPrototypeOf(e), 'value').set.call(e, up);
        // The page may have made something else of it, or emptied the field.
        if (e.value === up) e.setSelectionRange(from, to);
        return told;
    };
    // The keyboard comes with capitals, so that hardly anything is left to change.
    const ask = e => { if (/^(?:INPUT|TEXTAREA)$/.test(e.target?.tagName) && capital(e.target)) e.target.setAttribute('autocapitalize', 'characters'); };
    window.addEventListener('pointerdown', ask, true);
    window.addEventListener('focusin', ask, true);
    const edited = new WeakSet();
    window.addEventListener('input', e => {
        const f = e.target;
        if (!e.isTrusted || !(f instanceof HTMLInputElement || f instanceof HTMLTextAreaElement)) return;
        edited.add(f);
        // A word the keyboard is still at must be left alone, or its letters come twice.
        if (!e.isComposing && raise(f)) e.stopImmediatePropagation();
    }, true);
    window.addEventListener('compositionend', e => { if (edited.has(e.target)) raise(e.target); }, true);
    // Whatever slipped through, before the page reads it.
    window.addEventListener('keydown', e => { if (e.key === 'Enter' && !e.isComposing && edited.has(e.target)) raise(e.target); }, true);
    window.addEventListener('change', e => { if (edited.has(e.target)) raise(e.target); }, true);

    // ----------------------------------------------------------------------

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

    let usualSaid = null, loginSaid = null;
    if (port) port.onmessage = e => { const m = JSON.parse(e.data); (m.t === 'login' ? loginSaid : usualSaid)?.(m); };
    if (port) window.addEventListener('pointerdown', e => { if (e.target?.type === 'password') hidden.add(e.target); }, true);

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
        const fill = said => {
            const { e } = now, text = capital(e) ? upper(said) : said;
            if (document.activeElement !== e) e.focus();
            // As typing does, so that the page takes notice.
            e.select();
            if (!document.execCommand('insertText', false, text)) return;
            now.edited = true;
            now.typed = true;
            tell();
        };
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
        usualSaid = m => {
            if (!now || m.id !== now.id) return;
            if (m.t === 'known') { now.known = true; tell(); clear(); } else if (m.t === 'fill') fill(m.text);
        };
        if (document.activeElement) enter(document.activeElement);
    }

    // ---- Signing in ------------------------------------------------------

    // Tells the app that there is a form to sign in with, and what was typed
    // in it when it is sent. The app asks the user before it keeps anything, and
    // sends a password only when they tap one. Never in a frame: another site
    // may have put it there, out of sight.
    if (port && config.logins && globalThis.top === globalThis) {
        const post = m => port.postMessage(JSON.stringify(m));
        const hint = e => (e.getAttribute('autocomplete') ?? '') + ' ' + hints(e);
        const other = /\bcc-|cvv|cvc|csc|card|\botp\b|\btac\b|one-?time|captcha/i;
        const who = /user|log.?in|e-?mail|account|akaun|pengguna|staff|\bid\b/i;
        // With two passwords it is a form to choose a new one.
        const box = form => {
            const all = inputs(form), found = all.filter(e => isWord(e) && !e.disabled && seen(e));
            if (found.length !== 1 || all.some(e => /\bcc-/.test(e.getAttribute('autocomplete') ?? '')) || other.test(hint(found[0]))) return null;
            const word = found[0];
            const before = all.slice(0, all.indexOf(word)).filter(e => !isWord(e) && !e.disabled && /^(?:text|email|tel|url|number)$/.test(e.type) && !other.test(hint(e)));
            const shown = before.filter(seen);
            const name = before.filter(e => /\busername\b/.test(e.getAttribute('autocomplete') ?? '')).pop() ?? shown.filter(e => who.test(hint(e))).pop() ?? shown.pop() ?? null;
            return { word, name };
        };
        const any = () => { const e = [ ...document.querySelectorAll('input[type=password]') ].find(seen); return e ? box(e.form) : null; };

        // As typed: some pages turn it into something else before it is sent.
        const typed = new WeakMap();
        let last = '', at = 0, watch = 0;
        const going = b => {
            const word = b && typed.get(b.word);
            if (!word) return;
            const user = b.name?.value.trim() ?? '';
            const same = JSON.stringify([ user, word ]);
            // The tap on the button and the form that it sends are one.
            if (same === last && Date.now() - at < 1000) return;
            last = same;
            at = Date.now();
            post({ t: 'login', user, word });
            // Pages that sign in without loading another take the form away.
            clearInterval(watch);
            let n = 0;
            watch = setInterval(() => {
                if (!seen(b.word)) post({ t: 'login-in' }); else if (++n < 60) return;
                clearInterval(watch);
            }, 500);
        };
        window.addEventListener('input', e => { if (e.isTrusted && isWord(e.target)) { hidden.add(e.target); typed.set(e.target, e.target.value); } }, true);
        window.addEventListener('submit', e => { if (e.target instanceof HTMLFormElement) going(box(e.target)); }, true);
        window.addEventListener('keydown', e => { if (e.key === 'Enter' && e.isTrusted && e.target instanceof HTMLInputElement) going(box(e.target.form)); }, true);
        window.addEventListener('click', e => {
            const b = e.isTrusted && e.target instanceof Element && e.target.closest('button,input,a,[role=button],[onclick]');
            if (!b || b instanceof HTMLInputElement && !/^(?:submit|button|image)$/.test(b.type)) return;
            // A link that only leads elsewhere.
            if (b instanceof HTMLAnchorElement && !/^(?:#|javascript:|$)/i.test(b.getAttribute('href') ?? '')) return;
            const form = b.form ?? b.closest('form');
            going(box(form) ?? (form ? null : any()));
        }, true);

        let now = null, count = 0;
        const gone = () => { if (now) post({ t: 'login-gone', id: now.id }); now = null; };
        const offer = b => {
            if (!b || now && now.word === b.word && now.name === b.name) return;
            now = { ...b, id: `${Math.random()}/${++count}` };
            post({ t: 'login-at', id: now.id });
        };
        window.addEventListener('focusin', e => {
            const f = e.target;
            if (!(f instanceof HTMLInputElement || f instanceof HTMLTextAreaElement)) return;
            const b = f instanceof HTMLInputElement ? box(f.form) : null;
            if (b && (b.name === f || b.word === f)) offer(b); else if (now && f !== now.name && f !== now.word) gone();
        }, true);
        window.addEventListener('pagehide', gone);
        window.addEventListener('pageshow', () => offer(any()));
        if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', () => offer(any()), { once: true }); else offer(any());

        const put = (e, text) => {
            if (!e || !text || e.disabled || e.value === text || !seen(e)) return;
            e.focus();
            e.select();
            // As typing does, so that the page takes notice.
            if (document.execCommand('insertText', false, text) && e.value === text) return;
            Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(e, text);
            for (const t of [ 'input', 'change' ]) e.dispatchEvent(new Event(t, { bubbles: true }));
        };

        // What signs in, by what is written on it. A wrong guess may send
        // something else, so when in doubt nothing is pressed.
        const enters = /log.?(?:in|on)\b|sign.?(?:in|on)\b|masuk|submit|hantar|\benter\b|continue|teruskan/i;
        const strays = /forg[eo]t|lupa|reset|regist|daftar|sign.?up|create|google|facebook|apple|microsoft|\bsso\b|\bqr\b|cancel|batal|clear|show|hide|lihat|tunjuk|sorok|search|cari/i;
        const written = e => [ e.innerText, e.value, e.getAttribute('aria-label'), e.title, e.id, e.name ].filter(t => typeof t === 'string').join(' ');
        const after = (a, b) => (a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING) !== 0;
        const button = word => {
            const form = word.form;
            const all = [ ...document.querySelectorAll('button,input[type=submit],input[type=image],input[type=button],[role=button],a[onclick],a[href^="javascript:"],a[href="#"]') ]
                .filter(b => (b.form ?? b.closest('form')) === form && after(word, b) && seen(b) && !strays.test(written(b)));
            const sends = all.filter(b => b.form && /^(?:submit|image)$/.test(b.type));
            return sends.find(b => enters.test(written(b))) ?? all.find(b => enters.test(written(b))) ?? (sends.length === 1 ? sends[0] : null);
        };
        // Something the user still has to fill in: a branch, a code, "I am not a robot".
        const missing = ({ name, word }, b) => {
            const form = word.form, from = name ?? word;
            const fields = [ ...(form ? form.elements : document.querySelectorAll('input,select,textarea')) ].filter(e => form || !e.form);
            return fields.find(e => {
                if (/^(?:g-recaptcha|h-captcha|cf-turnstile)-response$/.test(e.name)) return !e.value && !e.closest('.grecaptcha-badge,[data-size=invisible]');
                if (e.disabled || e.readOnly || !seen(e)) return false;
                if (form && !form.noValidate && e.willValidate && !e.validity.valid) return true;
                const asks = e instanceof HTMLSelectElement || e instanceof HTMLInputElement && /^(?:text|email|tel|url|number)$/.test(e.type);
                return asks && !e.value.trim() && (e === from || after(from, e)) && (!b || after(e, b));
            });
        };
        const enter = (b, user, word) => {
            const same = () => now === b && seen(b.word) && b.word.value === word && (!user || !b.name || b.name.value.trim().toLowerCase() === user.toLowerCase());
            let n = 0;
            const wait = setInterval(() => {
                // Pages often allow the button only a moment after both are filled in.
                const press = same() ? button(b.word) : null;
                if (same() && ++n < 20 && (!press || press.disabled || press.getAttribute('aria-disabled') === 'true')) return;
                clearInterval(wait);
                if (!press || press.disabled) return;
                const form = b.word.form;
                const to = press.formAction || form?.action;
                if (location.protocol === 'https:' && form && /^http:/i.test(typeof to === 'string' ? to : '')) return;
                // The page has cut nothing off, but would not take more than this either.
                if ([ b.name, b.word ].some(f => f && f.maxLength >= 0 && f.value.length > f.maxLength)) return;
                const left = missing(b, press);
                if (left) return left.focus();
                // Leaving the field is what some pages wait for, and the keyboard goes.
                b.word.blur();
                press.click();
            }, 100);
        };
        let entered = 0;
        loginSaid = m => {
            if (!now || m.id !== now.id) return;
            const { name, word } = now;
            put(name, m.user);
            put(word, m.word);
            // Two quick taps are one sign-in: some sites count them.
            if (!m.enter || Date.now() - entered < 3000) return;
            entered = Date.now();
            enter(now, m.user, m.word);
        };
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
    // A page made for a big screen is shown small. The app makes it larger, as
    // two fingers would, until what is typed can be read; it is the only one
    // that can. A frame of the same site knows how large it all is, too.
    const glass = (() => { try { return globalThis.top.visualViewport; } catch { return null; } })();
    const letters = e => parseFloat(getComputedStyle(e).fontSize) * screen.width / glass.width;
    // Only where more than the width of the screen is shown: a page made for a phone has the letters it wants.
    const tiny = e => glass && port && glass.width > screen.width * 1.15 && letters(e) < 12;
    let growing = null;
    const follow = () => { const e = growing; e?.scrollIntoView({ block: 'center', inline: e.getBoundingClientRect().width > glass.width * .95 ? 'start' : 'center', behavior: 'instant' }); };
    const grow = e => {
        const now = letters(e), all = glass.width * .94 / e.getBoundingClientRect().width;
        // A wide field is rather shown whole, as long as it can be read.
        const goal = now * Math.min(16 / now, Math.max(all, 13 / now), 6);
        // Told as the size to end at: some engines make a field larger by themselves meanwhile.
        const ask = () => port.postMessage(JSON.stringify({ t: 'zoom', to: goal / letters(e) * screen.width / glass.width }));
        growing = e;
        follow();
        ask();
        const end = () => { if (growing !== e) return; follow(); growing = null; if (wanted() === e) middle(true); };
        setTimeout(() => {
            // Not there on a slow phone, or past it: once more.
            if (growing !== e || Math.abs(Math.log(goal / letters(e))) < .12) return end();
            ask();
            setTimeout(end, 450);
        }, 450);
    };
    const middle = grown => {
        const e = wanted();
        if (e && grown !== true && tiny(e)) return grow(e);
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
        window.addEventListener('touchmove', () => { growing = null; later(() => {}); }, { capture: true, passive: true });
        window.addEventListener('focusin', e => {
            if (!touched || !typed(e.target)) return;
            // After the tap has reached the page, or it would hit something else.
            // With no keyboard yet one is on its way; a scanner brings none, and
            // a frame is not told when it comes.
            if (tall - last > 120) later(middle, 80); else if (globalThis.top === globalThis) later(middle, 500); else later(middle, 500, 1000);
        }, true);
        window.addEventListener('focusout', () => setTimeout(() => { if (!wanted()) leaveRoom(); }, 400), true);
        // Tapped again after it was made small with two fingers.
        window.addEventListener('click', e => { if (e.isTrusted && tall - last > 120 && e.target === wanted() && tiny(e.target)) later(middle, 80); }, true);
        glass?.addEventListener('resize', follow);
        visualViewport.addEventListener('resize', () => {
            const before = last;
            measure();
            if (touched && last < before - 40) later(middle, 60);
            else if (last > before + 40) later(leaveRoom, 60);
        });
    }

    if (config.late) document.documentElement.setAttribute('data-nazo-keys', '');
})();
