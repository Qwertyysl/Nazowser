// Brings up the number pad for number fields that do not say they are, as in
// most business systems, and keeps what a scanner types as it was scanned.
// A small button by the keyboard switches between the pad and the letters;
// the choice is kept for that field.
(() => {
    const config = /*CONFIG*/{};
    if (!config.keyboard || document.documentElement?.hasAttribute('data-nazo-keys')) return;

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
    const chosen = () => { try { return JSON.parse(localStorage.getItem(store)) ?? {}; } catch { return {}; } };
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
    const caption = mode => { button.textContent = mode === 'text' ? '123' : 'ABC'; button.setAttribute('aria-label', mode === 'text' ? 'Papan nombor' : 'Papan huruf'); };
    const swap = ev => {
        // Without this the field would lose the focus, and the keyboard with it.
        ev.preventDefault();
        ev.stopImmediatePropagation();
        if (ev.type !== 'pointerdown' || !field) return;
        const mode = field.getAttribute('inputmode') ? 'text' : 'decimal';
        set(field, mode);
        caption(mode);
        const key = keyOf(field);
        if (key) try { localStorage.setItem(store, JSON.stringify({ ...chosen(), [key]: mode === 'text' ? 'text' : 'number' })); } catch {}
    };
    const show = (e, mode) => {
        field = e;
        if (!host) {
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
        }
        caption(mode);
        if (!host.isConnected) document.documentElement.append(host);
        place();
    };
    const hide = () => { field = null; host?.remove(); };

    // Before the focus arrives where possible, so the right keyboard is first.
    document.addEventListener('pointerdown', e => { if (e.target instanceof HTMLInputElement) prepare(e.target); }, true);
    document.addEventListener('focusin', e => {
        const r = prepare(e.target);
        if (r?.offer) show(e.target, r.mode); else hide();
    }, true);
    document.addEventListener('focusout', hide, true);
    if (document.activeElement instanceof HTMLInputElement) prepare(document.activeElement);
    if (config.late) document.documentElement.setAttribute('data-nazo-keys', '');
})();
