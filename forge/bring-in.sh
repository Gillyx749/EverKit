#!/bin/sh
# Copies the engine modules of FileForge, the owner's own app, into EverKit. Usage: forge/bring-in.sh <folder of the FileForge source>
# Used once, for FileForge 0.2.0. The modules have been changed in EverKit since then (see git log), so running it again would undo that. Only names are changed here:
# the modules get a "forge-" in front, because EverKit has a core of its own, and what the owner reads says EverKit.
set -e
from=$1; here=$(cd "$(dirname "$0")" && pwd)
for m in core pdf media dl kit ocr; do
  rm -rf "$here/$m"; mkdir -p "$here/$m"
  cp "$from/$m/build.gradle.kts" "$here/$m/"; cp -r "$from/$m/src" "$here/$m/"
  [ -d "$from/$m/native" ] && cp -r "$from/$m/native" "$here/$m/"
  sed -i 's/project(":\([a-z]*\)")/project(":forge-\1")/g' "$here/$m/build.gradle.kts"
  find "$here/$m/src" -name '*.kt' -exec sed -i 's/FileForge/EverKit/g' {} +
done
python3 "$here/bring-in-screens.py" "$from"
