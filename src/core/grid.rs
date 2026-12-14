use super::cell::Cell;
use anyhow::Result;

#[derive(Debug, Clone, Default)]
pub struct Grid {
    cells: Vec<Cell>,
    dirty_rows: Vec<bool>,
    width: usize,
    height: usize,
    /// Physical row that currently holds logical row 0. Scrolling the whole
    /// screen only moves this index instead of shifting every cell.
    row_offset: usize,
}

impl Grid {
    pub fn new(width: usize, height: usize) -> Self {
        let cells = vec![Cell::default(); width * height];
        let dirty_rows = vec![true; height]; // All rows dirty initially
        Self {
            cells,
            dirty_rows,
            width,
            height,
            row_offset: 0,
        }
    }

    pub fn width(&self) -> usize {
        self.width
    }

    pub fn height(&self) -> usize {
        self.height
    }

    #[inline]
    fn phys(&self, y: usize) -> usize {
        let row = y + self.row_offset;
        if row >= self.height {
            row - self.height
        } else {
            row
        }
    }

    pub fn get(&self, x: usize, y: usize) -> Option<&Cell> {
        if x >= self.width || y >= self.height {
            return None;
        }
        self.cells.get(self.phys(y) * self.width + x)
    }

    pub fn get_mut(&mut self, x: usize, y: usize) -> Option<&mut Cell> {
        if x >= self.width || y >= self.height {
            return None;
        }
        self.dirty_rows[y] = true;
        let idx = self.phys(y) * self.width + x;
        self.cells.get_mut(idx)
    }

    pub fn set(&mut self, x: usize, y: usize, cell: Cell) -> Result<()> {
        if x >= self.width || y >= self.height {
            anyhow::bail!("Position out of bounds: ({}, {})", x, y);
        }
        let idx = self.phys(y) * self.width + x;
        self.cells[idx] = cell;
        self.dirty_rows[y] = true;
        Ok(())
    }

    pub fn swap_cells(&mut self, x1: usize, y1: usize, x2: usize, y2: usize) -> bool {
        if x1 >= self.width || y1 >= self.height || x2 >= self.width || y2 >= self.height {
            return false;
        }
        let idx1 = self.phys(y1) * self.width + x1;
        let idx2 = self.phys(y2) * self.width + x2;
        self.cells.swap(idx1, idx2);
        self.dirty_rows[y1] = true;
        self.dirty_rows[y2] = true;
        true
    }

    pub fn take_row(&mut self, y: usize) -> Vec<Cell> {
        let start = self.phys(y) * self.width;
        let end = start + self.width;
        let mut taken = Vec::with_capacity(self.width);
        for cell in &mut self.cells[start..end] {
            taken.push(std::mem::take(cell));
        }
        self.dirty_rows[y] = true;
        taken
    }

    pub fn clear(&mut self) {
        self.cells.fill(Cell::default());
        self.dirty_rows.fill(true);
        self.row_offset = 0;
    }

    /// Shifts every row up by `n`, dropping the rows that leave the top. The
    /// caller must have copied anything it wants to keep.
    pub fn rotate_up(&mut self, n: usize) {
        if self.height == 0 {
            return;
        }
        self.row_offset = (self.row_offset + n) % self.height;
        // Every logical row now holds different content.
        self.dirty_rows.fill(true);
    }

    /// Resets rows `start..end` to empty.
    pub fn clear_rows(&mut self, start: usize, end: usize) {
        for y in start..end.min(self.height) {
            let row_start = self.phys(y) * self.width;
            self.cells[row_start..row_start + self.width].fill(Cell::default());
            self.dirty_rows[y] = true;
        }
    }

    pub fn resize(&mut self, new_width: usize, new_height: usize) {
        let mut new_cells = vec![Cell::default(); new_width * new_height];

        let copy_width = self.width.min(new_width);
        let copy_height = self.height.min(new_height);

        for y in 0..copy_height {
            let old_row = self.phys(y) * self.width;
            for x in 0..copy_width {
                let old_idx = old_row + x;
                let new_idx = y * new_width + x;
                new_cells[new_idx] = std::mem::take(&mut self.cells[old_idx]);
            }
        }

        self.cells = new_cells;
        self.dirty_rows = vec![true; new_height];
        self.width = new_width;
        self.height = new_height;
        self.row_offset = 0;
    }

    pub fn row(&self, y: usize) -> Option<&[Cell]> {
        if y >= self.height {
            return None;
        }
        let start = self.phys(y) * self.width;
        let end = start + self.width;
        Some(&self.cells[start..end])
    }

    pub fn is_row_dirty(&self, y: usize) -> bool {
        self.dirty_rows.get(y).copied().unwrap_or(false)
    }

    pub fn mark_row_dirty(&mut self, y: usize) {
        if y < self.height {
            self.dirty_rows[y] = true;
        }
    }

    pub fn mark_all_dirty(&mut self) {
        self.dirty_rows.fill(true);
    }

    pub fn clear_dirty(&mut self) {
        self.dirty_rows.fill(false);
    }
    pub fn has_dirty_rows(&self) -> bool {
        self.dirty_rows.iter().any(|&d| d)
    }

    pub fn row_mut(&mut self, y: usize) -> Option<&mut [Cell]> {
        if y >= self.height {
            return None;
        }
        let start = self.phys(y) * self.width;
        let end = start + self.width;
        Some(&mut self.cells[start..end])
    }
}

