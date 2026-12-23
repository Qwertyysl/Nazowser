//! Ad and tracker blocking on top of Brave's `adblock` engine, using uBlock
//! Origin's lists and scriptlets.

use std::{collections::HashSet, fs, io, path::Path, sync::Arc};

use adblock::{
    Engine,
    cosmetic_filter_cache::ProceduralOrActionFilter,
    lists::{FilterSet, ParseOptions},
    request::Request,
    resources::{PermissionMask, Resource},
};
use arc_swap::ArcSwapOption;
use serde::Serialize;

static ENGINE: ArcSwapOption<Engine> = ArcSwapOption::const_empty();

/// Lists whose file name starts with this may use uBO's `trusted-*` scriptlets.
const TRUSTED_PREFIX: &str = "ublock-";
const TRUSTED: PermissionMask = PermissionMask::from_bits(1);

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
    if !any { return Err(io::Error::new(io::ErrorKind::NotFound, "no filter lists")) }
    Ok(Engine::new_with_filter_set(set))
}

pub fn install(mut engine: Engine, resource_json: &[u8]) -> io::Result<()> {
    engine.use_resources(resources(resource_json)?);
    ENGINE.store(Some(Arc::new(engine)));
    Ok(())
}

/// Loads an engine produced by [`compile`] and `serialize`.
pub fn load(data: &[u8], resource_json: &[u8]) -> io::Result<()> {
    let mut engine = Engine::default();
    engine.deserialize(data).map_err(|e| io::Error::other(format!("{e:?}")))?;
    install(engine, resource_json)
}

/// Compiles, activates and caches freshly downloaded lists.
pub fn rebuild(dir: &Path, resource_json: &[u8], cache: &Path) -> io::Result<()> {
    let engine = compile(dir)?;
    let tmp = cache.with_extension("tmp");
    fs::write(&tmp, engine.serialize())?;
    fs::rename(&tmp, cache)?;
    install(engine, resource_json)
}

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
        script: r.injected_script,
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
