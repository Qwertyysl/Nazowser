//! Ad and tracker blocking on top of Brave's `adblock` engine, using uBlock
//! Origin's lists and scriptlets.

use std::{collections::{BTreeMap, BTreeSet, HashMap, HashSet}, fs, io, path::Path, sync::Arc};

use adblock::{
    Engine,
    cosmetic_filter_cache::ProceduralOrActionFilter,
    lists::{FilterSet, ParseOptions},
    request::Request,
    resources::{PermissionMask, Resource},
};
use arc_swap::ArcSwapOption;
use serde::{Deserialize, Serialize};

use crate::hosts::Hosts;

static LOADED: ArcSwapOption<Loaded> = ArcSwapOption::const_empty();

/// Lists whose file name starts with this may use uBO's `trusted-*` scriptlets.
const TRUSTED_PREFIX: &str = "ublock-";
/// Lists of hosts only, see [`Hosts`].
pub const HOSTS_PREFIX: &str = "hosts-";
const TRUSTED: PermissionMask = PermissionMask::from_bits(1);

/// uBO has this rule for www.youtube.com. Its rules for the other hosts only
/// catch responses the page reads through `JSON.parse`, not `Response.json()`.
const OWN: &str = "m.youtube.com,music.youtube.com,youtube-nocookie.com##+js(json-prune-fetch-response, adPlacements adSlots playerAds \
    playerResponse.adPlacements playerResponse.adSlots playerResponse.playerAds [].playerResponse.adPlacements [].playerResponse.adSlots \
    [].playerResponse.playerAds, , propsToMatch, /\\/player(\\?|$)/)";

/// Conditions for uBO's `!#if`. We behave like uBO on Chromium for Android,
/// except that we cannot rewrite response bodies (`cap_html_filtering`), so
/// lists must give us their script-based alternatives.
fn env(token: &str) -> bool {
    matches!(token, "true" | "ext_ublock" | "env_chromium" | "env_mobile" | "cap_user_stylesheet")
}

fn condition(expr: &str) -> bool {
    expr.split("||").any(|any| any.split("&&").all(|t| {
        let t = t.trim().trim_matches(['(', ')']).trim();
        match t.strip_prefix('!') {
            Some(t) => !env(t.trim()),
            None => env(t),
        }
    }))
}

/// Resolves `!#if` / `!#else` / `!#endif`, which the engine does not know.
pub fn preprocess(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut stack: Vec<bool> = Vec::new();
    for line in text.lines() {
        if let Some(d) = line.strip_prefix("!#") {
            let d = d.trim();
            if let Some(expr) = d.strip_prefix("if ") { stack.push(condition(expr)) }
            else if d == "else" { if let Some(top) = stack.last_mut() { *top = !*top } }
            else if d == "endif" { stack.pop(); }
            continue;
        }
        if stack.iter().all(|on| *on) {
            out.push_str(line);
            out.push('\n');
        }
    }
    out
}

fn resources(json: &[u8]) -> io::Result<Vec<Resource>> { serde_json::from_slice(json).map_err(io::Error::other) }

/// Parses every `*.txt` in `dir`. Rules that [`Starts`] looks up are given
/// apart: the engine would go through all of them for every page and frame.
pub fn compile(dir: &Path) -> io::Result<(Engine, Vec<String>)> {
    let mut starts = BTreeSet::new();
    let mut set = FilterSet::new(false);
    let mut files: Vec<_> = fs::read_dir(dir)?.filter_map(|e| Some(e.ok()?.path())).collect();
    files.sort();
    let mut any = false;
    for path in files.iter().filter(|p| p.extension().is_some_and(|e| e == "txt")) {
        let name = path.file_name().unwrap_or_default().to_string_lossy();
        any = true;
        if name.starts_with(HOSTS_PREFIX) { continue }
        let text = String::from_utf8_lossy(&fs::read(path)?).into_owned();
        let permissions = if name.starts_with(TRUSTED_PREFIX) { TRUSTED } else { PermissionMask::default() };
        let text = preprocess(&text);
        let (apart, rest): (Vec<_>, Vec<_>) = text.lines().partition(|l| l.strip_prefix("##").is_some_and(Starts::plain));
        starts.extend(apart.into_iter().map(|l| l[2..].to_owned()));
        set.add_filter_list(rest.join("\n"), ParseOptions { permissions, ..Default::default() });
    }
    set.add_filter_list(OWN.into(), ParseOptions::default());
    if !any { return Err(io::Error::new(io::ErrorKind::NotFound, "no filter lists")) }
    Ok((Engine::new_with_filter_set(set), starts.into_iter().collect()))
}

/// The lists that only name hosts.
fn hosts(dir: &Path) -> io::Result<Hosts> {
    let mut texts = Vec::new();
    for path in fs::read_dir(dir)?.filter_map(|e| Some(e.ok()?.path())) {
        if path.file_name().is_some_and(|n| n.to_string_lossy().starts_with(HOSTS_PREFIX)) && path.extension().is_some_and(|e| e == "txt") {
            texts.push(fs::read_to_string(path)?);
        }
    }
    Ok(Hosts::parse(texts.iter().map(String::as_str)))
}

/// What ships in the APK: brotli-compressed JSON.
#[derive(Serialize, Deserialize)]
pub struct Bundle { pub resources: String, pub lists: BTreeMap<String, String> }

const LISTS: &str = "lists";
const RESOURCES: &str = "resources.json";
const ENGINE_FILE: &str = "engine.dat";
const HOSTS_FILE: &str = "hosts.dat";
const STARTS_FILE: &str = "starts.txt";

/// What decides, all swapped at once when the lists change.
struct Loaded { engine: Engine, hosts: Hosts, starts: Starts }

fn install(dir: &Path, mut engine: Engine, hosts: Hosts, starts: Vec<String>) -> io::Result<()> {
    engine.use_resources(resources(&fs::read(dir.join(RESOURCES))?)?);
    // What an older version, or a rule too odd for `plain`, left in there.
    let left = engine.url_cosmetic_resources("https://nowhere.invalid/").hide_selectors;
    let starts = Starts::new(starts.into_iter().chain(left));
    LOADED.store(Some(Arc::new(Loaded { engine, hosts, starts })));
    Ok(())
}

/// Loads the engine cached in `dir` by an earlier [`rebuild`].
pub fn load(dir: &Path) -> io::Result<()> {
    let mut engine = Engine::default();
    engine.deserialize(&fs::read(dir.join(ENGINE_FILE))?).map_err(|e| io::Error::other(format!("{e:?}")))?;
    let hosts = Hosts::from_bytes(&fs::read(dir.join(HOSTS_FILE)).unwrap_or_default());
    let starts = fs::read_to_string(dir.join(STARTS_FILE)).unwrap_or_default();
    install(dir, engine, hosts, starts.lines().map(str::to_owned).collect())
}

/// Unpacks the lists that came with this version of the app and compiles
/// them. Lists the user has switched off (not in `enabled`) are left out.
pub fn unpack(dir: &Path, bundle: &[u8], enabled: &[String]) -> io::Result<()> {
    let bundle: Bundle = serde_json::from_reader(io::BufReader::new(brotli::Decompressor::new(bundle, 4096)))?;
    let lists = dir.join(LISTS);
    let _ = fs::remove_dir_all(&lists);
    fs::create_dir_all(&lists)?;
    fs::write(dir.join(RESOURCES), bundle.resources)?;
    for (name, text) in bundle.lists.iter().filter(|(n, _)| enabled.contains(n)) {
        fs::write(lists.join(format!("{name}.txt")), text)?;
    }
    rebuild(dir)
}

/// Fetches fresh lists and activates them.
pub async fn update(dir: &Path, sources: &[(String, String)]) -> io::Result<()> {
    crate::update::fetch(&dir.join(LISTS), sources).await?;
    rebuild(dir)
}

fn rebuild(dir: &Path) -> io::Result<()> {
    let lists = dir.join(LISTS);
    let (engine, starts) = compile(&lists)?;
    let hosts = hosts(&lists)?;
    for (file, bytes) in [(HOSTS_FILE, hosts.to_bytes()), (STARTS_FILE, starts.join("\n").into_bytes()), (ENGINE_FILE, engine.serialize())] {
        let tmp = dir.join(file).with_extension("tmp");
        fs::write(&tmp, bytes)?;
        fs::rename(&tmp, dir.join(file))?;
    }
    install(dir, engine, hosts, starts)
}

/// Puts the rules in `lists` to work without the lists of hosts, for the tool
/// that packs them.
pub fn activate(lists: &Path, resources: &str, dir: &Path) -> io::Result<()> {
    fs::create_dir_all(dir)?;
    fs::copy(resources, dir.join(RESOURCES))?;
    let (engine, starts) = compile(lists)?;
    install(dir, engine, Hosts::default(), starts)
}

/// Turns blocking off, e.g. when every list is disabled.
pub fn unload() { LOADED.store(None) }

#[derive(Debug, PartialEq)]
pub enum Verdict {
    Allow,
    Block,
    /// `data:` URL of a harmless stand-in, so the page's scripts keep working.
    Replace(String),
}

/// `kind` is what the page wants it for, or `popup`: a window of its own,
/// which is judged like a frame.
pub fn check(url: &str, source: &str, kind: &str) -> Verdict {
    let guard = LOADED.load();
    let Some(l) = guard.as_ref() else { return Verdict::Allow };
    let popup = kind == "popup";
    let Ok(request) = Request::new(url, source, if popup { "sub_frame" } else { kind }, "get") else { return Verdict::Allow };
    let r = l.engine.check_network_request(&request);
    match (r.should_block(), r.redirect) {
        (true, Some(data)) => Verdict::Replace(data),
        (true, None) => Verdict::Block,
        // Host lists are made for DNS, where nobody asks who wants to know.
        // A site's own hosts, and pages the user opens, are left alone; so is
        // what a rule list says must work.
        (false, _) if r.exception.is_none() && request.is_third_party && !popup && kind != "document" && l.hosts.contains(&request.hostname)
            && l.engine.check_network_request_subset(&request, true, true).exception.is_none() => Verdict::Block,
        (false, _) => {
            if request.is_third_party && !popup { crate::habits::note(source, url) }
            Verdict::Allow
        }
    }
}

/// Generic rules about how a link, title or picture text begins. There are
/// some four thousand, and a browser takes longer to digest them than to draw
/// many a page. So the page tells us what it holds, and gets the few that fit.
#[derive(Default)]
struct Starts {
    /// Every rule kept from pages, by attribute and beginning.
    rules: HashMap<(usize, String), Vec<String>>,
    all: HashSet<String>,
    /// How long the beginnings are.
    lengths: BTreeSet<usize>,
}
const ATTRIBUTES: [&str; 3] = ["href", "title", "alt"];

impl Starts {
    fn new(selectors: impl IntoIterator<Item = String>) -> Starts {
        let mut s = Starts::default();
        for rule in selectors {
            let Some((attribute, start)) = Self::parse(&rule) else { continue };
            s.lengths.insert(start.len());
            s.rules.entry((attribute, start)).or_default().push(rule.clone());
            s.all.insert(rule);
        }
        s
    }

    /// A rule that hides what it names and does nothing else, in words the
    /// engine would hand on as they are.
    fn plain(rule: &str) -> bool {
        Self::parse(rule).is_some() && rule.split_once("=\"").and_then(|(_, r)| r.split_once('"')).is_some_and(|(_, rest)| !rest.contains(':'))
    }

    /// Of `a[href^="x"]…`, that an element must have a `href` beginning with
    /// `x`. The browser still judges the whole rule, so this may be too wide,
    /// as with upper and lower case, but not too narrow.
    fn parse(rule: &str) -> Option<(usize, String)> {
        let (tag, rest) = rule.split_once('[')?;
        if rule.contains([',', '\\']) || !tag.bytes().all(|b| b.is_ascii_alphanumeric()) { return None }
        let (name, rest) = rest.split_once('=')?;
        let (value, _) = rest.strip_prefix('"')?.split_once('"')?;
        let attribute = ATTRIBUTES.iter().position(|a| *a == name.strip_suffix('^').unwrap_or(name))?;
        (value.len() > 2 && value.is_ascii()).then(|| (attribute, value.to_ascii_lowercase()))
    }

    fn find<'a>(&'a self, seen: &'a [Vec<String>; 3]) -> impl Iterator<Item = &'a String> {
        seen.iter().enumerate().flat_map(move |(attribute, values)| values.iter().flat_map(move |v| {
            let v = v.to_ascii_lowercase();
            self.lengths.iter().map_while(|n| v.get(..*n).map(str::to_owned)).collect::<Vec<_>>().into_iter()
                .filter_map(move |start| self.rules.get(&(attribute, start))).flatten()
        }))
    }
}

#[derive(Serialize, Default)]
pub struct Cosmetics {
    pub css: String,
    pub script: String,
    /// Procedural filters for the content script, already JSON.
    pub procedural: Vec<serde_json::Value>,
    pub exceptions: Vec<String>,
    /// False when the page opted out of generic rules.
    pub generic: bool,
    /// How much of a link or text [`generic_css`] needs to see.
    pub longest: usize,
}

/// uBO's scriptlets expect these globals; without them the first one to run on
/// a page throws. The function keeps their names from the page.
fn wrap(script: String) -> String {
    if script.is_empty() { script } else { format!("(() => {{\nconst scriptletGlobals = {{}};\n{script}\n}})();") }
}

/// Only the scripts of [`cosmetics`], which have to be there before the page.
pub fn scriptlets(url: &str) -> String {
    LOADED.load().as_ref().map(|l| wrap(l.engine.url_cosmetic_resources(url).injected_script)).unwrap_or_default()
}

pub fn cosmetics(url: &str) -> Cosmetics {
    let guard = LOADED.load();
    let Some(l) = guard.as_ref() else { return Cosmetics::default() };
    let r = l.engine.url_cosmetic_resources(url);
    let mut css = String::new();
    // One rule per selector: a selector the browser rejects then only
    // invalidates itself, not the whole group.
    for s in r.hide_selectors.iter().filter(|s| r.generichide || !l.starts.all.contains(*s)) {
        css.push_str(s);
        css.push_str("{display:none!important}\n");
    }
    let mut procedural = Vec::new();
    for json in &r.procedural_actions {
        match serde_json::from_str::<ProceduralOrActionFilter>(json).ok().and_then(|f| f.as_css()) {
            Some((selector, style)) => css.push_str(&format!("{selector}{{{style}}}\n")),
            None => procedural.extend(serde_json::from_str(json).ok()),
        }
    }
    Cosmetics {
        css,
        script: wrap(r.injected_script),
        procedural,
        exceptions: r.exceptions.into_iter().collect(),
        generic: !r.generichide,
        longest: l.starts.lengths.last().copied().unwrap_or(0),
    }
}

/// CSS for generic rules that apply to what was seen on a page: classes, ids,
/// and the beginnings of its links, titles and picture texts.
pub fn generic_css(classes: &[String], ids: &[String], starts: &[Vec<String>; 3], exceptions: &HashSet<String>) -> String {
    let guard = LOADED.load();
    let Some(l) = guard.as_ref() else { return String::new() };
    let found: HashSet<&String> = l.starts.find(starts).filter(|s| !exceptions.contains(*s)).collect();
    l.engine.hidden_class_id_selectors(classes, ids, exceptions).iter().chain(found)
        .flat_map(|s| [s, "{display:none!important}\n"]).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn conditions() {
        assert!(condition("env_mobile"));
        assert!(!condition("cap_html_filtering"));
        assert!(condition("!cap_html_filtering"));
        assert!(condition("env_firefox || env_chromium"));
        assert!(!condition("env_mobile && env_firefox"));
        assert!(condition("(env_mobile && !env_firefox)"));
    }

    #[test]
    fn nested_directives() {
        let t = "a\n!#if env_firefox\nb\n!#if env_mobile\nc\n!#endif\n!#else\nd\n!#endif\ne";
        assert_eq!(preprocess(t), "a\nd\ne\n");
    }
}
