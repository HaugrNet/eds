package stonesettings

import "github.com/HaugrNet/eds/eds-cli/internal/i18n"

// Doc says which documents a hint is kept in step with: TestHintsMatchTheDocuments compares each source an entry names, and fails when
// a named source lacks it, so a document or a default changed alone fails the test. The test catches names and defaults, not a changed
// meaning.
type Doc struct {
	// Row: RUNNING.md, "Properties", has a row for the variable, whose default cell starts with RowDefault and names every word of
	// RowWords.
	Row        bool
	RowDefault string
	RowWords   []string
	// Properties: application.properties holds this text.
	Properties string
	// NotInProperties: application.properties does not mention the variable.
	NotInProperties bool
	// Prose: RUNNING.md outside its rows holds the variable and this text.
	Prose string
}

// Hint is what only the container of a stone can change. Tolk never says that a hint applies to a stone (it can not know): it says what
// the variable does and what to look at.
type Hint struct {
	Variable string
	// Also are the other variables the hint speaks of; each has a row in RUNNING.md.
	Also []string
	// Default as RUNNING.md has it; empty when the hint carries none (it depends on the setup).
	Default string
	// Keys are the settings the variable bounds or is bounded by: rows of the table.
	Keys []string
	Text string
	More string
	Doc  Doc
}

// Hints are the hints for the container, in the order they are shown after those which name the selected setting.
func Hints() []Hint {
	return []Hint{
		{
			Variable: "EDS_DB_POOL_SIZE", Default: "30",
			Keys: []string{"eds.stream.max.downloads", "eds.stream.max.downloads.per.member"},
			Text: i18n.T("The connections of the database pool. A write or a stream holds one while it runs; together they may take the pool less a reserve (a fifth, at least 4). It is set on the stone's container, not here, and the stone reads it when it starts. The stone does not tell it, so Tolk assumes the default until you state it with p."),
			More: i18n.T("RUNNING.md: Properties, Writes and locks."),
			Doc: Doc{Row: true, RowDefault: "30", RowWords: []string{"eds.db.pool.size", "eds.stream.max.downloads"},
				Properties: "${EDS_DB_POOL_SIZE:30}"},
		},
		{
			Variable: "EDS_TRUSTED_PROXIES", Default: i18n.T("empty, nobody"),
			Keys: []string{"eds.auth.source.share.percent"},
			Text: i18n.T("The reverse proxies whose client address the stone believes. Without it every client behind a proxy looks like the proxy, and the shares of one source act on the proxy. Too much (0.0.0.0/0, ::/0, the host's own address) lets anyone name a client: list the proxy's address only. Set on the container; look at the stone's own 'stone check'."),
			More: i18n.T("RUNNING.md: Behind a Reverse Proxy."),
			Doc:  Doc{Row: true, RowDefault: "(empty", Properties: "${EDS_TRUSTED_PROXIES:}"},
		},
		{
			Variable: "EDS_INSECURE_REQUESTS", Also: []string{"EDS_PUBLIC_HOST", "EDS_TLS_CERT"},
			Text: i18n.T("Whether the stone answers plain HTTP beside HTTPS: redirect, enabled or disabled. Disabled opens no plain port and needs EDS_TLS_CERT (without a certificate the stone does not start), and redirect needs EDS_PUBLIC_HOST as well. Set on the container; look at the stone's own 'stone check'."),
			More: i18n.T("RUNNING.md: Properties, TLS settings of the stone."),
			Doc:  Doc{Row: true, RowWords: []string{"redirect", "enabled", "disabled"}},
		},
		{
			Variable: "EDS_MASTERKEY_NEXT_URL",
			Text:     i18n.T("The source of the MasterKey which is to replace the current one: the same on every stone of a database. Set on the container, not as a setting; look at the stone's own 'stone check'."),
			More:     i18n.T("RUNNING.md: Replacing the MasterKey."),
			Doc:      Doc{Row: true, NotInProperties: true},
		},
		{
			Variable: "quarkus.http.limits.max-body-size", Default: "1100M",
			Keys: []string{"eds.stream.max.object.size", "eds.data.max.inline.size"},
			Text: i18n.T("The largest request body of the HTTP layer. It must allow the largest upload and the inline size. Set on the stone's container."),
			More: i18n.T("RUNNING.md: the size of a request body."),
			Doc:  Doc{Properties: "quarkus.http.limits.max-body-size=1100M", Prose: "1100M"},
		},
	}
}

// OrderedHints puts the hints which name a setting first, then the rest in their order.
func OrderedHints(key string) []Hint {
	var first, rest []Hint
	for _, hint := range Hints() {
		named := false
		for _, k := range hint.Keys {
			named = named || k == key
		}
		if named {
			first = append(first, hint)
		} else {
			rest = append(rest, hint)
		}
	}
	return append(first, rest...)
}
