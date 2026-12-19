//! Compact viewport encoding shared by the JNI bridge and host benchmarks.

use crate::core::cell::Cell;
use crate::core::TerminalBuffer;

pub const INTS_PER_CELL: usize = 3;
pub const ROW_HEADER_INTS: usize = 2;
const CHAR_MASK: u32 = 0x001F_FFFF;

#[inline]
pub fn cell_int_count(row: &[Cell]) -> usize {
    row.iter().filter(|c| !c.wide_spacer).count()
}

#[inline]
fn pack_cell_into(cell: &Cell) -> [i32; INTS_PER_CELL] {
    let style = &cell.style;
    let (fg, bg) = if style.reverse {
        (&style.bg, &style.fg)
    } else {
        (&style.fg, &style.bg)
    };

    let mut char_flags = (cell.character as u32) & CHAR_MASK;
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

    [char_flags as i32, fg_packed as i32, bg_packed as i32]
}

/// Legacy per-row encoder kept for host benchmarks and comparisons.
pub fn encode_row(row: &[Cell]) -> Vec<i32> {
    let mut out = Vec::with_capacity(cell_int_count(row) * INTS_PER_CELL);
    encode_row_into(row, &mut out);
    out
}

pub fn encode_row_into(row: &[Cell], out: &mut Vec<i32>) {
    out.reserve(cell_int_count(row) * INTS_PER_CELL);
    for cell in row {
        if cell.wide_spacer {
            continue;
        }
        out.extend_from_slice(&pack_cell_into(cell));
    }
}

/// Encodes every dirty viewport row into `out` as `[row, count, cells...]`
/// blocks and clears the dirty flags on success. Returns `None` without
/// touching dirty flags when `out` is too small; callers can grow and retry.
pub fn encode_dirty_viewport_into(buffer: &mut TerminalBuffer, out: &mut [i32]) -> Option<usize> {
    let height = buffer.grid().height();
    let mut pos = 0usize;

    for y in 0..height {
        if !buffer.grid().is_row_dirty(y) {
            continue;
        }
        let Some(row) = buffer.viewport_row(y) else {
            continue;
        };
        let count = cell_int_count(row);
        let need = ROW_HEADER_INTS + count * INTS_PER_CELL;
        if pos + need > out.len() {
            return None;
        }

        out[pos] = y as i32;
        out[pos + 1] = count as i32;
        let mut idx = pos + ROW_HEADER_INTS;
        for cell in row {
            if cell.wide_spacer {
                continue;
            }
            let packed = pack_cell_into(cell);
            out[idx] = packed[0];
            out[idx + 1] = packed[1];
            out[idx + 2] = packed[2];
            idx += INTS_PER_CELL;
        }
        pos += need;
    }

    buffer.grid_mut().clear_dirty();
    Some(pos)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::parser::AnsiParser;

    fn feed(buffer: &mut TerminalBuffer, parser: &mut AnsiParser, data: &[u8]) {
        let mut commands = Vec::new();
        parser.parse_into(data, &mut commands).unwrap();
        for cmd in commands.drain(..) {
            buffer.execute_command(cmd).unwrap();
        }
    }

    #[test]
    fn encodes_only_dirty_rows_and_clears_after_success() {
        let mut buffer = TerminalBuffer::new(4, 2);
        let mut parser = AnsiParser::new();
        feed(&mut buffer, &mut parser, b"ab\r\ncd");

        let mut out = vec![0i32; 64];
        let written = encode_dirty_viewport_into(&mut buffer, &mut out).unwrap();
        assert_eq!(written, 2 * (ROW_HEADER_INTS + 4 * INTS_PER_CELL));
        assert_eq!(out[0], 0);
        assert_eq!(out[1], 4);
        assert_eq!(out[2] as u32 & CHAR_MASK, 'a' as u32);
        assert_eq!(out[2 + 4 * INTS_PER_CELL], 1);

        // Second call has nothing dirty left.
        let again = encode_dirty_viewport_into(&mut buffer, &mut out).unwrap();
        assert_eq!(again, 0);

        // Writing again only reports the touched row.
        feed(&mut buffer, &mut parser, b"X");
        let one_row = encode_dirty_viewport_into(&mut buffer, &mut out).unwrap();
        assert_eq!(one_row, ROW_HEADER_INTS + 4 * INTS_PER_CELL);
        assert_eq!(out[0], 1);
    }

    #[test]
    fn returns_none_without_clearing_when_output_is_small() {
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
    fn scrolling_marks_viewport_rows_dirty() {
        let mut buffer = TerminalBuffer::new(4, 2);
        let mut parser = AnsiParser::new();
        feed(&mut buffer, &mut parser, b"1\r\n2\r\n3\r\n4");
        let mut out = vec![0i32; 128];
        encode_dirty_viewport_into(&mut buffer, &mut out).unwrap();

        buffer.scroll_by(1);
        assert!(buffer.grid().has_dirty_rows());
    }
}
