#!/usr/bin/env python3
"""ADB sampling for an existing cast. Optional scenario driver receives start/cycle/stop."""
import argparse
import csv
import json
import math
from pathlib import Path
import re
import shlex
import statistics
import subprocess
import sys
import time

DURATIONS = {'smoke': 600, 'regression': 3600, 'soak': 28800, 'extended': 86400, 'benchmark': 120}
LOG = '/data/local/tmp/opaldesk/logs/opaldesk.log'
EVENT = re.compile(r'OPALDESK_(REMOTE_VIDEO_FIRST_FRAME|REMOTE_QUEUE_END|CLEANUP_FAILED|'
                   r'ENCODER_DRAIN_ERR|ENCODER_FIRST_FRAME_TIMEOUT|FRAME_RELEASE_FAILED|PROJECTION_DRAIN_FAILED)\b(.*)')
FIELDS = ['elapsed_s', 'serial', 'pid', 'rss_kb', 'threads', 'fd', 'cpu_pct', 'displays']


def adb(serial, command):
    return subprocess.check_output(['adb', '-s', serial, 'shell', command], text=True,
                                   timeout=12, stderr=subprocess.STDOUT).strip()


def device_sample(serial, pid, elapsed):
    # Do not use a shell glob for the daemon PID. A device can also run a helper or a receiver.
    text = adb(serial, f'cat /proc/{pid}/status; echo FD; ls /proc/{pid}/fd; '
               f'echo CPU; ps -p {pid} -o %CPU; echo DISPLAYS; dumpsys display | grep "DisplayDeviceInfo{{"')
    status, rest = text.split('\nFD\n', 1)
    fds, rest = rest.split('\nCPU\n', 1)
    cpu, displays = rest.split('\nDISPLAYS\n', 1)
    values = dict(re.findall(r'^(VmRSS|Threads):\s+(\d+)', status, re.M))
    return dict(elapsed_s=round(elapsed, 2), serial=serial, pid=pid, rss_kb=int(values['VmRSS']),
                threads=int(values['Threads']), fd=len(fds.split()) if re.fullmatch(r'[\d\s]+', fds) else None,
                cpu_pct=float(cpu.split()[-1].rstrip('%')), displays=len(displays.splitlines()))


def daemon_pid(serial):
    rows = adb(serial, 'ps -A -o PID,ARGS').splitlines()
    ids = [line.split()[0] for line in rows if re.search(r'\bapp_process(?:32|64)?\s+\S+\s+'
           r'io\.github\.lengsukq\.opaldesk\.daemon\.OpalDeskDaemon(?:\s|$)', line)]
    if len(ids) != 1 or not ids[0].isdigit():
        raise ValueError('Daemon unavailable or ambiguous')
    return int(ids[0])


def present_times(text):
    # SurfaceFlinger --latency: desired, actual presentation, frame ready (nanoseconds).
    for row in text.splitlines():
        fields = row.split()
        if len(fields) == 3 and fields[1].isdigit() and 0 < int(fields[1]) < 2**63 - 1:
            yield int(fields[1])


def metrics(times):
    ordered = sorted(set(times))
    if len(ordered) < 2:
        return {}
    gaps = sorted((b - a) / 1e6 for a, b in zip(ordered, ordered[1:]))
    return {'frames': len(ordered), 'fps': 1000 / statistics.mean(gaps),
            **{f'p{p}_ms': gaps[math.ceil(p * len(gaps) / 100) - 1] for p in (50, 95, 99)}}


def events(text):
    for line in text.splitlines():
        match = EVENT.search(line)
        if match:
            yield {'event': match[1], **{k: int(v) for k, v in
                   re.findall(r'\b(sid|dropped|pending|encoderElapsedUs)=(\d+)', match[2])}}


def compare(current, baseline):
    if current['config'] != baseline['config']:
        raise ValueError('Baseline device or scenario mismatch')
    def median(report, field):
        if report['status'] != 'sampled':
            raise ValueError('Incomplete measurement')
        return statistics.median(r['presentation'][field] for r in report['runs'])
    return [field for field, limit in [('fps', .95), ('p95_ms', 1.10)]
            if (median(current, field) < median(baseline, field) * limit if field == 'fps'
                else median(current, field) > median(baseline, field) * limit)]


def exercise(args):
    # Uses the existing MCP grant and guards restore against task / display replacement.
    command = [sys.executable, str(Path(__file__).with_name('mcp-smoke.py')), '--port', str(args.mcp_port)]
    if args.window is not None:
        command.extend(['--exercise-window', str(args.window)])
    subprocess.run(command, check=True, timeout=60)


def drive(args, action):
    if args.driver:
        subprocess.run([str(args.driver.resolve()), action, args.scenario, args.host, *args.peer],
                       check=True, timeout=90)


def run(args, writer, output, result):
    host = args.host
    target = args.layer_device or host
    pid = daemon_pid(host)
    initial = adb(host, f'if [ -r {LOG} ]; then wc -c < {LOG}; else echo 0; fi')
    offset = int(initial)

    def frames():
        return list(present_times(adb(target, 'dumpsys SurfaceFlinger --latency ' + shlex.quote(args.layer))))
    times = set()
    try:
        drive(args, 'start')
        if args.mcp_port:
            exercise(args)
        time.sleep(args.warmup)
        if args.layer:
            cutoff = max(frames(), default=0)
        start = time.monotonic()
        next_resource = 0
        next_cycle = args.cycle
        previous = {}
        while (elapsed := time.monotonic() - start) < args.seconds:
            if elapsed >= next_resource:
                if daemon_pid(host) != pid:
                    raise ValueError('Daemon restarted')
                for serial in [host, *args.peer]:
                    device_pid = pid if serial == host else int(adb(serial, 'pidof -s io.github.lengsukq.opalcast'))
                    row = device_sample(serial, device_pid, elapsed)
                    if serial in previous and row['pid'] != previous[serial]:
                        raise ValueError('Receiver restarted')
                    previous[serial] = row['pid']
                    writer.writerow(row)
                    result['samples'] += 1
                output.flush()
                next_resource = elapsed + args.interval
            if args.cycle and elapsed >= next_cycle:
                drive(args, 'cycle')
                if args.mcp_port:
                    exercise(args)
                result['cycles'] += 1
                next_cycle = elapsed + args.cycle
            if args.layer:
                batch = frames()
                if batch and times and min(batch) > max(times) and len(batch) >= 120:
                    result['ring_overrun'] = True
                times.update(t for t in batch if t > cutoff)
            time.sleep(max(0, min(.4 if args.layer else args.interval, args.seconds - (time.monotonic()-start))))
    finally:
        drive(args, 'stop')
    if daemon_pid(host) != pid:
        raise ValueError('Daemon restarted')
    result['presentation'] = metrics(times)
    if args.layer and times and (max(times) - min(times)) < args.seconds * 0.90 * 1e9:
        raise ValueError('Presentation samples cover less than 90% of the requested duration')
    # Extract numeric fields only. Never persist peer names, credentials or raw logs.
    text = adb(host, f'if [ -r {LOG} ]; then tail -c +{offset + 1} {LOG} | '
               'grep -E "OPALDESK_(REMOTE_VIDEO_FIRST_FRAME|REMOTE_QUEUE_END|CLEANUP_FAILED|'
               'ENCODER_DRAIN_ERR|ENCODER_FIRST_FRAME_TIMEOUT|FRAME_RELEASE_FAILED|PROJECTION_DRAIN_FAILED)" || true; fi')
    result['events'] = list(events(text))
    result['has_encoder_timing'] = any('encoderElapsedUs' in item for item in result['events'])
    if any(not item['event'].startswith('REMOTE_') for item in result['events']):
        raise ValueError('Daemon cleanup or encoder error')
    if result.get('ring_overrun') or (args.layer and not result['presentation']):
        raise ValueError('Incomplete presentation samples')


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--host', required=True)
    p.add_argument('--peer', action='append', default=[], help='Android receiver serial, repeatable')
    p.add_argument('--profile', choices=DURATIONS, default='smoke')
    p.add_argument('--scenario', required=True, help='Transport, mode, codec, dimensions and refresh rate')
    p.add_argument('--out', type=Path, required=True)
    p.add_argument('--seconds', type=int)
    p.add_argument('--repeat', type=int)
    p.add_argument('--warmup', type=int)
    p.add_argument('--interval', type=int, default=10)
    p.add_argument('--cycle', type=int, default=0)
    p.add_argument('--driver', type=Path)
    p.add_argument('--mcp-port', type=int, help='Run mcp-smoke at start and on each cycle')
    p.add_argument('--window', type=int, help='Maximize then restore this specific floating window via MCP')
    p.add_argument('--layer')
    p.add_argument('--layer-device')
    p.add_argument('--baseline', type=Path)
    args = p.parse_args()
    bench = args.profile == 'benchmark'
    if args.seconds is None: args.seconds = DURATIONS[args.profile]
    if args.repeat is None: args.repeat = 5 if bench else 1
    if args.warmup is None: args.warmup = 30 if bench else 0
    if min(args.seconds, args.interval, args.repeat) < 1 or min(args.cycle, args.warmup) < 0:
        p.error('Invalid sampling duration')
    if args.window is not None and not args.mcp_port: p.error('--window requires --mcp-port')
    if args.cycle and not (args.driver or args.mcp_port): p.error('--cycle requires --driver or --mcp-port')
    if args.cycle >= args.seconds: p.error('Cycle must occur within the run')
    if len(set([args.host, *args.peer])) != 1 + len(args.peer): p.error('Use distinct host and peer serials')
    if args.layer_device and args.layer_device not in [args.host, *args.peer]: p.error('Unknown layer device')
    if (bench or args.baseline) and not args.layer: p.error('Presentation benchmark requires --layer')
    args.out.mkdir(parents=True, exist_ok=False)
    report = {'config': {k: v for k, v in vars(args).items() if k not in ('out', 'driver', 'baseline')},
              'runs': [], 'status': 'not_run', 'scenario_driver': bool(args.driver)}
    try:
        devices = [args.host, *args.peer]
        report['config']['driver'] = args.driver.name if args.driver else None
        report['config']['builds'] = {s: adb(s, 'getprop ro.build.fingerprint') for s in devices}
        report['versions'] = {s: adb(s, 'dumpsys package io.github.lengsukq.' +
                              ('opaldesk' if s == args.host else 'opalcast') + ' | grep versionName | head -1')
                              for s in devices}
        for i in range(args.repeat):
            result = {'samples': 0, 'cycles': 0}
            report['runs'].append(result)
            with (args.out / f'resources-{i}.csv').open('w', newline='') as output:
                writer = csv.DictWriter(output, fieldnames=FIELDS)
                writer.writeheader()
                run(args, writer, output, result)
        if args.cycle and any(r['cycles'] == 0 for r in report['runs']):
            raise ValueError('No scenario cycles completed')
        report['status'] = 'sampled' if args.layer else 'monitor_only'
        if args.baseline:
            report['regressions'] = compare(report, json.loads(args.baseline.read_text()))
            if report['regressions']: report['status'] = 'review'
    except (OSError, subprocess.SubprocessError, ValueError, KeyError, IndexError) as error:
        if report['runs']: report['status'] = 'incomplete'
        report['error'] = str(error)
    finally:
        (args.out / 'report.json').write_text(json.dumps(report, indent=2) + '\n')
    print(report['status'], args.out / 'report.json')
    return 0 if report['status'] in ('sampled', 'monitor_only') else 2


if __name__ == '__main__':
    raise SystemExit(main())
