"""Check the license bundled in each Android distribution artifact."""

from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "app/build/outputs"
ARTIFACTS = {
    "apk/debug/app-debug.apk": "assets/LICENSE",
    "apk/release/app-release-unsigned.apk": "assets/LICENSE",
    "bundle/release/app-release.aab": "base/assets/LICENSE",
}


def main():
    expected = (ROOT / "LICENSE").read_bytes()
    if not expected.strip():
        raise SystemExit("The project license is empty")
    for artifact, asset in ARTIFACTS.items():
        path = OUTPUT / artifact
        if not path.is_file():
            raise SystemExit(f"Missing {artifact}. Build the debug APK, release APK and release bundle first.")
        with ZipFile(path) as archive:
            if asset not in archive.namelist() or archive.read(asset) != expected:
                raise SystemExit(f"Missing or incorrect license in {artifact}")
        print(f"Verified {asset} in {artifact}")


if __name__ == "__main__":
    main()
