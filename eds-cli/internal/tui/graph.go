package tui

import (
	"math"
	"strings"
)

// The graphs of the panels: a bar for every sample, drawn with braille (two
// samples and four levels in a cell) or, where the terminal has no Unicode,
// with an ASCII ramp (one sample in a cell). A sample the stone did not tell
// (NaN) is a gap, an empty cell; a sample which is 0 is the lowest mark, so
// the two can be told apart.

// The dots of a braille cell, from the bottom up, in the left and the right column.
var (
	brailleLeft  = [4]rune{0x40, 0x04, 0x02, 0x01}
	brailleRight = [4]rune{0x80, 0x20, 0x10, 0x08}
)

// ramp is the ASCII marks of a cell from empty to full.
const ramp = " .:-=+*#"

// resample gives n values. With fewer values than n they stand at the right,
// the gap before them is unknown (just after the start of the view); with
// more, the last n are kept, or with bin every value counts: the values
// are cut into n bins and each bin is the mean of what it knows (the day of
// 288 steps in a panel of 46 cells).
func resample(values []float64, n int, bin bool) []float64 {
	out := make([]float64, n)
	for i := range out {
		out[i] = math.NaN()
	}
	if n <= 0 {
		return out
	}
	if len(values) <= n || !bin {
		kept := values[max(0, len(values)-n):]
		copy(out[n-len(kept):], kept)
		return out
	}
	for i := range out {
		from, to := i*len(values)/n, (i+1)*len(values)/n
		sum, known := 0.0, 0
		for _, value := range values[from:to] {
			if !math.IsNaN(value) {
				sum, known = sum+value, known+1
			}
		}
		if known > 0 {
			out[i] = sum / float64(known)
		}
	}
	return out
}

// graph draws values in a box of cells by lines, the top line first, each line
// exactly cells wide. top is the value of a full bar; 0 or less takes the
// largest value.
func graph(values []float64, cells, lines int, top float64, unicode, bin bool) []string {
	if cells <= 0 || lines <= 0 {
		return nil
	}
	perCell, levels := 1, len([]rune(ramp))-1
	if unicode {
		perCell, levels = 2, 4
	}
	columns := resample(values, cells*perCell, bin)
	if top <= 0 {
		for _, value := range columns {
			if !math.IsNaN(value) {
				top = max(top, value)
			}
		}
	}
	steps := levels * lines
	height := make([]int, len(columns)) // 0 for a gap, else 1 to steps
	for i, value := range columns {
		if math.IsNaN(value) {
			continue
		}
		share := 0.0
		if top > 0 {
			share = min(1, max(0, value/top))
		}
		height[i] = 1 + int(share*float64(steps-1)+0.5)
	}
	out := make([]string, lines)
	marks := []rune(ramp)
	for line := range out {
		bottom := (lines - 1 - line) * levels // the levels below this line
		var b strings.Builder
		for cell := 0; cell < cells; cell++ {
			if !unicode {
				b.WriteRune(marks[min(levels, max(0, height[cell]-bottom))])
				continue
			}
			mask := rune(0)
			for k := 0; k < min(levels, max(0, height[2*cell]-bottom)); k++ {
				mask |= brailleLeft[k]
			}
			for k := 0; k < min(levels, max(0, height[2*cell+1]-bottom)); k++ {
				mask |= brailleRight[k]
			}
			b.WriteRune(0x2800 + mask)
		}
		out[line] = b.String()
	}
	return out
}
