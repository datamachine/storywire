"""Prepare GitHub notes and check the release against earlier Storywire tags."""

import json
import re
import subprocess
from pathlib import Path


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def version(value):
    if not re.fullmatch(r"(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*)){2}", value):
        raise SystemExit(f"Expected a stable major.minor.patch version, got {value!r}")
    return tuple(map(int, value.split(".")))


def prepare():
    metadata = Path("app/build/outputs/apk/release/output-metadata.json")
    apk, = json.loads(metadata.read_text())["elements"]
    name, code = apk["versionName"], apk["versionCode"]
    current = version(name)
    tag = f"v{name}"
    notes = Path(f"fastlane/metadata/android/en-US/changelogs/{code}.txt").read_text().strip()
    if not 1 <= len(notes) <= 500:
        raise SystemExit("Store notes must contain 1–500 characters")
    tags = git("tag", "--list", "v*").splitlines()
    stable = [t for t in tags if re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", t)]
    if stable:
        previous = max(stable, key=lambda t: version(t[1:]))
        source = git("show", f"{previous}:app/build.gradle.kts")
        match = re.search(r"^\s*versionCode\s*=\s*([0-9]+)\s*$", source, re.M)
        if current <= version(previous[1:]) or not match or code <= int(match[1]):
            raise SystemExit(f"Increase both versionName and versionCode beyond {previous}")
        changes = git("log", "--no-merges", "--format=- %s (%h)", f"{previous}..HEAD")
        notes += f"\n\n## Changes since {previous}\n\n{changes}"
    notes += f"""

## Installation

Download `Storywire-{tag}.apk` for Android 7.0 or later. To update, install over
the previous GitHub build. Before switching channels, export your records.
Different signing certificates require uninstalling first, which removes app data.

Source: `{tag}` · Android version code: {code}
"""
    Path("release-notes.md").write_text(notes)
    print(tag)


if __name__ == "__main__":
    prepare()
