pub mod encode;
pub mod screen;
use crate::core::TerminalBuffer;
use anyhow::Result;

pub struct RenderContext<'a> {
    pub buffer: &'a TerminalBuffer,
    pub width: usize,
    pub height: usize,
}

pub trait Renderer {
    fn render(&mut self, context: &RenderContext) -> Result<()>;
    fn mark_dirty(&mut self) {}
}

pub use encode::{encode_dirty_viewport_into, encode_row, encode_row_into, INTS_PER_CELL, ROW_HEADER_INTS};
pub use screen::{ScreenRenderer, AndroidRenderer};
