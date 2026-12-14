use anyhow::{Context, Result};
use portable_pty::{CommandBuilder, MasterPty, PtySize, native_pty_system};
use std::io::{Read, Write};

pub struct Pty {
    master: Box<dyn MasterPty + Send>,
    reader: Box<dyn Read + Send>,
    writer: Box<dyn Write + Send>,
    size: PtySize,
}

impl Pty {
    pub fn spawn(
        shell: &str,
        args: &[String],
        cols: u16,
        rows: u16,
        home_dir: Option<&str>,
        username: Option<&str>,
        prefix: Option<&str>,
    ) -> Result<Self> {
        let pty_system = native_pty_system();

        let size = PtySize {
            rows,
            cols,
            pixel_width: 0,
            pixel_height: 0,
        };

        let pair = pty_system.openpty(size).context("Failed to open pty")?;

        let mut cmd = CommandBuilder::new(shell);
        cmd.args(args);
        cmd.env("TERM", "xterm-256color");
        cmd.env("COLORTERM", "truecolor");

        if let Some(prefix) = prefix {
            let bin = format!("{prefix}/usr/bin");
            let lib = format!("{prefix}/usr/lib");
            let tmp = format!("{prefix}/tmp");
            let path = format!("{bin}:/system/bin:/system/xbin:/system/sbin");

            cmd.env("PATH", &path);
            cmd.env("LD_LIBRARY_PATH", &lib);
            cmd.env("PREFIX", prefix);
            cmd.env("TMPDIR", &tmp);
            cmd.env("SHELL", shell);

            // Termux's ncurses ships its own database; bionic has none.
            let terminfo = format!("{prefix}/share/terminfo");
            if std::path::Path::new(&terminfo).is_dir() {
                cmd.env("TERMINFO", terminfo);
            }
        }

        if let Some(home) = home_dir {
            cmd.env("HOME", home);
            cmd.cwd(home);
            // Set ENV for mksh to source .mkshrc
            let mkshrc_path = format!("{}/.mkshrc", home);
            cmd.env("ENV", &mkshrc_path);
        }

        if let Some(user) = username {
            cmd.env("USER", user);
        }

        pair.slave
            .spawn_command(cmd)
            .context("Failed to spawn shell")?;

        let reader = pair
            .master
            .try_clone_reader()
            .context("Failed to clone reader")?;
        let writer = pair.master.take_writer().context("Failed to take writer")?;

        Ok(Self {
            master: pair.master,
            reader,
            writer,
            size,
        })
    }

    pub fn take_reader(&mut self) -> Result<Box<dyn std::io::Read + Send>> {
        let reader = std::mem::replace(&mut self.reader, Box::new(std::io::empty()));
        Ok(reader)
    }

    pub fn read(&mut self, buf: &mut [u8]) -> Result<usize> {
        self.reader.read(buf).context("PTY read failed")
    }

    pub fn write(&mut self, data: &[u8]) -> Result<()> {
        self.writer.write_all(data).context("PTY write failed")?;
        self.writer.flush().context("PTY flush failed")
    }

    pub fn resize(&mut self, cols: u16, rows: u16) -> Result<()> {
        self.size.cols = cols;
        self.size.rows = rows;
        self.master.resize(self.size).context("PTY resize failed")
    }

    pub fn size(&self) -> (u16, u16) {
        (self.size.cols, self.size.rows)
    }
}
