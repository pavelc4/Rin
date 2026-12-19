//! Concurrent, streaming package downloads for rpkg.

use anyhow::Result;
use colored::Colorize;
use std::fs::{self, File};
use std::io::{BufWriter, IsTerminal, Read, Write};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::Mutex;
use std::thread;
use std::time::{Duration, Instant};

pub const MAX_PARALLEL_DOWNLOADS: usize = 4;

pub struct DownloadSpec {
    pub url: String,
    pub dest: PathBuf,
    pub label: String,
    pub total_size: u64,
}

struct ItemState<'a> {
    label: &'a str,
    downloaded: u64,
    total: u64,
    started: Option<Instant>,
    finished: bool,
    failed: bool,
}

fn truncate_label(label: &str) -> String {
    match label.chars().count() > 18 {
        true => {
            let mut out: String = label.chars().take(15).collect();
            out.push_str("...");
            out
        }
        false => label.to_string(),
    }
}

fn format_line(item: &ItemState) -> String {
    let label = truncate_label(item.label);
    match (item.failed, item.started) {
        (true, _) => format!("{:<18} download failed", label),
        (false, None) => format!("{:<18} waiting...", label),
        (false, Some(started)) => {
            let total = item.total;
            let percent = match total > 0 {
                true => (item.downloaded as f64 / total as f64) * 100.0,
                false => 100.0,
            };
            let elapsed = started.elapsed().as_secs_f64();
            let speed_kb = match elapsed > 0.0 {
                true => (item.downloaded as f64 / 1024.0) / elapsed,
                false => 0.0,
            };
            let bar_len = 20usize;
            let filled_len = match total > 0 {
                true => ((bar_len as f64 * (item.downloaded as f64 / total as f64)) as usize)
                    .min(bar_len),
                false => bar_len,
            };
            let mut bar = String::with_capacity(bar_len);
            for i in 0..bar_len {
                bar.push(match i.cmp(&filled_len) {
                    std::cmp::Ordering::Less => '#',
                    std::cmp::Ordering::Equal => 'C',
                    std::cmp::Ordering::Greater => '-',
                });
            }
            format!(
                "{:<18} {:>5.1} MiB {:>6.1} KiB/s [{}] {:>3.0}%",
                label,
                item.downloaded as f64 / 1048576.0,
                speed_kb,
                bar.cyan(),
                percent
            )
        }
    }
}

fn render_progress(stdout: &mut impl Write, lines: &[String], first: bool) -> std::io::Result<()> {
    match first {
        true => {}
        false => write!(stdout, "\x1b[{}A", lines.len())?,
    }
    for line in lines {
        write!(stdout, "\x1b[2K\r{}\n", line)?;
    }
    stdout.flush()
}

fn download_one(
    spec: &DownloadSpec,
    index: usize,
    state: &Mutex<Vec<ItemState<'_>>>,
    stop: &AtomicBool,
) -> Result<()> {
    let part = spec.dest.with_extension("part");
    let _ = fs::remove_file(&part);

    let result: Result<()> = (|| {
        let rsp = ureq::get(&spec.url).call()?;
        let mut reader = rsp.into_body().into_reader();
        if let Some(parent) = spec.dest.parent() {
            fs::create_dir_all(parent)?;
        }
        let mut writer = BufWriter::new(File::create(&part)?);
        let mut chunk = [0u8; 16 * 1024];
        let mut downloaded: u64 = 0;
        let mut last_update = Instant::now();

        loop {
            match stop.load(Ordering::Relaxed) {
                true => anyhow::bail!("cancelled"),
                false => {}
            }
            let n = reader.read(&mut chunk)?;
            match n {
                0 => break,
                _ => {
                    writer.write_all(&chunk[..n])?;
                    downloaded += n as u64;
                }
            }

            if last_update.elapsed() >= Duration::from_millis(80) {
                last_update = Instant::now();
                if let Ok(mut items) = state.lock() {
                    items[index].downloaded = downloaded;
                }
            }
        }
        writer.flush()?;
        drop(writer);
        fs::rename(&part, &spec.dest)?;

        if let Ok(mut items) = state.lock() {
            items[index].downloaded = downloaded;
            if items[index].total == 0 {
                items[index].total = downloaded;
            }
        }
        Ok(())
    })();

    if result.is_err() {
        let _ = fs::remove_file(&part);
    }
    result
}

/// Downloads every spec concurrently (up to `concurrency` workers), streaming
/// each response to `spec.dest` via a `.part` file and rendering a live
/// multi-line progress block unless `quiet` is set. Destinations stay owned by
/// `specs`; callers read them from there after this returns.
pub fn download_packages_parallel(
    specs: &[DownloadSpec],
    concurrency: usize,
    quiet: bool,
) -> Result<()> {
    if specs.is_empty() {
        return Ok(());
    }

    let state: Mutex<Vec<ItemState<'_>>> = Mutex::new(
        specs
            .iter()
            .map(|spec| ItemState {
                label: spec.label.as_str(),
                downloaded: 0,
                total: spec.total_size,
                started: None,
                finished: false,
                failed: false,
            })
            .collect(),
    );
    let next = AtomicUsize::new(0);
    let stop = AtomicBool::new(false);
    let done = AtomicBool::new(false);
    let error: Mutex<Option<String>> = Mutex::new(None);
    let worker_count = concurrency.clamp(1, specs.len());
    let print_progress = match quiet || !std::io::stdout().is_terminal() {
        true => false,
        false => true,
    };

    thread::scope(|scope| {
        let printer = print_progress.then(|| {
            scope.spawn(|| {
                let mut first = true;
                loop {
                    let lines: Vec<String> = {
                        let items = state.lock().unwrap();
                        items.iter().map(format_line).collect()
                    };
                    let mut out = std::io::stdout().lock();
                    let _ = render_progress(&mut out, &lines, first);
                    first = false;
                    if done.load(Ordering::Acquire) {
                        break;
                    }
                    thread::sleep(Duration::from_millis(100));
                }
            })
        });

        let workers: Vec<_> = (0..worker_count)
            .map(|_| {
                scope.spawn(|| loop {
                    if stop.load(Ordering::Relaxed) {
                        break;
                    }
                    let index = next.fetch_add(1, Ordering::Relaxed);
                    if index >= specs.len() {
                        break;
                    }
                    {
                        let mut items = state.lock().unwrap();
                        items[index].started = Some(Instant::now());
                    }
                    match download_one(&specs[index], index, &state, &stop) {
                        Ok(()) => {
                            let mut items = state.lock().unwrap();
                            items[index].finished = true;
                            if items[index].total > 0 {
                                items[index].downloaded = items[index].total;
                            }
                        }
                        Err(err) => {
                            stop.store(true, Ordering::Relaxed);
                            {
                                let mut items = state.lock().unwrap();
                                items[index].failed = true;
                            }
                            let mut slot = error.lock().unwrap();
                            if slot.is_none() {
                                *slot = Some(format!(
                                    "Failed to download {}: {}",
                                    specs[index].label, err
                                ));
                            }
                        }
                    }
                })
            })
            .collect();

        for worker in workers {
            let _ = worker.join();
        }
        done.store(true, Ordering::Release);
        if let Some(printer) = printer {
            let _ = printer.join();
        }
    });

    match error.into_inner().unwrap() {
        Some(message) => anyhow::bail!(message),
        None => Ok(()),
    }
}
