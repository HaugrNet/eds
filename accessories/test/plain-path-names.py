# Makes eds-quarkus/src/test/resources/plain-path-names.json: how the two real clients write a name (the name of a
# Data Type, the label of a status key) in the path of a request, so that PlainPathNamesTest can tell the filter
# which raw characters and escapes it must let through. Rune writes it with encodeURIComponent (node does it the same
# way), Tolk with url.PathEscape (Go); the Java side is encoded in the test itself.
#
#   python3 -I accessories/test/plain-path-names.py        (needs node and go)
import json, os, subprocess, tempfile

names = []
for code in range(0x20, 0x7F):
    c = chr(code)
    names += [c, "a" + c + "b"]
names += ["æøå", "Привет", "你好", "\U0001F600", "\U0001F468‍\U0001F469‍\U0001F467",
          "a/b", "a b", "100%", "a?b#c", "x\\y", "etc.", "a-b", ".", "..", "a/./b", "a/../b", "~", "~a", "load1x-type7", "resource-type"]
names = list(dict.fromkeys(names))

node = subprocess.run(["node", "-e", "console.log(JSON.stringify(JSON.parse(require('fs').readFileSync(0,'utf8')).map(encodeURIComponent)))"],
                      input=json.dumps(names), capture_output=True, text=True, check=True).stdout
GO = '''package main

import ("encoding/json"; "fmt"; "net/url"; "os")

func main() {
	var names []string
	json.NewDecoder(os.Stdin).Decode(&names)
	out := make([]string, len(names))
	for i, n := range names {
		out[i] = url.PathEscape(n)
	}
	b, _ := json.Marshal(out)
	fmt.Println(string(b))
}
'''
with tempfile.TemporaryDirectory() as tmp:
    path = os.path.join(tmp, "escape.go")
    with open(path, "w") as f:
        f.write(GO)
    go = subprocess.run(["go", "run", path], input=json.dumps(names), capture_output=True, text=True, check=True, cwd=tmp).stdout
rune, tolk = json.loads(node), json.loads(go)
target = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "eds-quarkus", "src", "test", "resources", "plain-path-names.json")
with open(target, "w", encoding="utf-8") as f:
    json.dump([{"name": n, "rune": r, "tolk": t} for n, r, t in zip(names, rune, tolk)], f, ensure_ascii=True, indent=0)
    f.write("\n")
print(len(names), "names")
