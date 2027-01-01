"""CZ Deck screen mirror and key injector. Runs as root for the length of one SSH session.

stdout: "CZF1 width height bpp bgr\n", then [4-byte big-endian length][zlib frame] per changed frame.
stdin:  "K <evdev code> <0|1>" lines.
"""
import argparse
import fcntl
import glob
import os
import struct
import sys
import threading
import time
import zlib


def find_keyboard():
    for path in ("/dev/input/cardputer-zero-internal",):
        if os.path.exists(path):
            return path
    for token in ("cardputer", "tca8418", "keyboard", "kbd", "keypad"):
        for node in sorted(glob.glob("/sys/class/input/event*")):
            try:
                with open(node + "/device/name") as fh:
                    if token in fh.read().lower():
                        return "/dev/input/" + os.path.basename(node)
            except OSError:
                pass
    return None


def find_framebuffer():
    for path in ("/dev/fb_lcd", "/dev/fb0"):
        if os.path.exists(path):
            return path
    sys.exit("No framebuffer device found")


def geometry(fb):
    """Return (width, height, bpp, stride, bgr)."""
    base = "/sys/class/graphics/" + os.path.basename(os.path.realpath(fb))

    def read(name):
        with open(base + "/" + name) as fh:
            return fh.read().strip()

    var = bytearray(160)
    with open(fb, "rb") as fh:
        fcntl.ioctl(fh, 0x4600, var)  # FBIOGET_VSCREENINFO
    width, height = struct.unpack_from("II", var, 0)
    bpp = struct.unpack_from("I", var, 24)[0]
    red, blue = struct.unpack_from("I", var, 32)[0], struct.unpack_from("I", var, 56)[0]
    # RGB565 keeps red high; 32-bit "bgr" here means the first byte in memory is red.
    bgr = blue > red
    return width, height, bpp, int(read("stride")), bgr


def keyboard_loop(path):
    fd = None
    held = set()

    def send(code, value):
        os.write(fd, struct.pack("llHHi", 0, 0, 1, code, value) + struct.pack("llHHi", 0, 0, 0, 0, 0))

    for line in sys.stdin:
        parts = line.split()
        if len(parts) != 3 or parts[0] != "K":
            continue
        code, value = int(parts[1]), int(parts[2])
        if not (0 < code < 256 and value in (0, 1)) or path is None:
            continue
        if fd is None:
            fd = os.open(path, os.O_WRONLY)
        send(code, value)
        held.add(code) if value else held.discard(code)
        time.sleep(0.008)
    for code in held:  # The link can drop in the middle of a long press.
        send(code, 0)
    os._exit(0)  # The phone closed the channel.


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--fb")
    ap.add_argument("--keyboard")
    ap.add_argument("--geometry", help="WxHxBPPxSTRIDE, for testing")
    ap.add_argument("--fps", type=float, default=8)
    args = ap.parse_args()

    fb = args.fb or find_framebuffer()
    if args.geometry:
        width, height, bpp, stride = map(int, args.geometry.split("x"))
        bgr = False
    else:
        width, height, bpp, stride, bgr = geometry(fb)

    out = sys.stdout.buffer
    out.write(("CZF1 %d %d %d %d\n" % (width, height, bpp, bgr)).encode())
    out.flush()
    threading.Thread(target=keyboard_loop, args=(args.keyboard or find_keyboard(),), daemon=True).start()

    row = width * bpp // 8
    fd = os.open(fb, os.O_RDONLY)
    last = None
    while True:
        raw = os.pread(fd, stride * height, 0)
        frame = raw if stride == row else b"".join(raw[y * stride : y * stride + row] for y in range(height))
        if frame != last:
            packed = zlib.compress(frame, 1)
            try:
                out.write(struct.pack(">I", len(packed)) + packed)
                out.flush()
            except BrokenPipeError:
                os._exit(0)
            last = frame
        time.sleep(1 / args.fps)


if __name__ == "__main__":
    try:
        main()
    except BaseException as error:  # The phone only reads stdout, so report failures there.
        print("Screen mirror error: %s" % error, flush=True)
        sys.exit(1)
