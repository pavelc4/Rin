//! Concurrent, streaming package downloads for rpkg.

use anyhow::Result;
use colored::Colorize;
use sha2::{Digest, Sha256};
use std::fs::{self, File, OpenOptions};
use std::io::{BufWriter, IsTerminal, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::Mutex;
use std::thread;
use std::time::{Duration, Instant};

pub const MAX_PARALLEL_DOWNLOADS: usize = 4;

pub struct DownloadSpec<'a> {
    pub url: String,
    pub dest: PathBuf,
    pub label: String,
    pub total_size: u64,
    pub sha256: &'a str,
}

const MAX_DOWNLOAD_ATTEMPTS: usize = 3;
const RETRY_BACKOFF_MS: u64 = 250;

struct ItemState<'a> {
    label: &'a str,
    downloaded: u64,
    total: u64,
    started: Option<Instant>,
    finished: bool,
    failed: bool,
}

fn truncate_label(label: &str, max_len: usize) -> String {
    match label.chars().count() > max_len {
        true => {
            let keep = max_len.saturating_sub(3);
            let mut out: String = label.chars().take(keep).collect();
            out.push_str("...");
            out
        }
        false => label.to_string(),
    }
}

fn fit_line(line: String, columns: usize) -> String {
    match line.chars().count() <= columns {
        true => line,
        false => line.chars().take(columns).collect(),
    }
}

fn progress_bar(filled: usize, len: usize) -> String {
    let mut bar = String::with_capacity(len);
    for i in 0..len {
        bar.push(match i.cmp(&filled) {
            std::cmp::Ordering::Less => '#',
            std::cmp::Ordering::Equal => 'C',
            std::cmp::Ordering::Greater => '-',
        });
    }
    bar
}

fn terminal_columns() -> usize {
    #[cfg(unix)]
    {
        let mut ws: libc::winsize = unsafe { std::mem::zeroed() };
        let ok = unsafe { libc::ioctl(libc::STDOUT_FILENO, libc::TIOCGWINSZ, &mut ws) } == 0;
        if ok && ws.ws_col > 0 {
            return ws.ws_col as usize;
        }
    }
    std::env::var("COLUMNS")
        .ok()
        .and_then(|v| v.parse::<usize>().ok())
        .filter(|&n| n > 0)
        .unwrap_or(80)
}

fn format_line(item: &ItemState, columns: usize) -> String {
    match (item.failed, item.started) {
        (true, _) => fit_line(
            format!("{:<18} download failed", truncate_label(item.label, 18)),
            columns,
        ),
        (false, None) => fit_line(
            format!("{:<18} waiting...", truncate_label(item.label, 18)),
            columns,
        ),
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
            let ratio = match total > 0 {
                true => (item.downloaded as f64 / total as f64).clamp(0.0, 1.0),
                false => 1.0,
            };
            let mib = item.downloaded as f64 / 1048576.0;

            let bar_len = 20usize;
            let filled = (bar_len as f64 * ratio) as usize;
            let plain_bar = progress_bar(filled, bar_len);
            let full_plain = format!(
                "{:<18} {:>5.1} MiB {:>6.1} KiB/s [{}] {:>3.0}%",
                truncate_label(item.label, 18),
                mib,
                speed_kb,
                plain_bar,
                percent
            );
            if full_plain.chars().count() <= columns {
                return format!(
                    "{:<18} {:>5.1} MiB {:>6.1} KiB/s [{}] {:>3.0}%",
                    truncate_label(item.label, 18),
                    mib,
                    speed_kb,
                    plain_bar.cyan(),
                    percent
                );
            }

            let bar_len = 10usize;
            let filled = (bar_len as f64 * ratio) as usize;
            let plain_bar = progress_bar(filled, bar_len);
            let medium_plain = format!(
                "{:<12} [{}] {:>3.0}% {:>5.1} MiB",
                truncate_label(item.label, 12),
                plain_bar,
                percent,
                mib
            );
            if medium_plain.chars().count() <= columns {
                return format!(
                    "{:<12} [{}] {:>3.0}% {:>5.1} MiB",
                    truncate_label(item.label, 12),
                    plain_bar.cyan(),
                    percent,
                    mib
                );
            }

            let bar_len = 6usize;
            let filled = (bar_len as f64 * ratio) as usize;
            let plain_bar = progress_bar(filled, bar_len);
            let small_plain = format!(
                "{:<8} [{}] {:>3.0}%",
                truncate_label(item.label, 8),
                plain_bar,
                percent
            );
            if small_plain.chars().count() <= columns {
                return format!(
                    "{:<8} [{}] {:>3.0}%",
                    truncate_label(item.label, 8),
                    plain_bar.cyan(),
                    percent
                );
            }

            // Too narrow for a bar: keep a single truncated label row so the
            // cursor-up block never wraps and duplicates progress lines.
            fit_line(truncate_label(item.label, columns), columns)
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

fn build_agent() -> ureq::Agent {
    let config = ureq::Agent::config_builder()
        .timeout_connect(Some(Duration::from_secs(10)))
        .timeout_per_read(Some(Duration::from_secs(30)))
        .build();
    ureq::Agent::new_with_config(config)
}

fn verify_sha256(path: &Path, expected: &str) -> Result<()> {
    match expected.is_empty() {
        true => return Ok(()),
        false => {}
    }
    let mut file = File::open(path)?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 16 * 1024];
    loop {
        let n = file.read(&mut buf)?;
        match n {
            0 => break,
            _ => hasher.update(&buf[..n]),
        }
    }
    let digest = hasher.finalize();
    let actual: String = digest.iter().map(|b| format!("{b:02x}")).collect();
    match actual.eq_ignore_ascii_case(expected) {
        true => Ok(()),
        false => anyhow::bail!("SHA-256 mismatch (expected {expected}, got {actual})"),
    }
}

fn download_attempt(
    spec: &DownloadSpec<'_>,
    index: usize,
    state: &Mutex<Vec<ItemState<'_>>>,
    stop: &AtomicBool,
    agent: &ureq::Agent,
) -> Result<()> {
    let part = spec.dest.with_extension("part");
    if let Some(parent) = spec.dest.parent() {
        fs::create_dir_all(parent)?;
    }
    let existing = fs::metadata(&part).map(|m| m.len()).unwrap_or(0);
    let request = agent.get(&spec.url);
    let request = match existing > 0 {
        true => request.header("Range", format!("bytes={existing}-")),
        false => request,
    };
    let rsp = request.call()?;
    let status = rsp.status().as_u16();
    match status {
        200 | 206 => {}
        _ => anyhow::bail!("HTTP {status}"),
    }
    let append = status == 206 && existing > 0;
    let mut reader = rsp.into_body().into_reader();
    let file = match append {
        true => OpenOptions::new().append(true).open(&part)?,
        false => File::create(&part)?,
    };
    let mut writer = BufWriter::new(file);
    let mut chunk = [0u8; 16 * 1024];
    let mut downloaded: u64 = match append {
        true => existing,
        false => 0,
    };
    if let Ok(mut items) = state.lock() {
        items[index].downloaded = downloaded;
    }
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
    if let Ok(mut items) = state.lock() {
        items[index].downloaded = downloaded;
        if items[index].total == 0 {
            items[index].total = downloaded;
        }
    }
    Ok(())
}

fn download_one(
    spec: &DownloadSpec<'_>,
    index: usize,
    state: &Mutex<Vec<ItemState<'_>>>,
    stop: &AtomicBool,
    agent: &ureq::Agent,
) -> Result<()> {
    let part = spec.dest.with_extension("part");
    let mut last_error: Option<anyhow::Error> = None;

    for attempt in 0..MAX_DOWNLOAD_ATTEMPTS {
        if stop.load(Ordering::Relaxed) {
            anyhow::bail!("cancelled");
        }
        let outcome = download_attempt(spec, index, state, stop, agent).and_then(|()| {
            verify_sha256(&part, spec.sha256).map_err(|e| {
                let _ = fs::remove_file(&part);
                e
            })?;
            fs::rename(&part, &spec.dest)?;
            Ok(())
        });
        match outcome {
            Ok(()) => return Ok(()),
            Err(err) => {
                last_error = Some(err);
                if attempt + 1 < MAX_DOWNLOAD_ATTEMPTS {
                    let backoff = Duration::from_millis(RETRY_BACKOFF_MS << attempt);
                    thread::sleep(backoff);
                }
            }
        }
    }

    match last_error {
        Some(err) => Err(err),
        None => anyhow::bail!("download failed"),
    }
}

/// Downloads every spec concurrently (up to `concurrency` workers), streaming
/// each response to `spec.dest` via a `.part` file and rendering a live
/// multi-line progress block unless `quiet` is set. Destinations stay owned by
/// `specs`; callers read them from there after this returns.
pub fn download_packages_parallel(
    specs: &[DownloadSpec<'_>],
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
    let agent = build_agent();

    thread::scope(|scope| {
        let printer = print_progress.then(|| {
            scope.spawn(|| {
                let mut first = true;
                loop {
                    let columns = terminal_columns().max(1);
                    let lines: Vec<String> = {
                        let items = state.lock().unwrap();
                        items.iter().map(|item| format_line(item, columns)).collect()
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
                    match download_one(&specs[index], index, &state, &stop, &agent) {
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
