//! What the data saver makes of real pictures. A line in is a `saver::Ask`; a
//! line out says what became of it, and the bytes before and after where known.

use std::{io::BufRead, sync::Arc};

use nazocore::{net, saver};
use tokio::sync::Semaphore;

fn main() {
    let cache = std::env::temp_dir().join(format!("nazo-jimat-{}", std::process::id()));
    let many = Arc::new(Semaphore::new(12));
    let asks: Vec<saver::Ask> = std::io::stdin().lock().lines().map(|l| serde_json::from_str(&l.unwrap()).unwrap()).collect();
    net::rt().block_on(async {
        let jobs: Vec<_> = asks.into_iter().map(|ask| {
            let (cache, many) = (cache.clone(), many.clone());
            tokio::spawn(async move {
                let _turn = many.acquire().await;
                match saver::picture(&ask, &cache).await {
                    Ok((head, body)) => {
                        let was = serde_json::from_slice::<serde_json::Value>(&head).unwrap()["was"].as_u64().unwrap_or(0);
                        println!("Smaller\t{was}\t{}\t{}", body.len(), ask.url);
                    }
                    Err(why) => println!("{why:?}\t0\t0\t{}", ask.url),
                }
            })
        }).collect();
        for j in jobs { j.await.unwrap() }
    });
    let _ = std::fs::remove_dir_all(cache);
}
