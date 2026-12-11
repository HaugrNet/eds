package commands

import (
	"sort"
	"strings"

	"github.com/HaugrNet/eds/eds-cli/internal/address"
	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/config"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/service"
)

func validStoneName(name string) bool { return stoneName.MatchString(name) }

// Settings of a stone that are EDS's own business, and not shown.
var internalSettings = map[string]bool{"eds.is.ready": true}

// stoneSettings lists the settings of a stone; only the Stone
// Administrator may.
func (c *command) stoneSettings(args []string) error {
	pos, err := parse(c.flags("stone settings"), args)
	if err != nil {
		return err
	}
	if len(pos) > 1 {
		return usage("Use 'tolk stone settings [<name>]'.")
	}
	return c.settingsOf(append(pos, "")[0], nil)
}

// stoneSet changes one setting of a stone.
func (c *command) stoneSet(args []string) error {
	fs := c.flags("stone set")
	stoneName := fs.String("stone", "", "")
	pos, err := parse(fs, args)
	if err != nil {
		return err
	}
	if len(pos) != 2 {
		return usage("Use 'tolk stone set <key> <value> [--stone <name>]'.")
	}
	return c.settingsOf(*stoneName, map[string]string{pos[0]: pos[1]})
}

func (c *command) settingsOf(stoneName string, changes map[string]string) error {
	svc, err := c.service()
	if err != nil {
		return err
	}
	defer svc.Close()
	ctx, cancel := c.context()
	defer cancel()
	stone, err := svc.Stone(ctx, stoneName)
	if err != nil {
		return err
	}
	var settings *client.SettingResponse
	if err := stone.Do(ctx, func(token string) error {
		var err error
		settings, err = stone.Client.Settings(ctx, token)
		return err
	}); err != nil {
		return err
	}
	for key, value := range changes {
		if internalSettings[key] {
			return usage("%q is EDS's own setting and can't be changed.", key)
		}
		if _, known := settings.Settings[key]; !known {
			return exit.New(exit.NotFound, "%s", i18n.T("The stone has no setting %q. See 'tolk stone settings'.", key))
		}
		if allowed := settings.AllowedValues[key]; len(allowed) > 0 && !contains(allowed, value) {
			return usage("%q takes one of: %s.", key, strings.Join(allowed, ", "))
		}
	}
	if len(changes) > 0 {
		// A change lasts, so it carries the passphrase, not the session.
		proof, err := c.proof(svc, stone)
		if err != nil {
			return err
		}
		if settings, err = stone.Client.ChangeSettings(ctx, proof, changes); err != nil {
			return service.ProofRefused(err, stone.Name)
		}
	}
	shown := map[string]string{}
	for key, value := range settings.Settings {
		if !internalSettings[key] && (len(changes) == 0 || hasKey(changes, key)) {
			shown[key] = value
		}
	}
	if c.json() {
		allowed := map[string][]string{}
		for key := range shown {
			if values := settings.AllowedValues[key]; len(values) > 0 {
				allowed[key] = values
			}
		}
		return c.printJSON(map[string]any{"stone": stone.Name, "settings": shown, "allowedValues": allowed})
	}
	keys := make([]string, 0, len(shown))
	width := 0
	for key := range shown {
		keys = append(keys, key)
		width = max(width, len(key))
	}
	sort.Strings(keys)
	for _, key := range keys {
		c.say("%s  %s", pad(key, width), shown[key])
	}
	return nil
}

func hasKey(m map[string]string, key string) bool {
	_, ok := m[key]
	return ok
}

// groups lists the groups of the container.
func (c *command) groups(args []string) error {
	if _, err := parse(c.flags("groups"), args); err != nil {
		return err
	}
	svc, err := c.service()
	if err != nil {
		return err
	}
	defer svc.Close()
	groups, err := svc.Groups()
	if err != nil {
		return err
	}
	if c.json() {
		return c.printJSON(map[string]any{"groups": groups})
	}
	if len(groups) == 0 {
		c.note(i18n.T("No groups yet. Make one with 'tolk group set <name> <room> …'."))
		return nil
	}
	names := make([]string, 0, len(groups))
	for name := range groups {
		names = append(names, name)
	}
	sort.Strings(names)
	for _, name := range names {
		c.say("@%s", name)
		for _, member := range groups[name] {
			c.say("  %s", member)
		}
	}
	return nil
}

// group handles 'tolk group set|add|remove'. A group is a named list of
// addresses, written @name where an address is expected.
func (c *command) group(args []string) error {
	pos, err := parse(c.flags("group"), args)
	if err != nil {
		return err
	}
	if len(pos) == 0 || strings.ToLower(pos[0]) == "list" {
		return c.groups(nil)
	}
	if len(pos) < 2 {
		return usage("Use 'tolk group set <name> <room> …', 'tolk group add <name> <room> …' or 'tolk group remove <name> [<room> …]'.")
	}
	verb, name, members := strings.ToLower(pos[0]), strings.TrimPrefix(pos[1], "@"), pos[2:]
	if !validStoneName(name) {
		return usage("%q can't be a group's name. Use letters, digits, dot, dash and underscore.", name)
	}
	if (verb == "set" || verb == "add") && len(members) == 0 {
		return usage("Name at least one room, as [stone:]room.")
	}
	if verb != "set" && verb != "add" && verb != "remove" && verb != "rm" {
		return usage("Unknown group command %q. Try 'tolk group set <name> <room> …'.", pos[0])
	}
	count := 0
	err = c.change(func(container *config.Container) error {
		// Addresses are stored with their stone, so a later change of the
		// default stone doesn't change what a group means.
		var full []string
		for _, member := range members {
			a, err := address.Parse(member)
			if err != nil {
				return exit.New(exit.Usage, "%v", err)
			}
			if a.Stone == "" {
				a.Stone = container.Default
			}
			if _, ok := container.Stones[a.Stone]; !ok {
				return exit.New(exit.NotFound, "%s", i18n.T("No stone named %q.", a.Stone))
			}
			full = append(full, a.String())
		}
		existing, exists := container.Groups[name]
		switch verb {
		case "set":
			container.Groups[name] = full
		case "add":
			for _, member := range full {
				if !contains(existing, member) {
					existing = append(existing, member)
				}
			}
			container.Groups[name] = existing
		default:
			if !exists {
				return exit.New(exit.NotFound, "%s", i18n.T("No group named %q.", name))
			}
			if len(full) == 0 {
				delete(container.Groups, name)
				return nil
			}
			kept := []string{}
			for _, member := range existing {
				if !contains(full, member) {
					kept = append(kept, member)
				}
			}
			container.Groups[name] = kept
		}
		count = len(container.Groups[name])
		return nil
	})
	if err != nil {
		return err
	}
	if c.json() {
		return c.printJSON(map[string]any{"group": name, "members": count})
	}
	if count == 0 {
		c.note(i18n.T("The group @%s is removed.", name))
	} else {
		c.note(i18n.T("The group @%s has %d rooms.", name, count))
	}
	return nil
}
