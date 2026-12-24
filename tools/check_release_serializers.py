"""Verify R8 kept kotlinx.serialization serializers in release artifacts."""

from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "app/build/outputs"
MAPPING = OUTPUT / "mapping/release/mapping.txt"
ARTIFACTS = {
    "apk/release/app-release-unsigned.apk": "APK",
    "bundle/release/app-release.aab": "bundle",
}
REQUIRED_SERIALIZERS = (
    "app.storywire.player.catalog.PersonalLibrary$$serializer",
    "app.storywire.data.remote.PlexEnvelope$$serializer",
    "app.storywire.data.remote.PlaybackSessionDto$$serializer",
    "app.storywire.data.remote.LibraryItemsDto$$serializer",
)


def serializer_descriptor(serializer: str) -> bytes:
    return f"L{serializer.replace('.', '/')};".encode()


def main():
    if not MAPPING.is_file():
        raise SystemExit(
            "Missing release mapping. Build :app:assembleRelease with minification enabled first."
        )
    mapping = MAPPING.read_text(encoding="utf-8")
    for serializer in REQUIRED_SERIALIZERS:
        kept = f"{serializer} -> {serializer}:"
        if kept not in mapping:
            raise SystemExit(f"R8 mapping is missing kept serializer: {serializer}")
    for artifact, label in ARTIFACTS.items():
        path = OUTPUT / artifact
        if not path.is_file():
            raise SystemExit(f"Missing {artifact}. Build the release APK and bundle first.")
        descriptors = [serializer_descriptor(item) for item in REQUIRED_SERIALIZERS]
        with ZipFile(path) as archive:
            dex_names = [name for name in archive.namelist() if name.endswith(".dex")]
            if not dex_names:
                raise SystemExit(f"No DEX files found in {artifact}")
            dex_bytes = [archive.read(name) for name in dex_names]
        for serializer, descriptor in zip(REQUIRED_SERIALIZERS, descriptors):
            if not any(descriptor in dex for dex in dex_bytes):
                raise SystemExit(f"Missing serializer {serializer} in {label} {artifact}")
        print(f"Verified {len(REQUIRED_SERIALIZERS)} serializers in {label} {artifact}")


if __name__ == "__main__":
    main()
