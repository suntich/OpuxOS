#!/usr/bin/env python3
"""Check daemon package direction, Binder mirrors and the compiled plugin SDK."""
import argparse
import difflib
import os
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
DAEMON = Path('io/github/lengsukq/opaldesk/daemon')
PACKAGE = '.'.join(DAEMON.parts)
BASE = ROOT / 'scripts/baselines'


def graph(root):
    edges = set()
    refs = re.compile(r'\b' + re.escape(PACKAGE) + r'\s*\.\s*(\w+)([\w.]*)')
    for folder in ['bridge/src', 'shared/plugins/src']:
        source = root / folder / DAEMON
        for file in source.rglob('*.java'):
            code = re.sub(r'//[^\n]*|/\*.*?\*/|"(?:\\.|[^"\\])*"', '', file.read_text(), flags=re.S)
            path = file.relative_to(source)
            src = path.parts[0] if len(path.parts) > 1 else 'root'
            for name, tail in refs.findall(code):
                dst = name if name[0].islower() else 'root'
                if src != dst:
                    edges.add((src, dst))
                if path.parts[:2] == ('plugin', 'sdk') and (
                        dst != 'plugin' or (tail != '.sdk' and not tail.startswith('.sdk.'))):
                    raise ValueError(f'{path} imports a host implementation: {name}{tail}')
    if not edges:
        raise ValueError('Empty daemon graph')
    return edges


def cycles(edges):
    reach = set(edges)
    while True:
        more = {(a, d) for a, b in reach for c, d in edges if b == c} - reach
        if not more:
            break
        reach.update(more)
    return sorted({tuple(sorted(b for x, b in reach if x == a and (b, a) in reach))
                   for a, b in reach if a == b})


def render(edges):
    return ''.join(f'{a} -> {b}\n' for a, b in sorted(edges))


def verify_binder():
    daemon = ROOT / 'bridge/src' / DAEMON
    java = (daemon / 'ipc/BridgeProtocol.java').read_text()
    kotlin = (ROOT / 'helper/src/io/github/lengsukq/opaldesk/protocol/BridgeProtocol.kt').read_text()
    # Resolve one explicit domain alias; neither drop a Binder field nor rely
    # on the package graph to detect a numeric protocol regression.
    def constants(source):
        return dict(re.findall(r'public static final \w+ (\w+) =\s*([^;]+);', source))

    contracts = {}
    for path in ('contract/WindowContract.java', 'contract/InputContract.java',
                 'contract/DisplayContract.java', 'platform/TaskLaunchPolicy.java',
                 'config/DaemonConfig.java', 'stream/TlsBindScope.java'):
        model = daemon / path
        contracts[model.stem] = constants(model.read_text())

    def resolve(value):
        owner, _, field = value.partition('.')
        return contracts[owner][field] if owner in contracts else value

    host = {k: resolve(v) for k, v in constants(java).items()}
    host['PROVIDER_AUTHORITY'] = host['HELPER_PROVIDER_AUTHORITY']
    for field in ['TRACKPAD_TOUCH_SWIPE', 'ACTION_NEED_BINDER', 'PROTOCOL_VERSION', 'BINDER_DESC', 'CTL_SOCKET_NAME', 'PROVIDER_AUTHORITY']:
        if host[field] != re.search(r'const val ' + field + r' = ([^\n]+)', kotlin)[1].strip():
            raise ValueError(f'Binder mismatch: {field}')
    mirrors = {
        'Replay': 'REPLAY_',
        'Tx': 'TX_', 'WinState': 'STATE_', 'WinAction': 'WIN_ACTION_', 'Presentation': 'PRES_',
        'MouseTarget': 'MOUSE_TARGET_', 'HardKbdSoftIme': 'HARD_KBD_SOFT_IME_',
        'AudioRoute': 'AUDIO_ROUTE_', 'TlsBindScope': 'TLS_BIND_SCOPE_',
        'ExternalScaling': 'EXTERNAL_SCALING_', 'DexImeDisplayMode': 'DEX_IME_DISPLAY_',
        'DisplayImePolicy': 'DISPLAY_IME_POLICY_', 'InputBackend': 'INPUT_BACKEND_',
    }
    for obj, prefix in mirrors.items():
        body = kotlin.split('object ' + obj + ' {')[1].split('\n    }')[0]
        fields = re.findall(r'const val (\w+) = (\S+)', body)
        prefixes = (prefix, 'INJECT_STATUS_') if obj == 'InputBackend' else (prefix,)
        client = {('INJECT_' if obj == 'InputBackend' and k.startswith('STATUS_') else prefix) + k: v
                  for k, v in fields}
        expected = {k: v for k, v in host.items() if k.startswith(prefixes)}
        if not expected or client != expected:
            raise ValueError(f'{obj} mismatch: {sorted(client.items() ^ expected.items())}')
        if obj == 'Tx':
            codes = [int(n, 0) for n in client.values()]
            if len(codes) != len(set(codes)) or 60 in codes:
                raise ValueError('Duplicate transaction or retired transaction 60')
            print(f'Binder v{host["PROTOCOL_VERSION"]}: {len(codes)} transactions')


def verify_sdk_owners(names, origin):
    # A deleted Java source may leave a perfectly valid-looking .class (and even a
    # matching stale javap baseline). Neither is authoritative for SDK membership.
    owners = {name.split('$', 1)[0] for name in names}
    sources = {
        '.'.join(path.relative_to(ROOT / folder).with_suffix('').parts)
        for folder in ('bridge/src', 'shared/plugins/src')
        for path in (ROOT / folder / DAEMON / 'plugin/sdk').rglob('*.java')
        if path.name != 'package-info.java'
    }
    if not sources or owners != sources:
        raise ValueError(f'Plugin SDK {origin} disagrees with sources; clean :bridge before regenerating ABI. '
                         f'Extra: {sorted(owners - sources)}; missing: {sorted(sources - owners)}')


def abi(classes):
    sdk = classes / DAEMON / 'plugin/sdk'
    names = sorted('.'.join(p.relative_to(classes).with_suffix('').parts)
                   for p in sdk.rglob('*.class') if not re.search(r'\$\d+', p.stem))
    if not names:
        raise ValueError('Compile :bridge:classes first')
    verify_sdk_owners(names, 'classes')
    javap = str(Path(os.environ['JAVA_HOME']) / 'bin/javap') if 'JAVA_HOME' in os.environ else 'javap'
    raw = subprocess.check_output([javap, '-classpath', str(classes), '-public', '-s', '-constants', *names], text=True)
    return ''.join(line + '\n' for line in raw.splitlines() if line and not line.startswith('Compiled from'))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--classes', type=Path)
    parser.add_argument('--print-abi', action='store_true')
    parser.add_argument('--print-graph', type=Path)
    args = parser.parse_args()
    if args.print_graph:
        print(render(graph(args.print_graph)), end='')
        return
    if args.print_abi:
        print(abi(args.classes), end='')
        return
    verify_binder()
    expected = (BASE / 'plugin-sdk.txt').read_text()
    verify_sdk_owners(re.findall(r'^(?:[\w]+ )*(?:class|interface|enum) ([\w.$]+)', expected, re.M), 'baseline')
    edges = graph(ROOT)
    allowed = (BASE / 'daemon-edges.txt').read_text()
    if render(edges) != allowed:
        raise ValueError('Review dependency changes. Remove obsolete edges from the baseline.\n' +
                         ''.join(difflib.unified_diff(allowed.splitlines(True), render(edges).splitlines(True))))
    groups = cycles(edges)
    internal = sum(any(a in group and b in group for group in groups) for a, b in edges)
    print(f'{len(edges)} edges, {len(groups)} cyclic SCC(s), {internal} internal edges: {groups}')
    if groups:
        raise ValueError(f"Daemon package cycles are forbidden: {groups}")
    if args.classes:
        actual = abi(args.classes)
        if expected != actual:
            raise ValueError('Plugin SDK ABI changed\n' +
                             ''.join(difflib.unified_diff(expected.splitlines(True), actual.splitlines(True))))
        print('Plugin SDK ABI OK')


if __name__ == '__main__':
    main()
