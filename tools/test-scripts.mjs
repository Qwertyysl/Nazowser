// Runs the injected scripts in Chromium against made-up YouTube pages:
//   (cd rust && NAZO_DUMP=/tmp/yt cargo test --test filters)
//   node tools/test-scripts.mjs /tmp/yt
import { createRequire } from 'node:module';
import { execSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';

const require = createRequire(import.meta.url);
let chromium;
try { ({ chromium } = require('playwright')); } catch { ({ chromium } = require(execSync('npm root -g').toString().trim() + '/playwright')); }
const js = name => readFileSync(new URL(`../app/src/main/assets/js/${name}.js`, import.meta.url), 'utf8');
const scriptlets = host => readFileSync(`${process.argv[2]}/${host}.js`, 'utf8');
const config = { blocking: true, background: true, saver: true, ahead: true, maxHeight: 720, noAv1: true, noVp9: true, sponsor: true, cosmetics: true };
const withConfig = s => s.replace('/*CONFIG*/{}', JSON.stringify(config));

const reply = {
    playabilityStatus: { status: 'OK' }, videoDetails: { videoId: 'dQw4w9WgXcQ', title: 'Uji' }, streamingData: { formats: [ { itag: 18 } ] },
    adPlacements: [ { adPlacementRenderer: {} } ], adSlots: [ { adSlotRenderer: {} } ], playerAds: [ {} ],
};
// One minute of quiet tone, 8-bit mono at 8 kHz.
const wav = (() => {
    const n = 8000 * 60, b = Buffer.alloc(44 + n);
    b.write('RIFF', 0); b.writeUInt32LE(36 + n, 4); b.write('WAVEfmt ', 8); b.writeUInt32LE(16, 16); b.writeUInt16LE(1, 20); b.writeUInt16LE(1, 22);
    b.writeUInt32LE(8000, 24); b.writeUInt32LE(8000, 28); b.writeUInt16LE(1, 32); b.writeUInt16LE(8, 34); b.write('data', 36); b.writeUInt32LE(n, 40);
    for (let i = 0; i < n; i++) b[44 + i] = 128 + 4 * Math.sin(i / 5);
    return b;
})();
const html = `<!doctype html><title>Uji</title><script>var ytInitialPlayerResponse = ${JSON.stringify(reply)};</script>
<div id=movie_player class="html5-video-player"><video></video></div><div class=iklan>iklan</div>
<script>
  window.quality = []; movie_player.setPlaybackQualityRange = (...a) => quality.push(a); movie_player.getVideoData = () => ({ video_id: 'dQw4w9WgXcQ' });
  window.seen = 0; document.addEventListener('visibilitychange', () => seen++);
  window.ready = fetch('/a.wav').then(r => r.blob()).then(b => { document.querySelector('video').src = URL.createObjectURL(b); });
</script>`;

const browser = await chromium.launch({ args: [ '--autoplay-policy=no-user-gesture-required' ] });
const open = async (inject, page) => {
    const context = await browser.newContext();
    const p = await context.newPage();
    const errors = [];
    p.on('pageerror', e => errors.push(e.message));
    await p.route('**/*', r => {
        const path = new URL(r.request().url()).pathname;
        if (path === '/a.wav') return r.fulfill({ contentType: 'audio/wav', body: wav });
        if (path.startsWith('/youtubei/')) return r.fulfill({ contentType: 'application/json', body: JSON.stringify(reply) });
        return r.fulfill({ contentType: 'text/html', headers: { 'Content-Security-Policy': "style-src 'none'" }, body: html });
    });
    if (inject) {
        await p.addInitScript(`globalThis.sent = []; globalThis.port = { postMessage: m => {
            m = JSON.parse(m); sent.push(m);
            const say = o => setTimeout(() => port.onmessage({ data: JSON.stringify(o) }));
            if (m.t === 'page') say({ t: 'cosmetics', css: '.iklan{display:none!important}', procedural: [], generic: true, exceptions: [], longest: 30 });
            if (m.t === 'generic') say({ t: 'css', css: m.starts[0].some(h => h.startsWith('https://slot.example/')) ? '[href^="https://slot.example/"]{display:none!important}\\n' : '' });
            if (m.t === 'segments') say({ t: 'segments', id: m.id, list: [ { start: 2, end: 20, category: 'sponsor' }, { start: 21, end: 30, category: 'intro' } ] });
        } }; globalThis.nazo = port;`);
        for (const s of [ withConfig(js('page')), withConfig(js('content')), scriptlets(new URL(page).host) ]) await p.addInitScript({ content: s });
    }
    await p.goto(page);
    await p.evaluate(() => ready);
    return { p, errors };
};
const ads = p => p.evaluate(async () => {
    const has = o => [ 'adPlacements', 'adSlots', 'playerAds' ].filter(k => o[k] !== undefined && o[k]?.length !== 0);
    const url = 'https://' + location.host + '/youtubei/v1/player?prettyPrint=false';
    const viaFetch = await (await fetch(new Request(url, { method: 'POST', body: '{}' }))).json();
    const viaXhr = await new Promise(done => { const x = new XMLHttpRequest(); x.open('POST', url); x.onload = () => done(JSON.parse(x.responseText)); x.send('{}'); });
    return { page: has(ytInitialPlayerResponse), fetch: has(viaFetch), xhr: has(viaXhr), ok: [ ytInitialPlayerResponse, viaFetch, viaXhr ].every(o => o.playabilityStatus.status === 'OK' && o.streamingData.formats.length === 1) };
});

const watch = 'https://m.youtube.com/watch?v=dQw4w9WgXcQ';
const clean = { page: [], fetch: [], xhr: [], ok: true };
const checks = {
    async 'the made-up page has ads without us'() {
        const { p } = await open(false, watch);
        const a = await ads(p);
        assert.equal(a.page.length + a.fetch.length + a.xhr.length, 9);
    },
    async 'ads are removed, the video is not'() {
        const { p, errors } = await open(true, watch);
        assert.deepEqual(await ads(p), clean);
        assert.deepEqual(errors, []);
        assert.deepEqual(await p.evaluate(() => [ typeof safeSelf, typeof setConstant, typeof scriptletGlobals ]), [ 'undefined', 'undefined', 'undefined' ]);
    },
    async 'the same on the desktop site'() {
        const { p, errors } = await open(true, watch.replace('//m.', '//www.'));
        // uBO leaves `playerAds` in later responses here: alone it shows nothing.
        const a = await ads(p);
        for (const k of [ 'fetch', 'xhr' ]) a[k] = a[k].filter(x => x !== 'playerAds');
        assert.deepEqual(a, clean);
        assert.deepEqual(errors, []);
    },
    async 'elements hide despite the page policy; port is out of reach'() {
        const { p } = await open(true, watch);
        await p.waitForFunction(() => getComputedStyle(document.querySelector('.iklan')).display === 'none', null, { timeout: 5000 });
        assert.equal(await p.evaluate(() => typeof nazo), 'undefined');
    },
    async 'links to ads hide by what the engine says, each asked about once'() {
        const { p } = await open(true, watch);
        const gone = id => p.waitForFunction(id => { const e = document.getElementById(id); return e && !e.offsetHeight; }, id, { timeout: 3000, polling: 20 });
        const add = (id, href) => p.evaluate(([ id, href ]) => {
            const d = document.createElement('div');
            d.innerHTML = `<a id=${id} href="${href}" title="Buka laman ini sekarang juga dan menang">x</a>`;
            document.body.append(d);
        }, [ id, href ]);
        await add('a1', 'https://slot.example/satu');
        await gone('a1');
        // A harmless link that turns into one.
        await add('a2', 'https://baik.example/');
        await p.waitForTimeout(1300);
        assert.ok(await p.evaluate(() => document.getElementById('a2').offsetHeight > 0));
        await p.evaluate(() => { document.getElementById('a2').href = 'https://slot.example/dua'; });
        await gone('a2');
        const asked = await p.evaluate(() => sent.filter(m => m.t === 'generic').map(m => m.starts));
        const all = i => asked.flatMap(s => s[i]);
        for (const i of [ 0, 1, 2 ]) assert.equal(new Set(all(i)).size, all(i).length, 'nothing twice');
        assert.deepEqual(all(1), [ 'Buka laman ini sekarang juga d' ], 'no more than the rules need');
    },
    async 'the site a link leads to is told as the finger comes down'() {
        const { p } = await open(true, watch);
        await p.evaluate(() => {
            const d = document.createElement('div');
            d.innerHTML = '<p><a id=n1 href="https://lain.example/a?b=1"><b>pautan</b></a><p><a id=n2 href="/sini">sini</a><p><a id=n3 href="tel:123">tel</a>';
            document.body.prepend(d);
            addEventListener('click', e => e.preventDefault(), true);
        });
        for (const id of [ '#n1 b', '#n2', '#n3' ]) await p.click(id);
        await p.evaluate(() => document.getElementById('n1').dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, composed: true })));
        assert.deepEqual(await p.evaluate(() => sent.filter(m => m.t === 'near')), [ { t: 'near', url: 'https://lain.example' } ]);
    },
    async 'sponsor and intro are skipped once'() {
        const { p } = await open(true, watch);
        await p.evaluate(() => { const v = document.querySelector('video'); window.jumps = []; let last = 0; v.addEventListener('seeking', () => jumps.push([ last, v.currentTime ])); v.addEventListener('timeupdate', () => { last = v.currentTime; }); return v.play(); });
        await p.waitForFunction(() => sent.filter(m => m.t === 'skipped').length === 2, null, { timeout: 15000 });
        const jumps = await p.evaluate(() => jumps);
        assert.equal(Math.round(jumps[0][1]), 20);
        assert.equal(Math.round(jumps[1][1]), 30);
        await p.evaluate(() => { document.querySelector('video').currentTime = 5; });
        await p.waitForTimeout(1500);
        const at = await p.evaluate(() => document.querySelector('video').currentTime);
        assert.ok(at > 5 && at < 9, `went back to 5, now at ${at}`);
    },
    async 'the page always thinks it is visible'() {
        const { p } = await open(true, watch);
        const r = await p.evaluate(() => { document.dispatchEvent(new Event('visibilitychange')); return [ document.hidden, document.visibilityState, seen ]; });
        assert.deepEqual(r, [ false, 'visible', 0 ]);
    },
    async 'automatic quality is capped and heavy codecs refused'() {
        const { p } = await open(true, watch);
        await p.evaluate(() => document.querySelector('video').play());
        await p.waitForFunction(() => quality.length > 0, null, { timeout: 5000 });
        assert.deepEqual(await p.evaluate(() => quality), [ [ 'tiny', 'hd720' ] ]);
        assert.deepEqual(await p.evaluate(() => [ 'video/webm; codecs="vp9"', 'video/mp4; codecs="av01.0.05M.08"' ].map(t => MediaSource.isTypeSupported(t))), [ false, false ]);
    },
    async 'an ad that gets through is rushed and muted'() {
        const { p } = await open(true, watch);
        await p.evaluate(() => { movie_player.classList.add('ad-showing'); return document.querySelector('video').play(); });
        await p.waitForFunction(() => { const v = document.querySelector('video'); return v.muted && v.currentTime > 59; }, null, { timeout: 5000 });
        await p.evaluate(() => { movie_player.classList.remove('ad-showing'); const v = document.querySelector('video'); v.currentTime = 40; return v.play(); });
        await p.waitForFunction(() => !document.querySelector('video').muted, null, { timeout: 5000 });
    },
    // A phone may never have updated its WebView: one word it does not know and the whole script is dead.
    async 'scripts can be read by the WebView of Android 11'() {
        for (const name of [ 'content', 'keyboard', 'page' ]) assert.doesNotMatch(js(name), /(\?\?|\|\||&&)=/, name);
    },
    async 'a picture the data saver lost is asked for once more'() {
        const context = await browser.newContext();
        const p = await context.newPage();
        const asked = {};
        const gif = Buffer.from('R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7', 'base64');
        await p.route('**/*', r => {
            const path = new URL(r.request().url()).pathname;
            if (path === '/') return r.fulfill({ contentType: 'text/html', body: '<img src=/lost.gif><img srcset="/lost2.gif 1x, /big.gif 9x"><picture><source srcset="/lost3.gif 100w"><img src=/other.gif></picture><img src=/lost4.gif onerror="this.onerror=null;this.src=\'/swap.gif\'"><img src=/none.gif>' });
            asked[path] = (asked[path] ?? 0) + 1;
            return /^.lost/.test(path) && asked[path] > 1 ? r.fulfill({ contentType: 'image/gif', body: gif }) : r.abort();
        });
        await p.addInitScript(`globalThis.port = { postMessage: m => {
            m = JSON.parse(m);
            if (m.t === 'picture' && m.urls.some(u => u.includes('/lost'))) setTimeout(() => port.onmessage({ data: JSON.stringify(m) }), 50);
        } }; globalThis.nazo = port;`);
        await p.addInitScript({ content: withConfig(js('content')) });
        await p.goto('https://berita.example/');
        await p.waitForFunction(() => [ ...document.images ].filter(i => i.naturalWidth > 0 && !i.src.endsWith('/swap.gif')).length === 4, null, { timeout: 5000 });
        assert.equal(asked['/none.gif'], 1);
    },
    async 'pictures the engine waits for are told ahead, once'() {
        const context = await browser.newContext();
        const p = await context.newPage();
        const held = [];
        await p.route('**/*', r => new URL(r.request().url()).pathname === '/'
            ? r.fulfill({ contentType: 'text/html', body: '<div style="height:9000px"><img src=/a.jpg><img src=/a.jpg><img srcset="/b.jpg 1x, /c.jpg 9x"></div><img loading=lazy src=/far.jpg><img src="data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7">' })
            : void held.push(r));
        await p.addInitScript(`globalThis.sent = []; globalThis.port = { postMessage: m => sent.push(JSON.parse(m)) }; globalThis.nazo = port;`);
        await p.addInitScript({ content: withConfig(js('content')) });
        await p.goto('https://berita.example/', { waitUntil: 'commit' });
        await p.waitForFunction(() => sent.some(m => m.t === 'ahead'), null, { timeout: 5000 });
        await p.evaluate(() => { document.body.append(document.createElement('p'), Object.assign(new Image(), { src: '/d.jpg' })); });
        await p.waitForFunction(() => sent.filter(m => m.t === 'ahead').length === 2, null, { timeout: 5000 });
        assert.deepEqual((await p.evaluate(() => sent.filter(m => m.t === 'ahead').map(m => m.urls))).map(l => l.map(u => u.slice(-5))), [ [ 'a.jpg' ], [ 'd.jpg' ] ]);
        await context.close();
    },
    // What a work site answers once the session is over: nothing but a script.
    async 'an alert in a page of one script is shown, and leads on'() {
        const context = await browser.newContext();
        const p = await context.newPage();
        const errors = [], said = [];
        p.on('pageerror', e => errors.push(e.message));
        p.on('dialog', d => { said.push(`${d.type()}: ${d.message()}`); d.accept(); });
        await p.route('**/*', r => r.fulfill({ contentType: 'text/html; charset=UTF-8', body: /home/.test(r.request().url())
            ? "\n<script>\nalert('You have been logged out.');\nparent.window.location = '/work/index.php';\n</script>\n" : '<title>Sign in</title><input name=u>' }));
        await p.addInitScript('globalThis.port = { postMessage() {} }; globalThis.nazo = port; globalThis.nazoKeys = port;');
        for (const s of [ 'page', 'content', 'keyboard' ]) await p.addInitScript({ content: withConfig(js(s)) });
        await p.goto('https://work.example/work/home.php').catch(() => {});
        await p.waitForURL('**/work/index.php', { timeout: 5000 });
        assert.deepEqual(said, [ 'alert: You have been logged out.' ]);
        assert.deepEqual(errors, []);
    },
    async 'playback is reported for the notification'() {
        const { p } = await open(true, watch);
        await p.evaluate(() => document.querySelector('video').play());
        await p.waitForFunction(() => sent.some(m => m.t === 'media' && m.playing && m.loud), null, { timeout: 5000 });
        // Muted by hand: it goes on, but is not heard.
        await p.evaluate(() => { document.querySelector('video').muted = true; });
        await p.waitForFunction(() => sent.at(-1).playing && sent.at(-1).loud === false, null, { timeout: 5000 });
        await p.evaluate(() => port.onmessage({ data: '{"t":"control","cmd":"pause"}' }));
        await p.waitForFunction(() => sent.at(-1).t === 'media' && !sent.at(-1).playing, null, { timeout: 5000 });
    },
};

// A business system as many still are: text fields checked by handlers.
const work = `<!doctype html><meta charset=utf-8><title>Kerja</title><script>
  function mi(o) { o.value = parseInt(o.value) || 0; } function mf(o) { o.value = Math.round(o.value * 100) / 100; }
</script><form id=f method=post action="/eksport.php"><table>
<input name="qty[1][20]" onchange="mi(this)"><input name="qty[1][21]" onchange="mi(this)"><input name=kos onchange="mf(this,2)">
<input name=unit_price><input name=price_type><input name=grn_barcode autocapitalize=on><input name=remark><input name=u placeholder=Username>
<input name=own inputmode=tel><input type=hidden name=a value=1><button name=cara value=csv>Eksport</button></form><iframe srcdoc="<p>resit</p>"></iframe>`;
const desk = async (keyboard = true, body = work, usual = true, phone = { hasTouch: true, viewport: { width: 400, height: 700 } }, logins = false, path = '') => {
    const p = await (await browser.newContext(phone)).newPage();
    const posts = [];
    p.on('pageerror', e => { throw e; });
    await p.route('**/*', r => {
        const q = r.request();
        if (q.method() !== 'POST') return r.fulfill({ contentType: 'text/html', body });
        posts.push(q.postData());
        // The first is the form itself, which the app takes over as a download.
        return posts.length === 1 ? r.fulfill({ status: 204 }) : r.fulfill({ contentType: 'text/csv', body: 'a,b\n1,2' });
    });
    await p.addInitScript(`globalThis.sent = []; globalThis.port = { postMessage: m => sent.push(JSON.parse(m)) }; globalThis.nazo = port;
        globalThis.keys = { sent: [], postMessage: m => keys.sent.push(JSON.parse(m)) }; globalThis.nazoKeys = keys;`);
    for (const n of [ 'page', 'content', 'keyboard' ]) await p.addInitScript({ content: js(n).replace('/*CONFIG*/{}', JSON.stringify({ keyboard, usual, logins })) });
    await p.goto('https://kerja.example/' + path);
    return { p, posts };
};
const pad = (p, name) => p.evaluate(n => { const e = document.querySelector(`[name="${n}"]`); e.blur(); e.focus(); return e.getAttribute('inputmode'); }, name);
// The button is in a closed shadow root; find it where it shows.
const tapSwitch = async p => p.touchscreen.tap(400 - 60 + 26, 700 - 44 + 18);
Object.assign(checks, {
    async 'number fields get the number pad, others keep the letters'() {
        const { p } = await desk();
        const got = {};
        for (const n of [ 'qty[1][20]', 'kos', 'unit_price', 'price_type', 'grn_barcode', 'remark', 'u', 'own' ]) got[n] = await pad(p, n);
        assert.deepEqual(got, { 'qty[1][20]': 'numeric', kos: 'decimal', unit_price: 'decimal', price_type: null, grn_barcode: null, remark: null, u: null, own: 'tel' });
        const off = await desk(false);
        assert.equal(await pad(off.p, 'kos'), null);
    },
    async 'the switch changes the keyboard, keeps the focus and is remembered'() {
        const { p } = await desk();
        await pad(p, 'grn_barcode');
        await tapSwitch(p);
        assert.deepEqual(await p.evaluate(() => [ document.activeElement.name, document.activeElement.getAttribute('inputmode') ]), [ 'grn_barcode', 'decimal' ]);
        await tapSwitch(p);
        assert.equal(await p.evaluate(() => document.activeElement.getAttribute('inputmode')), null);
        await pad(p, 'qty[1][20]');
        await tapSwitch(p);
        assert.equal(await pad(p, 'qty[1][21]'), null, 'the same column on another row');
        await p.reload();
        assert.equal(await pad(p, 'qty[1][20]'), null, 'after a reload');
    },
    async 'scanned codes arrive as scanned'() {
        const { p } = await desk();
        for (const code of [ '0012345678905', 'aBc-00X/9+%$.z', '(01)09501101530003(17)261231' ]) {
            await p.evaluate(() => { grn = document.querySelector('[name=grn_barcode]'); grn.value = ''; grn.focus(); });
            await p.keyboard.type(code);
            assert.equal(await p.evaluate(() => grn.value), code);
        }
        assert.deepEqual(await p.evaluate(() => [ 'autocapitalize', 'autocorrect', 'spellcheck', 'autocomplete' ].map(a => grn.getAttribute(a))), [ 'on', 'off', 'false', 'off' ]);
    },
    async 'printing reaches the app from the page, a frame and a written window'() {
        const { p } = await desk();
        const said = await p.evaluate(async () => {
            print();
            const w = window.open('about:blank');
            w.document.write('<b>bil</b>');
            w.print();
            return sent.filter(m => m.t === 'print');
        });
        assert.equal(said.length, 2);
        assert.equal(said[0].html, undefined);
        assert.match(said[1].html, /<b>bil<\/b>/);
        assert.equal(said[1].url, 'https://kerja.example/');
        const resit = await p.frames()[1].evaluate(() => { print(); return sent.at(-1); });
        assert.match(resit.html, /<p>resit<\/p>/);
    },
    async 'a file made from a form is asked for with the same form'() {
        const { p, posts } = await desk();
        await p.fill('[name=remark]', 'dua kata & é');
        await p.click('button[name=cara]');
        await p.waitForFunction(() => sent.some(m => m.t === 'form'));
        assert.equal(await p.evaluate(() => sent.find(m => m.t === 'form').action), 'https://kerja.example/eksport.php');
        await p.waitForTimeout(300);
        await p.evaluate(() => port.onmessage({ data: '{"t":"resend","token":"x"}' }));
        await p.waitForFunction(() => sent.some(m => m.t === 'blob'));
        assert.equal(Buffer.from(await p.evaluate(() => sent.find(m => m.t === 'blob').data), 'base64').toString(), 'a,b\n1,2');
        assert.equal(posts[1], posts[0]);
        // Forms sent by script fire no event of their own.
        await p.evaluate(() => { sent.length = 0; f.submit(); });
        await p.waitForFunction(() => sent.some(m => m.t === 'form'));
    },
});

// The pages for hand-held scanners: names of fields stand in a column of their own.
const search = (label, attrs = 'name=cari') => `<!doctype html><meta charset=utf-8><h4>Cari</h4><form onsubmit="return false"><input type=hidden name=a value=1>
<div class=row><div class=col><b>${label}</b></div><div class=col><input ${attrs}></div><div class=col><button>Enter</button></div></div></form>`;
const scanner = `<!doctype html><meta charset=utf-8><script>heard = []; const hear = (e, k) => heard.push(k + ':' + e.value);</script><form onsubmit="return false">
<input name=kod oninput="hear(this, 'i')" onchange="hear(this, 'c')" onkeydown="if (event.key === 'Enter') hear(this, 'e')"><input name=lain><input name=had maxlength=4>
<input name=sedia value="asal kecil"><input name=padam oninput="if (this.value.length === 3) { hear(this, 'p'); this.value = ''; }"><textarea name=sebab></textarea><input type=email name=mel></form>
<form><input name=u placeholder=Username><input type=password name=p></form>`;
const value = (p, name) => p.evaluate(n => document.querySelector(`[name="${n}"]`).value, name);
Object.assign(checks, {
    async 'numbers of receiving and return papers get the number pad on scanner pages'() {
        const mode = async (body, path = 'pda/x.php?a=open') => pad((await desk(true, body, true, undefined, false, path)).p, 'cari');
        for (const name of [ 'GRR No', 'GRN No / GRR No', 'GRA No', 'GRN No /\n' + ' '.repeat(60) + 'GRR No :' ]) assert.equal(await mode(search(name)), 'numeric', 'by what stands before it: ' + name);
        for (const id of [ 'find_grr_no', 'grn', 'graNo' ]) assert.equal(await mode(search('', 'name=cari id=' + id)), 'numeric', 'by its own name: ' + id);
        assert.equal(await mode(search('GRA No', 'name=cari autofocus')), 'numeric', 'with the focus from the start');
        // Built in another way: only the title tells.
        const title = (t, more = '') => `<!doctype html><meta charset=utf-8><div><div><h4>${t}</h4></div><p>Dashboard / GRN</p></div><script>var by = 'x';</script><div><div><div><div><div><form><i></i><input name=cari><button>Enter</button>${more}</form></div></div></div></div></div>`;
        for (const t of [ 'Search By GRR No', 'Open By GRN No / GRR No', 'Open By GRA No' ]) assert.equal(await mode(title(t)), 'numeric', 'by the title: ' + t);
        assert.equal(await mode(title('Open By GRA No').replace('<script>', `<div style="display:none"><p>${'menu '.repeat(200)}</p></div><script>`)), 'numeric', 'a closed menu in between');
        assert.equal(await mode(title('Open By GRA No', '<input name=lain>')), null, 'one of two fields');
        assert.equal(await mode(title('GRN')), null, 'a title that names no number');
        assert.equal(await mode(search('Item code')), null, 'another field');
        assert.equal(await mode(search('GRN No: 1234')), null, 'a number that is there already');
        assert.equal(await mode(search('', 'name=cari id=grn_barcode')), null, 'a code');
        assert.equal(await mode(search('DO No')), null, 'numbers with letters');
        assert.equal(await mode(search('GRA No'), 'x.php'), null, 'not a scanner page');
        // The way back to letters is there too.
        const { p } = await desk(true, search('GRR No'), true, undefined, false, 'pda/x.php');
        await pad(p, 'cari'); await tapSwitch(p);
        assert.equal(await p.evaluate(() => document.activeElement.getAttribute('inputmode')), null);
    },
    async 'scanner pages get capitals, and nothing else does'() {
        const { p } = await desk(true, scanner, true, undefined, false, 'pda/x.php');
        await p.focus('[name=kod]');
        assert.equal(await p.evaluate(() => document.activeElement.getAttribute('autocapitalize')), 'characters');
        await p.keyboard.type('aBc-1é9 x'); await p.keyboard.press('Enter');
        assert.equal(await value(p, 'kod'), 'ABC-1É9 X');
        // In the middle, where the caret stays.
        await p.evaluate(() => document.activeElement.setSelectionRange(2, 2));
        await p.keyboard.type('zy');
        assert.equal(await value(p, 'kod'), 'ABZYC-1É9 X');
        await p.focus('[name=lain]');
        const heard = await p.evaluate(() => heard);
        assert.ok(heard.every(h => h === h.toUpperCase().replace(/^./, c => c.toLowerCase())), 'the page saw small letters: ' + heard);
        assert.equal(heard.filter(h => h[0] === 'i').length, 11, 'told once for each letter');
        assert.ok(heard.includes('e:ABC-1É9 X'));
        assert.equal(heard.at(-1), 'c:ABZYC-1É9 X', 'the change is not lost');
        await p.focus('[name=had]'); await p.keyboard.type('abcdef'); assert.equal(await value(p, 'had'), 'ABCD');
        await p.focus('[name=padam]'); await p.keyboard.type('abcd'); assert.equal(await value(p, 'padam'), 'D', 'a page that empties the field');
        await p.focus('[name=sebab]'); await p.keyboard.type('rosak'); await p.keyboard.press('Enter'); await p.keyboard.type('basah'); assert.equal(await value(p, 'sebab'), 'ROSAK\nBASAH');
        // Not touched, not changed.
        await p.focus('[name=sedia]'); await p.keyboard.press('Enter'); await p.focus('[name=mel]'); assert.equal(await value(p, 'sedia'), 'asal kecil');
        await p.keyboard.type('a@b.my'); assert.equal(await value(p, 'mel'), 'a@b.my');
        await p.focus('[name=u]'); await p.keyboard.type('ali'); assert.equal(await value(p, 'u'), 'ali');
        await p.focus('[name=p]'); await p.keyboard.type('raHsia'); assert.equal(await value(p, 'p'), 'raHsia');
        await p.evaluate(() => { document.querySelector('[name=p]').type = 'text'; }); await p.keyboard.type('x'); assert.equal(await value(p, 'p'), 'raHsiax', 'a password that is shown');
        // Without the number pad, and elsewhere.
        const off = await desk(false, scanner, false, undefined, false, 'pda/x.php');
        await off.p.focus('[name=lain]'); await off.p.keyboard.type('ab'); assert.equal(await value(off.p, 'lain'), 'AB');
        const other = await desk(true, scanner, true, undefined, false, 'papdaya/x.php');
        await other.p.focus('[name=lain]'); await other.p.keyboard.type('ab'); assert.equal(await value(other.p, 'lain'), 'ab');
    },
    async 'capitals wait until the keyboard is done with a word'() {
        const { p } = await desk(true, scanner, true, undefined, false, 'pda/x.php');
        const c = await p.context().newCDPSession(p);
        await p.focus('[name=kod]');
        for (const t of [ 'b', 'be', 'ber', 'bera' ]) await c.send('Input.imeSetComposition', { text: t, selectionStart: t.length, selectionEnd: t.length });
        assert.equal(await value(p, 'kod'), 'bera', 'not while it is being typed');
        await c.send('Input.insertText', { text: 'beras' });
        assert.equal(await value(p, 'kod'), 'BERAS');
        await p.keyboard.type(' x');
        await c.send('Input.imeSetComposition', { text: 'wangi', selectionStart: 5, selectionEnd: 5 });
        await p.focus('[name=lain]');
        assert.equal(await value(p, 'kod'), 'BERAS XWANGI');
        assert.equal(await p.evaluate(() => heard.at(-1)), 'c:BERAS XWANGI');
    },
    async 'what the app puts in on scanner pages is in capitals'() {
        const { p } = await desk(true, scanner, true, undefined, false, 'pda/x.php');
        await p.focus('[name=lain]');
        await p.evaluate(() => { const { id } = keys.sent.findLast(m => m.t === 'at'); for (const m of [ { t: 'known', id }, { t: 'fill', id, text: 'tiada' } ]) keys.onmessage({ data: JSON.stringify(m) }); });
        assert.equal(await value(p, 'lain'), 'TIADA');
        await p.evaluate(() => { const e = document.activeElement; e.select(); document.execCommand('insertText', false, 'ab1'); });
        assert.equal(await value(p, 'lain'), 'AB1');
    },
});

const fields = `<!doctype html><meta charset=utf-8><style>input{display:block}</style><script>sah = [];</script><form action="/simpan" onsubmit="return false">
<input name="catatan[7]" onchange="sah.push(this.value)"><input name="catatan[8]"><input name=do_no><input name=qty><input name=u placeholder=Username>
<input type=password name=p1 form=lain><input name=p2 placeholder="Kata laluan"><input name=pin><input name=x1 autocomplete=cc-number><input name=x2 autocomplete=one-time-code>
<input name=x3 style="-webkit-text-security:disc"><input name=x4 readonly value=a><input type=search name=x5><input type=number name=x6><textarea name=sebab></textarea>
<label>Alamat hantar <input></label><input name=cepat onkeydown="if (event.key === 'Enter') this.value = ''"></form><form id=lain></form>`;
const learnt = p => p.evaluate(() => keys.sent.filter(m => m.t === 'learn').map(m => [ m.key, m.value ]));
const write = async (p, name, text) => { await p.focus(`[name="${name}"]`); await p.evaluate(() => { if (!document.activeElement.readOnly) document.activeElement.value = ''; }); await p.keyboard.type(text); await p.evaluate(() => document.activeElement.blur()); };
const answer = (p, m) => p.evaluate(m => keys.onmessage({ data: JSON.stringify({ ...m, id: m.id ?? keys.sent.findLast(s => s.t === 'at').id }) }), m);
Object.assign(checks, {
    async 'what is typed is learnt for the field, once each time'() {
        const { p } = await desk(true, fields);
        assert.equal(await p.evaluate(() => typeof nazoKeys), 'undefined', 'the page must not get the port');
        await write(p, 'catatan[7]', '-');
        await write(p, 'catatan[8]', ' tiada stok ');
        await write(p, 'sebab', 'rosak');
        await p.focus('label input'); await p.keyboard.type('Gudang 2');
        // Emptied by the page on Enter, and not counted again on leaving.
        await p.focus('[name=cepat]'); await p.keyboard.type('ok'); await p.keyboard.press('Enter');
        await p.focus('[name=u]'); await p.keyboard.type('ali'); await p.keyboard.press('Enter');
        await p.evaluate(() => document.activeElement.blur());
        assert.deepEqual(await learnt(p), [ [ 'catatan[#]', '-' ], [ 'catatan[#]', 'tiada stok' ], [ 'sebab', 'rosak' ], [ 'Alamat hantar', 'Gudang 2' ], [ 'cepat', 'ok' ] ], 'and not who signs in');
        // Only looked at, or filled in by the page itself.
        await p.evaluate(() => { keys.sent.length = 0; const e = document.querySelector('[name=sebab]'); e.focus(); e.value = 'laman'; e.dispatchEvent(new Event('input', { bubbles: true })); e.blur(); });
        assert.deepEqual(await learnt(p), []);
    },
    async 'secrets, codes and amounts are never learnt, a dash there is'() {
        const { p } = await desk(true, fields);
        for (const n of [ 'p1', 'p2', 'pin', 'x1', 'x2', 'x3', 'x4', 'x5', 'x6' ]) await write(p, n, '4821');
        // That a password was typed is told once, and nothing of it.
        assert.deepEqual(await p.evaluate(() => keys.sent), [ { t: 'secret' } ]);
        // Shown in clear by the page, before or after it was typed.
        await p.evaluate(() => { document.querySelector('[name=p1]').type = 'text'; });
        await write(p, 'p1', 'rahsia');
        assert.deepEqual(await p.evaluate(() => keys.sent), [ { t: 'secret' } ]);
        await write(p, 'do_no', 'DO-1123');
        await write(p, 'qty', '12');
        await write(p, 'sebab', '4111 1111 1111 1111');
        await write(p, 'sebab', '900101-14-5566');
        assert.deepEqual(await learnt(p), []);
        await write(p, 'do_no', '-');
        assert.deepEqual(await learnt(p), [ [ 'do_no', '-' ] ]);
    },
    async 'a picked text goes in as if typed'() {
        const { p } = await desk(true, fields);
        await p.focus('[name="catatan[7]"]');
        await p.keyboard.type('t');
        // Nothing of what is typed is told before there is something to offer.
        assert.deepEqual(await p.evaluate(() => keys.sent.map(m => m.t)), [ 'at' ]);
        await answer(p, { t: 'known' });
        assert.deepEqual(await p.evaluate(() => { const { t, text, typed } = keys.sent.at(-1); return { t, text, typed }; }), { t: 'text', text: 't', typed: true });
        await answer(p, { t: 'fill', text: '-', id: 'lama' });
        assert.equal(await p.evaluate(() => document.activeElement.value), 't', 'an answer for another field');
        await answer(p, { t: 'fill', text: 'tiada stok' });
        assert.deepEqual(await p.evaluate(() => [ document.activeElement.name, document.activeElement.value ]), [ 'catatan[7]', 'tiada stok' ]);
        await p.evaluate(() => document.activeElement.blur());
        assert.deepEqual(await p.evaluate(() => sah), [ 'tiada stok' ]);
        assert.deepEqual(await learnt(p), [ [ 'catatan[#]', 'tiada stok' ] ]);
        assert.equal(await p.evaluate(() => keys.sent.at(-1).t), 'gone');
    },
    async 'learning can be turned off, and works without the number pad'() {
        const off = await desk(true, fields, false);
        await write(off.p, 'sebab', '-');
        assert.deepEqual(await off.p.evaluate(() => [ keys.sent, typeof nazoKeys ]), [ [], 'undefined' ]);
        const { p } = await desk(false, fields);
        await write(p, 'sebab', '-');
        assert.deepEqual(await learnt(p), [ [ 'sebab', '-' ] ]);
    },
    async 'a scan is typed in full while there are suggestions'() {
        const { p } = await desk(true, fields);
        await p.focus('[name=cepat]');
        await answer(p, { t: 'known' });
        await p.evaluate(() => { dapat = ''; document.querySelector('[name=cepat]').addEventListener('keydown', e => { if (e.key === 'Enter') dapat = e.target.value; }, true); });
        await p.keyboard.type('0012345678905'); await p.keyboard.press('Enter');
        assert.equal(await p.evaluate(() => dapat), '0012345678905');
    },
    // The page is made shorter by the keyboard, as the app does.
    async 'what is in a list twice is found and marked'() {
        const twice = (p, ...args) => p.evaluate(`(${js('twice').replace(/^\/\/.*$/gm, '').trim()})(${args.map(x => JSON.stringify(x)).join(',')})`);
        const goods = [ 'KOPI O 20S', 'Teh Tarik 3in1', 'BISKUT LEMAK 250G', 'Kopi  O 20s', 'SUSU PEKAT 500G', 'BISKUT LEMAK 250G', 'GULA 1KG', 'BISKUT LEMAK 250G' ];
        const menu = '<ul>' + [ 'Home', 'Stock Take', 'Home', 'Logout' ].map(x => `<li>${x}</li>`).join('') + '</ul>';
        const table = `<table border=1><tr><td>No.</td><td>Item Code</td><td>Description</td><td>Qty</td><td></td></tr>${goods.map((g, i) => `<tr style="color:blue"><td>${i + 1}.</td><td>2800${i}</td><td>${g}</td>
            <td><input value=1><select><option>EACH<option>CTN</select></td><td><a>Delete</a></td></tr>`).join('')}<tr><td colspan=3>Total</td><td>8</td></tr></table>`;
        const { p } = await desk(false, `<!doctype html><title>x</title>${menu}${table}`);
        let r = await twice(p, 'find');
        assert.equal(r.by, 'Description'); assert.ok(r.columns.includes('Item Code'));
        assert.deepEqual(r.groups.map(g => [ g.name, ...g.at ]), [ [ 'KOPI O 20S', 1, 4 ], [ 'BISKUT LEMAK 250G', 3, 6, 8 ] ]);
        const marked = () => p.evaluate(() => [ ...document.querySelectorAll('tr') ].map((r, i) => r.style.background ? i : 0).filter(Boolean));
        assert.deepEqual(await marked(), [ 1, 3, 4, 6, 8 ]);
        assert.equal(await twice(p, 'go', 1, 4), 1);
        assert.deepEqual((await twice(p, 'find', 'Item Code')).groups, []);
        assert.deepEqual(await marked(), []);
        await twice(p, 'find'); await twice(p, 'clear');
        assert.equal(await p.evaluate(() => document.querySelectorAll('tr')[1].getAttribute('style')), 'color:blue');

        // Names and codes in one cell, without headings, in a frame, inside a table for the layout.
        const cells = `<table><tr><td>${menu}</td><td><table>${goods.map((g, i) => `<tr><td><input type=checkbox></td><td>955600${i}<br>${g}<br>Scanned 10:0${i} by Ali bin Abu Bakar</td><td>1</td></tr>`).join('')}</table></td></tr></table>`;
        const { p: framed } = await desk(false, `<!doctype html><iframe srcdoc='${cells}' width=380 height=600></iframe>`);
        await framed.waitForTimeout(100);
        r = await twice(framed, 'find');
        const names = [ 'KOPI O 20S', 'BISKUT LEMAK 250G' ];
        assert.deepEqual(r.groups.map(g => g.name), names, JSON.stringify(r)); assert.equal(r.rows, 8); assert.equal(r.by, goods[0]);

        // Cards.
        const { p: cards } = await desk(false, `<!doctype html>${menu}<div>${goods.map((g, i) => `<div class="c${i % 2}"><b>${g}</b><div>Code: 955${i}</div><div>Qty: 1</div></div>`).join('')}</div>`);
        r = await twice(cards, 'find');
        assert.deepEqual(r.groups.map(g => g.name), names);
        // Names below a longer line that is different in every row, and a unit that is the same in many.
        const { p: odd } = await desk(false, `<!doctype html><table>${goods.map((g, i) => `<tr><td>Batch reference number ${i} of the count in aisle<td>${g}<td>${i % 2 ? 'EACH' : 'CARTON'}`).join('')}</table>`);
        r = await twice(odd, 'find');
        assert.deepEqual(r.groups.map(g => g.name), names, JSON.stringify(r));
        // Nothing twice, and nothing at all.
        r = await twice((await desk(false, `<!doctype html><table>${goods.slice(0, 3).map((g, i) => `<tr><td>${i}<td>${g}`).join('')}</table>`)).p, 'find');
        assert.deepEqual([ r.rows, r.groups ], [ 3, [] ]);
        assert.equal((await twice((await desk(false, '<!doctype html><p>Hi')).p, 'find')).rows, 0);
        // A long one is quick.
        const { p: long } = await desk(false, `<!doctype html><table>${Array.from({ length: 3000 }, (_, i) => `<tr><td>${i}<td>28${i}<td>ITEM NUMBER ${i % 2990}<td>1`).join('')}</table>`);
        const t = Date.now(); r = await twice(long, 'find');
        assert.equal(r.groups.length, 10); assert.ok(Date.now() - t < 1500, `${Date.now() - t} ms`);
        // The newest scan is the last row, which must still come into view above the app's list.
        await long.setViewportSize({ width: 400, height: 380 });
        assert.equal(await twice(long, 'go', 9, 1), 1);
        await long.waitForFunction(() => { const b = document.querySelector('tr:last-child').getBoundingClientRect(); return b.top >= 0 && b.bottom <= innerHeight; }, null, { timeout: 3000 });
        assert.match(await long.evaluate(() => document.querySelector('tr:last-child').style.outline), /3px/);
    },

    async 'a field that is tapped comes to the middle of what the keyboard leaves'() {
        const rows = n => Array.from({ length: n }, (_, i) => `<p style="margin:0;height:70px"><input name=f${i} style="height:30px"></p>`).join('');
        const phone = async body => { const { p } = await desk(true, `<!doctype html><meta name=viewport content="width=device-width,initial-scale=1"><body style="margin:0">${body}`, false, { viewport: { width: 400, height: 780 }, hasTouch: true, isMobile: true }); return p; };
        const keyboard = (p, on) => p.setViewportSize({ width: 400, height: on ? 420 : 780 });
        const tap = async (p, name, wait = 200) => { const b = await p.locator(`[name=${name}]`).boundingBox(); await p.touchscreen.tap(b.x + 20, b.y + 15); await p.waitForTimeout(wait); };
        const at = (p, name) => p.evaluate(n => { const r = document.querySelector(`[name=${n}]`).getBoundingClientRect(); return Math.round((r.top + r.height / 2) / visualViewport.height * 100); }, name);
        const near = (n, what) => assert.ok(n > 40 && n < 60, `${what}: ${n}%`);
        const top = p => p.evaluate(() => scrollY);

        const p = await phone(rows(30));
        await tap(p, 'f9', 50);
        assert.equal(await top(p), 0, 'moved before the keyboard came');
        await keyboard(p, true); await p.waitForTimeout(200);
        near(await at(p, 'f9'), 'first field');
        // On to the next with the keyboard up; its tap still counts as one.
        await p.evaluate(() => { tekan = 0; document.querySelector('[name=f11]').addEventListener('click', () => tekan++); });
        await tap(p, 'f11');
        near(await at(p, 'f11'), 'next field');
        assert.equal(await p.evaluate(() => tekan), 1);
        // The last one, with nothing below it.
        await p.evaluate(() => scrollTo(0, 1e6)); await tap(p, 'f29');
        near(await at(p, 'f29'), 'last field');
        await p.evaluate(() => document.activeElement.blur()); await keyboard(p, false); await p.waitForTimeout(600);
        assert.equal(await p.evaluate(() => document.documentElement.scrollHeight), 2100, 'the room was not taken back');
        // A scanner brings no keyboard.
        await p.evaluate(() => scrollTo(0, 0)); await tap(p, 'f8', 700);
        near(await at(p, 'f8'), 'without a keyboard');

        // In a box that scrolls, as tables of stock do.
        const box = await phone(`<div style="height:100vh;overflow:auto">${rows(30)}</div>`);
        await tap(box, 'f9', 50); await keyboard(box, true); await box.waitForTimeout(200);
        near(await at(box, 'f9'), 'in a box');

        // In a page made for a big screen, which a phone shows small.
        const { p: wide } = await desk(true, `<!doctype html><body style="margin:0">${rows(90)}`, false, { viewport: { width: 400, height: 780 }, hasTouch: true, isMobile: true });
        await wide.evaluate(() => document.querySelector('[name=f40]').scrollIntoView({ block: 'end' }));
        await tap(wide, 'f40', 50);
        assert.equal(await wide.evaluate(() => document.activeElement.name), 'f40');
        await keyboard(wide, true); await wide.waitForTimeout(200);
        near(await wide.evaluate(() => { const r = document.querySelector('[name=f40]').getBoundingClientRect(), v = visualViewport; return Math.round((r.top + r.height / 2 - v.offsetTop) / v.height * 100); }), 'wide page');

        // Small as it is there, the app is asked to make it larger, and does so in steps.
        const growth = p => p.evaluate(() => keys.sent.filter(m => m.t === 'zoom').map(m => m.to));
        const engine = async (p, to) => { const c = await p.context().newCDPSession(p), from = await p.evaluate(() => visualViewport.scale); for (let i = 1; i <= 6; i++) { await c.send('Emulation.setPageScaleFactor', { pageScaleFactor: from * (to / from) ** (i / 6) }); await p.waitForTimeout(30); } await p.waitForTimeout(400); };
        const seen = (p, name) => p.evaluate(n => { const e = document.querySelector(`[name=${n}]`), r = e.getBoundingClientRect(), v = visualViewport; return { letters: parseFloat(getComputedStyle(e).fontSize) * screen.width / v.width, x: (r.left + r.width / 2 - v.offsetLeft) / v.width * 100, left: r.left - v.offsetLeft, right: v.offsetLeft + v.width - r.right, y: (r.top + r.height / 2 - v.offsetTop) / v.height * 100 }; }, name);
        const grid = `<!doctype html><body style="margin:0;font:13px sans-serif;width:1200px">${Array.from({ length: 40 }, (_, i) => `<p style="margin:0;height:40px;white-space:nowrap">Kod <input name=a${i} style="font-size:13px;width:150px"><input name=b${i} style="font-size:13px;width:150px;margin-left:560px"></p>`).join('')}<input name=lebar style="font-size:13px;width:900px">
<div style="position:fixed;left:500px;top:300px"><input name=kotak style="font-size:13px;width:120px"></div>`;
        const big = async () => (await desk(true, grid, false, { viewport: { width: 400, height: 780 }, hasTouch: true, isMobile: true })).p;
        const press = async (p, name) => { const [ x, y ] = await p.evaluate(n => { const r = document.querySelector(`[name=${n}]`).getBoundingClientRect(), v = visualViewport; return [ (r.left + 20 - v.offsetLeft), (r.top + r.height / 2 - v.offsetTop) ]; }, name); await p.touchscreen.tap(x, y); await p.waitForTimeout(50); };
        for (const name of [ 'b12', 'a12', 'kotak' ]) {
            const p = await big();
            assert.ok((await seen(p, name)).letters < 8, 'not small to begin with');
            await press(p, name);
            assert.equal(await p.evaluate(() => document.activeElement.name), name);
            assert.deepEqual(await growth(p), [], 'before the keyboard came');
            await keyboard(p, true); await p.waitForTimeout(120);
            const asked = await growth(p); assert.equal(asked.length, 1);
            await engine(p, asked[0]);
            const at = await seen(p, name);
            assert.ok(at.letters > 15 && at.letters < 17, `${name}: letters of ${at.letters}`);
            assert.ok(at.left >= 0 && at.right >= 0 && at.y > 0 && at.y < 85, `${name}: ${JSON.stringify(at)}`);
            if (name !== 'kotak') near(at.y, name + ' made larger');
            if (name === 'b12') {
                near(at.x, 'from the side');
                // The next field only has to come into view.
                await press(p, 'b13'); await p.waitForTimeout(300);
                assert.equal((await growth(p)).length, 1, 'larger twice');
            }
        }
        const slow = await big();
        await press(slow, 'b12'); await keyboard(slow, true); await slow.waitForTimeout(120);
        await engine(slow, (await growth(slow))[0] * 2);
        const [ all, again ] = await growth(slow); await engine(slow, again); await slow.waitForTimeout(500);
        const end = await seen(slow, 'b12');
        assert.ok(Math.abs(all / again - 1) < .05 && end.letters > 15 && end.letters < 17, 'too large at first: ' + end.letters); near(end.y, 'after the second time');
        assert.equal((await growth(slow)).length, 2);
        const far = await big();
        await far.evaluate(() => scrollTo(0, 1e6)); await press(far, 'lebar'); await keyboard(far, true); await far.waitForTimeout(120);
        await engine(far, (await growth(far))[0]);
        const whole = await seen(far, 'lebar');
        assert.ok(whole.letters >= 12.9 && whole.left > -2, 'a wide field from its start: ' + JSON.stringify(whole));
        // Not on a page made for a phone, nor when the page itself picks a field.
        assert.deepEqual(await growth(p), []);
        const small = await phone(rows(30).replaceAll('height:30px', 'height:30px;font-size:9px'));
        await tap(small, 'f4', 50); await keyboard(small, true); await small.waitForTimeout(200);
        assert.deepEqual(await growth(small), [], 'small letters on a page for a phone');
        const self = await big();
        await self.evaluate(() => document.querySelector('[name=b12]').focus()); await self.waitForTimeout(700);
        assert.deepEqual(await growth(self), []);

        // In a frame, which is told nothing of the keyboard.
        const framed = await phone(`<iframe style="border:0;width:100%;height:2100px"></iframe>`);
        await framed.evaluate(b => { document.querySelector('iframe').srcdoc = b; }, rows(30));
        const inner = framed.frameLocator('iframe').locator('[name=f9]');
        const b = await inner.boundingBox(); await framed.touchscreen.tap(b.x + 20, b.y + 15); await keyboard(framed, true); await framed.waitForTimeout(1100);
        near(Math.round(((await inner.boundingBox()).y + 15) / 420 * 100), 'in a frame');

        // What stays put, and what the page picks itself, does not move the page.
        const bar = await phone(`<div style="position:sticky;top:0"><input name=cari></div>${rows(30)}`);
        await bar.evaluate(() => scrollTo(0, 500)); await tap(bar, 'cari', 50); await keyboard(bar, true); await bar.waitForTimeout(200);
        assert.equal(await top(bar), 500, 'a bar that stays');
        const own = await phone(rows(30));
        await own.evaluate(() => document.querySelector('[name=f9]').focus({ preventScroll: true })); await own.waitForTimeout(700);
        assert.equal(await top(own), 0, 'focus by the page');
    },
});

const door = `<!doctype html><meta charset=utf-8><form id=f onsubmit="return false"><input name=cari><input name=u placeholder=Username><input name=cawangan placeholder=Branch>
<input type=password name=p><button type=button id=mata onclick="p=document.querySelector('[name=p]');p.type=p.type==='text'?'password':'text'">Lihat</button><button id=masuk>Masuk</button></form><a href="/lupa" id=lupa>Lupa?</a>
<input name=lain>`;
const gate = body => desk(true, body, true, undefined, true);
const said = (p, t) => p.evaluate(t => keys.sent.filter(m => m.t === t), t);
const type = async (p, name, text) => { await p.focus(`[name="${name}"]`); await p.keyboard.type(text); };
const kinds = (p, ...ts) => p.evaluate(ts => keys.sent.filter(m => ts.includes(m.t)).map(({ id, ...m }) => m), ts);
const tapAt = (p, sel) => p.evaluate(s => document.querySelector(s).scrollIntoView(), sel).then(() => p.click(sel));
Object.assign(checks, {
    async 'a sign-in is told once with what was typed, and nothing before'() {
        const { p } = await gate(door);
        // The form is known before it is touched.
        assert.equal((await said(p, 'login-at')).length, 1);
        await type(p, 'u', 'ali'); await type(p, 'p', 'rahsia 1"');
        assert.deepEqual(await said(p, 'login'), []);
        // The page scrambles it and empties the field before it is sent.
        await p.evaluate(() => { const e = document.querySelector('[name=p]'); document.querySelector('#masuk').addEventListener('click', () => { e.value = 'c1ff'; }, true); });
        await tapAt(p, '#masuk');
        assert.deepEqual(await said(p, 'login'), [ { t: 'login', user: 'ali', word: 'rahsia 1"' } ]);
        // Neither ends up with what is usually typed.
        await p.evaluate(() => document.activeElement.blur());
        assert.deepEqual(await learnt(p), []);
        // The form goes away without another page.
        assert.deepEqual(await said(p, 'login-in'), []);
        await p.evaluate(() => f.remove());
        await p.waitForFunction(() => keys.sent.some(m => m.t === 'login-in'));
    },
    async 'a sign-in with Enter, one shown in clear, and one by a script outside a form'() {
        const enter = (await gate(door)).p;
        await type(enter, 'u', 'ali'); await type(enter, 'p', 'x1'); await enter.keyboard.press('Enter');
        assert.deepEqual(await kinds(enter, 'login'), [ { t: 'login', user: 'ali', word: 'x1' } ]);
        const clear = (await gate(door)).p;
        await tapAt(clear, '[name=p]'); await tapAt(clear, '#mata'); await type(clear, 'p', 'x2'); await tapAt(clear, '#masuk');
        assert.deepEqual(await kinds(clear, 'login').then(l => l.pop()), { t: 'login', user: '', word: 'x2' });
        const loose = (await gate(`<div><input name=id_pekerja><input type=password name=p><div role=button id=go style="padding:9px">Masuk</div></div><a id=lupa href="/lupa" onclick="return false">Lupa</a>`)).p;
        await type(loose, 'id_pekerja', '77'); await type(loose, 'p', 'x3');
        await tapAt(loose, '#lupa');
        assert.deepEqual(await kinds(loose, 'login'), []);
        await tapAt(loose, '#go');
        assert.deepEqual(await kinds(loose, 'login'), [ { t: 'login', user: '77', word: 'x3' } ]);
    },
    async 'a picked login fills both fields, only for the form it was asked for'() {
        const { p } = await gate(door);
        await p.evaluate(() => { heard = []; for (const t of [ 'input', 'change' ]) document.addEventListener(t, e => heard.push(t + ' ' + e.target.name)); });
        const id = (await said(p, 'login-at'))[0].id;
        const give = m => p.evaluate(m => keys.onmessage({ data: JSON.stringify(m) }), { t: 'login', user: 'ali', word: 'rahsia', ...m });
        const have = () => p.evaluate(() => [ 'cari', 'u', 'cawangan', 'p', 'lain' ].map(n => document.querySelector(`[name=${n}]`).value));
        await give({ id: 'lain' });
        assert.deepEqual(await have(), [ '', '', '', '', '' ]);
        await give({ id });
        assert.deepEqual(await have(), [ '', 'ali', '', 'rahsia', '' ]);
        assert.ok((await p.evaluate(() => heard)).includes('input p'));
        await tapAt(p, '#masuk');
        assert.deepEqual(await kinds(p, 'login'), [ { t: 'login', user: 'ali', word: 'rahsia' } ]);
        // On to a field that has nothing to do with it.
        await p.focus('[name=lain]');
        assert.equal((await said(p, 'login-gone')).length, 1);
        await give({ id, word: 'lagi' });
        assert.equal((await have())[3], 'rahsia');
        await p.focus('[name=u]');
        assert.equal((await said(p, 'login-at')).length, 2);
    },
    async 'a picked login signs in, once, and only when nothing else is asked'() {
        // What was pressed and sent, half a second after the tap (or longer).
        const tried = async (body, { user = 'ali', times = 1, wait = 500, enter = true, set } = {}) => {
            const { p } = await gate(`<!doctype html><meta charset=utf-8>${body}`);
            await p.evaluate(() => {
                heard = [];
                window.addEventListener('click', e => { const b = e.target.closest('button,input,a,[role=button]'); heard.push(b.id || b.textContent); }, true);
                window.addEventListener('submit', e => { heard.push('sent'); e.preventDefault(); }, true);
            });
            if (set) await p.evaluate(set);
            const id = (await said(p, 'login-at'))[0].id;
            for (let i = 0; i < times; i++) await p.evaluate(m => keys.onmessage({ data: JSON.stringify(m) }), { t: 'login', id, user, word: 'rahsia', enter });
            await p.waitForTimeout(wait);
            return p.evaluate(() => [ ...heard, document.activeElement?.name ?? '' ].join(' ').trim());
        };
        const form = (inner, more = '') => `<form ${more}>${inner}</form>`;
        const two = '<input name=u><input type=password name=p>';
        const eye = '<button id=mata onclick="return false">Show</button>';
        // The eye beside the password is not the button, nor is Google's.
        assert.equal(await tried(form(`${two}${eye}<button id=g>Sign in with Google</button><button id=ok>Log in</button>`), { times: 2 }), 'ok sent');
        assert.equal(await tried(form(`${two}<input type=submit id=ok value="Log Masuk">`)), 'ok sent');
        assert.equal(await tried(form(`${two}<button id=ok>&rarr;</button>`)), 'ok sent');
        assert.equal(await tried(`<div>${two}<a href="#" id=lupa>Lupa kata laluan</a><div role=button id=ok>Masuk</div></div>`), 'ok');
        assert.equal(await tried(form(`${two}<a href="javascript:void 0" id=ok>LOGIN</a>`)), 'ok');
        // Allowed only once the page has seen both.
        assert.equal(await tried(form(`${two}<button id=ok disabled>Masuk</button>`), { wait: 900, set: () => document.querySelector('[name=p]').addEventListener('input', () => setTimeout(() => { document.querySelector('#ok').disabled = false; }, 300)) }), 'ok sent');
        // Off, or something is left to do or to doubt.
        assert.equal(await tried(form(`${two}<button id=ok>Masuk</button>`), { enter: false }), 'p');
        assert.equal(await tried(door.replace('<!doctype html>', '')), 'cawangan');
        assert.equal(await tried(form(`${two}<select name=syarikat><option value="">Pilih<option>A</select><button id=ok>Masuk</button>`)), 'syarikat');
        assert.equal(await tried(form(`${two}<textarea name=g-recaptcha-response style="display:none"></textarea><button id=ok>Masuk</button>`)), 'p');
        assert.equal(await tried(form(`${two}<div class=grecaptcha-badge><textarea name=g-recaptcha-response style="display:none"></textarea></div><button id=ok>Masuk</button>`)), 'ok sent');
        assert.equal(await tried(form(`${two}<button id=a>A</button><button id=b>B</button>`), { wait: 2300 }), 'p');
        assert.equal(await tried(form(`<input name=u maxlength=2><input type=password name=p><button id=ok>Masuk</button>`)), 'p');
        // Fields further on have nothing to do with it.
        assert.equal(await tried(form(`<input name=cari>${two}<button id=ok>Masuk</button><input name=berita>`)), 'ok sent');
    },
    async 'no sign-in is seen in frames, card forms, new passwords, or when it is off'() {
        const quiet = async (p, frame = p) => {
            for (const e of await frame.$$('input')) { await e.focus(); await p.keyboard.type('123'); }
            await p.keyboard.press('Enter'); await p.waitForTimeout(50);
            return frame.evaluate(() => keys.sent.filter(m => m.t.startsWith('login')));
        };
        for (const body of [ '<form onsubmit="return false"><input name=n><input name=no autocomplete=cc-number><input type=password name=x></form>', '<form onsubmit="return false"><input name=n><input type=password name=cvv></form>', '<form onsubmit="return false"><input name=u><input type=password name=a><input type=password name=b></form>' ])
            assert.deepEqual(await quiet((await gate(body)).p), [], body);
        const { p } = await gate(`<iframe srcdoc="<form onsubmit='return false'><input name=u><input type=password name=p></form>"></iframe>`);
        assert.deepEqual(await quiet(p, p.frames()[1]), []);
        assert.deepEqual(await quiet((await desk(true, door)).p), []);
        assert.equal(await p.evaluate(() => typeof nazoKeys), 'undefined');
    },
});

let failed = 0;
// Part of a name after the folder runs just those.
await Promise.all(Object.entries(checks).filter(([ name ]) => name.includes(process.argv[3] ?? '')).map(async ([ name, run ]) => {
    try { await run(); console.log('ok  ', name); } catch (e) { failed++; console.log('FAIL', name, '\n    ', e.message.split('\n').slice(0, 30).join('\n     ')); }
}));
await browser.close();
process.exit(failed ? 1 : 0);
