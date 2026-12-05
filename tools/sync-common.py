"""Preview shared source changes; --apply backs up and updates only declared shared code."""
from pathlib import Path
import argparse
import datetime
import json
import re


def block_pattern(marker):
    return rf'(?m)^    // COMMON-BEGIN: {re.escape(marker)}\n[\s\S]*?^    // COMMON-END: {re.escape(marker)}\n'


def plan_changes(workspace, source_name):
    basic = workspace / 'QQMiaomiaoAssistant-Basic'
    full = workspace / 'QQMiaomiaoAssistant'
    source, target = (basic, full) if source_name == 'basic' else (full, basic)
    read = lambda p: p.read_text(encoding='utf-8-sig')
    inventory = read(source / 'tools/edition-differences.json')
    if inventory != read(target / 'tools/edition-differences.json'):
        raise ValueError('Edition inventories differ; reconcile them before syncing.')
    rules = json.loads(inventory)
    prefix = Path('app/src/main/java/com/miaomiao/assistant')
    changes = {}
    for path in sorted((source / prefix).rglob('*.kt')):
        name = path.relative_to(source / prefix).as_posix()
        dest = target / prefix / name
        if name in rules['fullOnly'] or name in rules['basicOnly']:
            continue
        if not dest.exists():
            raise ValueError(f'Undeclared single-edition source: {name}')
        left, right = read(path), read(dest)
        if name in rules['differences']:
            updated = right
            for marker in rules['sharedBlocks'].get(name, []):
                pattern = block_pattern(marker)
                for contents in (left, updated):
                    begin = rf'(?m)^    // COMMON-BEGIN: {re.escape(marker)}$'
                    end = rf'(?m)^    // COMMON-END: {re.escape(marker)}$'
                    if len(re.findall(begin, contents)) != 1 or len(re.findall(end, contents)) != 1 or len(re.findall(pattern, contents)) != 1:
                        raise ValueError(f'Missing/duplicate shared region: {name} / {marker}')
                replacement = re.search(pattern, left).group()
                updated = re.sub(pattern, lambda _: replacement, updated)
        else:
            updated = left
        if updated != right:
            changes[dest] = updated.encode('utf-8')
    for name in rules['extraExactFiles']:
        left, right = (source / name).read_bytes(), (target / name).read_bytes()
        if left != right:
            changes[target / name] = left
    return source, target, changes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--workspace', type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument('--source', choices=['basic', 'full'], default='basic')
    parser.add_argument('--apply', action='store_true', help='Apply the previewed changes, with backups.')
    args = parser.parse_args()
    source, target, changes = plan_changes(args.workspace.resolve(), args.source)
    print(f'{source.name} -> {target.name}: {len(changes)} shared files changed')
    for path in changes:
        print(path.relative_to(target).as_posix())
    if not args.apply:
        print('Preview only. Pass --apply to write these changes.')
        return
    if not changes:
        return
    stamp = datetime.datetime.now().strftime('%Y%m%d-%H%M%S-%f')
    backup = target / 'verification' / 'common-sync' / stamp
    # Validate and back up every target before writing any source.
    for path in changes:
        saved = backup / path.relative_to(target)
        saved.parent.mkdir(parents=True, exist_ok=True)
        saved.write_bytes(path.read_bytes())
    for path, data in changes.items():
        path.write_bytes(data)
    print(f'Applied; original files saved in {backup}')


if __name__ == '__main__':
    main()
