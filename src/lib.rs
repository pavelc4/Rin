// path updated
pub mod core;
pub mod input;
pub mod parser;
pub mod renderer;


pub use core::{Cell, CellStyle, Color, Grid, TerminalBuffer};
pub use input::{InputHandler, Key, KeyEvent, Modifiers};
pub use parser::{AnsiParser, Command, ParseResult};
pub use renderer::{AndroidRenderer, RenderContext, Renderer, ScreenRenderer};

use anyhow::Result;

pub struct TerminalEngine {
    buffer: TerminalBuffer,
    parser: AnsiParser,
    commands: Vec<Command>,
    renderer: Box<dyn Renderer + Send>,
    width: usize,
    height: usize,
}

impl TerminalEngine {
    pub fn new(width: usize, height: usize, renderer: Box<dyn Renderer + Send>) -> Self {
        Self {
            buffer: TerminalBuffer::new(width, height),
            parser: AnsiParser::new(),
            commands: Vec::new(),
            renderer,
            width,
            height,
        }
    }

    pub fn write(&mut self, data: &[u8]) -> Result<()> {
        self.parser.parse_into(data, &mut self.commands)?;

        for cmd in self.commands.drain(..) {
            self.buffer.execute_command(cmd)?;
        }

        self.renderer.mark_dirty();
        Ok(())
    }

    pub fn render(&mut self) -> Result<()> {
        let context = RenderContext {
            buffer: &self.buffer,
            width: self.width,
            height: self.height,
        };

        self.renderer.render(&context)
    }

    pub fn resize(&mut self, width: usize, height: usize) -> Result<()> {
        self.width = width;
        self.height = height;
        self.buffer.resize(width, height)
    }

    pub fn buffer(&self) -> &TerminalBuffer {
        &self.buffer
    }

    pub fn buffer_mut(&mut self) -> &mut TerminalBuffer {
        &mut self.buffer
    }

    pub fn clear(&mut self) {
        self.buffer.clear();
    }
}

#[cfg(feature = "android")]
pub mod platform;

#[cfg(any(feature = "pty", feature = "android"))]
pub mod pty;

#[cfg(any(feature = "pty", feature = "android"))]
pub use pty::Pty;