//! JNI surface of `app.nazowser.core.Native`.
//!
//! Structured values cross as JSON. Errors never throw: they come back as
//! `null`, `false`, or an error message, so a bug here cannot crash the app.

use std::{collections::HashSet, fs::File, os::fd::FromRawFd, path::Path};

use jni::{
    Env, EnvUnowned,
    errors::{Error, LogErrorAndDefault},
    objects::{JByteArray, JClass, JString},
    sys::{jboolean, jdouble, jint, jlong},
};
use serde::Deserialize;

use crate::{dns, download, filters, habits, net::rt, proxy, saver, sponsor};

type R<T> = Result<T, Error>;

fn call<'l, T: Default>(mut env: EnvUnowned<'l>, f: impl FnOnce(&mut Env<'l>) -> R<T>) -> T {
    env.with_env(f).resolve::<LogErrorAndDefault>()
}

fn text<'l>(env: &mut Env<'l>, s: Option<String>) -> R<JString<'l>> {
    match s {
        Some(s) => JString::from_str(env, s),
        None => Ok(JString::default()),
    }
}

/// `null` on success, else the message.
fn outcome<'l, T, E: ToString>(env: &mut Env<'l>, r: Result<T, E>) -> R<JString<'l>> {
    text(env, r.err().map(|e| e.to_string()))
}

macro_rules! native {
    ($($name:ident($env:ident $(, $arg:ident: $ty:ty)*) -> $ret:ty $body:block)*) => {$(
        #[unsafe(no_mangle)]
        pub extern "system" fn $name<'l>(env: EnvUnowned<'l>, _: JClass<'l> $(, $arg: $ty)*) -> $ret {
            call(env, |$env| $body)
        }
    )*};
}

native! {
    Java_app_nazowser_core_Native_loadFilters(env, dir: JString<'l>) -> jboolean {
        Ok(filters::load(Path::new(&dir.try_to_string(env)?)).is_ok() as _)
    }

    // `enabled` is a comma-separated list of ids.
    Java_app_nazowser_core_Native_unpackFilters(env, dir: JString<'l>, bundle: JByteArray<'l>, enabled: JString<'l>) -> JString<'l> {
        let enabled: Vec<String> = enabled.try_to_string(env)?.split(',').map(str::to_owned).collect();
        let (dir, bundle) = (dir.try_to_string(env)?, env.convert_byte_array(&bundle)?);
        outcome(env, filters::unpack(Path::new(&dir), &bundle, &enabled))
    }

    // `sources`: JSON [[id, url], ...]
    Java_app_nazowser_core_Native_updateFilters(env, dir: JString<'l>, sources: JString<'l>) -> JString<'l> {
        let (dir, sources) = (dir.try_to_string(env)?, sources.try_to_string(env)?);
        let run = || {
            let sources: Vec<(String, String)> = serde_json::from_str(&sources)?;
            rt().block_on(filters::update(Path::new(&dir), &sources))
        };
        outcome(env, run())
    }

    // null: allow. "": block. Otherwise a data: URL to answer with.
    Java_app_nazowser_core_Native_check(env, url: JString<'l>, source: JString<'l>, kind: JString<'l>) -> JString<'l> {
        let v = filters::check(&url.try_to_string(env)?, &source.try_to_string(env)?, &kind.try_to_string(env)?);
        text(env, match v {
            filters::Verdict::Allow => None,
            filters::Verdict::Block => Some(String::new()),
            filters::Verdict::Replace(data) => Some(data),
        })
    }

    Java_app_nazowser_core_Native_cosmetics(env, url: JString<'l>) -> JString<'l> {
        let c = filters::cosmetics(&url.try_to_string(env)?);
        text(env, serde_json::to_string(&c).ok())
    }

    Java_app_nazowser_core_Native_scriptlets(env, url: JString<'l>) -> JString<'l> {
        text(env, Some(filters::scriptlets(&url.try_to_string(env)?)))
    }

    Java_app_nazowser_core_Native_genericCss(env, query: JString<'l>) -> JString<'l> {
        #[derive(Deserialize)]
        struct Query { classes: Vec<String>, ids: Vec<String>, starts: [Vec<String>; 3], exceptions: HashSet<String> }
        let q = query.try_to_string(env)?;
        let css = serde_json::from_str(&q).map(|q: Query| filters::generic_css(&q.classes, &q.ids, &q.starts, &q.exceptions));
        text(env, css.ok())
    }

    // A page is about to open: the sites it has always needed, as a JSON list.
    Java_app_nazowser_core_Native_expect(env, url: JString<'l>) -> JString<'l> {
        text(env, serde_json::to_string(&habits::expect(&url.try_to_string(env)?)).ok())
    }

    // Connects to them, as far as this side can.
    Java_app_nazowser_core_Native_warm(env, origins: JString<'l>) -> () {
        let origins: Vec<String> = serde_json::from_str(&origins.try_to_string(env)?).unwrap_or_default();
        for u in origins.iter().filter_map(|o| url::Url::parse(o).ok()) {
            if let (Some(host), Some(port)) = (u.host_str(), u.port_or_known_default()) {
                rt().spawn(proxy::warm(host.to_owned(), port));
            }
        }
        Ok(())
    }

    Java_app_nazowser_core_Native_loadHabits(env, file: JString<'l>) -> () {
        habits::load(Path::new(&file.try_to_string(env)?));
        Ok(())
    }

    Java_app_nazowser_core_Native_saveHabits(env, file: JString<'l>) -> () {
        let _ = habits::save(Path::new(&file.try_to_string(env)?));
        Ok(())
    }

    Java_app_nazowser_core_Native_forgetHabits(_env) -> () {
        habits::forget();
        Ok(())
    }

    // Pass null to go back to the system resolver.
    Java_app_nazowser_core_Native_setDns(env, server: JString<'l>) -> JString<'l> {
        let json = if server.is_null() { None } else { Some(server.try_to_string(env)?) };
        let run = || {
            let server = json.map(|j| serde_json::from_str(&j)).transpose()?;
            rt().block_on(dns::set(server))
        };
        outcome(env, run())
    }

    Java_app_nazowser_core_Native_resetDns(env) -> JString<'l> {
        outcome(env, rt().block_on(dns::reset()))
    }

    // Milliseconds of one lookup, or -1 when the server does not answer.
    Java_app_nazowser_core_Native_probeDns(env, server: JString<'l>) -> jdouble {
        let json = server.try_to_string(env)?;
        let run = || rt().block_on(dns::probe(&json, &serde_json::from_str(&json)?));
        Ok(run().unwrap_or(-1.0))
    }

    Java_app_nazowser_core_Native_endProbes(_env) -> () {
        dns::end_probes();
        Ok(())
    }

    Java_app_nazowser_core_Native_startProxy(_env) -> jint {
        Ok(rt().block_on(proxy::start()).map_or(0, jint::from))
    }

    Java_app_nazowser_core_Native_stopProxy(_env) -> () {
        proxy::stop();
        Ok(())
    }

    // Takes ownership of `fd`.
    Java_app_nazowser_core_Native_startDownload(env, id: jlong, fd: jint, params: JString<'l>) -> JString<'l> {
        // SAFETY: the caller detached this descriptor for us and will not use it again.
        let file = unsafe { File::from_raw_fd(fd) };
        let params = params.try_to_string(env)?;
        outcome(env, serde_json::from_str(&params).map(|p| download::start(id, p, file)))
    }

    Java_app_nazowser_core_Native_pauseDownload(_env, id: jlong) -> () {
        download::pause(id);
        Ok(())
    }

    Java_app_nazowser_core_Native_nudgeDownloads(_env) -> () {
        download::nudge();
        Ok(())
    }

    Java_app_nazowser_core_Native_removeDownload(_env, id: jlong) -> () {
        download::remove(id);
        Ok(())
    }

    Java_app_nazowser_core_Native_downloadStatus(env, id: jlong) -> JString<'l> {
        text(env, download::status(id).and_then(|s| serde_json::to_string(&s).ok()))
    }

    // JSON array of segments, or null when the server could not be reached.
    Java_app_nazowser_core_Native_sponsorSegments(env, video: JString<'l>, categories: JString<'l>) -> JString<'l> {
        let (video, categories) = (video.try_to_string(env)?, categories.try_to_string(env)?);
        let list: Vec<_> = categories.split(',').filter(|c| !c.is_empty()).collect();
        let r = rt().block_on(sponsor::segments(&video, &list));
        text(env, r.ok().and_then(|s| serde_json::to_string(&s).ok()))
    }

    // [length of head, u32 LE][head JSON][body], or null.
    Java_app_nazowser_core_Native_fetchImage(env, url: JString<'l>, original: JString<'l>, headers: JString<'l>, cache: JString<'l>) -> JByteArray<'l> {
        let (url, headers, cache) = (url.try_to_string(env)?, headers.try_to_string(env)?, cache.try_to_string(env)?);
        let headers: Vec<(String, String)> = serde_json::from_str(&headers).unwrap_or_default();
        let original = original.try_to_string(env)?;
        match rt().block_on(saver::fetch(&url, Some(&*original).filter(|o| !o.is_empty()), &headers, Path::new(&cache))) {
            Ok((head, body)) => env.byte_array_from_slice(&[&(head.len() as u32).to_le_bytes(), &head[..], &body].concat()),
            Err(_) => Ok(JByteArray::default()),
        }
    }

    // `ask` as in saver::Ask. As fetchImage, or one byte: why the picture stays as it is, as in saver::Kept. Null for an `ask` that is not one.
    Java_app_nazowser_core_Native_picture(env, ask: JString<'l>, cache: JString<'l>) -> JByteArray<'l> {
        let (ask, cache) = (ask.try_to_string(env)?, cache.try_to_string(env)?);
        let made = match serde_json::from_str(&ask) {
            Ok(ask) => rt().block_on(saver::picture(&ask, Path::new(&cache))),
            Err(_) => return Ok(JByteArray::default()),
        };
        match made {
            Ok((head, body)) => env.byte_array_from_slice(&[&(head.len() as u32).to_le_bytes(), &head[..], &body].concat()),
            Err(why) => env.byte_array_from_slice(&[why as u8]),
        }
    }

    Java_app_nazowser_core_Native_takeSaved(_env) -> jlong { Ok(saver::take_saved() as jlong) }

    Java_app_nazowser_core_Native_trimCache(env, cache: JString<'l>) -> () {
        saver::trim(Path::new(&cache.try_to_string(env)?));
        Ok(())
    }
}
