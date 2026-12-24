//! Penafsir ANSI/VT100. Byte dari PTY lokal maupun ADB masuk ke sini, Android tinggal menggambar.
use vt100::{Color, Parser};

pub struct Term(Parser);

fn color(c: Color) -> i32 {
    match c {
        Color::Default => -1,
        Color::Idx(i) => i as i32,
        Color::Rgb(r, g, b) => 0x0100_0000 | (r as i32) << 16 | (g as i32) << 8 | b as i32,
    }
}

impl Term {
    pub fn new(rows: u16, cols: u16) -> Term {
        Term(Parser::new(rows.max(2), cols.max(4), 3000))
    }
    pub fn feed(&mut self, b: &[u8]) {
        self.0.process(b);
    }
    pub fn resize(&mut self, rows: u16, cols: u16) {
        self.0.screen_mut().set_size(rows.max(2), cols.max(4));
    }
    /// Geser riwayat: 0 = paling bawah.
    pub fn scroll(&mut self, offset: usize) -> usize {
        self.0.screen_mut().set_scrollback(offset);
        self.0.screen().scrollback()
    }
    /// [rows, cols, curRow, curCol, cursorTampil, appCursor, bracketedPaste, scrollback,
    ///  lalu per sel: (kodepoint | flag<<24), fg, bg]
    pub fn snapshot(&self) -> Vec<i32> {
        let s = self.0.screen();
        let (rows, cols) = s.size();
        let (cr, cc) = s.cursor_position();
        let mut v = Vec::with_capacity(8 + rows as usize * cols as usize * 3);
        v.extend([rows as i32, cols as i32, cr as i32, cc as i32, !s.hide_cursor() as i32,
            s.application_cursor() as i32, s.bracketed_paste() as i32, s.scrollback() as i32]);
        for r in 0..rows {
            for c in 0..cols {
                let Some(x) = s.cell(r, c) else { v.extend([32, -1, -1]); continue };
                let ch = x.contents().chars().next().unwrap_or(' ') as i32;
                let flags = x.bold() as i32 | (x.italic() as i32) << 1 | (x.underline() as i32) << 2
                    | (x.inverse() as i32) << 3 | (x.is_wide_continuation() as i32) << 4;
                v.extend([ch | flags << 24, color(x.fgcolor()), color(x.bgcolor())]);
            }
        }
        v
    }
}
