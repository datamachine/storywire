"""Write the fdroiddata recipe for a verified GitHub release build to stdout."""

import json
import subprocess
from pathlib import Path

from prepare_release import version

SIGNER = "bd763e6c1463fa9640291aa595a34a82f56deb84bd4a5b4c0058e05d72d0c0e1"


def verify_signer(report):
    # apksigner labels certificates by signer number or signature scheme.
    marker = " certificate SHA-256 digest: "
    fingerprints = {
        line.split(marker, 1)[1].strip().lower()
        for line in report.splitlines()
        if marker in line
    }
    if fingerprints != {SIGNER}:
        raise SystemExit("APK signing certificate does not match Storywire's release key")


def main():
    metadata = Path("app/build/outputs/apk/release/output-metadata.json")
    apk, = json.loads(metadata.read_text())["elements"]
    name, code = apk["versionName"], apk["versionCode"]
    version(name)
    commit = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    verify_signer(Path("certificate.txt").read_text())
    print(f"""Categories:
  - Audiobook
License: Apache-2.0
WebSite: https://storywire.app
SourceCode: https://github.com/datamachine/storywire
IssueTracker: https://github.com/datamachine/storywire/issues

AutoName: Storywire

RepoType: git
Repo: https://github.com/datamachine/storywire.git
Binaries: https://github.com/datamachine/storywire/releases/download/v%v/Storywire-v%v.apk

Builds:
  - versionName: {name}
    versionCode: {code}
    commit: {commit}
    subdir: app
    sudo:
      - apt-get update
      - apt-get install -y openjdk-25-jdk-headless
      - update-java-alternatives -s java-1.25.0-openjdk-amd64
    gradle:
      - yes

AllowedAPKSigningKeys: {SIGNER}

AutoUpdateMode: Version
UpdateCheckMode: Tags ^v[0-9]+[.][0-9]+[.][0-9]+$
CurrentVersion: {name}
CurrentVersionCode: {code}""")


if __name__ == "__main__":
    main()
