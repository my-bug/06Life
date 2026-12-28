#!/usr/bin/env python3
"""Offline/parser and loopback-only tests. No Android device operations."""
from pathlib import Path
import json
import socket
import struct
import subprocess
import sys
import threading
import time
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'src/desktop'))
import media
import sender

UNIT = b''.join(b'\x00\x00\x00\x01' + bytes([kind]) + b'\x80' for kind in (9, 7, 8, 5))
FIXTURES = {size: [UNIT] * 40 for size in media.SIZES}


class ParserTest(unittest.TestCase):
    def test_known_wire_encoding(self):
        self.assertEqual(sender.proto(f1=1, f2=128, f3='A'), b'\x08\x01\x10\x80\x01\x1a\x01A')
        self.assertEqual(sender.parse(b'\x08\x01\x10\x80\x01\x1a\x01A'), {1: 1, 2: 128, 3: b'A'})

    def test_invalid_protobuf(self):
        for data in (b'\x00', b'\x08\x80', b'\x08' + b'\xff' * 10,
                     b'\x12\x04ab', b'\x0b', b'\x09abc', b'\x0dabc', b'\x08\x00' * 4097):
            with self.subTest(data=data[:12]):
                with self.assertRaises(ValueError):
                    sender.parse(data)

    def test_partial_network_reads(self):
        left, right = socket.socketpair()
        try:
            left.settimeout(.01)
            def write():
                for part in (b'\x00', b'\x02\x00', b'\x00\x00\x01', b'\x80\x09ab'):
                    right.sendall(part)
                    time.sleep(.015)
            thread = threading.Thread(target=write)
            thread.start()
            self.assertEqual(sender.read_command(left, threading.Event()), (0x18009, b'ab'))
            thread.join()
        finally:
            left.close()
            right.close()

    def test_oversized_command_not_sent(self):
        with self.assertRaises(ValueError):
            sender.command(None, 1, bytes(65536))

    def test_access_units_require_decodable_headers(self):
        self.assertEqual(media.access_units(UNIT * 2), [UNIT, UNIT])
        for data in (b'', b'not avc', UNIT.replace(b'\x08\x80', b'\x01\x80')):
            with self.assertRaises(ValueError):
                media.access_units(data)

    def test_tile_edges_and_all_resolutions(self):
        for width, height in media.SIZES:
            for index, (left, top, right, bottom) in enumerate(media.tile_bounds(width, height), 1):
                self.assertEqual(media.hit_tile(width, height, left, top), index)
                self.assertEqual(media.hit_tile(width, height, right - 1, bottom - 1), index)
                self.assertEqual(media.hit_tile(width, height, right, bottom), 0)
            self.assertEqual(media.hit_tile(width, height, 0, 0), 0)

    def test_feedback_changes_actual_pixels(self):
        plain = media.picture(1280, 720, 0, 0)
        self.assertEqual(len(plain), 640 * 360 * 3)
        self.assertNotEqual(plain, media.picture(1280, 720, 1, 0))
        self.assertNotEqual(plain, media.picture(1280, 720, 0, 1))

    def test_audio_format_level_and_fade(self):
        data = media.pcm(440, 30)
        samples = struct.unpack('<1920h', data)
        self.assertEqual(samples[::2], samples[1::2])
        self.assertLessEqual(max(abs(x) for x in samples), 2000)
        self.assertGreater(max(samples), 1900)
        self.assertEqual(media.pcm(440, 0)[:4], b'\0' * 4)


class NetworkTest(unittest.TestCase):
    def setUp(self):
        self.events = []
        self.server = sender.Server('127.0.0.1', '127.0.0.1', FIXTURES,
            lambda name, **values: self.events.append(dict(event=name, **values)), duration=8, ports=(0,) * 6)
        self.thread = threading.Thread(target=self.server.run)
        self.thread.start()
        self.assertTrue(self.server.ready.wait(2))
        self.sockets = []

    def tearDown(self):
        self.server.stop.set()
        for sock in self.sockets:
            sock.close()
        self.thread.join(4)
        self.assertFalse(self.thread.is_alive())
        self.assertTrue(all(event.get('workers_stopped', True) for event in self.events))

    def connect(self):
        result = [socket.create_connection(('127.0.0.1', port), timeout=2) for port in self.server.ports]
        self.sockets.extend(result)
        return result

    def receive(self, sock):
        # read_exact retries socket timeouts for live sessions; this deadline keeps tests bounded.
        done = threading.Event()
        timer = threading.Timer(2, done.set)
        timer.start()
        sock.settimeout(.1)
        try:
            return sender.read_command(sock, done)
        finally:
            timer.cancel()

    def initialize(self, socks, size=(1920, 720), requested_fps=30, response_fps=30):
        sender.command(socks[0], 0x18001, sender.proto(f1=1, f2=0))
        replies = [self.receive(socks[0]) for _ in range(4)]
        self.assertEqual([kind for kind, _ in replies], [0x10002, 0x10004, 0x1004b, 0x10051])
        self.assertIn(b'synthetic', sender.parse(replies[1][1])[14])
        sender.command(socks[0], 0x18007, sender.proto(f1=size[0], f2=size[1], f3=requested_fps))
        kind, data = self.receive(socks[0])
        self.assertEqual(kind, 0x10008)
        self.assertEqual(sender.parse(data), {1: size[0], 2: size[1], 3: response_fps})
        socks[1].settimeout(.1)
        with self.assertRaises(socket.timeout):
            socks[1].recv(1)
        sender.command(socks[0], 0x18009)

    def wait_event(self, name, count=1):
        end = time.monotonic() + 2
        while time.monotonic() < end:
            matches = [event for event in self.events if event['event'] == name]
            if len(matches) >= count:
                return matches[-1]
            time.sleep(.01)
        self.fail(f'Missing event {name}: {self.events}')

    def test_all_profiles_video_touch_and_reconnect(self):
        for count, size in enumerate(media.SIZES, 1):
            socks = self.connect()
            self.initialize(socks, size)
            stop = threading.Event()
            length, stamp, kind = struct.unpack('>III', sender.read_exact(socks[1], 12, stop))
            self.assertEqual((kind, stamp, length), (0x20001, 1, len(UNIT)))
            self.assertEqual(sender.read_exact(socks[1], length, stop), UNIT)
            x, y = size[0] // 4, size[1] // 3
            sender.command(socks[5], 0x68001, sender.proto(f1=0, f2=x, f3=y))
            sender.command(socks[5], 0x68001, sender.proto(f1=1, f2=x, f3=y))
            self.assertEqual(self.wait_event('touch_up', count)['tile'], 1)
            for sock in socks:
                sock.close()
            result = self.wait_event('session_end', count)
            self.assertEqual(result['touch_counts'], [1, 1, 0, 0])
            self.assertGreater(result['frames'], 0)

    def test_explicit_60fps_fixture_and_pointer(self):
        self.server.fps = 60
        self.server.fixtures = {(1920, 720): [UNIT + bytes([i]) for i in range(60)] * 5}
        socks = self.connect()
        self.initialize(socks, requested_fps=60, response_fps=60)
        stop = threading.Event()
        timer = threading.Timer(2, stop.set)
        timer.start()
        try:
            for index, stamp in enumerate((1, 18, 34, 51)):
                size, actual_stamp, opcode = struct.unpack('>III', sender.read_exact(socks[1], 12, stop))
                self.assertEqual((actual_stamp, opcode), (stamp, 0x20001))
                self.assertEqual(sender.read_exact(socks[1], size, stop), UNIT + bytes([index]))
        finally:
            timer.cancel()
        sender.command(socks[0], 0x1800b)
        self.wait_event('video_reset')
        sender.command(socks[5], 0x68001, sender.proto(f1=0, f2=500, f3=400))
        sender.command(socks[5], 0x68001, sender.proto(f1=261, f2=500, f3=400, f4=700, f5=430))
        self.assertEqual(self.wait_event('pointer')['action'], 261)
        sender.command(socks[5], 0x68001, sender.proto(f1=2, f2=500, f3=400, f4=751, f5=445))
        move = self.wait_event('pointer', 2)
        self.assertEqual((move['action'], move['x'], move['y'], move['pointer_x'], move['pointer_y']),
                         (2, 500, 400, 751, 445))
        sender.command(socks[5], 0x68001, sender.proto(f1=262, f2=500, f3=400, f4=751, f5=445))
        self.assertEqual(self.wait_event('pointer', 3)['action'], 262)
        sender.command(socks[5], 0x68001, sender.proto(f1=1, f2=500, f3=400))
        self.wait_event('touch_up')

    def test_rejects_split_move_during_pinch(self):
        socks = self.connect()
        self.initialize(socks)
        # Video receipt confirms the separate control socket processed VIDEO_ENCODER_START.
        socks[1].settimeout(2)
        self.assertEqual(len(socks[1].recv(1)), 1)
        sender.command(socks[5], 0x68001, sender.proto(f1=0, f2=200, f3=220))
        sender.command(socks[5], 0x68001, sender.proto(f1=261, f2=200, f3=220, f4=400, f5=220))
        self.wait_event('pointer')
        # This is the old wire shape: secondary coordinates would overwrite the first contact.
        sender.command(socks[5], 0x68001, sender.proto(f1=2, f2=420, f3=220))
        self.assertIn('Two-finger event lacks independent coordinates', self.wait_event('session_end')['reason'])

    def test_60fps_request_downgrades_to_fixture_rate(self):
        socks = self.connect()
        self.initialize(socks, requested_fps=60)
        self.assertEqual(self.wait_event('video_negotiated')['fps'], 30)
        stop = threading.Event()
        length, stamp, kind = struct.unpack('>III', sender.read_exact(socks[1], 12, stop))
        self.assertEqual((kind, stamp, length), (0x20001, 1, len(UNIT)))
        self.assertEqual(sender.read_exact(socks[1], length, stop), UNIT)

    def test_modern_32_handshake_heartbeat_and_rate(self):
        socks = self.connect()
        sender.command(socks[0], 0x18001, sender.proto(f1=3, f2=2))
        self.assertEqual([self.receive(socks[0])[0] for _ in range(3)], [0x10002, 0x10004, 0x10051])
        self.assertEqual(self.wait_event('protocol')['version'], '3.2')
        sender.command(socks[0], 0x18052, sender.proto(f1=0))
        self.assertEqual(self.receive(socks[0])[0], 0x1004b)
        sender.media(socks[1], 0x20002, 0)
        self.wait_event('receiver_heartbeat')
        sender.command(socks[0], 0x18007, sender.proto(f1=1920, f2=720, f3=60))
        self.assertEqual(self.receive(socks[0])[0], 0x10008)
        sender.command(socks[0], 0x18009)
        # Frame receipt is a synchronization marker for VIDEO_ENCODER_START.
        self.assertTrue(socks[1].recv(1))
        sender.command(socks[0], 0x1800c, sender.proto(f1=60))
        kind, data = self.receive(socks[0])
        self.assertEqual((kind, sender.parse(data)), (0x1000d, {1: 30}))
        sender.command(socks[0], 0x18043, sender.proto(f1=1, f2=sender.proto(f1=2)))
        kind, data = self.receive(socks[0])
        self.assertEqual(kind, 0x10044)
        self.assertEqual(sender.parse(sender.parse(data)[2]), {1: 2, 2: 1})
        sender.command(socks[0], 0x18045, sender.proto(f1=1, f2=sender.proto(f1=2)))
        self.assertTrue(self.wait_event('music_subscription')['enabled'])
        sender.command(socks[0], 0x18046, sender.proto(f1=1, f2=sender.proto(f1=2)))
        self.assertFalse(self.wait_event('music_subscription', 2)['enabled'])
        # First media header had one byte consumed as the initialization marker.
        stop = threading.Event()
        length, stamp, kind = struct.unpack('>III', b'\x00' + sender.read_exact(socks[1], 11, stop))
        sender.read_exact(socks[1], length, stop)
        sender.command(socks[0], 0x1800a)
        self.wait_event('video_paused')
        for _ in range(30):
            length, stamp, kind = struct.unpack('>III', sender.read_exact(socks[1], 12, stop))
            sender.read_exact(socks[1], length, stop)
            if kind == 0x20002:
                break
        self.assertEqual(kind, 0x20002)
        self.assertEqual(length, 0)
        sender.command(socks[0], 0x18009)
        sender.command(socks[0], 0x1800b)
        self.wait_event('video_resumed')
        for _ in range(10):
            length, stamp, kind = struct.unpack('>III', sender.read_exact(socks[1], 12, stop))
            sender.read_exact(socks[1], length, stop)
            if kind == 0x20001:
                break
        self.assertEqual(kind, 0x20001)

    def test_rejects_unsupported_protocol(self):
        socks = self.connect()
        sender.command(socks[0], 0x18001, sender.proto(f1=2, f2=0))
        kind, data = self.receive(socks[0])
        self.assertEqual((kind, sender.parse(data)), (0x10002, {1: 0}))
        self.assertEqual(self.wait_event('session_end')['frames'], 0)

    def test_rejects_unsupported_resolution(self):
        socks = self.connect()
        sender.command(socks[0], 0x18001, sender.proto(f1=1, f2=0))
        for _ in range(4):
            self.receive(socks[0])
        sender.command(socks[0], 0x18007, sender.proto(f1=8192, f2=8192, f3=30))
        self.assertEqual(self.wait_event('session_end')['frames'], 0)

    def test_rejects_out_of_bounds_touch(self):
        socks = self.connect()
        self.initialize(socks)
        # Touch has its own socket. Wait for VIDEO_ENCODER_START to reach the sender.
        socks[1].settimeout(2)
        self.assertEqual(len(socks[1].recv(1)), 1)
        sender.command(socks[5], 0x68001, sender.proto(f1=1, f2=1920, f3=720))
        self.assertEqual(self.wait_event('session_end')['reason'], 'Touch outside negotiated picture')

    def test_partial_connection_stops_cleanly(self):
        self.sockets.append(socket.create_connection(('127.0.0.1', self.server.ports[0]), timeout=1))
        self.server.stop.set()
        self.thread.join(2)
        self.assertFalse(self.thread.is_alive())


if __name__ == '__main__':
    check_media = '--media' in sys.argv
    if check_media:
        sys.argv.remove('--media')
        assets = media.prepare(ROOT, '/opt/homebrew/bin/ffmpeg')
        for size, units in assets.items():
            # Decode every selectable IDR independently, not just a valid-looking byte header.
            for unit in units:
                completed = subprocess.run(['/opt/homebrew/bin/ffmpeg', '-v', 'error', '-f', 'h264', '-i', 'pipe:0',
                    '-frames:v', '1', '-f', 'rawvideo', '-pix_fmt', 'rgb24', 'pipe:1'],
                    input=unit, capture_output=True, check=True, timeout=10)
                if completed.stderr or len(completed.stdout) != size[0] * size[1] * 3:
                    raise AssertionError(f'Cannot independently decode fixture {size}')
        print(f'Media: all {sum(map(len, assets.values()))} AVC pictures independently decoded at {len(assets)} negotiated sizes.', flush=True)
    suite = unittest.defaultTestLoader.loadTestsFromModule(sys.modules[__name__])
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    out = ROOT / 'build/tests/desktop-result.json'
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps({'tests': result.testsRun, 'failures': len(result.failures), 'errors': len(result.errors),
        'media_decode_checked': check_media, 'scope': 'Desktop fixture; parser and loopback only, no Android devices'}, indent=2) + '\n')
    raise SystemExit(0 if result.wasSuccessful() else 1)
