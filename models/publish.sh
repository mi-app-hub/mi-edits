#!/bin/sh
# Publishes models/ to the "models" GitHub release the app downloads from: fills in each listed file's sha256 and size
# in models.json from the file here, then uploads the files and the list (replacing any of the same name).
set -e
cd "$(dirname "$0")"
python3 - <<'PY'
import hashlib, json, os
d = json.load(open("models.json"))
for m in d["models"]:
    b = open(m["file"], "rb").read()
    m["sha256"] = hashlib.sha256(b).hexdigest(); m["bytes"] = len(b)
open("models.json", "w").write(json.dumps(d, indent=2) + "\n")
PY
FILES=$(python3 -c 'import json; print(" ".join(sorted({m["file"] for m in json.load(open("models.json"))["models"]})))')
REPO=mi-app-hub/mi-edits
gh release view models -R $REPO >/dev/null 2>&1 || gh release create models -R $REPO --prerelease --title "Models" \
  --notes "The photo editor's on-phone models (Select Subject, Erase, Upscale), downloaded by the app when a tool is first used. Not an app release. Licences: models/LICENSES.md."
gh release upload models -R $REPO --clobber $FILES LICENSES.md
# the list last, once every file it names is there
gh release upload models -R $REPO --clobber models.json
echo "Published: $FILES"
