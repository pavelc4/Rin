// moved from: src/core/buffer.rs
use super::cell::{Cell, CellStyle, Hyperlink};
use super::grid::Grid;
use crate::parser::{Charset, Command, CursorStyle, MouseMode};
pub use alternate::AlternateState;
use anyhow::Result;
use std::collections::VecDeque;

const DEFAULT_SCROLLBACK_LIMIT: usize = 2_000;

pub struct TerminalBuffer {
    grid: Grid,
    cursor_x: usize,
    cursor_y: usize,
    current_style: CellStyle,
    saved_cursor: Option<(usize, usize, CellStyle)>,
    scrollback: VecDeque<Vec<Cell>>,
    scrollback_limit: usize,
    scroll_offset: usize,
    alternate_state: Option<Box<AlternateState>>,
    cursor_style: CursorStyle,
    bracketed_paste: bool,
    charset: Charset,
    tab_stops: Vec<bool>,
    pending_responses: Vec<Vec<u8>>,
    current_hyperlink: Option<Hyperlink>,
    scroll_region: Option<(usize, usize)>,
    mouse_mode: MouseMode,
    focus_events: bool,
    origin_mode: bool,
    auto_wrap_mode: bool,
    show_cursor: bool,
    application_cursor_keys: bool,
    pending_clipboard: Vec<String>,
}

impl TerminalBuffer {
    pub fn new(width: usize, height: usize) -> Self {
        let mut tab_stops = vec![false; width];
        for i in (8..width).step_by(8) {
            tab_stops[i] = true;
        }

        Self {
            grid: Grid::new(width, height),
            cursor_x: 0,
            cursor_y: 0,
            current_style: CellStyle::default(),
            saved_cursor: None,
            scrollback: VecDeque::new(),
            scrollback_limit: DEFAULT_SCROLLBACK_LIMIT,
            scroll_offset: 0,
            alternate_state: None,
            cursor_style: CursorStyle::default(),
            bracketed_paste: false,
            charset: Charset::default(),
            tab_stops,
            pending_responses: Vec::new(),
            current_hyperlink: None,
            scroll_region: None,
            mouse_mode: MouseMode::None,
            focus_events: false,
            origin_mode: false,
            auto_wrap_mode: true,
            show_cursor: true,
            application_cursor_keys: false,
            pending_clipboard: Vec::new(),
        }
    }

    pub fn grid(&self) -> &Grid {
        &self.grid
    }

    pub fn grid_mut(&mut self) -> &mut Grid {
        &mut self.grid
    }

    pub fn current_style(&self) -> CellStyle {
        self.current_style
    }

    pub fn cursor_x(&self) -> usize {
        self.cursor_x
    }

    pub fn cursor_y(&self) -> usize {
        self.cursor_y
    }


    pub fn is_bracketed_paste(&self) -> bool {
        self.bracketed_paste
    }

    pub fn charset(&self) -> Charset {
        self.charset
    }

    pub fn mouse_mode(&self) -> MouseMode {
        self.mouse_mode
    }

    pub fn focus_events_enabled(&self) -> bool {
        self.focus_events
    }

    pub fn show_cursor(&self) -> bool {
        self.show_cursor
    }

    pub fn application_cursor_keys(&self) -> bool {
        self.application_cursor_keys
    }

    pub fn drain_content_clipboard(&mut self) -> Vec<String> {
        std::mem::take(&mut self.pending_clipboard)
    }

    pub fn drain_responses(&mut self) -> Vec<Vec<u8>> {
        std::mem::take(&mut self.pending_responses)
    }

    pub fn resize(&mut self, width: usize, height: usize) -> Result<()> {
        let old_height = self.grid.height();

        if self.alternate_state.is_some() {
            // Full-screen apps repaint themselves; never touch scrollback.
            self.grid.resize(width, height);
        } else if height < old_height && self.cursor_y >= height {
            // If the cursor would fall off the bottom, scroll the screen up
            // first so the prompt line stays visible, like a real terminal.
            // Those rows land in scrollback; growing again does not pull them
            // back, otherwise the shell's own repaint would duplicate them.
            let shift = self.cursor_y - height + 1;
            self.scroll_up(shift);
            self.grid.resize(width, height);
        } else {
            self.grid.resize(width, height);
        }

        self.cursor_x = self.cursor_x.min(width.saturating_sub(1));
        self.cursor_y = self.cursor_y.min(height.saturating_sub(1));
        Ok(())
    }

    pub fn clear(&mut self) {
        self.grid.clear();
        self.cursor_x = 0;
        self.cursor_y = 0;
    }

    pub fn translate_char(&self, c: char) -> char {
        if self.charset == Charset::LineDrawing {
            match c {
                'j' => '┘',
                'k' => '┐',
                'l' => '┌',
                'm' => '└',
                'n' => '┼',
                'q' => '─',
                't' => '├',
                'u' => '┤',
                'v' => '┴',
                'w' => '┬',
                'x' => '│',
                'a' => '▒',
                _ => c,
            }
        } else {
            c
        }
    }

    pub fn write_char(&mut self, c: char) -> Result<()> {
        let char_width = unicode_width::UnicodeWidthChar::width(c).unwrap_or(0);

        if char_width == 0 && c != ' ' {
            let prev_x = if self.cursor_x > 0 {
                self.cursor_x - 1
            } else {
                0
            };
            if let Some(cell) = self.grid.get_mut(prev_x, self.cursor_y) {
                cell.push_zerowidth(c);
            }
            return Ok(());
        }

        let translated = self.translate_char(c);
        let is_wide = char_width == 2;

        if let Some(cell) = self.grid.get_mut(self.cursor_x, self.cursor_y) {
            cell.character = translated;
            cell.style = self.current_style;
            cell.hyperlink = self.current_hyperlink.clone();
            cell.zerowidth.clear();
            cell.wide = is_wide;
            cell.wide_spacer = false;
        }

        self.cursor_x += 1;

        if is_wide && self.cursor_x < self.grid.width() {
            if let Some(cell) = self.grid.get_mut(self.cursor_x, self.cursor_y) {
                cell.character = ' ';
                cell.style = self.current_style;
                cell.wide = false;
                cell.wide_spacer = true;
            }
            self.cursor_x += 1;
        }

        if self.cursor_x >= self.grid.width() {
            if self.auto_wrap_mode {
                self.cursor_x = 0;
                let (_, bottom) = self.effective_scroll_region();
                if self.cursor_y >= bottom {
                    self.scroll_up(1);
                } else {
                    self.cursor_y += 1;
                }
            } else {
                self.cursor_x = self.grid.width().saturating_sub(1);
            }
        }

        Ok(())
    }

    fn print_char(&mut self, c: char) -> Result<()> {
        if c == '\n' {
            let (_, bottom) = self.effective_scroll_region();
            if self.cursor_y >= bottom {
                // Line feed at the bottom scrolls the screen but leaves
                // the cursor on the last row; otherwise the next line
                // would overwrite the one that just scrolled off.
                self.scroll_up(1);
                self.cursor_y = bottom;
            } else {
                self.cursor_y += 1;
            }
        } else if c == '\r' {
            self.cursor_x = 0;
        } else if c == '\t' {
            self.advance_to_next_tab_stop();
        } else {
            self.write_char(c)?;
        }
        Ok(())
    }

    /// Writes a parsed printable run. Plain ASCII with auto-wrap takes a
    /// direct row-slice fast path (one dirty mark, no per-char width lookup).
    pub fn write_text(&mut self, text: &str) -> Result<()> {
        let ascii_printable = text.bytes().all(|b| (0x20..0x7f).contains(&b));
        match ascii_printable && self.auto_wrap_mode && self.grid.width() > 0 {
            true => self.write_ascii_run(text.as_bytes()),
            false => {
                for c in text.chars() {
                    self.print_char(c)?;
                }
                Ok(())
            }
        }
    }

    fn write_ascii_run(&mut self, bytes: &[u8]) -> Result<()> {
        let width = self.grid.width();
        let style = self.current_style;
        let hyperlink = self.current_hyperlink.clone();
        let mut pos = 0;

        while pos < bytes.len() {
            let col = self.cursor_x.min(width.saturating_sub(1));
            let avail = width - col;
            let take = (bytes.len() - pos).min(avail);
            if let Some(row) = self.grid.row_mut(self.cursor_y) {
                match &hyperlink {
                    Some(link) => {
                        for i in 0..take {
                            let cell = &mut row[col + i];
                            cell.character = bytes[pos + i] as char;
                            cell.style = style;
                            cell.hyperlink = Some(link.clone());
                            cell.zerowidth.clear();
                            cell.wide = false;
                            cell.wide_spacer = false;
                        }
                    }
                    None => {
                        for i in 0..take {
                            let cell = &mut row[col + i];
                            cell.character = bytes[pos + i] as char;
                            cell.style = style;
                            cell.hyperlink = None;
                            cell.zerowidth.clear();
                            cell.wide = false;
                            cell.wide_spacer = false;
                        }
                    }
                }
            }
            self.grid.mark_row_dirty(self.cursor_y);
            self.cursor_x = col + take;
            pos += take;

            if self.cursor_x >= width {
                self.cursor_x = 0;
                let (_, bottom) = self.effective_scroll_region();
                match self.cursor_y >= bottom {
                    true => self.scroll_up(1),
                    false => self.cursor_y += 1,
                }
            }
        }
        Ok(())
    }

    pub fn execute_command(&mut self, cmd: Command) -> Result<()> {
        match cmd {
            Command::Print(c) => self.print_char(c)?,
            Command::PrintRun(text) => self.write_text(&text)?,
            Command::Execute(byte) => match byte {
                b'\n' => {
                    let (_, bottom) = self.effective_scroll_region();
                    if self.cursor_y >= bottom {
                        self.scroll_up(1);
                        self.cursor_y = bottom;
                    } else {
                        self.cursor_y += 1;
                    }
                }
                b'\r' => self.cursor_x = 0,
                b'\t' => {
                    let tab_stop = 8;
                    self.cursor_x = ((self.cursor_x / tab_stop) + 1) * tab_stop;
                }
                0x08 if self.cursor_x > 0 => {
                    self.cursor_x -= 1;
                }
                _ => {}
            },
            Command::MoveCursor(x, y) => {
                let (top, bottom) = if self.origin_mode {
                    self.scroll_region
                        .unwrap_or((0, self.grid.height().saturating_sub(1)))
                } else {
                    (0, self.grid.height().saturating_sub(1))
                };

                let real_y = if self.origin_mode { top + y } else { y };

                self.cursor_x = x.min(self.grid.width().saturating_sub(1));
                self.cursor_y = real_y
                    .clamp(top, bottom)
                    .min(self.grid.height().saturating_sub(1));
            }
            Command::MoveCursorRelative(dx, dy) => {
                self.cursor_x = (self.cursor_x as i32 + dx)
                    .max(0)
                    .min(self.grid.width() as i32 - 1) as usize;
                self.cursor_y = (self.cursor_y as i32 + dy)
                    .max(0)
                    .min(self.grid.height() as i32 - 1) as usize;
            }
            Command::ClearScreen => {
                self.grid.clear();
                self.cursor_x = 0;
                self.cursor_y = 0;
            }
            Command::ClearLine => {
                for x in 0..self.grid.width() {
                    let _ = self.grid.set(x, self.cursor_y, Cell::default());
                }
            }
            Command::EraseDisplay(mode) => {
                self.erase_in_display(mode);
            }
            Command::EraseLine(mode) => {
                self.erase_in_line(mode);
            }
            Command::SetStyle(style) => {
                self.current_style = style;
            }
            Command::SetForeground(color) => {
                self.current_style.fg = color;
            }
            Command::SetBackground(color) => {
                self.current_style.bg = color;
            }
            Command::SaveCursor => {
                self.saved_cursor = Some((self.cursor_x, self.cursor_y, self.current_style));
            }
            Command::RestoreCursor => {
                if let Some((x, y, style)) = self.saved_cursor {
                    self.cursor_x = x;
                    self.cursor_y = y;
                    self.current_style = style;
                }
            }
            Command::ScrollUp(n) => {
                self.scroll_up(n);
            }
            Command::ScrollDown(n) => {
                self.scroll_down(n);
            }
            Command::InsertLine(n) => {
                self.insert_lines_at_cursor(n);
            }
            Command::DeleteLine(n) => {
                self.delete_lines_at_cursor(n);
            }
            Command::EraseChars(n) => {
                self.erase_chars(n);
            }
            Command::Reset => {
                self.grid.clear();
                self.cursor_x = 0;
                self.cursor_y = 0;
                self.current_style = CellStyle::default();
                self.saved_cursor = None;
            }
            Command::EnterAlternateScreen => {
                self.enter_alternate_screen();
            }
            Command::ExitAlternateScreen => {
                self.exit_alternate_screen();
            }
            Command::SetTitle(_title) => {}
            Command::SetCursorStyle(style) => {
                self.cursor_style = style;
            }
            Command::SetBracketedPaste(enabled) => {
                self.bracketed_paste = enabled;
            }
            Command::SetCharset(charset) => {
                self.charset = charset;
            }
            Command::SetTabStop => {
                if self.cursor_x < self.tab_stops.len() {
                    self.tab_stops[self.cursor_x] = true;
                }
            }
            Command::ClearTabStop => {
                if self.cursor_x < self.tab_stops.len() {
                    self.tab_stops[self.cursor_x] = false;
                }
            }
            Command::ClearAllTabStops => {
                self.tab_stops.fill(false);
            }
            Command::ShowCursor => self.show_cursor = true,
            Command::HideCursor => self.show_cursor = false,
            Command::SetApplicationCursorKeys(enabled) => {
                self.application_cursor_keys = enabled
            }
            Command::DeviceAttributeQuery => {
                self.pending_responses.push(b"\x1b[?1;2c".to_vec());
            }
            Command::SetHyperlink(link) => {
                self.current_hyperlink = link;
            }
            Command::SetScrollRegion { top, bottom } => {
                let height = self.grid.height();
                let actual_bottom = if bottom >= height { height - 1 } else { bottom };
                if top < actual_bottom {
                    self.scroll_region = Some((top, actual_bottom));
                } else {
                    self.scroll_region = None;
                }
                self.cursor_x = 0;
                self.cursor_y = 0;
            }
            Command::SetMouseMode(mode) => {
                self.mouse_mode = mode;
            }
            Command::InsertChars(n) => {
                let width = self.grid.width();
                let y = self.cursor_y;
                for x in (self.cursor_x..width).rev() {
                    if x + n < width
                        && let Some(cell) = self.grid.get(x, y).cloned()
                    {
                        let _ = self.grid.set(x + n, y, cell);
                    }
                }
                for x in self.cursor_x..self.cursor_x.saturating_add(n).min(width) {
                    if let Some(cell) = self.grid.get_mut(x, y) {
                        *cell = Cell::default();
                        cell.style = self.current_style;
                    }
                }
            }
            Command::DeleteChars(n) => {
                let width = self.grid.width();
                let y = self.cursor_y;
                for x in self.cursor_x..width {
                    if x + n < width {
                        self.grid.swap_cells(x + n, y, x, y);
                    } else {
                        if let Some(cell) = self.grid.get_mut(x, y) {
                            *cell = Cell::default();
                            cell.style = self.current_style;
                        }
                    }
                }
            }
            Command::Bell => {}
            Command::CursorPositionReport => {
                let response = format!("\x1b[{};{}R", self.cursor_y + 1, self.cursor_x + 1);
                self.pending_responses.push(response.into_bytes());
            }
            Command::SetFocusEvents(enabled) => {
                self.focus_events = enabled;
            }
            Command::SetOriginMode(enabled) => {
                self.origin_mode = enabled;
                self.cursor_x = 0;
                self.cursor_y = if self.origin_mode {
                    self.scroll_region.map(|(top, _)| top).unwrap_or(0)
                } else {
                    0
                };
            }
            Command::SetAutoWrapMode(enabled) => {
                self.auto_wrap_mode = enabled;
            }
            Command::CopyToClipboard(content) => {
                self.pending_clipboard.push(content);
            }
            Command::MoveCursorToRow(row) => {
                self.cursor_y = row.min(self.grid.height().saturating_sub(1));
            }
            Command::MoveCursorToColumn(col) => {
                self.cursor_x = col.min(self.grid.width().saturating_sub(1));
            }
            Command::CursorNextLine(n) => {
                self.cursor_x = 0;
                self.cursor_y = (self.cursor_y + n).min(self.grid.height().saturating_sub(1));
            }
            Command::CursorPreviousLine(n) => {
                self.cursor_x = 0;
                self.cursor_y = self.cursor_y.saturating_sub(n);
            }
            Command::ReverseIndex => {
                let (top, _) = self.effective_scroll_region();
                if self.cursor_y <= top {
                    self.scroll_down(1);
                } else {
                    self.cursor_y -= 1;
                }
            }
        }
        Ok(())
    }
}

mod alternate;
mod cursor;
mod screen;

#[cfg(test)]
mod tests {
    use super::*;
    use crate::parser::AnsiParser;

    fn feed(buffer: &mut TerminalBuffer, parser: &mut AnsiParser, data: &[u8]) {
        for cmd in parser.parse(data).unwrap() {
            buffer.execute_command(cmd).unwrap();
        }
    }

    #[test]
    fn cursor_moves_without_a_count_default_to_one() {
        let mut buffer = TerminalBuffer::new(10, 6);
        let mut parser = AnsiParser::new();
        feed(&mut buffer, &mut parser, b"P1\r\nP2\r\nP3\r\n");
        assert_eq!((buffer.cursor_x, buffer.cursor_y), (0, 3));

        feed(&mut buffer, &mut parser, b"\x1b[A");
        assert_eq!(buffer.cursor_y, 2, "CSI A moves up one row");
        feed(&mut buffer, &mut parser, b"\x1b[B");
        assert_eq!(buffer.cursor_y, 3, "CSI B moves down one row");
        feed(&mut buffer, &mut parser, b"\x1b[C\x1b[D");
        assert_eq!(buffer.cursor_x, 0, "CSI C/D move by one column");
    }

    fn row_text(buffer: &TerminalBuffer, y: usize) -> String {
        let row = buffer.grid().row(y).expect("row in range");
        let text: String = row.iter().map(|cell| cell.character).collect();
        text.trim_end().to_string()
    }

    #[test]
    fn scrolling_keeps_rows_in_order_and_feeds_scrollback() {
        let mut buffer = TerminalBuffer::new(4, 3);
        let mut parser = AnsiParser::new();
        feed(&mut buffer, &mut parser, b"a\r\nb\r\nc\r\nd");

        // "a" scrolled off into scrollback, "b c d" remain, cursor on the last row.
        assert_eq!(buffer.scrollback_len(), 1);
        assert_eq!(row_text(&buffer, 0), "b");
        assert_eq!(row_text(&buffer, 1), "c");
        assert_eq!(row_text(&buffer, 2), "d");
        assert_eq!((buffer.cursor_x, buffer.cursor_y), (1, 2));
    }

    #[test]
    fn scrolling_twice_then_writing_lands_on_the_bottom_row() {
        let mut buffer = TerminalBuffer::new(4, 3);
        let mut parser = AnsiParser::new();
        feed(&mut buffer, &mut parser, b"1\r\n2\r\n3\r\n4\r\n5");

        assert_eq!(buffer.scrollback_len(), 2);
        assert_eq!(row_text(&buffer, 0), "3");
        assert_eq!(row_text(&buffer, 1), "4");
        assert_eq!(row_text(&buffer, 2), "5");
    }

    #[test]
    fn resize_after_scroll_keeps_the_shifted_rows() {
        let mut buffer = TerminalBuffer::new(4, 3);
        let mut parser = AnsiParser::new();
        feed(&mut buffer, &mut parser, b"a\r\nb\r\nc\r\nd");
        buffer.resize(4, 4).unwrap();

        assert_eq!(row_text(&buffer, 0), "b");
        assert_eq!(row_text(&buffer, 1), "c");
        assert_eq!(row_text(&buffer, 2), "d");
        assert_eq!(row_text(&buffer, 3), "");
    }

    fn viewport_text(buffer: &TerminalBuffer, y: usize) -> String {
        let row = buffer.viewport_row(y).expect("row in range");
        let text: String = row.iter().map(|cell| cell.character).collect();
        text.trim_end().to_string()
    }

    #[test]
    fn scrolling_back_walks_into_the_scrollback() {
        let mut buffer = TerminalBuffer::new(4, 3);
        let mut parser = AnsiParser::new();
        feed(&mut buffer, &mut parser, b"a\r\nb\r\nc\r\nd\r\ne");

        buffer.scroll_by(1);
        assert_eq!(viewport_text(&buffer, 0), "b");
        assert_eq!(viewport_text(&buffer, 1), "c");
        assert_eq!(viewport_text(&buffer, 2), "d");

        buffer.scroll_by(1);
        assert_eq!(viewport_text(&buffer, 0), "a");
        assert_eq!(viewport_text(&buffer, 1), "b");
        assert_eq!(viewport_text(&buffer, 2), "c");

        // Cannot scroll past the oldest row.
        buffer.scroll_by(-5);
        assert_eq!(buffer.scroll_offset(), 0);
        assert_eq!(viewport_text(&buffer, 0), "c");
    }

    #[test]
    fn new_output_keeps_a_scrolled_view_anchored() {
        let mut buffer = TerminalBuffer::new(4, 3);
        let mut parser = AnsiParser::new();
        feed(&mut buffer, &mut parser, b"a\r\nb\r\nc\r\nd\r\ne");
        buffer.scroll_by(1);

        feed(&mut buffer, &mut parser, b"\r\nf");

        // The rows the user is reading stay put while output keeps arriving.
        assert_eq!(buffer.scroll_offset(), 2);
        assert_eq!(viewport_text(&buffer, 0), "b");
        assert_eq!(viewport_text(&buffer, 1), "c");
        assert_eq!(viewport_text(&buffer, 2), "d");
    }

    #[test]
    fn scrolling_inside_a_scroll_region_keeps_scrollback_untouched() {
        let mut buffer = TerminalBuffer::new(4, 4);
        let mut parser = AnsiParser::new();
        // DECSTBM rows 2..3, then park the cursor on the last row of the region.
        feed(&mut buffer, &mut parser, b"\x1b[2;3r\x1b[3;1Htop\r\nx\r\ny\r\nz");

        assert_eq!(buffer.scrollback_len(), 0);
        assert_eq!(row_text(&buffer, 0), "");
        assert_eq!(row_text(&buffer, 3), "");
    }
}
