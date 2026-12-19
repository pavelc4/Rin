//! Dependency-free benchmarks for parsing, dirty-frame encoding, concurrency,
//! and heavy workloads. Run with `cargo bench --bench terminal_bench`.
//! (uses a plain main so it also works with `cargo run --release --bench`).

use rin::renderer::encode::{encode_dirty_viewport_into, encode_row};
use rin::{AnsiParser, RenderContext, Renderer, TerminalBuffer, TerminalEngine};
use std::hint::black_box;
use std::sync::{Arc, Barrier, Mutex};
use std::thread;
use std::time::Instant;

struct NoopRenderer;
impl Renderer for NoopRenderer {
    fn render(&mut self, _context: &RenderContext) -> anyhow::Result<()> {
        Ok(())
    }
}

fn build_workload(lines: usize) -> Vec<u8> {
    let mut out = Vec::with_capacity(lines * 110);
    for i in 0..lines {
        out.extend_from_slice(
            format!(
                "\x1b[32mrin@pavelc\x1b[0m:\x1b[34m~/projects/rin\x1b[0m$ \x1b[33mrpkg\x1b[0m -Syu --line {i:05}\r\n"
            )
            .as_bytes(),
        );
    }
    out
}

fn bench_parse_execute() {
    let data = build_workload(12_000);
    let bytes = data.len() as f64;
    let mut parser = AnsiParser::new();
    let mut buffer = TerminalBuffer::new(80, 24);
    let mut commands = Vec::new();

    // Warm up.
    for chunk in data.chunks(16_384) {
        parser.parse_into(chunk, &mut commands).unwrap();
        for cmd in commands.drain(..) {
            buffer.execute_command(cmd).unwrap();
        }
    }

    let iterations = 10;
    let started = Instant::now();
    for _ in 0..iterations {
        for chunk in data.chunks(16_384) {
            parser.parse_into(chunk, &mut commands).unwrap();
            for cmd in commands.drain(..) {
                buffer.execute_command(cmd).unwrap();
            }
        }
    }
    let elapsed = started.elapsed();
    let total_bytes = bytes * iterations as f64;
    let mb_s = total_bytes / elapsed.as_secs_f64() / 1_000_000.0;
    println!(
        "parse+execute      : {:>8.2} ms total | {:>7.1} MB/s | {:>6.2} M lines/s",
        elapsed.as_secs_f64() * 1000.0,
        mb_s,
        (12_000.0 * iterations as f64) / elapsed.as_secs_f64() / 1_000_000.0
    );
}

fn bench_dirty_frames() {
    let mut buffer = TerminalBuffer::new(80, 24);
    let mut parser = AnsiParser::new();
    let mut commands = Vec::new();
    let sample = build_workload(40);
    for chunk in sample.chunks(4096) {
        parser.parse_into(chunk, &mut commands).unwrap();
        for cmd in commands.drain(..) {
            buffer.execute_command(cmd).unwrap();
        }
    }
    let mut out = vec![0i32; 24 * (2 + 80 * 3)];

    // Legacy path: allocate a new Vec per row per frame (what JNI used to do).
    let legacy_iters = 2_000;
    terminal_bench_line(|| {
        let mut rows = 0usize;
        for y in 0..24 {
            if let Some(row) = buffer.viewport_row(y) {
                rows += encode_row(row).len();
            }
        }
        rows
    }, "legacy per-row encode", legacy_iters);

    // New path: one preallocated slice for all dirty rows.
    let full_iters = 10_000;
    let elapsed = terminal_bench_line(|| {
        buffer.grid_mut().mark_all_dirty();
        encode_dirty_viewport_into(&mut buffer, &mut out).unwrap_or(0)
    }, "dirty frame (all rows)", full_iters);
    println!(
        "  per-frame cost   : legacy {:>6.2} us | new dirty-frame {:>6.2} us",
        legacy_time_us(&buffer, legacy_iters),
        elapsed.as_secs_f64() * 1_000_000.0 / full_iters as f64
    );

    // Single changed row (typical typing/output frame).
    let single_iters = 50_000;
    let elapsed = terminal_bench_line(|| {
        buffer.grid_mut().mark_row_dirty(12);
        encode_dirty_viewport_into(&mut buffer, &mut out).unwrap_or(0)
    }, "dirty frame (1 row)", single_iters);
    println!(
        "  one-row update   : {:>6.2} us/frame",
        elapsed.as_secs_f64() * 1_000_000.0 / single_iters as f64
    );

    // Small-buffer retry safety: encode 0 rows when nothing is dirty.
    let empty_iters = 100_000;
    let elapsed = terminal_bench_line(|| {
        encode_dirty_viewport_into(&mut buffer, &mut out).unwrap_or(0)
    }, "no-op dirty frame", empty_iters);
    println!(
        "  no dirty rows    : {:>6.3} us/frame",
        elapsed.as_secs_f64() * 1_000_000.0 / empty_iters as f64
    );
}

fn legacy_time_us(buffer: &TerminalBuffer, iters: usize) -> f64 {
    let started = Instant::now();
    for _ in 0..iters {
        let mut sum = 0usize;
        for y in 0..24 {
            if let Some(row) = buffer.viewport_row(y) {
                sum += encode_row(row).len();
            }
        }
        black_box(sum);
    }
    started.elapsed().as_secs_f64() * 1_000_000.0 / iters as f64
}

fn terminal_bench_line(
    mut f: impl FnMut() -> usize,
    label: &str,
    iters: usize,
) -> std::time::Duration {
    let started = Instant::now();
    let mut acc = 0usize;
    for _ in 0..iters {
        acc = acc.wrapping_add(f());
    }
    let elapsed = started.elapsed();
    black_box(acc);
    println!(
        "{label:<19}: {:>8.2} ms total | {:>7.2} us/iter",
        elapsed.as_secs_f64() * 1000.0,
        elapsed.as_secs_f64() * 1_000_000.0 / iters as f64
    );
    elapsed
}

fn bench_scrollback_heavy() {
    let data = build_workload(20_000);
    let mut engine = TerminalEngine::new(80, 24, Box::new(NoopRenderer));
    let started = Instant::now();
    for chunk in data.chunks(16_384) {
        engine.write(chunk).unwrap();
    }
    engine.render().unwrap();
    let elapsed = started.elapsed();
    println!(
        "scrollback flood   : {:>8.2} ms | {:>7.1} k lines/s | bytes {}",
        elapsed.as_secs_f64() * 1000.0,
        20_000.0 / elapsed.as_secs_f64() / 1000.0,
        data.len()
    );
}

fn bench_concurrency() {
    let threads = 4usize;
    let writes_per_thread = 250usize;
    let chunk = build_workload(1); // ~110 bytes per write
    let shared = Arc::new(Mutex::new(TerminalEngine::new(
        80,
        24,
        Box::new(NoopRenderer),
    )));
    let barrier = Arc::new(Barrier::new(threads + 1));

    let started = Instant::now();
    let mut handles = Vec::new();
    for _ in 0..threads {
        let shared = shared.clone();
        let barrier = barrier.clone();
        let chunk = chunk.clone();
        handles.push(thread::spawn(move || {
            barrier.wait();
            for _ in 0..writes_per_thread {
                let mut guard = shared.lock().unwrap();
                guard.write(&chunk).unwrap();
            }
            writes_per_thread
        }));
    }
    barrier.wait();
    for h in handles {
        h.join().unwrap();
    }
    let contended = started.elapsed();

    // Parallel independent engines for the same total writes.
    let barrier = Arc::new(Barrier::new(threads + 1));
    let started = Instant::now();
    let mut handles = Vec::new();
    for _ in 0..threads {
        let barrier = barrier.clone();
        let chunk = chunk.clone();
        handles.push(thread::spawn(move || {
            let mut engine = TerminalEngine::new(80, 24, Box::new(NoopRenderer));
            barrier.wait();
            for _ in 0..writes_per_thread {
                engine.write(&chunk).unwrap();
            }
        }));
    }
    barrier.wait();
    for h in handles {
        h.join().unwrap();
    }
    let parallel = started.elapsed();

    let total = (threads * writes_per_thread) as f64;
    println!(
        "concurrency        : shared-lock {:>7.2} ms ({:>7.0} writes/s) | parallel {:>7.2} ms ({:>7.0} writes/s)",
        contended.as_secs_f64() * 1000.0,
        total / contended.as_secs_f64(),
        parallel.as_secs_f64() * 1000.0,
        total / parallel.as_secs_f64()
    );
}

fn bench_resize_storm() {
    let mut engine = TerminalEngine::new(80, 24, Box::new(NoopRenderer));
    let mut out = vec![0i32; 128 * 1024];
    let started = Instant::now();
    for i in 0..500 {
        let cols = 20 + (i % 100);
        let rows = 4 + (i % 20);
        engine.resize(cols, rows).unwrap();
        engine.write(b"\x1b[32mresize\x1b[0m test\r\n").unwrap();
        let _ = encode_dirty_viewport_into(engine.buffer_mut(), &mut out);
    }
    let elapsed = started.elapsed();
    println!(
        "resize storm       : {:>8.2} ms | {:>7.2} us/op",
        elapsed.as_secs_f64() * 1000.0,
        elapsed.as_secs_f64() * 1_000_000.0 / 500.0
    );
}

fn main() {
    println!("== Rin backend benchmark ==");
    bench_parse_execute();
    bench_dirty_frames();
    bench_scrollback_heavy();
    bench_concurrency();
    bench_resize_storm();
}
