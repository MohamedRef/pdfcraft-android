//! Times opening a large PDF, its first page, 20 ink strokes and a save, on the host. Used for the README numbers.
use pdfcraft_android::MobileSession;
use std::time::Instant;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let mut a = std::env::args().skip(1);
    let src = a.next().ok_or("usage: bench_open_save SRC WORKDIR MODE(copy|direct|reading) ROUNDS")?;
    let work = a.next().ok_or("workdir")?;
    let mode = a.next().unwrap_or("direct".into());
    let rounds: u32 = a.next().and_then(|r| r.parse().ok()).unwrap_or(3);
    for round in 1..=rounds {
        let target = format!("{work}/round{round}.pdf");
        // a fresh, separate file per round, not timed
        std::fs::copy(&src, &target)?;
        let open_path;
        let t0 = Instant::now();
        let mut copy_ms = 0u128;
        if mode == "copy" {
            // "copy": time a copy into app storage first, as for a file shared from a chat app
            let wc = format!("{work}/working{round}.pdf");
            std::fs::copy(&target, &wc)?;
            std::fs::File::open(&wc)?.sync_all()?;
            copy_ms = t0.elapsed().as_millis();
            open_path = wc;
        } else { open_path = target.clone(); }
        let session = MobileSession::new();
        let doc;
        let info = session.open(open_path.clone(), None)?;
        doc = info.id;
        let open_ms = t0.elapsed().as_millis();
        let _ = session.render_page(doc, 0, 1.7, None)?;
        let first_ms = t0.elapsed().as_millis();
        let t1 = Instant::now();
        let mut groups = Vec::new();
        for i in 0..20u32 {
            let y = 100.0 + (i as f64) * 20.0;
            let pts: Vec<[f64; 2]> = (0..40).map(|k| [80.0 + k as f64 * 8.0, y + ((k as f64) * 0.6).sin() * 6.0]).collect();
            groups.push(vec![serde_json::json!({"doc": doc, "page": 1, "type": "ink", "strokes": [pts]})]);
        }
        if std::env::var("BATCH").is_ok() {
            session.execute("comment_add_steps".into(), serde_json::json!({"doc": doc, "groups": groups}).to_string())?;
        } else {
            for g in &groups { session.execute("comment_add".into(), g[0].to_string())?; }
        }
        let ink_ms = t1.elapsed().as_millis();
        let t2 = Instant::now();
        session.execute("doc_save".into(), serde_json::json!({"doc": doc}).to_string())?;
        let save_ms = t2.elapsed().as_millis();
        session.close(doc, true)?;
        println!("round={round} mode={mode} copy_ms={copy_ms} open_ms={open_ms} first_page_ms={first_ms} ink20_ms={ink_ms} save_ms={save_ms}");
        let _ = std::fs::remove_file(&target);
        let _ = std::fs::remove_file(format!("{work}/working{round}.pdf"));
    }
    Ok(())
}
