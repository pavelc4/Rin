// path updated
use crate::core::cell::UnderlineStyle;
use crate::core::{CellStyle, Color, Hyperlink};
use anyhow::Result;
use vte::{Params, Parser, Perform};

use super::color::{ansi_bright_color, ansi_color, color_256};
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum CursorStyle {
    #[default]
    BlinkBlock,
    SteadyBlock,
    BlinkUnderline,
    SteadyUnderline,
    BlinkBar,
    SteadyBar,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Charset {
    #[default]
    Ascii,
    LineDrawing,
}

#[derive(Debug, Clone, PartialEq)]
pub enum Command {
    Print(char),
    PrintRun(String),
    Execute(u8),
    MoveCursor(usize, usize),
    MoveCursorRelative(i32, i32),
    ClearScreen,
    ClearLine,
    SetStyle(CellStyle),
    SetForeground(Color),
    SetBackground(Color),
    SaveCursor,
    RestoreCursor,
    ScrollUp(usize),
    ScrollDown(usize),
    InsertLine(usize),
    DeleteLine(usize),
    EraseChars(usize),
    EraseDisplay(u8),
    EraseLine(u8),
    Reset,
    EnterAlternateScreen,
    ExitAlternateScreen,
    SetTitle(String),
    SetCursorStyle(CursorStyle),
    SetBracketedPaste(bool),
    SetCharset(Charset),
    SetTabStop,
    ClearTabStop,
    ClearAllTabStops,
    DeviceAttributeQuery,
    ShowCursor,
    HideCursor,
    SetHyperlink(Option<Hyperlink>),
    SetScrollRegion { top: usize, bottom: usize },
    SetMouseMode(MouseMode),
    InsertChars(usize),
    DeleteChars(usize),
    Bell,
    CursorPositionReport,
    SetFocusEvents(bool),
    SetOriginMode(bool),
    SetAutoWrapMode(bool),
    SetApplicationCursorKeys(bool),
    CopyToClipboard(String),
    MoveCursorToRow(usize),
    MoveCursorToColumn(usize),
    CursorNextLine(usize),
    CursorPreviousLine(usize),
    ReverseIndex,
}

/// Mouse tracking modes
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum MouseMode {
    #[default]
    None,
    ReportClick,  // Mode 9 or 1000
    ReportMotion, // Mode 1002
    ReportAll,    // Mode 1003
}

/// Mouse encoding format
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum MouseEncoding {
    #[default]
    X10, // Default
    Utf8, // Mode 1005
    Sgr,  // Mode 1006
}

pub type ParseResult = Vec<Command>;

pub struct AnsiParser {
    parser: Parser,
    performer: AnsiPerformer,
}

impl AnsiParser {
    pub fn new() -> Self {
        Self {
            parser: Parser::new(),
            performer: AnsiPerformer::new(),
        }
    }

    pub fn parse(&mut self, data: &[u8]) -> Result<ParseResult> {
        let mut commands = Vec::new();
        self.parse_into(data, &mut commands)?;
        Ok(commands)
    }

    /// Parses into a caller-owned buffer and swaps it with the performer's
    /// scratch vec, so steady-state writes reuse both allocations.
    pub fn parse_into(&mut self, data: &[u8], out: &mut ParseResult) -> Result<()> {
        self.performer.commands.clear();
        self.performer.print_buf.clear();
        self.parser.advance(&mut self.performer, data);
        self.performer.flush_print();
        std::mem::swap(&mut self.performer.commands, out);
        Ok(())
    }
}

impl Default for AnsiParser {
    fn default() -> Self {
        Self::new()
    }
}

struct AnsiPerformer {
    commands: Vec<Command>,
    print_buf: String,
    current_style: CellStyle,
}

/// ECMA-48: for a count parameter, an omitted or zero value means 1.
fn count(params: &Params, index: usize) -> usize {
    params
        .iter()
        .nth(index)
        .and_then(|p| p.first())
        .copied()
        .filter(|&v| v != 0)
        .unwrap_or(1) as usize
}

impl AnsiPerformer {
    fn flush_print(&mut self) {
        if !self.print_buf.is_empty() {
            let text = std::mem::take(&mut self.print_buf);
            self.commands.push(Command::PrintRun(text));
        }
    }

    fn push(&mut self, cmd: Command) {
        self.flush_print();
        self.commands.push(cmd);
    }

    fn new() -> Self {
        Self {
            commands: Vec::new(),
            print_buf: String::new(),
            current_style: CellStyle::default(),
        }
    }
}

impl Perform for AnsiPerformer {
    fn print(&mut self, c: char) {
        self.print_buf.push(c);
    }

    fn execute(&mut self, byte: u8) {
        if byte == 0x07 {
            self.push(Command::Bell);
        } else {
            self.push(Command::Execute(byte));
        }
    }

    fn hook(&mut self, _params: &Params, _intermediates: &[u8], _ignore: bool, _c: char) {}

    fn put(&mut self, _byte: u8) {}

    fn unhook(&mut self) {}

    fn osc_dispatch(&mut self, params: &[&[u8]], _bell_terminated: bool) {
        if let Some(cmd) = params.first() {
            match *cmd {
                b"0" | b"2" => {
                    if let Some(title_bytes) = params.get(1)
                        && let Ok(title) = std::str::from_utf8(title_bytes)
                    {
                        self.push(Command::SetTitle(title.to_string()));
                    }
                }
                b"8" => {
                    // OSC 8 hyperlink: params[1] = id/params, params[2] = URI
                    let uri = params.get(2).and_then(|b| std::str::from_utf8(b).ok());
                    if let Some(uri) = uri {
                        if uri.is_empty() {
                            // Empty URI = clear hyperlink
                            self.push(Command::SetHyperlink(None));
                        } else {
                            // Parse id from params[1] (format: id=VALUE;...)
                            let id = params.get(1).and_then(|b| {
                                std::str::from_utf8(b).ok().and_then(|s| {
                                    s.split(';').find_map(|kv| kv.strip_prefix("id="))
                                })
                            });
                            let link = Hyperlink::new(id, uri.to_string());
                            self.push(Command::SetHyperlink(Some(link)));
                        }
                    }
                }
                b"52" => {
                    if let Some(data_bytes) = params.get(2)
                        && let Ok(data) = std::str::from_utf8(data_bytes)
                    {
                        self.commands
                            .push(Command::CopyToClipboard(data.to_string()));
                    }
                }
                _ => {}
            }
        }
    }

    fn csi_dispatch(&mut self, params: &Params, intermediates: &[u8], _ignore: bool, c: char) {
        if intermediates.first() == Some(&b'?') {
            self.handle_private_mode(params, c);
            return;
        }

        match c {
            'A' => {
                let n = count(params, 0) as i32;
                self.push(Command::MoveCursorRelative(0, -n));
            }
            'B' => {
                let n = count(params, 0) as i32;
                self.push(Command::MoveCursorRelative(0, n));
            }
            'C' => {
                let n = count(params, 0) as i32;
                self.push(Command::MoveCursorRelative(n, 0));
            }
            'D' => {
                let n = count(params, 0) as i32;
                self.push(Command::MoveCursorRelative(-n, 0));
            }
            'H' | 'f' => {
                let mut iter = params.iter();
                let y = iter
                    .next()
                    .and_then(|p| p.first())
                    .unwrap_or(&1)
                    .saturating_sub(1) as usize;
                let x = iter
                    .next()
                    .and_then(|p| p.first())
                    .unwrap_or(&1)
                    .saturating_sub(1) as usize;
                self.push(Command::MoveCursor(x, y));
            }
            'J' => {
                let n = *params.iter().next().and_then(|p| p.first()).unwrap_or(&0) as u8;
                if n == 2 {
                    self.push(Command::ClearScreen);
                } else {
                    self.push(Command::EraseDisplay(n));
                }
            }
            'K' => {
                let n = *params.iter().next().and_then(|p| p.first()).unwrap_or(&0) as u8;
                self.push(Command::EraseLine(n));
            }
            'm' => self.handle_sgr(params),
            'L' => {
                let n = count(params, 0);
                self.push(Command::InsertLine(n));
            }
            'M' => {
                let n = count(params, 0);
                self.push(Command::DeleteLine(n));
            }
            '@' => {
                let n = count(params, 0);
                self.push(Command::InsertChars(n));
            }
            'P' => {
                let n = count(params, 0);
                self.push(Command::DeleteChars(n));
            }
            'S' => {
                let n = count(params, 0);
                self.push(Command::ScrollUp(n));
            }
            'T' => {
                let n = count(params, 0);
                self.push(Command::ScrollDown(n));
            }
            's' => self.push(Command::SaveCursor),
            'u' => self.push(Command::RestoreCursor),
            'g' => {
                let n = *params.iter().next().and_then(|p| p.first()).unwrap_or(&0);
                match n {
                    0 => self.push(Command::ClearTabStop),
                    3 => self.push(Command::ClearAllTabStops),
                    _ => {}
                }
            }
            'q' if intermediates.first() == Some(&b' ') => {
                let n = *params.iter().next().and_then(|p| p.first()).unwrap_or(&0);
                let style = match n {
                    0 | 1 => CursorStyle::BlinkBlock,
                    2 => CursorStyle::SteadyBlock,
                    3 => CursorStyle::BlinkUnderline,
                    4 => CursorStyle::SteadyUnderline,
                    5 => CursorStyle::BlinkBar,
                    6 => CursorStyle::SteadyBar,
                    _ => CursorStyle::BlinkBlock,
                };
                self.push(Command::SetCursorStyle(style));
            }
            'c' => {
                self.push(Command::DeviceAttributeQuery);
            }
            'n' => {
                let n = *params.iter().next().and_then(|p| p.first()).unwrap_or(&0);
                if n == 6 {
                    self.push(Command::CursorPositionReport);
                }
            }
            'r' => {
                // DECSTBM - Set Top and Bottom Margins
                let mut iter = params.iter();
                let top = iter.next().and_then(|p| p.first().copied()).unwrap_or(1) as usize;
                let bottom = iter.next().and_then(|p| p.first().copied()).unwrap_or(0) as usize;
                // top/bottom are 1-indexed; 0 for bottom means use screen height
                self.push(Command::SetScrollRegion {
                    top: top.saturating_sub(1),
                    bottom: if bottom == 0 {
                        usize::MAX
                    } else {
                        bottom.saturating_sub(1)
                    },
                });
            }
            'd' => {
                // VPA - Vertical Position Absolute
                let n = *params.iter().next().and_then(|p| p.first()).unwrap_or(&1);
                self.commands
                    .push(Command::MoveCursorToRow(n.saturating_sub(1) as usize));
            }
            'G' | '`' => {
                // CHA / HPA - Cursor Character/Horizontal Absolute
                let n = *params.iter().next().and_then(|p| p.first()).unwrap_or(&1);
                self.commands
                    .push(Command::MoveCursorToColumn(n.saturating_sub(1) as usize));
            }
            'E' => {
                // CNL - Cursor Next Line
                let n = count(params, 0);
                self.push(Command::CursorNextLine(n));
            }
            'F' => {
                // CPL - Cursor Previous Line
                let n = count(params, 0);
                self.push(Command::CursorPreviousLine(n));
            }
            'X' => {
                // ECH - Erase Character
                let n = count(params, 0);
                self.push(Command::EraseChars(n));
            }
            _ => {}
        }
    }

    fn esc_dispatch(&mut self, intermediates: &[u8], _ignore: bool, byte: u8) {
        if let Some(&intermediate) = intermediates.first() {
            match (intermediate, byte) {
                (b'(', b'0') => {
                    self.commands
                        .push(Command::SetCharset(Charset::LineDrawing));
                    return;
                }
                (b'(', b'B') => {
                    self.push(Command::SetCharset(Charset::Ascii));
                    return;
                }
                _ => {}
            }
        }

        match byte {
            b'c' => self.push(Command::Reset),
            b'7' => self.push(Command::SaveCursor), // DECSC
            b'8' => self.push(Command::RestoreCursor), // DECRC
            b'H' => self.push(Command::SetTabStop), // HTS
            b'M' => self.push(Command::ReverseIndex), // RI
            b'D' => {
                // IND - Index
                self.push(Command::Execute(b'\n'));
            }
            _ => {}
        }
    }
}

impl AnsiPerformer {
    fn handle_private_mode(&mut self, params: &Params, c: char) {
        let mode = params
            .iter()
            .next()
            .and_then(|p| p.first())
            .copied()
            .unwrap_or(0);
        match (mode, c) {
            (1049, 'h') => self.push(Command::EnterAlternateScreen),
            (1049, 'l') => self.push(Command::ExitAlternateScreen),
            (47, 'h') | (1047, 'h') => self.push(Command::EnterAlternateScreen),
            (47, 'l') | (1047, 'l') => self.push(Command::ExitAlternateScreen),
            (2004, 'h') => self.push(Command::SetBracketedPaste(true)),
            (2004, 'l') => self.push(Command::SetBracketedPaste(false)),
            (25, 'h') => self.push(Command::ShowCursor),
            (25, 'l') => self.push(Command::HideCursor),
            // Application Cursor Keys (DECCKM)
            (1, 'h') => self.push(Command::SetApplicationCursorKeys(true)),
            (1, 'l') => self.push(Command::SetApplicationCursorKeys(false)),
            // Mouse modes
            (9, 'h') | (1000, 'h') => self
                .commands
                .push(Command::SetMouseMode(MouseMode::ReportClick)),
            (1002, 'h') => self
                .commands
                .push(Command::SetMouseMode(MouseMode::ReportMotion)),
            (1003, 'h') => self
                .commands
                .push(Command::SetMouseMode(MouseMode::ReportAll)),
            (9, 'l') | (1000, 'l') | (1002, 'l') | (1003, 'l') => {
                self.push(Command::SetMouseMode(MouseMode::None))
            }
            // Focus events
            (1004, 'h') => self.push(Command::SetFocusEvents(true)),
            (1004, 'l') => self.push(Command::SetFocusEvents(false)),
            // Origin Mode (DECOM)
            (6, 'h') => self.push(Command::SetOriginMode(true)),
            (6, 'l') => self.push(Command::SetOriginMode(false)),
            // Auto-Wrap Mode (DECAWM)
            (7, 'h') => self.push(Command::SetAutoWrapMode(true)),
            (7, 'l') => self.push(Command::SetAutoWrapMode(false)),
            _ => {}
        }
    }

    fn handle_sgr(&mut self, params: &Params) {
        if params.is_empty() {
            self.current_style = CellStyle::default();
            self.push(Command::SetStyle(self.current_style));
            return;
        }

        let flat: Vec<u16> = params.iter().flat_map(|p| p.iter().copied()).collect();
        let mut i = 0;

        while i < flat.len() {
            let p = flat[i];
            match p {
                0 => self.current_style = CellStyle::default(),
                1 => self.current_style.bold = true,
                2 => self.current_style.dim = true,
                3 => self.current_style.italic = true,
                4 => {
                    // Check for SGR 4:x subparam
                    if i + 1 < flat.len() && flat[i + 1] <= 5 {
                        let sub = flat[i + 1];
                        self.current_style.underline = match sub {
                            0 => UnderlineStyle::None,
                            1 => UnderlineStyle::Single,
                            2 => UnderlineStyle::Double,
                            3 => UnderlineStyle::Curly,
                            4 => UnderlineStyle::Dotted,
                            5 => UnderlineStyle::Dashed,
                            _ => UnderlineStyle::Single,
                        };
                        i += 1;
                    } else {
                        self.current_style.underline = UnderlineStyle::Single;
                    }
                }
                7 => self.current_style.reverse = true,
                8 => self.current_style.hidden = true,
                9 => self.current_style.strikethrough = true,
                22 => {
                    self.current_style.bold = false;
                    self.current_style.dim = false;
                }
                23 => self.current_style.italic = false,
                24 => self.current_style.underline = UnderlineStyle::None,
                27 => self.current_style.reverse = false,
                28 => self.current_style.hidden = false,
                29 => self.current_style.strikethrough = false,
                30..=37 => {
                    self.current_style.fg = ansi_color(p - 30);
                }
                38 => {
                    if let Some(color) = self.parse_extended_color(&flat, &mut i) {
                        self.current_style.fg = color;
                    }
                }
                39 => {
                    self.current_style.fg = Color::WHITE;
                }
                40..=47 => {
                    self.current_style.bg = ansi_color(p - 40);
                }
                48 => {
                    if let Some(color) = self.parse_extended_color(&flat, &mut i) {
                        self.current_style.bg = color;
                    }
                }
                49 => {
                    self.current_style.bg = Color::BLACK;
                }
                58 => {
                    if let Some(color) = self.parse_extended_color(&flat, &mut i) {
                        self.current_style.underline_color = Some(color);
                    }
                }
                59 => self.current_style.underline_color = None,
                90..=97 => {
                    self.current_style.fg = ansi_bright_color(p - 90);
                }
                100..=107 => {
                    self.current_style.bg = ansi_bright_color(p - 100);
                }
                _ => {}
            }
            i += 1;
        }

        self.push(Command::SetStyle(self.current_style));
    }
    fn parse_extended_color(&self, params: &[u16], i: &mut usize) -> Option<Color> {
        let mode = params.get(*i + 1)?;
        match *mode {
            5 => {
                let n = *params.get(*i + 2)? as u8;
                *i += 2;
                Some(color_256(n))
            }
            2 => {
                let r = *params.get(*i + 2)? as u8;
                let g = *params.get(*i + 3)? as u8;
                let b = *params.get(*i + 4)? as u8;
                *i += 4;
                Some(Color::new(r, g, b))
            }
            _ => None,
        }
    }
}
