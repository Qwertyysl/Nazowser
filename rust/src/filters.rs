//! Ad and tracker blocking on top of Brave's `adblock` engine, using uBlock
//! Origin's lists and scriptlets.

use std::{collections::{BTreeMap, HashSet}, fs, io, path::Path, sync::Arc};

use adblock::{
    Engine,
    cosmetic_filter_cache::ProceduralOrActionFilter,
    lists::{FilterSet, ParseOptions},
    request::Request,
    resources::{PermissionMask, Resource},
};
use arc_swap::ArcSwapOption;
use serde::{Deserialize, Serialize};

static ENGINE: ArcSwapOption<Engine> = ArcSwapOption::const_empty();

/// Lists whose file name starts with this may use uBO's `trusted-*` scriptlets.
const TRUSTED_PREFIX: &str = "ublock-";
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

/// Parses every `*.txt` in `dir`.
pub fn compile(dir: &Path) -> io::Result<Engine> {
    let mut set = FilterSet::new(false);
    let mut files: Vec<_> = fs::read_dir(dir)?.filter_map(|e| Some(e.ok()?.path())).collect();
    files.sort();
    let mut any = false;
    for path in files.iter().filter(|p| p.extension().is_some_and(|e| e == "txt")) {
        let name = path.file_name().unwrap_or_default().to_string_lossy();
        let text = String::from_utf8_lossy(&fs::read(path)?).into_owned();
        let permissions = if name.starts_with(TRUSTED_PREFIX) { TRUSTED } else { PermissionMask::default() };
        set.add_filter_list(preprocess(&text), ParseOptions { permissions, ..Default::default() });
        any = true;
    }
    set.add_filter_list(OWN.into(), ParseOptions::default());
    if !any { return Err(io::Error::new(io::ErrorKind::NotFound, "no filter lists")) }
    Ok(Engine::new_with_filter_set(set))
}

/// What ships in the APK: brotli-compressed JSON.
#[derive(Serialize, Deserialize)]
pub struct Bundle { pub resources: String, pub lists: BTreeMap<String, String> }

const LISTS: &str = "lists";
const RESOURCES: &str = "resources.json";
const ENGINE_FILE: &str = "engine.dat";

fn install(dir: &Path, mut engine: Engine) -> io::Result<()> {
    engine.use_resources(resources(&fs::read(dir.join(RESOURCES))?)?);
    ENGINE.store(Some(Arc::new(engine)));
    Ok(())
}

/// Loads the engine cached in `dir` by an earlier [`rebuild`].
pub fn load(dir: &Path) -> io::Result<()> {
    let mut engine = Engine::default();
    engine.deserialize(&fs::read(dir.join(ENGINE_FILE))?).map_err(|e| io::Error::other(format!("{e:?}")))?;
    install(dir, engine)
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
    let engine = compile(&dir.join(LISTS))?;
    let (file, tmp) = (dir.join(ENGINE_FILE), dir.join("engine.tmp"));
    fs::write(&tmp, engine.serialize())?;
    fs::rename(&tmp, file)?;
    install(dir, engine)
}

/// Turns blocking off, e.g. when every list is disabled.
pub fn unload() { ENGINE.store(None) }

#[derive(Debug, PartialEq)]
pub enum Verdict {
    Allow,
    Block,
    /// `data:` URL of a harmless stand-in, so the page's scripts keep working.
    Replace(String),
}

pub fn check(url: &str, source: &str, kind: &str) -> Verdict {
    let guard = ENGINE.load();
    let Some(engine) = guard.as_ref() else { return Verdict::Allow };
    let Ok(request) = Request::new(url, source, kind, "get") else { return Verdict::Allow };
    let r = engine.check_network_request(&request);
    match (r.should_block(), r.redirect) {
        (true, Some(data)) => Verdict::Replace(data),
        (true, None) => Verdict::Block,
        (false, _) => Verdict::Allow,
    }
}

#[derive(Serialize, Default)]
pub struct Cosmetics {
    pub css: String,
    pub script: String,
    /// Procedural filters for the content script, already JSON.
    pub procedural: Vec<serde_json::Value>,
    pub exceptions: Vec<String>,
    /// False when the page opted out of generic class/id rules.
    pub generic: bool,
}

pub fn cosmetics(url: &str) -> Cosmetics {
    let guard = ENGINE.load();
    let Some(engine) = guard.as_ref() else { return Cosmetics::default() };
    let r = engine.url_cosmetic_resources(url);
    let mut css = String::new();
    // One rule per selector: a selector the browser rejects then only
    // invalidates itself, not the whole group.
    for s in &r.hide_selectors {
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
        // uBO's scriptlets expect these globals; without them the first one to
        // run on a page throws. The function keeps their names from the page.
        script: if r.injected_script.is_empty() { String::new() } else {
            format!("(() => {{\nconst scriptletGlobals = {{}};\n{}\n}})();", r.injected_script)
        },
        procedural,
        exceptions: r.exceptions.into_iter().collect(),
        generic: !r.generichide,
    }
}

/// CSS for generic rules that apply to classes and ids seen on a page.
pub fn generic_css(classes: &[String], ids: &[String], exceptions: &HashSet<String>) -> String {
    let guard = ENGINE.load();
    let Some(engine) = guard.as_ref() else { return String::new() };
    engine.hidden_class_id_selectors(classes, ids, exceptions).into_iter()
        .map(|s| s + "{display:none!important}\n").collect()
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
