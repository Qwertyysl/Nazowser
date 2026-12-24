// Finds what stands in a list more than once, such as an item that was scanned
// twice. Nothing is known of the page: the list is the longest run of alike rows
// that carry names. Called with "find" (and a column), "go" (group, which) or "clear".
(function (what, a, b) {
    const key = Symbol.for('nazo.twice');
    const old = window[key];
    const SKIP = /^(SELECT|BUTTON|TEXTAREA|SCRIPT|STYLE|NOSCRIPT|TEMPLATE|OPTION|SVG)$/i;
    const NAME = /desc|name|nama|barang|product|produk|item|keterangan/i;
    const OTHER = /code|kod|\bno\b|\bid\b|sku|qty|quantity|kuantiti|uom|user|\bby\b|date|tarikh|location|lokasi|categ|brand|vendor|dep|price|harga|total/i;
    const WHEN = /\d{1,2}[:.]\d{2}|\d{1,4}[-/]\d{1,2}[-/]\d{1,4}/;
    const COLORS = [ '#ffe08a', '#a8e6b0', '#a9d3ff', '#ffc0cb', '#d9c2ff', '#ffcba4' ];

    const clear = () => {
        for (const [ e, style ] of old?.marked ?? []) if (style === null) e.removeAttribute('style'); else e.setAttribute('style', style);
        delete window[key];
    };
    if (what === 'clear') return clear();

    if (what === 'go') {
        const rows = old?.groups[a]?.rows;
        if (!rows) return null;
        const row = rows[b % rows.length];
        // The page may have drawn its list anew since.
        if (!row.isConnected) return null;
        for (const g of old.groups) for (const r of g.rows) r.style.outline = '';
        row.style.setProperty('outline', '3px solid #d32f2f', 'important');
        row.style.setProperty('outline-offset', '-3px', 'important');
        // The app's own list covers the lower half.
        row.style.scrollMarginTop = '22vh';
        row.scrollIntoView({ block: 'start', behavior: 'smooth' });
        return b % rows.length;
    }

    clear();
    const seen = e => e.getClientRects().length > 0;
    /** The lines of text a person sees in `e`. */
    const lines = e => {
        let out = '';
        const walk = n => {
            if (n.nodeType === 3) { out += n.data.replace(/\s+/g, ' '); return; }
            if (n.nodeType !== 1 || SKIP.test(n.tagName)) return;
            if (n.tagName === 'BR') { out += '\n'; return; }
            if (!n.firstChild || !seen(n)) return;
            const block = !/^inline/.test(getComputedStyle(n).display);
            if (block) out += '\n';
            n.childNodes.forEach(walk);
            if (block) out += '\n';
        };
        e.childNodes.forEach(walk);
        return out.split('\n').map(s => s.trim()).filter(s => /[\p{L}\p{N}]/u.test(s));
    };
    const same = s => s.toLowerCase().replace(/\s+/g, ' ').trim();
    const letters = s => (s.match(/\p{L}/gu) ?? []).length;

    /** `rows`: elements, `cells(row)`: [column, element] pairs. */
    const study = (rows, cells, titles, worth) => {
        const columns = new Map();
        const data = rows.map(row => {
            const own = new Map();
            for (const [ i, cell ] of cells(row)) lines(cell).slice(0, 12).forEach((text, k) => own.set(`${i}.${k}`, text));
            return { row, own };
        }).filter(d => d.own.size);
        if (data.length < 2) return null;
        for (const { own } of data) for (const [ at, text ] of own) {
            if (!columns.has(at)) columns.set(at, []);
            columns.get(at).push(text);
        }
        const found = [];
        for (const [ at, all ] of columns) {
            const different = new Set(all.map(same)).size;
            // The same label in every row.
            if (all.length > 3 && different === 1) continue;
            if (all.length < 2 || all.length < data.length / 4) continue;
            const [ i, k ] = at.split('.');
            const title = titles[i] ?? '';
            const named = all.filter(s => letters(s) >= 3).length / all.length;
            const long = Math.min(all.reduce((n, s) => n + s.length, 0) / all.length, 40) / 40;
            // Who scanned it and when differs in every row, but names nothing.
            const when = all.filter(s => WHEN.test(s)).length / all.length;
            let score = (1 - .9 * when) * all.length / data.length * (.05 + named) * (.1 + long) * Math.min(1, .3 + different / all.length);
            const sure = NAME.test(title) && !OTHER.test(title);
            if (sure) score *= 3; else if (OTHER.test(title)) score *= .3;
            found.push({ at, score, sure, named: named >= .5 && when < .5 && !OTHER.test(title) && different >= Math.max(2, all.length / 3), title: k === '0' && title ? title : all[0].slice(0, 28), different, count: all.length });
        }
        if (!found.length) return null;
        found.sort((x, y) => y.score - x.score);
        return { data, found, worth: worth * found[0].score * Math.sqrt(data.length) };
    };

    const documents = [];
    const collect = d => {
        documents.push(d);
        d.querySelectorAll('iframe,frame').forEach(f => { try { if (f.contentDocument && seen(f)) collect(f.contentDocument); } catch {} });
    };
    collect(document);
    const studies = [];
    for (const d of documents) {
        const inner = [ ...d.querySelectorAll('table') ].filter(t => !t.querySelector('table'));
        for (const table of inner) {
            const place = row => { let i = 0; return [ ...row.cells ].map(c => { const at = i; i += c.colSpan; return [ at, c ]; }); };
            const all = [ ...table.rows ].filter(seen);
            const head = all.find(r => r.cells.length > 1 && (r.parentNode.tagName === 'THEAD' || [ ...r.cells ].every(c => c.tagName === 'TH')))
                ?? all.slice(0, 2).find(r => r.cells.length > 1 && [ ...r.cells ].some(c => NAME.test(c.textContent) && c.textContent.trim().length < 24 && !/\d/.test(c.textContent)));
            const titles = {};
            if (head) for (const [ i, c ] of place(head)) titles[i] = lines(c).join(' ').slice(0, 28);
            const text = head && same(head.textContent);
            studies.push(study(all.filter(r => r !== head && r.parentNode.tagName !== 'THEAD' && r.parentNode.tagName !== 'TFOOT' && same(r.textContent) !== text), place, titles, 1));
        }
        // Lists made without a table.
        const lists = [];
        for (const e of d.body?.querySelectorAll('*') ?? []) {
            if (e.childElementCount < 3 || /^(TABLE|TBODY|THEAD|TFOOT|TR|SELECT|DL|SVG|HEAD|P)$/i.test(e.tagName) || e.closest('nav,select,svg')) continue;
            const kinds = new Map();
            for (const c of e.children) if (!SKIP.test(c.tagName) && !/^(BR|HR|INPUT|IMG|IFRAME|LINK)$/.test(c.tagName) && seen(c)) kinds.set(c.tagName, [ ...kinds.get(c.tagName) ?? [], c ]);
            const most = [ ...kinds.values() ].sort((x, y) => y.length - x.length)[0];
            if (most?.length >= 3) lists.push(most);
        }
        for (const rows of lists.sort((x, y) => y.length - x.length).slice(0, 25)) studies.push(study(rows, r => [ [ 0, r ] ], {}, .5));
    }
    const best = studies.filter(Boolean).sort((x, y) => y.worth - x.worth)[0];
    if (!best) return { rows: 0, by: '', columns: [], groups: [] };

    // Saying "nothing twice" of the wrong column would be the worst answer, so a
    // guess that finds nothing gives way to the next column that reads like names.
    const first = best.found[0];
    const chosen = best.found.find(c => a && c.title === a)
        ?? (first.sure || first.different < first.count ? first : best.found.find(c => c.named && c.different < c.count) ?? first);
    const groups = new Map();
    best.data.forEach(({ row, own }, n) => {
        const name = own.get(chosen.at);
        if (!name) return;
        const k = same(name);
        if (!groups.has(k)) groups.set(k, { name, rows: [], at: [] });
        groups.get(k).rows.push(row);
        groups.get(k).at.push(n + 1);
    });
    const twice = [ ...groups.values() ].filter(g => g.rows.length > 1);
    const marked = [];
    twice.forEach((g, n) => g.rows.forEach(row => {
        for (const e of [ row, ...row.cells ?? [] ]) {
            marked.push([ e, e.getAttribute('style') ]);
            e.style.setProperty('background', COLORS[n % COLORS.length], 'important');
            e.style.setProperty('color', '#111', 'important');
        }
    }));
    Object.defineProperty(window, key, { value: { groups: twice, marked }, configurable: true });
    const options = best.found.filter(c => c === chosen || c.different > 1).slice(0, 6).map(c => c.title);
    return { rows: best.data.length, by: chosen.title, columns: [ ...new Set(options) ], groups: twice.map((g, n) => ({ name: g.name, at: g.at, color: COLORS[n % COLORS.length] })) };
})
