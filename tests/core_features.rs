//! Integration coverage for all public terminal-core features.

use rin::core::cell::UnderlineStyle;
use rin::parser::{Charset, Command, CursorStyle};
use rin::renderer::encode::{encode_dirty_viewport_into, INTS_PER_CELL, ROW_HEADER_INTS};
use rin::{AnsiParser, Color, TerminalBuffer, TerminalEngine, RenderContext, Renderer};

fn feed(buffer: &mut TerminalBuffer, parser: &mut AnsiParser, data: &[u8]) {
    let mut commands = Vec::new();
    parser.parse_into(data, &mut commands).unwrap();
    for cmd in commands.drain(..) {
        buffer.execute_command(cmd).unwrap();
    }
}

fn row_text(buffer: &TerminalBuffer, y: usize) -> String {
    buffer
        .grid()
        .row(y)
        .unwrap()
        .iter()
        .map(|c| c.character)
        .collect::<String>()
        .trim_end()
        .to_string()
}

#[test]
fn parser_batches_printable_text_into_runs() {
    let mut parser = AnsiParser::new();
    let commands = parser.parse(b"hello\x1b[31mred").unwrap();
    assert_eq!(commands.len(), 3);
    assert!(matches!(&commands[0], rin::Command::PrintRun(text) if text == "hello"));
    assert!(matches!(commands[1], rin::Command::SetStyle(_)));
    assert!(matches!(&commands[2], rin::Command::PrintRun(text) if text == "red"));
}

#[test]
fn print_run_fast_path_wraps_and_falls_back_for_wide_chars() {
    let mut buffer = TerminalBuffer::new(4, 2);
    buffer.execute_command(Command::PrintRun("abcde".into())).unwrap();
    assert_eq!(row_text(&buffer, 0), "abcd");
    assert_eq!(row_text(&buffer, 1), "e");
    assert_eq!(buffer.cursor_x(), 1);
    assert_eq!(buffer.cursor_y(), 1);

    let mut wide = TerminalBuffer::new(6, 1);
    wide.execute_command(Command::PrintRun("aあb".into())).unwrap();
    let row = wide.grid().row(0).unwrap();
    assert_eq!(row[0].character, 'a');
    assert_eq!(row[1].character, 'あ');
    assert!(row[1].wide);
    assert!(row[2].wide_spacer);
    assert_eq!(row[3].character, 'b');
}

#[test]
fn writes_plain_text_cursor_and_newlines() {
    let mut buffer = TerminalBuffer::new(10, 4);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, b"hello\r\nworld");

    assert_eq!(row_text(&buffer, 0), "hello");
    assert_eq!(row_text(&buffer, 1), "world");
    assert_eq!((buffer.cursor_x(), buffer.cursor_y()), (5, 1));
}

#[test]
fn parses_colors_and_text_attributes() {
    let mut buffer = TerminalBuffer::new(12, 2);
    let mut parser = AnsiParser::new();
    feed(
        &mut buffer,
        &mut parser,
        b"\x1b[1;3;2;31;44mA\x1b[38;5;123;48;2;1;2;3mB\x1b[0mC",
    );

    let row = buffer.grid().row(0).unwrap();
    assert_eq!(row[0].character, 'A');
    assert!(row[0].style.bold);
    assert!(row[0].style.italic);
    assert!(row[0].style.dim);
    assert_eq!(row[0].style.fg, Color::new(205, 49, 49));
    assert_eq!(row[0].style.bg, Color::new(36, 114, 200));
    assert_eq!(row[1].style.bg, Color::new(1, 2, 3));
    assert_eq!(row[2].character, 'C');
}

#[test]
fn reverse_video_and_hyperlink_and_underline_are_kept() {
    let mut buffer = TerminalBuffer::new(8, 2);
    let mut parser = AnsiParser::new();
    feed(
        &mut buffer,
        &mut parser,
        b"\x1b[7;4mR\x1b[0m\x1b]8;;https://example.com\x07L\x1b]8;;\x07",
    );
    let row = buffer.grid().row(0).unwrap();
    assert!(row[0].style.reverse);
    assert_eq!(row[0].style.underline, UnderlineStyle::Single);
    assert_eq!(row[1].character, 'L');
    assert!(row[1].hyperlink.is_some());
}

#[test]
fn cursor_movement_relative_tabs_and_backspace() {
    let mut buffer = TerminalBuffer::new(20, 5);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, b"a\tb\x08c");
    assert_eq!(row_text(&buffer, 0), "a       c");

    feed(&mut buffer, &mut parser, b"\x1b[H\x1b[3;5HP\x1b[AZ");
    assert_eq!(row_text(&buffer, 2), "    P");
    feed(&mut buffer, &mut parser, b"\x1b[2B\x1b[2Cq");
    assert_eq!(buffer.cursor_x(), 9);
    assert_eq!(buffer.cursor_y(), 3);
    assert_eq!(row_text(&buffer, 3), "        q");
}

#[test]
fn wide_and_combining_characters_occupy_expected_cells() {
    let mut buffer = TerminalBuffer::new(10, 2);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, "あe\u{0301}".as_bytes());

    let row = buffer.grid().row(0).unwrap();
    assert_eq!(row[0].character, 'あ');
    assert!(row[0].wide);
    assert!(row[1].wide_spacer);
    assert_eq!(row[2].character, 'e');
    assert_eq!(row[2].zerowidth, vec!['\u{0301}']);
}

#[test]
fn erase_line_display_and_chars() {
    let mut buffer = TerminalBuffer::new(6, 3);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, b"abcdef\x1b[1;1H");
    feed(&mut buffer, &mut parser, b"\x1b[2K");
    assert_eq!(row_text(&buffer, 0), "");

    feed(&mut buffer, &mut parser, b"one\r\ntwo\r\nsix");
    feed(&mut buffer, &mut parser, b"\x1b[1;2H\x1b[K");
    assert_eq!(row_text(&buffer, 0), "o");
    feed(&mut buffer, &mut parser, b"\x1b[2J");
    assert_eq!(row_text(&buffer, 0), "");
    assert_eq!(row_text(&buffer, 2), "");
}

#[test]
fn insert_and_delete_chars_and_lines() {
    let mut buffer = TerminalBuffer::new(8, 4);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, b"abcdef\x1b[1;2H\x1b[2@");
    assert_eq!(row_text(&buffer, 0), "a  bcdef");
    feed(&mut buffer, &mut parser, b"\x1b[2P");
    assert_eq!(row_text(&buffer, 0), "abcdef");

    feed(&mut buffer, &mut parser, b"\x1b[2;1Hline2\x1b[3;1Hline3\x1b[2;1H\x1b[1L");
    assert_eq!(row_text(&buffer, 1), "");
    assert_eq!(row_text(&buffer, 2), "line2");
    feed(&mut buffer, &mut parser, b"\x1b[1M");
    assert_eq!(row_text(&buffer, 1), "line2");
}

#[test]
fn scroll_region_limits_scrolling() {
    let mut buffer = TerminalBuffer::new(10, 5);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, b"\x1b[2;4r");
    feed(&mut buffer, &mut parser, b"\x1b[2;1Htop\r\nmid\r\nbottom\r\nextra");
    // Row 0 outside the region is untouched; rows 2..=4 scroll within 2..=4.
    assert_eq!(row_text(&buffer, 0), "");
    assert_eq!(row_text(&buffer, 1), "mid");
    assert_eq!(row_text(&buffer, 2), "bottom");
    assert_eq!(row_text(&buffer, 3), "extra");
}

#[test]
fn scrollback_viewport_and_scroll_offsets() {
    let mut buffer = TerminalBuffer::new(6, 2);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, b"1\r\n2\r\n3\r\n4\r\n5");
    assert_eq!(buffer.scrollback_len(), 3);
    assert_eq!(row_text(&buffer, 0), "4");
    assert_eq!(row_text(&buffer, 1), "5");

    buffer.scroll_by(2);
    assert_eq!(buffer.scroll_offset(), 2);
    let first_visible: String = buffer
        .viewport_row(0)
        .unwrap()
        .iter()
        .map(|c| c.character)
        .collect::<String>()
        .trim_end()
        .to_string();
    assert_eq!(first_visible, "2");

    buffer.scroll_to_bottom();
    assert_eq!(buffer.scroll_offset(), 0);
    buffer.scroll_by(1);
    buffer.scroll_to(0);
    assert_eq!(buffer.scroll_offset(), 0);
}

#[test]
fn alternate_screen_restores_primary_content() {
    let mut buffer = TerminalBuffer::new(8, 3);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, b"main");
    buffer.execute_command(Command::EnterAlternateScreen).unwrap();
    feed(&mut buffer, &mut parser, b"\x1b[2J\x1b[Halt");
    assert_eq!(row_text(&buffer, 0), "alt");
    buffer.execute_command(Command::ExitAlternateScreen).unwrap();
    assert_eq!(row_text(&buffer, 0), "main");
}

#[test]
fn resize_keeps_cursor_on_screen_and_scrolls_overflow_to_scrollback() {
    let mut buffer = TerminalBuffer::new(8, 5);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, b"1\r\n2\r\n3\r\n4\r\n5");
    buffer.resize(8, 3).unwrap();
    assert_eq!(buffer.grid().height(), 3);
    assert!(buffer.cursor_y() < 3);
    assert_eq!(buffer.scrollback_len(), 2);
    assert_eq!(row_text(&buffer, 2), "5");

    buffer.resize(4, 4).unwrap();
    assert_eq!(buffer.grid().width(), 4);
    assert_eq!(buffer.grid().height(), 4);
    assert_eq!(buffer.scrollback_len(), 2);
}

#[test]
fn modes_and_responses_are_tracked() {
    let mut buffer = TerminalBuffer::new(10, 2);
    let mut parser = AnsiParser::new();
    feed(
        &mut buffer,
        &mut parser,
        b"\x1b[?2004h\x1b[?1h\x1b[?25l\x1b[?1049h",
    );
    assert!(buffer.is_bracketed_paste());
    assert!(buffer.application_cursor_keys());
    assert!(!buffer.show_cursor());

    buffer.execute_command(Command::DeviceAttributeQuery).unwrap();
    buffer.execute_command(Command::CursorPositionReport).unwrap();
    let responses = buffer.drain_responses();
    assert_eq!(responses.len(), 2);
    assert_eq!(responses[0], b"\x1b[?1;2c");
}

#[test]
fn cursor_style_charset_and_clipboard_commands_work() {
    let mut buffer = TerminalBuffer::new(10, 2);
    buffer
        .execute_command(Command::SetCursorStyle(CursorStyle::SteadyBar))
        .unwrap();
    buffer.execute_command(Command::SetCharset(Charset::LineDrawing)).unwrap();
    assert_eq!(buffer.charset(), Charset::LineDrawing);
    buffer.execute_command(Command::Print('q')).unwrap();
    assert_eq!(row_text(&buffer, 0), "─");

    buffer.execute_command(Command::CopyToClipboard("hi".into())).unwrap();
    assert_eq!(buffer.drain_content_clipboard(), vec!["hi".to_string()]);
}

#[test]
fn hyperlink_command_sets_cell_hyperlink() {
    let mut buffer = TerminalBuffer::new(6, 2);
    let link = rin::Cell::new('x').with_hyperlink(Some(rin::core::cell::Hyperlink::new(
        None,
        "https://rin.test".into(),
    )));
    assert_eq!(link.hyperlink.as_ref().unwrap().uri(), "https://rin.test");
    buffer.grid_mut().set(0, 0, link).unwrap();
    assert!(buffer.grid().row(0).unwrap()[0].hyperlink.is_some());
}

#[test]
fn dirty_viewport_encoding_reports_only_changed_rows() {
    let mut buffer = TerminalBuffer::new(4, 2);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, b"ab\r\ncd");
    let mut out = vec![0i32; 128];

    let all = encode_dirty_viewport_into(&mut buffer, &mut out).unwrap();
    assert_eq!(all, 2 * (ROW_HEADER_INTS + 4 * INTS_PER_CELL));
    assert_eq!(out[0], 0);
    assert_eq!(out[1], 4);
    assert_eq!(encode_dirty_viewport_into(&mut buffer, &mut out).unwrap(), 0);

    feed(&mut buffer, &mut parser, b"\x1b[2;1HZ");
    let one = encode_dirty_viewport_into(&mut buffer, &mut out).unwrap();
    assert_eq!(one, ROW_HEADER_INTS + 4 * INTS_PER_CELL);
    assert_eq!(out[0], 1);
    assert_eq!(out[2] as u32 & 0x001F_FFFF, 'Z' as u32);
}

#[test]
fn dirty_encoding_returns_none_without_clearing_when_buffer_is_small() {
    let mut buffer = TerminalBuffer::new(4, 2);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, b"ab\r\ncd");

    let mut small = vec![0i32; 4];
    assert!(encode_dirty_viewport_into(&mut buffer, &mut small).is_none());
    assert!(buffer.grid().has_dirty_rows());

    let mut out = vec![0i32; 64];
    assert!(encode_dirty_viewport_into(&mut buffer, &mut out).is_some());
}

#[test]
fn dirty_encoding_skips_wide_spacers_and_packs_attributes() {
    let mut buffer = TerminalBuffer::new(4, 1);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, "\x1b[1mあ".as_bytes());
    let mut out = vec![0i32; 64];
    let written = encode_dirty_viewport_into(&mut buffer, &mut out).unwrap();

    assert_eq!(out[0], 0);
    assert_eq!(out[1], 3, "wide spacer is skipped; remaining spaces stay cells");
    assert_eq!(written, ROW_HEADER_INTS + 3 * INTS_PER_CELL);
    let flags = out[2] as u32;
    assert_eq!(flags & 0x001F_FFFF, 'あ' as u32);
    assert_ne!(flags & (1 << 21), 0, "bold flag");
    assert_ne!(flags & (1 << 24), 0, "wide flag");
    let second_flags = out[2 + INTS_PER_CELL] as u32;
    assert_eq!(second_flags & 0x001F_FFFF, ' ' as u32);
}

#[test]
fn scroll_and_resize_mark_rows_dirty_for_encoding() {
    let mut buffer = TerminalBuffer::new(5, 2);
    let mut parser = AnsiParser::new();
    feed(&mut buffer, &mut parser, b"1\r\n2\r\n3\r\n4");
    let mut out = vec![0i32; 256];
    encode_dirty_viewport_into(&mut buffer, &mut out).unwrap();

    buffer.scroll_by(1);
    assert!(buffer.grid().has_dirty_rows());
    encode_dirty_viewport_into(&mut buffer, &mut out).unwrap();

    buffer.resize(6, 3).unwrap();
    assert!(buffer.grid().has_dirty_rows());
    assert!(encode_dirty_viewport_into(&mut buffer, &mut out).unwrap() > 0);
}

struct NoopRenderer;
impl Renderer for NoopRenderer {
    fn render(&mut self, _context: &RenderContext) -> anyhow::Result<()> {
        Ok(())
    }
}

#[test]
fn engine_write_render_and_resize_keep_state() {
    let mut engine = TerminalEngine::new(8, 3, Box::new(NoopRenderer));
    engine.write(b"hi").unwrap();
    engine.render().unwrap();
    engine.resize(4, 2).unwrap();
    assert_eq!(engine.buffer().grid().width(), 4);
    assert_eq!(engine.buffer().grid().height(), 2);
    engine.write(b"\r\nok").unwrap();
    let row: String = engine
        .buffer()
        .grid()
        .row(1)
        .unwrap()
        .iter()
        .map(|c| c.character)
        .collect();
    assert_eq!(row.trim_end(), "ok");
}

#[test]
fn parser_command_variants_can_be_executed_directly() {
    let mut buffer = TerminalBuffer::new(6, 3);
    buffer.execute_command(Command::Print('a')).unwrap();
    buffer.execute_command(Command::MoveCursor(2, 1)).unwrap();
    buffer.execute_command(Command::Print('b')).unwrap();
    assert_eq!(row_text(&buffer, 0), "a");
    assert_eq!(row_text(&buffer, 1), "  b");
    buffer.execute_command(Command::ClearScreen).unwrap();
    assert_eq!(row_text(&buffer, 1), "");
}
