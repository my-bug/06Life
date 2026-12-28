"""SPDX-License-Identifier: Apache-2.0
Synthetic CarLife 1.0/3.2 source for receiver development, not a phone implementation.
"""
import argparse
import ipaddress
import json
from pathlib import Path
import signal
import socket
import struct
import subprocess
import threading
import time

from media import hit_tile, pcm, prepare, ticks_for

PORTS = (7240, 8240, 9240, 9241, 9242, 9340)


def varint(value):
    if not 0 <= value < 1 << 64:
        raise ValueError('Unsigned 64-bit value required')
    out = bytearray()
    while value > 127:
        out.append((value & 127) | 128)
        value >>= 7
    out.append(value)
    return bytes(out)


def proto(**fields):
    out = bytearray()
    for key, value in fields.items():
        field = int(key.removeprefix('f'))
        if not 1 <= field <= 0x1fffffff:
            raise ValueError('Invalid field number')
        if isinstance(value, int):
            out.extend(varint(field << 3) + varint(value))
        else:
            data = value.encode() if isinstance(value, str) else bytes(value)
            out.extend(varint((field << 3) | 2) + varint(len(data)) + data)
    return bytes(out)


def parse(data):
    position, fields = 0, {}

    def number():
        nonlocal position
        value = 0
        for index in range(10):
            if position == len(data):
                raise ValueError('Truncated varint')
            byte = data[position]
            position += 1
            if index == 9 and byte & 254:
                raise ValueError('Varint overflow')
            value |= (byte & 127) << (index * 7)
            if byte < 128:
                return value
        raise ValueError('Invalid varint')

    count = 0
    while position < len(data):
        count += 1
        tag = number()
        field, kind = tag >> 3, tag & 7
        if count > 4096 or not 1 <= field <= 0x1fffffff:
            raise ValueError('Invalid protobuf fields')
        if kind == 0:
            value = number()
        elif kind in (1, 2, 5):
            size = number() if kind == 2 else (8 if kind == 1 else 4)
            if size > len(data) - position:
                raise ValueError('Truncated protobuf')
            value = data[position:position + size]
            position += size
        else:
            raise ValueError('Unsupported protobuf wire type')
        fields.setdefault(field, value)
    return fields


def read_exact(sock, length, stop):
    result = bytearray()
    while len(result) < length and not stop.is_set():
        try:
            part = sock.recv(length - len(result))
        except socket.timeout:
            continue
        if not part:
            raise EOFError('receiver closed connection')
        result.extend(part)
    if len(result) != length:
        raise EOFError('stopped')
    return bytes(result)


def command(sock, kind, data=b''):
    if len(data) > 65535:
        raise ValueError('Command too large')
    sock.sendall(struct.pack('>HHI', len(data), 0, kind) + data)


def read_command(sock, stop):
    length, _, kind = struct.unpack('>HHI', read_exact(sock, 8, stop))
    return kind, read_exact(sock, length, stop)


def media(sock, kind, stamp, data=b''):
    if len(data) > 4 * 1024 * 1024:
        raise ValueError('Media too large')
    sock.sendall(struct.pack('>III', len(data), stamp & 0xffffffff, kind) + data)


class Log:
    def __init__(self, path):
        path.parent.mkdir(parents=True, exist_ok=True)
        self.file = path.open('w', encoding='utf-8')
        self.lock = threading.Lock()

    def __call__(self, event, **values):
        row = dict(time=time.strftime('%Y-%m-%dT%H:%M:%S%z'), event=event, **values)
        line = json.dumps(row, ensure_ascii=False)
        with self.lock:
            self.file.write(line + '\n')
            self.file.flush()
            print(line, flush=True)

    def close(self):
        self.file.close()


class Session:
    def __init__(self, sockets, fixtures, emit, stop, deadline, audio=False, drop_after=0, fps=30):
        self.sockets, self.fixtures, self.emit = sockets, fixtures, emit
        self.server_stop, self.deadline = stop, deadline
        self.audio, self.drop_after = audio, drop_after
        self.stop, self.ready = threading.Event(), threading.Event()
        self.video_paused = threading.Event()
        self.lock = threading.Lock()
        self.reason, self.width, self.height, self.fps = 'finished', 0, 0, fps
        self.protocol = False
        self.version = None
        self.authenticated = False
        self.selected = self.frames = self.video_bytes = 0
        self.audio_bytes = [0, 0, 0]
        self.touches = [0, 0, 0, 0]
        self.hits = [0, 0, 0, 0]
        self.last_touch = None
        self.pointer_events = 0
        self.dual_touch = False
        self.launches = []
        self.threads = []

    def close(self, reason):
        with self.lock:
            if self.stop.is_set():
                return
            self.reason = reason
            self.stop.set()
        for sock in self.sockets:
            try:
                sock.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            sock.close()

    def worker(self, fn):
        def guarded():
            try:
                fn()
            except (OSError, EOFError, ValueError, KeyError) as error:
                if not self.stop.is_set():
                    self.close(str(error))
        thread = threading.Thread(target=guarded, name=fn.__name__, daemon=True)
        self.threads.append(thread)
        thread.start()

    def commands(self):
        sock = self.sockets[0]
        while not self.stop.is_set():
            kind, data = read_command(sock, self.stop)
            fields = parse(data)
            if kind == 0x18001:
                version = fields.get(1), fields.get(2)
                if version not in ((1, 0), (3, 2)):
                    command(sock, 0x10002, proto(f1=0))
                    raise ValueError('Unsupported protocol')
                if self.protocol:
                    raise ValueError('Duplicate protocol hello')
                self.protocol = True
                self.version = version
                command(sock, 0x10002, proto(f1=1))
                command(sock, 0x10004, proto(f1='Desktop test', f14='06Life synthetic source',
                                           f19='fixture 1', f20='not a phone'))
                # Synthetic response tests only receiver behaviour, never real certification.
                if self.version == (1, 0):
                    self.authenticated = True
                    command(sock, 0x1004b, proto(f1=1))
                command(sock, 0x10051)
                self.emit('protocol', version='.'.join(map(str, version)), authentication='synthetic_accept_only')
            elif kind == 0x18052 and self.version == (3, 2) and not self.authenticated:
                self.authenticated = True
                command(sock, 0x1004b, proto(f1=1))
            elif kind == 0x18007:
                size = fields.get(1), fields.get(2)
                if not self.protocol or not self.authenticated or self.width or size not in self.fixtures or fields.get(3) not in (30, 60):
                    raise ValueError('Unsupported or repeated video request')
                self.width, self.height = size
                command(sock, 0x10008, proto(f1=self.width, f2=self.height, f3=self.fps))
                self.emit('video_negotiated', width=self.width, height=self.height, fps=self.fps)
            elif kind == 0x18009:
                if not self.width:
                    raise ValueError('Video start before initialization')
                self.ready.set()
                if self.video_paused.is_set():
                    self.video_paused.clear()
                    self.emit('video_resumed')
            elif kind == 0x1800a:
                if self.ready.is_set():
                    self.video_paused.set()
                    self.emit('video_paused')
            elif kind == 0x18043:
                module = parse(fields.get(2, b'')).get(1)
                if module == 2:
                    command(sock, 0x10044, proto(f1=1, f2=proto(f1=2, f2=1)))
            elif kind in (0x18045, 0x18046):
                self.emit('music_subscription', enabled=kind == 0x18045)
            elif kind == 0x1800e:
                self.emit('media_pause_request')
            elif kind == 0x1800c:
                if self.version == (3, 2) and self.ready.is_set():
                    command(sock, 0x1000d, proto(f1=self.fps))
                    self.emit('rate_reply', requested=fields.get(1), actual=self.fps)
            elif kind == 0x1800b:
                # Every test frame is independently decodable.
                self.emit('video_reset')
            elif kind in (0x1801d, 0x1801e, 0x1801f, 0x18020):
                self.launches.append(kind - 0x1801d)
                self.emit('toolbar', mode=kind - 0x1801d)
            # HU info/statistics can contain device IDs: deliberately never log their body.

    def touch(self):
        while not self.stop.is_set():
            kind, data = read_command(self.sockets[5], self.stop)
            if kind != 0x68001:
                continue
            p = parse(data)
            action, x, y = p.get(1), p.get(2), p.get(3)
            if not self.ready.is_set() or action not in (0, 1, 2, 3, 6, 261, 262) or not isinstance(x, int) or not isinstance(y, int):
                raise ValueError('Invalid touch event')
            if not (0 <= x < self.width and 0 <= y < self.height):
                raise ValueError('Touch outside negotiated picture')
            px, py = p.get(4), p.get(5)
            is_pair = action in (6, 261, 262) or (self.dual_touch and action == 2)
            if is_pair:
                if not isinstance(px, int) or not isinstance(py, int) or not (0 <= px < self.width and 0 <= py < self.height):
                    raise ValueError('Two-finger event lacks independent coordinates')
                if action == 261:
                    if self.dual_touch:
                        raise ValueError('Second contact already pressed')
                    self.dual_touch = True
                elif action in (6, 262):
                    if not self.dual_touch:
                        raise ValueError('Second contact not pressed')
                    self.dual_touch = False
                self.pointer_events += 1
                self.emit('pointer', action=action, x=x, y=y, pointer_x=px, pointer_y=py)
                continue
            if self.dual_touch:
                raise ValueError('Two-finger gesture did not release its second contact')
            self.touches[action] += 1
            self.last_touch = [action, x, y]
            selection = hit_tile(self.width, self.height, x, y)
            if action != 3 and selection:
                self.selected = selection
            if action == 1:
                if selection:
                    self.hits[selection - 1] += 1
                self.emit('touch_up', x=x, y=y, tile=selection)

    def video(self):
        while not self.stop.is_set() and not self.ready.wait(.1):
            pass
        if self.stop.is_set():
            return
        start = time.monotonic()
        index = 0
        units = self.fixtures[self.width, self.height]
        ticks = ticks_for(self.fps)
        while not self.stop.is_set():
            if self.video_paused.is_set():
                media(self.sockets[1], 0x20002, 0, b'')
                self.stop.wait(.1)
                start = time.monotonic() - index / self.fps
                continue
            tick = index % ticks
            data = units[self.selected * ticks + tick]
            media(self.sockets[1], 0x20001, 1 + round(index * 1000 / self.fps), data)
            self.frames += 1
            self.video_bytes += len(data)
            index += 1
            self.stop.wait(max(0, start + index / self.fps - time.monotonic()))

    def heartbeat(self):
        count = 0
        while not self.stop.is_set():
            length, _, kind = struct.unpack('>III', read_exact(self.sockets[1], 12, self.stop))
            if length or kind != 0x20002:
                raise ValueError('Invalid receiver video heartbeat')
            count += 1
            if count == 1:
                self.emit('receiver_heartbeat')

    def sound(self):
        while not self.stop.is_set() and not self.ready.wait(.1):
            pass
        formats = ((0x30001, 0x30006, 0x30002), (0x40001, 0x40003, 0x40002),
                   (0x50002, 0x50003, 0x50004))
        tones = [[pcm(frequency, index) for index in range(100)] for frequency in (440, 660, 880)]
        while not self.stop.is_set():
            for channel, (init, data_type, end) in enumerate(formats):
                if self.stop.is_set():
                    return
                sock = self.sockets[channel + 2]
                media(sock, init, 0, proto(f1=48000, f2=2, f3=16))
                self.emit('tone', channel=('music', 'navigation', 'voice')[channel], frequency=(440, 660, 880)[channel])
                started = time.monotonic()
                for index, data in enumerate(tones[channel]):
                    if self.stop.is_set():
                        return
                    media(sock, data_type, 1 + index * 20, data)
                    self.audio_bytes[channel] += len(data)
                    self.stop.wait(max(0, started + (index + 1) * .02 - time.monotonic()))
                media(sock, end, 2001)
                if self.stop.wait(1):
                    return

    def run(self):
        started = time.monotonic()
        self.worker(self.commands)
        self.worker(self.touch)
        self.worker(self.video)
        self.worker(self.heartbeat)
        if self.audio:
            self.worker(self.sound)
        ready_at = None
        report_at = started + 5
        while not self.stop.wait(.1):
            now = time.monotonic()
            if self.server_stop.is_set() or now >= self.deadline:
                self.close('server stopped')
            elif not self.ready.is_set() and now - started > 12:
                self.close('handshake timeout')
            if self.ready.is_set() and ready_at is None:
                ready_at = now
            if ready_at and self.drop_after and now - ready_at >= self.drop_after:
                self.close('intentional network interruption')
            if now >= report_at:
                self.emit('progress', frames=self.frames, touch_counts=self.touches[:],
                          selected=self.selected, audio_bytes=self.audio_bytes[:])
                report_at = now + 5
        for thread in self.threads:
            thread.join(3)
        self.emit('session_end', reason=self.reason, frames=self.frames, video_bytes=self.video_bytes,
                  audio_bytes=self.audio_bytes[:], touch_counts=self.touches[:], tile_hits=self.hits[:],
                  last_touch=self.last_touch, toolbar=self.launches[:],
                  workers_stopped=all(not thread.is_alive() for thread in self.threads))


class Server:
    def __init__(self, bind, peer, fixtures, emit, duration=900, audio=False, drop_after=0, ports=PORTS, fps=30):
        self.bind, self.peer, self.fixtures, self.emit = bind, peer, fixtures, emit
        self.duration, self.audio, self.drop_after = duration, audio, drop_after
        self.fps = fps
        self.ports, self.listeners, self.stop = ports, [], threading.Event()
        self.ready = threading.Event()

    def run(self):
        pending = []
        deadline = time.monotonic() + self.duration
        sessions = 0
        try:
            for port in self.ports:
                listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
                self.listeners.append(listener)
                listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                listener.bind((self.bind, port))
                listener.listen(4)
                listener.settimeout(.25)
            self.ports = tuple(sock.getsockname()[1] for sock in self.listeners)
            self.ready.set()
            self.emit('listening', address=self.bind, allowed_peer=self.peer, ports=self.ports,
                      duration=self.duration, audio=self.audio)
            while not self.stop.is_set() and time.monotonic() < deadline:
                pending = []
                accept_deadline = deadline
                for listener in self.listeners:
                    while not self.stop.is_set() and time.monotonic() < accept_deadline:
                        try:
                            sock, (address, _) = listener.accept()
                        except socket.timeout:
                            continue
                        if address != self.peer:
                            sock.close()
                            continue
                        sock.settimeout(.5)
                        sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                        pending.append(sock)
                        if len(pending) == 1:
                            accept_deadline = min(deadline, time.monotonic() + 8)
                        break
                    else:
                        break
                if len(pending) == 6:
                    sessions += 1
                    self.emit('session_start', session=sessions)
                    Session(pending, self.fixtures, self.emit, self.stop, deadline, self.audio,
                            self.drop_after if sessions == 1 else 0, self.fps).run()
                elif pending:
                    self.emit('incomplete_channels', connected=len(pending))
                for sock in pending:
                    sock.close()
                pending = []
        finally:
            for sock in pending + self.listeners:
                sock.close()
            self.stop.set()
            self.emit('server_end', sessions=sessions)


def main(root):
    parser = argparse.ArgumentParser(description='06Life 单手机测试：电脑模拟来源端，测试接收画面、触摸和音频。')
    parser.add_argument('--bind', default='127.0.0.1')
    parser.add_argument('--peer', help='只接受这一台接收设备的 IPv4 地址')
    parser.add_argument('--duration', type=int, default=900, help='最多运行秒数，默认 15 分钟')
    parser.add_argument('--drop-after', type=int, default=0, help='首个会话启动画面后，指定秒数主动中断一次')
    parser.add_argument('--audio', action='store_true', help='循环发送三个通道的低音量测试音')
    parser.add_argument('--interactive', action='store_true', help='交互填写网络地址')
    parser.add_argument('--fps', type=int, choices=(30, 60), default=30)
    parser.add_argument('--wide', action='store_true', help='生成 E01 宽屏测试分辨率')
    parser.add_argument('--prepare-only', action='store_true')
    parser.add_argument('--ffmpeg', default='/opt/homebrew/bin/ffmpeg')
    args = parser.parse_args()
    if args.interactive:
        print('06Life 单手机测试\n电脑与手机需连接同一个 Wi-Fi，手机打开 06Life。\n这是一幅模拟测试画面，不包含真实 CarLife 应用。')
        guessed = subprocess.run(['ipconfig', 'getifaddr', 'en0'], capture_output=True, text=True).stdout.strip()
        args.bind = input(f'电脑 Wi-Fi 地址 [{guessed}]: ').strip() or guessed
        args.peer = input('手机 Wi-Fi 地址: ').strip()
        args.audio = input('开启低音量测试音？[y/N]: ').strip().lower() == 'y'
    bind = ipaddress.IPv4Address(args.bind)
    if bind.is_unspecified or bind.is_multicast:
        parser.error('请绑定具体的电脑地址')
    if not args.peer and not bind.is_loopback and not args.prepare_only:
        parser.error('局域网测试需要 --peer 指定接收设备地址')
    peer = ipaddress.IPv4Address(args.peer or '127.0.0.1')
    if peer.is_unspecified or peer.is_multicast:
        parser.error('无效接收设备地址')
    if not 1 <= args.duration <= 3600 or not 0 <= args.drop_after < args.duration:
        parser.error('运行时间应为 1–3600 秒，中断时间应小于运行时间')
    print('正在准备测试画面…', flush=True)
    fixtures = prepare(root, args.ffmpeg, args.fps, args.wide)
    if args.prepare_only:
        print(f'{args.fps} fps 的 H.264 测试画面已生成。')
        return
    path = root / 'build/desktop-test' / (time.strftime('%Y%m%d-%H%M%S') + '.jsonl')
    log = Log(path)
    server = Server(str(bind), str(peer), fixtures, log, args.duration, args.audio, args.drop_after, fps=args.fps)
    for sig in (signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, lambda *_: server.stop.set())
    print(f'在手机 06Life 地址栏填入 {bind}，点击连接。Ctrl+C 停止。\n记录：{path}', flush=True)
    try:
        server.run()
    finally:
        log.close()


if __name__ == '__main__':
    main(Path(__file__).resolve().parents[2])
