"""The key injector must never leave a key held down, e.g. when the link drops mid-hold."""
import io
import importlib.util
import os
import struct
import tempfile
import unittest
from pathlib import Path
from unittest import mock

spec = importlib.util.spec_from_file_location("screen", Path(__file__).parents[1] / "app/src/main/assets/screen.py")
screen = importlib.util.module_from_spec(spec)
spec.loader.exec_module(screen)

EVENT = struct.calcsize("llHHi")


def keys_written(commands):
    with tempfile.NamedTemporaryFile() as device:
        with mock.patch("sys.stdin", io.StringIO(commands)), mock.patch.object(os, "_exit"):
            screen.keyboard_loop(device.name)
        data = device.read()
    events = [struct.unpack("llHHi", data[i:i + EVENT]) for i in range(0, len(data), EVENT)]
    return [(code, value) for _, _, kind, code, value in events if kind == 1]


class HeldKeyTest(unittest.TestCase):
    def test_a_key_still_down_when_the_phone_disconnects_is_released(self):
        self.assertEqual(keys_written("K 1 1\n"), [(1, 1), (1, 0)])

    def test_a_released_key_is_not_released_twice(self):
        self.assertEqual(keys_written("K 1 1\nK 1 0\n"), [(1, 1), (1, 0)])


if __name__ == "__main__":
    unittest.main()
