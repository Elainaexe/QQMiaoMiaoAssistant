"""Keep the offline catalog checker aligned with the Android import boundary."""
import copy
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location('meme_check', Path(__file__).with_name('check-meme-catalog.py'))
checker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checker)


class MemeCatalogCheckTest(unittest.TestCase):
    def catalog(self):
        return {'version': '1', 'entries': [{
            'id': 'test', 'title': '词', 'aliases': ['词'], 'meaning': '含义', 'usage': '闲聊',
            'scope': 'GENERAL', 'risk': 'SAFE', 'avoidWords': ['吃饭'],
        }]}

    def problems(self, data):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / 'catalog.json'
            path.write_text(json.dumps(data, ensure_ascii=False), encoding='utf-8')
            return checker.check(path)[0]

    def test_old_and_new_catalogs_are_supported(self):
        data = self.catalog()
        self.assertFalse(self.problems(data))
        del data['entries'][0]['avoidWords']
        self.assertFalse(self.problems(data))

    def test_bad_roots_and_required_types_fail_without_crashing(self):
        for root in ([], None, 'text', 1):
            self.assertTrue(self.problems(root))
        for field, value in [('version', 1), ('id', 1), ('scope', []), ('risk', {}), ('since', 202601)]:
            data = self.catalog()
            (data if field == 'version' else data['entries'][0])[field] = value
            self.assertTrue(self.problems(data), (field, value))
        for field in ('scope', 'risk'):
            data = self.catalog()
            del data['entries'][0][field]
            self.assertTrue(self.problems(data))

    def test_control_characters_utf16_lengths_and_dates_match_kotlin(self):
        for field, value in [('title', '🙂' * 13), ('aliases', ['bad\x7falias']), ('until', '0000-01'),
                             ('avoidWords', ['饭']), ('avoidWords', ['x' * 25]), ('avoidWords', '吃饭')]:
            data = copy.deepcopy(self.catalog())
            data['entries'][0][field] = value
            self.assertTrue(self.problems(data), (field, value))


if __name__ == '__main__':
    unittest.main()
