//! How long a script waits behind the pictures of a page, and how long those
//! take, with an engine that asks for them as WebView does. A line in is a
//! `saver::Ask`. Arguments: how many questions the engine asks at once (1 for
//! WebView 87 to 136, 6 for later ones), and `held` for the way it was until
//! 0.2.6: every question held until the picture was there. `untold` when the page
//! did not tell of its pictures ahead.

use std::{collections::VecDeque, io::BufRead, sync::{Arc, Condvar, Mutex}, time::Instant};

use nazocore::{net, saver::{self, Answer}};

/// Threads of the engine for all that comes from the app.
const POOL: usize = 6;
enum Job { Ask(Option<saver::Ask>), Read(u64) }
#[derive(Default)]
struct Queue { jobs: VecDeque<Job>, asking: usize, open: usize, script: f64, small: usize }

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let (at_once, held) = (args[0].parse::<usize>().unwrap(), args.iter().any(|a| a == "held"));
    let asks: Vec<saver::Ask> = std::io::stdin().lock().lines().map(|l| serde_json::from_str(&l.unwrap()).unwrap()).collect();
    let cache = std::env::temp_dir().join(format!("nazo-giliran-{}", std::process::id()));
    let _guard = net::rt().enter();
    let copy = |a: &saver::Ask| saver::Ask { url: a.url.clone(), max: a.max, headers: a.headers.clone(), service: a.service, private: a.private, cookies: a.cookies.clone() };
    let start = Instant::now();
    let q = Arc::new((Mutex::new(Queue { open: asks.len() + 1, ..Default::default() }), Condvar::new()));
    q.0.lock().unwrap().jobs.extend(asks.iter().map(|a| Job::Ask(Some(copy(a)))).chain([Job::Ask(None)]));
    if !held && !args.iter().any(|a| a == "untold") { saver::ahead(asks, &cache) }
    let threads: Vec<_> = (0..POOL).map(|_| {
        let (q, cache) = (q.clone(), cache.clone());
        std::thread::spawn(move || loop {
            let job = {
                let mut s = q.0.lock().unwrap();
                loop {
                    if s.open == 0 { return }
                    let free = s.asking < at_once;
                    if let Some(i) = s.jobs.iter().position(|j| free || matches!(j, Job::Read(_))) {
                        let j = s.jobs.remove(i).unwrap();
                        if matches!(j, Job::Ask(_)) { s.asking += 1 }
                        break j;
                    }
                    s = q.1.wait(s).unwrap();
                }
            };
            let asked = matches!(job, Job::Ask(_));
            let (mut later, mut small, mut script) = (None, false, false);
            match job {
                Job::Ask(None) => script = true,
                Job::Ask(Some(a)) if held => small = net::rt().block_on(saver::picture(&a, &cache)).is_ok(),
                Job::Ask(Some(a)) => match net::rt().block_on(saver::answer(a, &cache)) {
                    Answer::Ready(_) => small = true,
                    Answer::Later(id, _) => later = Some(id),
                    _ => {}
                },
                Job::Read(id) => small = net::rt().block_on(saver::wait(id)).is_some_and(|m| m.1 == saver::Kept::Nothing),
            }
            let mut s = q.0.lock().unwrap();
            if asked { s.asking -= 1 }
            if script { s.script = start.elapsed().as_secs_f64() }
            if small { s.small += 1 }
            match later { Some(id) => s.jobs.push_back(Job::Read(id)), None => s.open -= 1 }
            q.1.notify_all();
        })
    }).collect();
    for t in threads { t.join().unwrap() }
    let s = q.0.lock().unwrap();
    println!("script {:.2} s\tpictures {:.2} s\tsmaller {}", s.script, start.elapsed().as_secs_f64(), s.small);
    let _ = std::fs::remove_dir_all(cache);
}
