#!/usr/bin/env python3
"""ADB-driven Storywire smoke test. Run with --help for safety requirements."""

import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET

PKG = "app.storywire.player"
SCRIPT_DIR = Path(__file__).resolve().parent
SCREENSHOT_ROOT = SCRIPT_DIR / "screenshots" / "foundation"
results = []
ADB = "adb"
SERIAL = ""
RUN_SCREENSHOT_DIR = SCREENSHOT_ROOT


def run(cmd, timeout=40, binary=False):
    completed = subprocess.run(cmd, capture_output=True, text=not binary, timeout=timeout)
    if completed.returncode:
        stderr = completed.stderr.decode(errors="replace") if binary else completed.stderr
        stdout = completed.stdout.decode(errors="replace") if binary else completed.stdout
        detail = (stderr or stdout or "no command output").strip()
        raise RuntimeError(f"Command failed ({completed.returncode}): {' '.join(cmd)}\n{detail}")
    return completed.stdout


def adb(*args, include_serial=True, binary=False):
    command = [ADB]
    if include_serial:
        if not SERIAL:
            raise RuntimeError("ADB device serial has not been configured")
        command += ["-s", SERIAL]
    return run(command + list(args), binary=binary)


def shell(*args):
    return adb("shell", *args)


def parse_connected_devices(output):
    return [line.split()[0] for line in output.splitlines()[1:]
            if len(line.split()) >= 2 and line.split()[1] == "device"]


def dump():
    shell("uiautomator", "dump", "/sdcard/ui.xml")
    return shell("cat", "/sdcard/ui.xml")


def parse_nodes(xml):
    try:
        root = ET.fromstring(xml)
    except ET.ParseError:
        return []
    return [{"text": node.get("text", ""), "desc": node.get("content-desc", ""),
             "bounds": node.get("bounds", "")} for node in root.iter("node")]


def center(bounds):
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
    if not match:
        return None
    x1, y1, x2, y2 = map(int, match.groups())
    return (x1 + x2) // 2, (y1 + y2) // 2


def node_labels(node):
    return tuple(value.strip() for value in (node["text"], node["desc"]) if value.strip())


def find_by_labels(nodes, labels):
    wanted = {label.casefold() for label in labels}
    for node in nodes:
        if any(label.casefold() in wanted for label in node_labels(node)):
            location = center(node["bounds"])
            if location:
                return location
    return None


def visible_labels():
    return [label for node in parse_nodes(dump()) for label in node_labels(node)]


def wait_labels(*labels, timeout=40):
    wanted = {label.casefold() for label in labels}
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if any(label.casefold() in wanted for label in visible_labels()):
            return True
        time.sleep(1)
    return False


def tap_labels(*labels, timeout=40):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        location = find_by_labels(parse_nodes(dump()), labels)
        if location:
            shell("input", "tap", str(location[0]), str(location[1]))
            return True
        time.sleep(1)
    return False


def screenshot(name):
    RUN_SCREENSHOT_DIR.mkdir(parents=True, exist_ok=True)
    path = RUN_SCREENSHOT_DIR / name
    path.write_bytes(adb("exec-out", "screencap", "-p", binary=True))
    return path


def check(name, condition):
    results.append((name, bool(condition)))
    print(("PASS  " if condition else "FAIL  ") + name)
    return condition


def parse_clock_seconds(value):
    if not re.fullmatch(r"(?:\d+:)?\d+:\d{2}", value):
        return None
    fields = [int(field) for field in value.split(":")]
    if fields[-1] >= 60 or (len(fields) == 3 and fields[-2] >= 60):
        return None
    return sum(field * (60 ** power) for power, field in enumerate(reversed(fields)))


def part_label_matches(label, part_number, filename=None):
    """Return whether a redesigned player location label identifies a part."""
    expected_file = filename or f"{part_number:02d}.mp3"
    pattern = rf"\bchapter\s+{part_number}\b.*\b{re.escape(expected_file)}\b"
    return re.search(pattern, label, re.IGNORECASE) is not None


def elapsed_from_nodes(nodes):
    """Extract the positive elapsed clock, ignoring remaining-time clocks."""
    clock_pattern = re.compile(r"(?<![-\d])(?:\d+:)?\d+:\d{2}")
    for node in nodes:
        if re.search(r"elapsed|position", node["desc"], re.IGNORECASE):
            match = clock_pattern.search(node["desc"])
            if match:
                return parse_clock_seconds(match.group())
    # The player lists section time before book time. The mini-player has one clock.
    for label, clock in zip(nodes, nodes[1:]):
        if label["text"] == "Book":
            elapsed = parse_clock_seconds(clock["text"].strip())
            if elapsed is not None:
                return elapsed
    for node in nodes:
        elapsed = parse_clock_seconds(node["text"].strip())
        if elapsed is not None:
            return elapsed
    for node in nodes:
        match = re.fullmatch(r"((?:\d+:)?\d+:\d{2}) listened", node["text"].strip())
        if match:
            return parse_clock_seconds(match.group(1))
    return None


def elapsed_seconds():
    return elapsed_from_nodes(parse_nodes(dump()))


def wait_for_part(part_number, timeout=40):
    deadline = time.monotonic() + timeout
    filename = f"{part_number:02d}.mp3"
    while time.monotonic() < deadline:
        if any(part_label_matches(label, part_number, filename)
               for label in visible_labels()):
            return True
        time.sleep(1)
    return False


def playback_advanced(before, after, minimum_delta_seconds=2):
    return before is not None and after is not None and after - before >= minimum_delta_seconds


def resume_matches_saved_position(saved, restored, tolerance_seconds=5):
    return (saved is not None and restored is not None and saved > 0 and restored > 0
            and abs(restored - saved) <= tolerance_seconds)


def stage_audio():
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        raise RuntimeError("ffmpeg was not found on PATH (or use --skip-generate)")
    temp_root = Path(tempfile.gettempdir()) / "storywire-foundation-e2e"
    fixture = temp_root / "FoundationBook"
    fixture.mkdir(parents=True, exist_ok=True)
    shell("mkdir", "-p", "/sdcard/Download/FoundationBook")
    for index, frequency in ((1, 300), (2, 450), (3, 600)):
        audio_file = fixture / f"0{index}.mp3"
        if not audio_file.exists():
            run([ffmpeg, "-loglevel", "error", "-f", "lavfi", "-i",
                 f"sine=frequency={frequency}:duration=20", "-codec:a", "libmp3lame",
                 "-b:a", "128k", str(audio_file), "-y"])
        adb("push", str(audio_file), "/sdcard/Download/FoundationBook/")


def parse_args(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="exact adb device serial to drive")
    parser.add_argument("--adb", help="adb executable (default: PATH, then Android SDK)")
    parser.add_argument("--skip-generate", action="store_true")
    parser.add_argument("--reset-app-data", action="store_true",
                        help=f"consent to `pm clear {PKG}` before the test")
    parser.add_argument("--screenshot-dir", type=Path,
                        help="new directory for this run (must not already contain PNG files)")
    parser.add_argument("--resume-tolerance-seconds", type=int, default=5)
    return parser.parse_args(argv)


def resolve_adb(explicit=None):
    candidates = [explicit, shutil.which("adb")]
    for env_name in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(env_name):
            candidates.append(str(Path(os.environ[env_name]) / "platform-tools" / "adb"))
    for candidate in candidates:
        if candidate and Path(candidate).is_file() and os.access(candidate, os.X_OK):
            return str(Path(candidate).resolve())
    raise RuntimeError("adb not found; use --adb or add Android SDK platform-tools to PATH")


def main(argv=None):
    global ADB, SERIAL, RUN_SCREENSHOT_DIR
    args = parse_args(argv)
    ADB = resolve_adb(args.adb)
    SERIAL = args.serial
    RUN_SCREENSHOT_DIR = args.screenshot_dir or SCREENSHOT_ROOT / time.strftime("%Y%m%d-%H%M%S")
    if any(RUN_SCREENSHOT_DIR.glob("*.png")):
        raise RuntimeError(f"Screenshot directory already contains PNG files: {RUN_SCREENSHOT_DIR}")
    if not args.reset_app_data:
        raise RuntimeError("Clean-state E2E requires explicit consent: add --reset-app-data")

    devices = parse_connected_devices(adb("devices", "-l", include_serial=False))
    if SERIAL not in devices:
        raise RuntimeError(f"Device {SERIAL!r} is not ready; ready devices: {devices or 'none'}")
    adb("wait-for-device")
    if not args.skip_generate:
        stage_audio()
    shell("pm", "clear", PKG)
    shell("pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    shell("am", "start", "-n", f"{PKG}/.MainActivity")
    time.sleep(4)
    for _ in range(6):
        if wait_labels("Stories connected in sound.", "Your library is empty", "No audiobooks yet", timeout=2):
            break
        tap_labels("Allow", "ALLOW", timeout=1)
    check("Empty library state", wait_labels("Stories connected in sound.", "Your library is empty", "No audiobooks yet", timeout=15))
    screenshot("01_empty_library.png")

    check("Add folder action visible", tap_labels("Add an audiobook folder", "Add audiobook folder", "Add Book Folder", "Import folder"))
    check("SAF picker opened", wait_labels("USE THIS FOLDER", "Use this folder", timeout=20))
    tap_labels("Download", "Downloads")
    check("Downloads listed fixture", wait_labels("FoundationBook", timeout=15))
    tap_labels("FoundationBook")
    check("Fixture contents listed", wait_labels("USE THIS FOLDER", "Use this folder", timeout=15)
          and "01.mp3" in visible_labels())
    tap_labels("USE THIS FOLDER", "Use this folder")
    check("Allow dialog appeared", wait_labels("ALLOW", "Allow", timeout=15))
    tap_labels("ALLOW", "Allow")
    check("Book imported", wait_labels("FoundationBook", timeout=20))
    screenshot("02_library_imported.png")

    tap_labels("FoundationBook")
    check("Details shows whole-book duration", wait_labels("1m", "1:00", timeout=15))
    check("Details lists 3 chapters", wait_labels("03.mp3", timeout=15))
    screenshot("03_details.png")
    tap_labels("Play", "Resume", "Play Book", "Resume Book")
    check("Player shows first part", wait_for_part(1, timeout=15))
    elapsed_before = elapsed_seconds()
    time.sleep(4)
    elapsed_after = elapsed_seconds()
    check("Playback elapsed time increases", playback_advanced(elapsed_before, elapsed_after))
    screenshot("04_player.png")
    # Each generated part is 20 seconds. Pause as soon as part 2 appears so
    # subsequent seeks have a stable origin and cannot race into part 3.
    check("Part transition to 02.mp3", wait_for_part(2, timeout=25))
    shell("input", "keyevent", "KEYCODE_MEDIA_PAUSE")
    time.sleep(1)
    screenshot("05_part_transition.png")

    check("Skip back crosses to part 1", tap_labels("↶ 30", "Skip back 30 seconds"))
    check("Backward seek landed in 01.mp3", wait_for_part(1, timeout=10))
    shell("input", "keyevent", "KEYCODE_MEDIA_PAUSE")
    time.sleep(1)
    check("Skip forward crosses to part 2", tap_labels("30 ↷", "Skip forward 30 seconds"))
    check("Forward seek landed in 02.mp3", wait_for_part(2, timeout=10))
    shell("input", "keyevent", "KEYCODE_MEDIA_PAUSE")
    time.sleep(1)
    saved_position = elapsed_seconds()

    speed_label = next((label for label in visible_labels() if label.endswith("×")), "1×")
    check("Speed control present", tap_labels(speed_label, "Playback speed"))
    check("Speed slider visible", wait_labels("Adjust playback speed", timeout=15))
    check("Fine-tune speed", tap_labels("Increase speed by 0.05×"))
    check("Close speed sheet", tap_labels("Close"))
    check("Speed applied", wait_labels("1.05×", timeout=15))
    screenshot("06_speed.png")
    shell("input", "keyevent", "BACK")
    shell("input", "keyevent", "BACK")
    check("Mini-player visible", wait_labels("Storywire", "Your books", timeout=10)
          and "FoundationBook" in visible_labels() and elapsed_seconds() is not None)
    screenshot("07_miniplayer.png")

    shell("am", "force-stop", PKG)
    shell("am", "start", "-n", f"{PKG}/.MainActivity")
    time.sleep(6)
    check("Resume section after restart", wait_labels("Continue Listening", "Keep listening", timeout=20))
    restored_position = elapsed_seconds()
    print(f"Whole-book seconds saved={saved_position}, restored={restored_position}")
    check(f"Resume restored within {args.resume_tolerance_seconds}s of saved position",
          resume_matches_saved_position(saved_position, restored_position,
                                         args.resume_tolerance_seconds))
    screenshot("08_resume.png")

    failed = [name for name, ok in results if not ok]
    print(f"\nRESULT: {len(results) - len(failed)}/{len(results)} checks passed")
    if failed:
        print("FAILED:\n  - " + "\n  - ".join(failed))
    print(f"Screenshots: {RUN_SCREENSHOT_DIR}")
    return 1 if failed else 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (RuntimeError, subprocess.TimeoutExpired) as error:
        print(f"ERROR: {error}", file=sys.stderr)
        sys.exit(2)
