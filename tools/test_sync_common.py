import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location('sync_common', Path(__file__).with_name('sync-common.py'))
sync = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sync)


class CommonSyncTest(unittest.TestCase):
    def fixture(self, workspace):
        roots = [workspace / name for name in ['QQMiaomiaoAssistant-Basic', 'QQMiaomiaoAssistant']]
        rules = dict(differences={'Mixed.kt': 'edition-specific'}, fullOnly={}, basicOnly={},
                     sharedBlocks={'Mixed.kt': ['sample']}, extraExactFiles=[])
        prefix = Path('app/src/main/java/com/miaomiao/assistant')
        for i, root in enumerate(roots):
            (root / 'tools').mkdir(parents=True)
            (root / 'tools/edition-differences.json').write_text(json.dumps(rules), encoding='utf-8')
            (root / prefix).mkdir(parents=True)
            (root / prefix / 'Mixed.kt').write_text(
                f'edition-{i}\n    // COMMON-BEGIN: sample\nvalue-{i}\n    // COMMON-END: sample\n', encoding='utf-8')
        return roots, prefix

    def test_preview_preserves_edition_code_and_does_not_write(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = Path(temp)
            roots, prefix = self.fixture(workspace)
            target = roots[1] / prefix / 'Mixed.kt'
            old = target.read_bytes()
            _, _, changes = sync.plan_changes(workspace, 'basic')
            self.assertEqual(target.read_bytes(), old)
            self.assertIn('edition-1', changes[target].decode())
            self.assertIn('value-0', changes[target].decode())
            self.assertNotIn('edition-0', changes[target].decode())

    def test_invalid_markers_abort_without_writing(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = Path(temp)
            roots, prefix = self.fixture(workspace)
            target = roots[1] / prefix / 'Mixed.kt'
            target.write_text('no markers', encoding='utf-8')
            with self.assertRaises(ValueError):
                sync.plan_changes(workspace, 'basic')
            self.assertEqual('no markers', target.read_text(encoding='utf-8'))

    def test_different_inventories_are_not_silently_overwritten(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = Path(temp)
            roots, _ = self.fixture(workspace)
            path = roots[1] / 'tools/edition-differences.json'
            path.write_text('{}', encoding='utf-8')
            with self.assertRaises(ValueError):
                sync.plan_changes(workspace, 'basic')
            self.assertEqual('{}', path.read_text(encoding='utf-8'))

    def test_duplicate_begin_marker_is_rejected_before_any_write(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = Path(temp)
            roots, prefix = self.fixture(workspace)
            target = roots[1] / prefix / 'Mixed.kt'
            contents = '    // COMMON-BEGIN: sample\n' + target.read_text(encoding='utf-8')
            target.write_text(contents, encoding='utf-8')
            with self.assertRaises(ValueError):
                sync.plan_changes(workspace, 'basic')
            self.assertEqual(contents, target.read_text(encoding='utf-8'))

    def test_exact_resources_preserve_original_bytes_in_both_directions(self):
        with tempfile.TemporaryDirectory() as temp:
            workspace = Path(temp)
            roots, _ = self.fixture(workspace)
            for i, root in enumerate(roots):
                rules_path = root / 'tools/edition-differences.json'
                rules = json.loads(rules_path.read_text(encoding='utf-8'))
                rules['extraExactFiles'] = ['catalog.json']
                rules_path.write_text(json.dumps(rules), encoding='utf-8')
                (root / 'catalog.json').write_bytes(b'{\r\n}\r\n' if i == 0 else b'{\n}\n')
            for source_name, source, target in [('basic', roots[0], roots[1]), ('full', roots[1], roots[0])]:
                _, _, changes = sync.plan_changes(workspace, source_name)
                self.assertEqual((source / 'catalog.json').read_bytes(), changes[target / 'catalog.json'])


if __name__ == '__main__':
    unittest.main()
