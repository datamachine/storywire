import unittest

from run_e2e import (
    elapsed_from_nodes,
    parse_clock_seconds,
    parse_connected_devices,
    part_label_matches,
    playback_advanced,
    resume_matches_saved_position,
)


class ClockParsingTests(unittest.TestCase):
    def test_parses_minute_and_hour_clock_values(self):
        self.assertEqual(65, parse_clock_seconds("1:05"))
        self.assertEqual(3723, parse_clock_seconds("1:02:03"))

    def test_rejects_invalid_clock_values(self):
        for value in ("", "playing", "1:60", "1:2", "-1:00"):
            with self.subTest(value=value):
                self.assertIsNone(parse_clock_seconds(value))


class PlaybackComparisonTests(unittest.TestCase):
    def test_requires_elapsed_time_to_increase_by_minimum_delta(self):
        self.assertTrue(playback_advanced(4, 7, minimum_delta_seconds=2))
        self.assertFalse(playback_advanced(4, 4, minimum_delta_seconds=2))
        self.assertFalse(playback_advanced(4, 5, minimum_delta_seconds=2))
        self.assertFalse(playback_advanced(None, 7, minimum_delta_seconds=2))

    def test_resume_allows_small_checkpoint_rounding_difference(self):
        self.assertTrue(resume_matches_saved_position(42, 39, tolerance_seconds=3))
        self.assertTrue(resume_matches_saved_position(42, 45, tolerance_seconds=3))
        self.assertFalse(resume_matches_saved_position(42, 0, tolerance_seconds=3))
        self.assertFalse(resume_matches_saved_position(42, 35, tolerance_seconds=3))
        self.assertFalse(resume_matches_saved_position(None, 42, tolerance_seconds=3))

    def test_extracts_elapsed_from_player_and_miniplayer_labels(self):
        nodes = [
            {"text": "Chapter 2 · 02.mp3", "desc": "", "bounds": ""},
            {"text": "0:07", "desc": "", "bounds": ""},
            {"text": "-0:53", "desc": "", "bounds": ""},
        ]
        self.assertEqual(7, elapsed_from_nodes(nodes))

    def test_player_uses_book_elapsed_instead_of_chapter_elapsed(self):
        labels = ["Chapter", "0:04", "0:04 left", "Book", "0:12", "0:13 left"]
        self.assertEqual(12, elapsed_from_nodes([{"text": text, "desc": ""} for text in labels]))

    def test_resume_ignores_smaller_remaining_part_and_timer_clocks(self):
        labels = ["Part 0:06 left", "0:20 left at 1.5×", "Timer 0:04", "Moved to 0:02"]
        nodes = [{"text": text, "desc": ""} for text in labels]
        self.assertIsNone(elapsed_from_nodes(nodes))
        self.assertEqual(30, elapsed_from_nodes(nodes + [{"text": "0:30", "desc": ""}]))
        self.assertEqual(30, elapsed_from_nodes([{"text": "0:30 listened", "desc": ""}]))

    def test_part_label_requires_part_number_and_file_name(self):
        self.assertTrue(part_label_matches("Chapter 2 · 02.mp3", 2))
        self.assertTrue(part_label_matches("Chapter 2 · 02.mp3", 2, "02.mp3"))
        self.assertFalse(part_label_matches("02.mp3", 2))
        self.assertFalse(part_label_matches("Chapter 3 · 03.mp3", 2))


class DeviceParsingTests(unittest.TestCase):
    def test_only_returns_ready_device_serials(self):
        output = """List of devices attached
emulator-5554\tdevice product:sdk_gphone model:sdk_gphone
R3CN30\tunauthorized usb:1-1
emulator-5556\toffline

"""
        self.assertEqual(["emulator-5554"], parse_connected_devices(output))


if __name__ == "__main__":
    unittest.main()
