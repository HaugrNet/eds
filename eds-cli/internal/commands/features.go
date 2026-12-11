package commands

import (
	"strings"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/features"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
)

// Features (FEATURES.md): what a room can have beside its files. Tolk does not
// use them (people use them in Rune); it offers them to a stone and withdraws
// them, which is part of configuring a stone.

// stoneFeatures is 'tolk stone features [offer|withdraw <feature>]'.
func (c *command) stoneFeatures(args []string) error {
	verb := "list"
	if len(args) > 0 && !strings.HasPrefix(args[0], "-") {
		switch strings.ToLower(args[0]) {
		case "list", "offer", "withdraw":
			verb, args = strings.ToLower(args[0]), args[1:]
		}
	}
	fs := c.flags("stone features")
	stoneName := fs.String("stone", "", "")
	pos, err := parse(fs, args)
	if err != nil {
		return err
	}
	if (verb == "list" && len(pos) != 0) || (verb != "list" && len(pos) != 1) {
		return usage("Use 'tolk stone features [--stone <name>]', 'tolk stone features offer <feature|all>' or 'tolk stone features withdraw <feature>'.")
	}
	svc, err := c.service()
	if err != nil {
		return err
	}
	defer svc.Close()
	ctx, cancel := c.context()
	defer cancel()
	stone, err := svc.Stone(ctx, *stoneName)
	if err != nil {
		return err
	}
	switch verb {
	case "offer":
		names := []string{pos[0]}
		if pos[0] == "all" {
			names = features.Names
		}
		for _, name := range names {
			declaration := features.Declaration(name)
			if declaration == nil {
				return usage("Tolk doesn't know the feature %q. It knows: %s.", name, strings.Join(features.Names, ", "))
			}
			if err := stone.Do(ctx, func(token string) error { return stone.Client.OfferFeature(ctx, token, name, string(declaration)) }); err != nil {
				return err
			}
			c.note("%s", i18n.T("%s now offers %s (version %d).", stone.Name, features.Label(name), features.Version(name)))
		}
	case "withdraw":
		if err := stone.Do(ctx, func(token string) error { return stone.Client.WithdrawFeature(ctx, token, pos[0]) }); err != nil {
			return err
		}
		c.note("%s", i18n.T("%s no longer offers %s.", stone.Name, features.Label(pos[0])))
	}
	var offered []client.Feature
	if err := stone.Do(ctx, func(token string) error {
		var err error
		offered, err = stone.Client.Features(ctx, token)
		return err
	}); err != nil {
		return err
	}
	versions := map[string]int{}
	for _, feature := range offered {
		versions[feature.Name] = feature.Version
	}
	names := append([]string{}, features.Names...)
	for _, feature := range offered {
		if !contains(names, feature.Name) {
			names = append(names, feature.Name)
		}
	}
	if c.json() {
		list := []map[string]any{}
		for _, name := range names {
			version, offered := versions[name]
			list = append(list, map[string]any{"feature": name, "offered": offered, "version": version, "tolk": features.Version(name)})
		}
		return c.printJSON(map[string]any{"stone": stone.Name, "features": list})
	}
	if verb != "list" {
		return nil
	}
	for _, name := range names {
		version, ok := versions[name]
		told := i18n.Rune("not offered")
		if ok && features.Version(name) > version {
			told = i18n.T("offered, version %d; Tolk has version %d", version, features.Version(name))
		} else if ok {
			told = i18n.T("offered, version %d", version)
		}
		c.say("%s  %s", pad(features.Label(name), 10), told)
	}
	return nil
}
