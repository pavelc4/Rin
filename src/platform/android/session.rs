use crate::renderer::AndroidRenderer;
use crate::{Pty, TerminalEngine};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;

pub struct TerminalSession {
    pub engine: Arc<Mutex<TerminalEngine>>,
    pub pty: Arc<Mutex<Pty>>,
    pub is_alive: Arc<AtomicBool>,
}

impl TerminalSession {
    pub fn new(
        width: usize,
        height: usize,
        font_size: f32,
        home_dir: &str,
        username: &str,
        shell_path: &str,
        prefix: &str,
        su_path: Option<&str>,
    ) -> anyhow::Result<Self> {
        let renderer = Box::new(AndroidRenderer::new(font_size));
        let engine = Arc::new(Mutex::new(TerminalEngine::new(width, height, renderer)));

        // Root sessions still need `su` as the entrypoint, but the chosen
        // shell must be what actually runs inside it.
        let (program, args) = match su_path {
            Some(su) => {
                let quoted = shell_path.replace('\'', r"'\''");
                (
                    su.to_string(),
                    vec!["-c".to_string(), format!("exec '{quoted}'")],
                )
            }
            None => (shell_path.to_string(), Vec::new()),
        };

        let pty = Arc::new(Mutex::new(Pty::spawn(
            &program,
            &args,
            width as u16,
            height as u16,
            Some(home_dir),
            Some(username),
            Some(prefix),
        )?));

        let pty_clone = pty.clone();
        let engine_clone = engine.clone();
        let is_alive = Arc::new(AtomicBool::new(true));
        let is_alive_clone = is_alive.clone();

        thread::spawn(move || {
            let mut buffer = [0u8; 16384];
            let mut reader = {
                let mut pty_guard = pty_clone.lock().unwrap();
                match pty_guard.take_reader() {
                    Ok(r) => r,
                    Err(e) => {
                        log::error!("Failed to take PTY reader: {}", e);
                        return;
                    }
                }
            };

            loop {
                match reader.read(&mut buffer) {
                    Ok(0) => {
                        log::info!("PTY closed (EOF)");
                        let msg = "\r\n\x1b[1;31m[Process completed (EOF) - Press Enter to close]\x1b[0m\r\n";
                        let mut engine_guard = engine_clone.lock().unwrap();
                        let _ = engine_guard.write(msg.as_bytes());
                        is_alive_clone.store(false, Ordering::SeqCst);
                        break;
                    }
                    Ok(n) => {
                        let mut engine_guard = engine_clone.lock().unwrap();
                        if let Err(e) = engine_guard.write(&buffer[..n]) {
                            log::error!("Failed to write to engine: {}", e);
                        }
                        let responses = engine_guard.buffer_mut().drain_responses();
                        drop(engine_guard);
                        if !responses.is_empty()
                            && let Ok(mut pty_guard) = pty_clone.lock()
                        {
                            for response in &responses {
                                if let Err(e) = pty_guard.write(response) {
                                    log::error!("Failed to write terminal response: {}", e);
                                }
                            }
                        }
                    }
                    Err(e) => {
                        log::error!("Error reading from PTY: {}", e);
                        let msg = format!(
                            "\r\n\x1b[1;31m[Process error: {} - Press Enter to close]\x1b[0m\r\n",
                            e
                        );
                        let mut engine_guard = engine_clone.lock().unwrap();
                        let _ = engine_guard.write(msg.as_bytes());
                        is_alive_clone.store(false, Ordering::SeqCst);
                        break;
                    }
                }
            }
        });

        Ok(Self {
            engine,
            pty,
            is_alive,
        })
    }

    pub fn write(&self, data: &[u8]) -> anyhow::Result<usize> {
        let mut pty = self.pty.lock().unwrap();
        pty.write(data).map(|()| data.len())
    }

    pub fn write_to_engine(&self, data: &[u8]) -> anyhow::Result<()> {
        let mut engine = self.engine.lock().unwrap();
        engine.write(data)
    }

    pub fn render(&self) -> anyhow::Result<()> {
        let mut engine = self.engine.lock().unwrap();
        engine.render()
    }

    pub fn resize(&self, width: usize, height: usize) -> anyhow::Result<()> {
        let mut engine = self.engine.lock().unwrap();
        engine.resize(width, height)?;

        let mut pty = self.pty.lock().unwrap();
        pty.resize(width as u16, height as u16)?;

        Ok(())
    }

    pub fn get_buffer(&self) -> Arc<Mutex<TerminalEngine>> {
        self.engine.clone()
    }
}
