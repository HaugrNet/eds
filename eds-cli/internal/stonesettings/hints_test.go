package stonesettings

import (
	"regexp"
	"strconv"
	"strings"
	"testing"
)

// propertiesRows are the rows of the table "Properties" of RUNNING.md: the first cell, the default cell and the whole line.
type propertiesRow struct{ first, def, line string }

// running reads RUNNING.md: the rows of "### Properties" and the lines of prose outside every table.
func running(t *testing.T) (rows []propertiesRow, prose []string) {
	t.Helper()
	inProperties := false
	for _, line := range strings.Split(read(t, runningPath), "\n") {
		switch {
		case strings.HasPrefix(line, "### "):
			inProperties = strings.TrimSpace(strings.TrimPrefix(line, "### ")) == "Properties"
		case strings.HasPrefix(line, "|"):
			cells := strings.Split(line, "|")
			if inProperties && len(cells) > 3 && strings.Contains(cells[1], "`") {
				rows = append(rows, propertiesRow{first: cells[1], def: strings.TrimSpace(cells[2]), line: line})
			}
		default:
			prose = append(prose, line)
		}
	}
	if len(rows) < 20 {
		t.Fatalf("only %d rows of Properties read: the parsing is broken", len(rows))
	}
	return rows, prose
}

func rowOf(rows []propertiesRow, variable string) *propertiesRow {
	for i := range rows {
		if strings.Contains(rows[i].first, "`"+variable+"`") {
			return &rows[i]
		}
	}
	return nil
}

// 3: per hint, what the entry names is found in the documents; a document or a default changed alone fails.
func TestHintsMatchTheDocuments(t *testing.T) {
	rows, prose := running(t)
	properties := read(t, propertiesPath)
	for _, hint := range Hints() {
		doc := hint.Doc
		if doc.Row {
			for _, variable := range append([]string{hint.Variable}, hint.Also...) {
				if rowOf(rows, variable) == nil {
					t.Errorf("%s: RUNNING.md, Properties, has no row for %s", hint.Variable, variable)
				}
			}
			if row := rowOf(rows, hint.Variable); row != nil {
				if !strings.HasPrefix(row.def, doc.RowDefault) {
					t.Errorf("%s: the default cell is %q, the entry expects it to start with %q", hint.Variable, row.def, doc.RowDefault)
				}
				for _, word := range doc.RowWords {
					if !strings.Contains(row.line, word) {
						t.Errorf("%s: the row does not name %q", hint.Variable, word)
					}
				}
			}
		} else if rowOf(rows, hint.Variable) != nil {
			t.Errorf("%s: the entry says there is no row, and there is", hint.Variable)
		}
		if doc.Properties != "" && !strings.Contains(properties, doc.Properties) {
			t.Errorf("%s: application.properties lacks %q", hint.Variable, doc.Properties)
		}
		if doc.NotInProperties && strings.Contains(properties, hint.Variable) {
			t.Errorf("%s: application.properties now has it, the entry says it has not", hint.Variable)
		}
		if doc.Prose != "" {
			found := false
			for _, line := range prose {
				found = found || (strings.Contains(line, hint.Variable) && strings.Contains(line, doc.Prose))
			}
			if !found {
				t.Errorf("%s: no line of the prose of RUNNING.md holds the name and %q", hint.Variable, doc.Prose)
			}
		}
		table := map[string]bool{}
		for _, s := range Table() {
			table[s.Key] = true
		}
		for _, key := range hint.Keys {
			if !table[key] {
				t.Errorf("%s: %s is no row of the table", hint.Variable, key)
			}
		}
		if hint.Text == "" || hint.More == "" {
			t.Errorf("%s: no text", hint.Variable)
		}
	}
	// The default the pool entry shows is the default of the row and of the constant.
	if rowOf(rows, "EDS_DB_POOL_SIZE").def != strconv.Itoa(DefaultPool) || Hints()[0].Default != strconv.Itoa(DefaultPool) {
		t.Error("the default pool of the entry, of the row and of the constant differ")
	}
	// The related key of the proxy hint is a row of the table with the share the hint speaks of.
	if _, ok := Find("eds.auth.source.share.percent"); !ok {
		t.Error("the share of a source is no row")
	}
}

// 3: the constants of the pool functions are the stone's own, in PoolSize.java.
func TestPoolConstantsAreTheStones(t *testing.T) {
	source := read(t, poolSizePath)
	number := func(pattern string) int {
		m := regexp.MustCompile(pattern).FindStringSubmatch(source)
		if m == nil {
			t.Fatalf("PoolSize.java has no %s", pattern)
		}
		n, _ := strconv.Atoi(strings.ReplaceAll(m[1], "_", ""))
		return n
	}
	if got := number(`DEFAULT_SIZE\s*=\s*(\d+);`); got != DefaultPool {
		t.Errorf("DEFAULT_SIZE %d, Tolk %d", got, DefaultPool)
	}
	if got := number(`MINIMUM_RESERVE\s*=\s*(\d+);`); got != MinimumReserve {
		t.Errorf("MINIMUM_RESERVE %d, Tolk %d", got, MinimumReserve)
	}
	if got := number(`LARGEST_SIZE\s*=\s*(\d[\d_]*);`); got != LargestPool {
		t.Errorf("LARGEST_SIZE %d, Tolk %d", got, LargestPool)
	}
	if !strings.Contains(source, "Math.max(MINIMUM_RESERVE, (pool + 4) / 5)") || !strings.Contains(source, "Math.max(1, pool - reserve(pool))") {
		t.Error("the formulas of PoolSize.java are not those of Reserve and Budget")
	}
}

func TestOrderedHints(t *testing.T) {
	if got := OrderedHints("eds.stream.max.object.size")[0].Variable; got != "quarkus.http.limits.max-body-size" {
		t.Errorf("first for the object size: %s", got)
	}
	if got := OrderedHints("eds.stream.max.downloads")[0].Variable; got != "EDS_DB_POOL_SIZE" {
		t.Errorf("first for the downloads: %s", got)
	}
	if got := OrderedHints("eds.stone.name"); len(got) != len(Hints()) || got[0].Variable != Hints()[0].Variable {
		t.Errorf("a setting no hint names keeps the order: %v", got)
	}
}
