//! Concurrency and heavy-task stress coverage for the backend engine.

use rin::renderer::encode::encode_dirty_viewport_into;
use rin::{AnsiParser, RenderContext, Renderer, TerminalBuffer, TerminalEngine};
use std::sync::{Arc, Barrier, Mutex};
use std::thread;
use std::time::Instant;

struct NoopRenderer;
impl Renderer for NoopRenderer {
    fn render(&mut self, _context: &RenderContext) -> anyhow::Result<()> {
        Ok(())
    }
}

fn payload(thread_id: usize, chunks: usize) -> Vec<u8> {
    let mut data = Vec::new();
    for i in 0..chunks {
        data.extend_from_slice(
            format!(
                "\x1b[32mt{thread_id}\x1b[0m line-{i:04} \x1b[34m~/projects/rin\x1b[0m$ echo ok\r\n"
            )
            .as_bytes(),
        );
    }
    data
}

#[test]
fn concurrent_writes_through_shared_engine_lock_stay_consistent() {
    let engine = Arc::new(Mutex::new(TerminalEngine::new(80, 24, Box::new(NoopRenderer))));
    let barrier = Arc::new(Barrier::new(5));
    let mut handles = Vec::new();

    // Four writer threads plus one render/encoder thread sharing one engine.
    for t in 0..4 {
        let engine = engine.clone();
        let barrier = barrier.clone();
        handles.push(thread::spawn(move || {
            barrier.wait();
            for i in 0..40 {
                let data = payload(t, 1);
                let mut guard = engine.lock().unwrap();
                guard.write(&data).unwrap();
                if i % 10 == 0 {
                    guard.render().unwrap();
                }
            }
        }));
    }

    let engine_render = engine.clone();
    let barrier_render = barrier.clone();
    let render_handle = thread::spawn(move || {
        barrier_render.wait();
        for _ in 0..80 {
            let mut guard = engine_render.lock().unwrap();
            guard.render().unwrap();
            let mut out = vec![0i32; 64 * 1024];
            let _ = encode_dirty_viewport_into(guard.buffer_mut(), &mut out);
        }
    });

    for h in handles {
        h.join().unwrap();
    }
    render_handle.join().unwrap();

    let guard = engine.lock().unwrap();
    assert_eq!(guard.buffer().grid().width(), 80);
    assert_eq!(guard.buffer().grid().height(), 24);
}

#[test]
fn parallel_engines_remain_isolated() {
    let barrier = Arc::new(Barrier::new(4));
    let mut handles = Vec::new();
    for t in 0..4 {
        let barrier = barrier.clone();
        handles.push(thread::spawn(move || {
            let mut buffer = TerminalBuffer::new(40, 8);
            let mut parser = AnsiParser::new();
            let mut commands = Vec::new();
            let mut out = vec![0i32; 4096];
            let data = payload(t, 200);
            barrier.wait();
            for chunk in data.chunks(1024) {
                parser.parse_into(chunk, &mut commands).unwrap();
                for cmd in commands.drain(..) {
                    buffer.execute_command(cmd).unwrap();
                }
                let _ = encode_dirty_viewport_into(&mut buffer, &mut out);
            }
            let text: String = (0..buffer.grid().height())
                .filter_map(|y| buffer.grid().row(y))
                .flat_map(|row| row.iter().map(|c| c.character))
                .collect();
            assert!(text.contains(&format!("t{t}")));
        }));
    }
    for h in handles {
        h.join().unwrap();
    }
}

#[test]
fn heavy_output_keeps_scrollback_bounded() {
    let mut buffer = TerminalBuffer::new(80, 24);
    buffer.set_scrollback_limit(200);
    let mut parser = AnsiParser::new();
    let mut commands = Vec::new();
    let line = b"\x1b[32mrin\x1b[0m: flooding output with color and cursor moves \r\n";
    let started = Instant::now();

    for _ in 0..3000 {
        parser.parse_into(line, &mut commands).unwrap();
        for cmd in commands.drain(..) {
            buffer.execute_command(cmd).unwrap();
        }
    }

    assert_eq!(buffer.grid().height(), 24);
    assert!(buffer.scrollback_len() <= 200);
    assert!(
        started.elapsed().as_secs_f64() < 10.0,
        "heavy flood should finish promptly"
    );
}

#[test]
fn resize_storm_with_output_and_encoding_is_stable() {
    let mut engine = TerminalEngine::new(80, 24, Box::new(NoopRenderer));
    let mut out = vec![0i32; 128 * 1024];
    for i in 0..120 {
        let cols = 20 + (i % 100);
        let rows = 4 + (i % 20);
        engine.resize(cols, rows).unwrap();
        engine
            .write(format!("\x1b[32mstep {i}\x1b[0m resize {cols}x{rows}\r\n").as_bytes())
            .unwrap();
        engine.render().unwrap();
        let guard = engine.buffer();
        assert_eq!(guard.grid().width(), cols);
        assert_eq!(guard.grid().height(), rows);
        assert!(guard.cursor_y() < rows);
        let _ = encode_dirty_viewport_into(engine.buffer_mut(), &mut out);
    }
}

#[test]
fn concurrent_parser_buffers_are_reused_without_cross_talk() {
    let barrier = Arc::new(Barrier::new(3));
    let mut handles = Vec::new();
    for t in 0..3 {
        let barrier = barrier.clone();
        handles.push(thread::spawn(move || {
            let mut parser = AnsiParser::new();
            let mut commands = Vec::new();
            let mut buffer = TerminalBuffer::new(32, 4);
            barrier.wait();
            for round in 0..500 {
                let text = format!("\x1b[3{t}m{t}-{round}\x1b[0m");
                parser.parse_into(text.as_bytes(), &mut commands).unwrap();
                for cmd in commands.drain(..) {
                    buffer.execute_command(cmd).unwrap();
                }
                assert!(commands.is_empty());
                let text: String = (0..buffer.grid().height())
                    .filter_map(|y| buffer.grid().row(y))
                    .flat_map(|row| row.iter().map(|c| c.character))
                    .collect();
                assert!(text.contains(&format!("{t}-")));
            }
        }));
    }
    for h in handles {
        h.join().unwrap();
    }
}
