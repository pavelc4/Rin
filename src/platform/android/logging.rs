//! Small app-scoped file logger shared with the Kotlin UI log viewer.
//! Keeps only recent, non-verbose entries in `<prefix>/logs/rin.log`.

use std::fs::{self, File, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

const MAX_LOG_BYTES: u64 = 256 * 1024;

struct LogFile {
    path: PathBuf,
    file: File,
    size: u64,
}

static LOG_FILE: OnceLock<Mutex<LogFile>> = OnceLock::new();
static LOGGER: RinLogger = RinLogger;

struct RinLogger;

impl log::Log for RinLogger {
    fn enabled(&self, metadata: &log::Metadata<'_>) -> bool {
        metadata.target().starts_with("rin") || metadata.level() <= log::Level::Warn
    }

    fn log(&self, record: &log::Record<'_>) {
        if !self.enabled(record.metadata()) {
            return;
        }
        let Some(lock) = LOG_FILE.get() else {
            return;
        };
        let Ok(mut state) = lock.lock() else {
            return;
        };
        let millis = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis())
            .unwrap_or(0);
        let line = format!(
            "[{}] {:<5} {}: {}\n",
            millis,
            record.level().as_str(),
            record.target(),
            record.args()
        );
        if state.size + line.len() as u64 > MAX_LOG_BYTES {
            rotate(&state.path);
            if let Some((file, size)) = open_append(&state.path) {
                state.file = file;
                state.size = size;
            } else {
                return;
            }
        }
        if state.file.write_all(line.as_bytes()).is_ok() {
            state.size += line.len() as u64;
        }
    }

    fn flush(&self) {
        if let Some(lock) = LOG_FILE.get()
            && let Ok(mut state) = lock.lock()
        {
            let _ = state.file.flush();
        }
    }
}

fn rotate(path: &Path) {
    let old = path.with_extension("log.old");
    let _ = fs::rename(path, &old);
}

fn open_append(path: &Path) -> Option<(File, u64)> {
    let file = OpenOptions::new()
        .create(true)
        .append(true)
        .open(path)
        .ok()?;
    let size = fs::metadata(path).map(|m| m.len()).unwrap_or(0);
    Some((file, size))
}

/// Initializes the file logger under `<prefix>/logs/rin.log` once.
pub fn init(prefix: &str) {
    let _ = LOG_FILE.get_or_init(|| {
        let dir = PathBuf::from(prefix).join("logs");
        let _ = fs::create_dir_all(&dir);
        let path = dir.join("rin.log");
        if fs::metadata(&path).map(|m| m.len() > MAX_LOG_BYTES).unwrap_or(false) {
            rotate(&path);
        }
        let (file, size) = open_append(&path).unwrap_or_else(|| {
            let fallback = PathBuf::from("/dev/null");
            (OpenOptions::new().write(true).open(&fallback).unwrap_or_else(|_| {
                // Last resort: keep logging disabled rather than panic.
                File::open("/dev/null").unwrap()
            }), 0)
        });
        Mutex::new(LogFile { path, file, size })
    });
    let _ = log::set_logger(&LOGGER);
    log::set_max_level(log::LevelFilter::Info);
}
