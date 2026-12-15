// SAFETY: All functions with extern "system" ABI are JNI entry points called from Java.
// #[unsafe(no_mangle)] is required for JNI symbol resolution.
// EnvUnowned is only valid on the calling JNI thread and must not be stored or accessed
// from other threads. JString/JClass/JByteArray parameters are local references valid
// only for the duration of the JNI call. resolve::<ThrowRuntimeExAndDefault>() will
// throw a Java RuntimeException on error; the Kotlin caller must check for exceptions
// after each native call.

use super::session::TerminalSession;
use jni::EnvUnowned;
use jni::objects::{JByteArray, JClass, JIntArray, JString};
use jni::sys::{jint, jlong};
use std::collections::HashMap;
use std::fmt::Write;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Once, OnceLock, RwLock};

static LOGGER_INIT: Once = Once::new();

fn ensure_logger() {
    #[cfg(feature = "android")]
    LOGGER_INIT.call_once(|| {
        android_logger::init_once(
            android_logger::Config::default()
                .with_max_level(log::LevelFilter::Debug)
                .with_tag("RinNative"),
        );
    });
}

type EngineHandle = jlong;

const SESSION_ERR: jint = -1;

static SESSIONS: OnceLock<Arc<RwLock<HashMap<EngineHandle, TerminalSession>>>> = OnceLock::new();
static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);

fn get_sessions() -> Arc<RwLock<HashMap<EngineHandle, TerminalSession>>> {
    SESSIONS
        .get_or_init(|| Arc::new(RwLock::new(HashMap::new())))
        .clone()
}

fn get_jstring(env: &mut EnvUnowned<'_>, s: &JString<'_>) -> String {
    env.with_env(|env| -> jni::errors::Result<String> {
        #[allow(deprecated)]
        let java_str = env.get_string(s).map(String::from)?;
        Ok(java_str)
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

fn with_session<R>(handle: jlong, f: impl FnOnce(&TerminalSession) -> R) -> Option<R> {
    let sessions = get_sessions();
    let sessions = sessions.read().unwrap();
    sessions.get(&handle).map(f)
}

fn create_banner(
    is_root: bool,
    _has_storage_permission: bool,
    _home_dir: &str,
    _username: &str,
) -> String {
    let mut banner = String::from(concat!(
        "\x1b[36m",
        r"  ____  _       ",
        "\r\n",
        r" |  _ \(_)_ __  ",
        "\r\n",
        r" | |_) | | '_ \ ",
        "\r\n",
        r" |  _ <| | | | |",
        "\r\n",
        r" |_| \_\_|_| |_|",
        "\r\n",
        "\x1b[0m\r\n",
        " \x1b[90mTerminal v",
        env!("CARGO_PKG_VERSION"),
        "\x1b[0m\r\n",
        " \x1b[90mgithub.com/pavelc4/Rin\x1b[0m\r\n",
        "\r\n",
    ));

    if is_root {
        banner.push_str(concat!(
            " \x1b[31m\x1b[1mROOT SESSION\x1b[0m\r\n",
            " \x1b[33mType '\x1b[1mrpkg -h\x1b[0m\x1b[33m' for the package manager\x1b[0m\r\n",
            "\r\n",
        ));
    } else {
        banner.push_str(concat!(
            " \x1b[33mType '\x1b[1mrpkg -h\x1b[0m\x1b[33m' for the package manager\x1b[0m\r\n",
            "\r\n",
        ));
    }

    banner
}

#[allow(clippy::too_many_arguments)]
fn create_engine_inner(
    width: jint,
    height: jint,
    font_size: f32,
    home_dir: &str,
    username: &str,
    has_storage_permission: bool,
    is_root: bool,
    su_path: Option<&str>,
    prefix: &str,
    shell_path: &str,
) -> Result<jlong, anyhow::Error> {
    ensure_logger();

    let username_str = if username.is_empty() {
        "user"
    } else {
        username
    };

    let label = if is_root { "Root Engine" } else { "Engine" };
    log::info!(
        "Creating {}: {}x{}, HOME={}, USER={}",
        label,
        width,
        height,
        home_dir,
        username_str
    );

    let session = TerminalSession::new(
        width as usize,
        height as usize,
        font_size,
        home_dir,
        username_str,
        shell_path,
        prefix,
        su_path,
    )?;

    let buffer = session.get_buffer();
    let mut engine = buffer.lock().unwrap();
    let banner = create_banner(is_root, has_storage_permission, home_dir, username_str);
    let _ = engine.write(banner.as_bytes());

    let handle = NEXT_HANDLE.fetch_add(1, Ordering::SeqCst);
    get_sessions().write().unwrap().insert(handle, session);

    log::info!("{} created with handle: {}", label, handle);
    Ok(handle)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_createEngine(
    mut env: EnvUnowned,
    _class: JClass,
    width: jint,
    height: jint,
    font_size: f32,
    home_dir: JString,
    username: JString,
    has_storage_permission: jint,
    prefix: JString,
    shell_path: JString,
) -> jlong {
    let home_dir_str = get_jstring(&mut env, &home_dir);
    let username_str = get_jstring(&mut env, &username);
    let prefix_str = get_jstring(&mut env, &prefix);
    let shell_path_str = get_jstring(&mut env, &shell_path);
    match create_engine_inner(
        width,
        height,
        font_size,
        &home_dir_str,
        &username_str,
        has_storage_permission != 0,
        false,
        None,
        &prefix_str,
        &shell_path_str,
    ) {
        Ok(handle) => handle,
        Err(e) => {
            log::error!("Failed to create engine: {}", e);
            0
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_createRootEngine(
    mut env: EnvUnowned,
    _class: JClass,
    width: jint,
    height: jint,
    font_size: f32,
    home_dir: JString,
    username: JString,
    has_storage_permission: jint,
    su_path: JString,
    prefix: JString,
    shell_path: JString,
) -> jlong {
    let home_dir_str = get_jstring(&mut env, &home_dir);
    let username_str = get_jstring(&mut env, &username);
    let su_path_str = get_jstring(&mut env, &su_path);
    let prefix_str = get_jstring(&mut env, &prefix);
    let shell_path_str = get_jstring(&mut env, &shell_path);
    match create_engine_inner(
        width,
        height,
        font_size,
        &home_dir_str,
        &username_str,
        has_storage_permission != 0,
        true,
        Some(&su_path_str),
        &prefix_str,
        &shell_path_str,
    ) {
        Ok(handle) => handle,
        Err(e) => {
            log::error!("Failed to create root engine: {}", e);
            0
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_destroyEngine(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) {
    get_sessions().write().unwrap().remove(&handle);
    log::info!("Engine destroyed: {}", handle);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_write(
    mut env: EnvUnowned,
    _class: JClass,
    handle: jlong,
    data: JByteArray,
) -> jint {
    let outcome = env.with_env(|env| env.convert_byte_array(&data));
    let bytes: Vec<u8> = outcome.resolve::<jni::errors::ThrowRuntimeExAndDefault>();
    // Typing means "take me back to the prompt", like Termux.
    with_session(handle, |session| {
        session.get_buffer().lock().unwrap().buffer_mut().scroll_to_bottom()
    });
    with_session(handle, |session| match session.write(&bytes) {
        Ok(_) => 0,
        Err(e) => {
            log::error!("Failed to write to PTY: {}", e);
            SESSION_ERR
        }
    })
    .unwrap_or(SESSION_ERR)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_writeToEngine(
    mut env: EnvUnowned,
    _class: JClass,
    handle: jlong,
    data: JByteArray,
) -> jint {
    let outcome = env.with_env(|env| env.convert_byte_array(&data));
    let bytes: Vec<u8> = outcome.resolve::<jni::errors::ThrowRuntimeExAndDefault>();
    with_session(handle, |session| match session.write_to_engine(&bytes) {
        Ok(_) => 0,
        Err(e) => {
            log::error!("Failed to write to engine: {}", e);
            -1
        }
    })
    .unwrap_or(-2)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_render(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) -> jint {
    with_session(handle, |session| match session.render() {
        Ok(_) => 0,
        Err(_) => -1,
    })
    .unwrap_or(-1)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_resize(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
    width: jint,
    height: jint,
) -> jint {
    with_session(handle, |session| {
        match session.resize(width as usize, height as usize) {
            Ok(_) => 0,
            Err(_) => -1,
        }
    })
    .unwrap_or(-1)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_getLine<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: jlong,
    y: jint,
) -> JString<'local> {
    let line = with_session(handle, |session| {
        let buffer = session.get_buffer();
        let engine = buffer.lock().unwrap();
        let buffer = engine.buffer();
        let grid = buffer.grid();
        grid.row(y as usize)
            .map(|row| row.iter().map(|c| c.character).collect::<String>())
    })
    .flatten()
    .unwrap_or_default();
    env.with_env(|env| env.new_string(line))
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_getCursorX(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) -> jint {
    with_session(handle, |session| {
        let buffer = session.get_buffer();
        let engine = buffer.lock().unwrap();
        engine.buffer().cursor_pos().0 as jint
    })
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_getCursorY(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) -> jint {
    with_session(handle, |session| {
        let buffer = session.get_buffer();
        let engine = buffer.lock().unwrap();
        engine.buffer().cursor_pos().1 as jint
    })
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_getCellData<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: jlong,
    y: jint,
) -> JString<'local> {
    let result = with_session(handle, |session| {
        let buffer = session.get_buffer();
        let engine = buffer.lock().unwrap();
        let buffer = engine.buffer();
        let grid = buffer.grid();
        grid.row(y as usize).map(|row| {
            let mut result = String::with_capacity(row.len() * 32);
            for cell in row.iter() {
                if cell.wide_spacer {
                    continue;
                }

                let style = &cell.style;
                let (fg, bg) = if style.reverse {
                    (&style.bg, &style.fg)
                } else {
                    (&style.fg, &style.bg)
                };

                let _ = write!(
                    result,
                    "{}\t{},{},{}\t{},{},{}",
                    cell.character, fg.r, fg.g, fg.b, bg.r, bg.g, bg.b
                );
                result.push('\t');

                if style.bold {
                    result.push('b');
                }
                if style.italic {
                    result.push('i');
                }
                if style.dim {
                    result.push('d');
                }
                if cell.wide {
                    result.push('w');
                }

                result.push('\n');
            }
            result
        })
    })
    .flatten()
    .unwrap_or_default();
    env.with_env(|env| env.new_string(result))
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

fn encode_row(row: &[crate::core::cell::Cell]) -> Vec<i32> {
    let mut data = Vec::with_capacity(row.len() * 3);
    for cell in row.iter() {
        if cell.wide_spacer {
            continue;
        }

        let style = &cell.style;
        let (fg, bg) = if style.reverse {
            (&style.bg, &style.fg)
        } else {
            (&style.fg, &style.bg)
        };

        let mut char_flags = (cell.character as u32) & 0x001F_FFFF;
        if style.bold {
            char_flags |= 1 << 21;
        }
        if style.italic {
            char_flags |= 1 << 22;
        }
        if style.dim {
            char_flags |= 1 << 23;
        }
        if cell.wide {
            char_flags |= 1 << 24;
        }

        let fg_packed = ((fg.r as u32) << 16) | ((fg.g as u32) << 8) | (fg.b as u32);
        let bg_packed = ((bg.r as u32) << 16) | ((bg.g as u32) << 8) | (bg.b as u32);

        data.push(char_flags as i32);
        data.push(fg_packed as i32);
        data.push(bg_packed as i32);
    }
    data
}

/// Fetches viewport row `y`, which is a scrollback row while the user has
/// scrolled up and a grid row otherwise.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_getCellDataOptimized<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    handle: jlong,
    y: jint,
) -> JIntArray<'local> {
    let data = with_session(handle, |session| {
        let buffer = session.get_buffer();
        let engine = buffer.lock().unwrap();
        let buffer = engine.buffer();
        buffer.viewport_row(y as usize).map(encode_row)
    })
    .flatten()
    .unwrap_or_default();

    env.with_env(|env| -> jni::errors::Result<jni::objects::JIntArray> {
        let jarray = env.new_int_array(data.len())?;
        jarray.set_region(&*env, 0, &data)?;
        Ok(jarray)
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_scrollBy(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
    delta: jint,
) -> jint {
    with_session(handle, |session| {
        let buffer = session.get_buffer();
        let mut engine = buffer.lock().unwrap();
        let buffer = engine.buffer_mut();
        buffer.scroll_by(delta);
        buffer.scroll_offset() as jint
    })
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_getScrollOffset(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) -> jint {
    with_session(handle, |session| {
        let buffer = session.get_buffer();
        let engine = buffer.lock().unwrap();
        engine.buffer().scroll_offset() as jint
    })
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_hasDirtyRows(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) -> bool {
    with_session(handle, |session| {
        let buffer = session.get_buffer();
        let engine = buffer.lock().unwrap();
        engine.buffer().grid().has_dirty_rows()
    })
    .unwrap_or(false)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_isRowDirty(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
    y: jint,
) -> bool {
    with_session(handle, |session| {
        let buffer = session.get_buffer();
        let engine = buffer.lock().unwrap();
        engine.buffer().grid().is_row_dirty(y as usize)
    })
    .unwrap_or(false)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_markAllDirty(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) {
    with_session(handle, |session| {
        let buffer = session.get_buffer();
        let mut engine = buffer.lock().unwrap();
        engine.buffer_mut().grid_mut().mark_all_dirty();
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_clearDirty(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) {
    with_session(handle, |session| {
        let buffer = session.get_buffer();
        let mut engine = buffer.lock().unwrap();
        engine.buffer_mut().grid_mut().clear_dirty();
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_isAlive(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) -> bool {
    with_session(handle, |session| {
        session.is_alive.load(std::sync::atomic::Ordering::SeqCst)
    })
    .unwrap_or(false)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_hasApplicationCursorKeys(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) -> bool {
    with_session(handle, |session| {
        let buffer = session.get_buffer();
        let engine = buffer.lock().unwrap();
        engine.buffer().application_cursor_keys()
    })
    .unwrap_or(false)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_isBracketedPaste(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) -> bool {
    with_session(handle, |session| {
        let buffer = session.get_buffer();
        let engine = buffer.lock().unwrap();
        engine.buffer().is_bracketed_paste()
    })
    .unwrap_or(false)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_rin_RinLib_isCursorVisible(
    _env: EnvUnowned,
    _class: JClass,
    handle: jlong,
) -> bool {
    with_session(handle, |session| {
        let buffer = session.get_buffer();
        let engine = buffer.lock().unwrap();
        engine.buffer().show_cursor()
    })
    .unwrap_or(true)
}
