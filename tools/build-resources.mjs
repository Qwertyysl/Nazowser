// Converts uBlock Origin's scriptlets and redirect resources into the JSON
// format understood by the `adblock` crate.
//
//   node build-resources.mjs <uBlock checkout> <output.json>
import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const [ , , root, out ] = process.argv;
if (!root || !out) {
    console.error('usage: node build-resources.mjs <uBlock checkout> <output.json>');
    process.exit(2);
}
const js = p => pathToFileURL(path.resolve(root, 'src/js', p)).href;
const b64 = x => Buffer.from(x).toString('base64');
const TRUSTED = 1;

const { builtinScriptlets } = await import(js('resources/scriptlets.js'));
const { default: redirects } = await import(js('redirect-resources.js'));

const MIME = {
    '.js': 'application/javascript', '.gif': 'image/gif', '.png': 'image/png',
    '.mp3': 'audio/mp3', '.mp4': 'video/mp4', '.html': 'text/html',
    '.txt': 'text/plain', '.css': 'text/css', '.json': 'application/json',
    '.xml': 'text/xml',
};

const resources = [];
const taken = new Set();
const claim = names => names.filter(n => !taken.has(n) && taken.add(n));

for (const s of builtinScriptlets) {
    // The crate always appends ".js" to the name used in a filter; helpers
    // named "*.fn" are only ever referenced as dependencies.
    const isHelper = s.name.endsWith('.fn');
    const [ name ] = claim([ s.name ]);
    if (!name) continue;
    resources.push({
        name,
        aliases: claim(s.aliases ?? []),
        kind: { mime: isHelper ? 'fn/javascript' : 'application/javascript' },
        content: b64(s.fn.toString()),
        dependencies: (s.dependencies ?? []).map(d => typeof d === 'function' ? d.details.name : d),
        ...(s.requiresTrust ? { permission: TRUSTED } : {}),
    });
}
const scriptletCount = resources.length;

for (const [ file, info ] of redirects) {
    const p = path.join(root, 'src/web_accessible_resources', file);
    if (!fs.existsSync(p)) continue;
    const mime = MIME[path.extname(file)] ?? (file === 'empty' ? 'text/plain' : null);
    if (!mime) continue;
    const [ name ] = claim([ file ]);
    if (!name) continue;
    resources.push({
        name,
        aliases: claim([ info.alias ?? [] ].flat()),
        kind: { mime },
        content: b64(fs.readFileSync(p)),
    });
}

fs.writeFileSync(out, JSON.stringify(resources));
console.log(`${scriptletCount} scriptlets, ${resources.length - scriptletCount} redirects -> ${out}`);
