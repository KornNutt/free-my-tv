#!/usr/bin/env python3
"""Sends 4K looping video wallpapers to the TV for Free My TV (Home & Screensaver).

    python3 tools/videos.py 192.168.1.230 clip1.mp4 clip2.mp4
    python3 tools/videos.py 192.168.1.230 --list
    python3 tools/videos.py 192.168.1.230 --clear
"""
import os
import shutil
import subprocess
import sys

VIDEOS_DIR = '/sdcard/Android/data/io.freemytv/files/videos'
KINDS = ('.mp4', '.mov', '.m4v', '.webm')
SERIAL = []


def adb(*args):
    return subprocess.run(['adb', *SERIAL, *args], capture_output=True, text=True)


def main():
    args = sys.argv[1:]
    if not args or args[0] in ('-h', '--help'):
        print(__doc__.strip())
        return 0 if args else 2
    if not shutil.which('adb'):
        print('adb not found: install the Android platform tools.')
        return 1
    if not os.path.exists(args[0]) and not args[0].startswith('--') and args[0][0].isdigit():
        ip = args.pop(0)
        target = ip if ':' in ip else ip + ':5555'
        r = adb('connect', target)
        if 'connected' not in r.stdout:
            print(f'Could not connect to {target}: {(r.stdout + r.stderr).strip()}')
            return 1
        SERIAL[:] = ['-s', target]

    if '--list' in args:
        r = adb('shell', f'ls -lh {VIDEOS_DIR}')
        print(r.stdout or r.stderr)
        return r.returncode

    if '--clear' in args:
        r = adb('shell', f'rm -rf {VIDEOS_DIR}/*')
        print('Cleared videos on TV.' if r.returncode == 0 else r.stderr)
        return r.returncode

    files = [p for p in args if os.path.isfile(p) and p.lower().endswith(KINDS)]
    if not files:
        print('No playable video files given.')
        return 1
    if adb('shell', f'mkdir -p {VIDEOS_DIR}').returncode != 0:
        print('Could not create videos directory on TV.')
        return 1
    for p in files:
        name = os.path.basename(p).replace(' ', '_')
        r = adb('push', p, f'{VIDEOS_DIR}/{name}')
        if r.returncode != 0:
            print(f'Failed pushing {p}: {(r.stdout + r.stderr).strip()}')
            return 1
        print(f'Sent {name}')
    return 0


if __name__ == '__main__':
    sys.exit(main())
