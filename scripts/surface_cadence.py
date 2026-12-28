#!/usr/bin/env python3
"""Read the Android compositor's presentation timestamps for the 06Life video layer."""
import argparse
import math
import shlex
import subprocess
import time


def samples(output):
    lines = output.strip().splitlines()
    if not lines or not lines[0].strip().isdecimal():
        raise ValueError('设备未提供有效呈现时间')
    stamps = set()
    for line in lines[1:]:
        columns = line.split()
        if not columns:
            continue
        if len(columns) != 3:
            raise ValueError('系统返回了无法识别的图层时间')
        present = int(columns[1])
        if 0 < present < (1 << 63) - 1:
            stamps.add(present)
    return stamps


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', help='ADB 设备序列号')
    parser.add_argument('--list', action='store_true', help='列出合成器图层后退出')
    parser.add_argument('--layer', help='完整图层名称')
    opts = parser.parse_args()
    adb = ['adb'] + (['-s', opts.serial] if opts.serial else [])

    def read(*args):
        command = shlex.join(['dumpsys', 'SurfaceFlinger', *args])
        return subprocess.run([*adb, 'shell', command], check=True, text=True,
                              capture_output=True, timeout=4).stdout

    try:
        names = read('--list').splitlines()
        if opts.list:
            print('\n'.join(names))
            return
        selected = [s for s in names if s == opts.layer] if opts.layer else [
            s for s in names if 'SurfaceView' in s and 'com.sixcast.receiver' in s
        ]
        if len(selected) != 1:
            raise ValueError('无法唯一定位 06Life 投屏图层，请用 --list 查看后指定 --layer')
        layer = selected[0]
        previous = samples(read('--latency', layer))
        if not previous:
            raise ValueError('投屏图层没有呈现记录')
        newest = max(previous)
        fresh = set()
        start = None
        print('正在采样，请持续滑动约 12 秒', flush=True)
        deadline = time.monotonic() + 16
        while time.monotonic() < deadline:
            time.sleep(0.35)
            page = samples(read('--latency', layer))
            if not page.intersection(previous):
                raise ValueError('图层呈现记录中断或重置，请重试')
            fresh.update(t for t in page if t > newest)
            previous = page
            if not fresh:
                continue
            if start is None:
                start = min(fresh)
            if max(fresh) < start + 10_000_000_000:
                continue
            frames = sorted(t for t in fresh if t < start + 10_000_000_000)
            gaps = sorted((end - begin) / 1e6 for begin, end in zip(frames, frames[1:]))
            if not gaps:
                break
            p99 = gaps[math.ceil(len(gaps) * .99) - 1]
            print(f'图层呈现 {len(frames) / 10:.1f} 帧/秒，P99 {p99:.1f} ms，'
                  f'最长 {gaps[-1]:.1f} ms，超过 50 ms {sum(g > 50 for g in gaps)} 次')
            return
        raise ValueError('十秒窗口内没有获得足够的连续呈现数据')
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        parser.exit(1, f'采样未完成：{error}\n')


if __name__ == '__main__':
    main()
