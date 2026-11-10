"""Small synthetic format fixtures; no private exported messages in tests."""
import json
from pathlib import Path
import tempfile
import unittest

from analyze_ai_register import analyze as analyze_log, metrics, terminal_kind
from analyze_qq_corpus import parse_html, parse_txt, analyze


class CorpusAnalysisTest(unittest.TestCase):
    def test_txt_preserves_blank_lines_inside_a_single_message(self):
        raw = ("消息总数: 2\n\n甲:\n时间: 2026-10-20 10:00:00\n内容: 第一段\n\n第二段\n\n\n"
               "乙:\n时间: 2026-10-20 10:00:01\n内容: [回复消息]收到\n回复: 10-20 10:00 甲 - 第一段\n")
        rows = parse_txt(raw)
        self.assertEqual(2, len(rows))
        self.assertEqual("第一段\n\n第二段", rows[0].text)
        self.assertEqual("[回复消息]收到", rows[1].text)

    def test_html_reads_serialized_text_without_executing_js_or_parsing_html(self):
        text = json.dumps('收到"两段"\n好', ensure_ascii=False)
        raw = ('window.__QCE_CHUNK__({id:"c1",messages:[{"id":"m1","ts":123,"date":"2026-10-20",'
               '"uid":"uid","name":"甲","nameLower":"甲","text":' + text + ',"textTruncated":true,"html":"invalid"}]})')
        rows = parse_html(raw)
        self.assertEqual(1, len(rows))
        self.assertEqual('收到"两段"\n好', rows[0].text)
        self.assertTrue(rows[0].truncated)

    def test_terminal_kinds_and_short_text_rates_are_independent(self):
        result = metrics(["好。", "好！", "好吗？", "好~", "好；", "😊"])
        for value in result["terminal_kind_rates"].values():
            self.assertAlmostEqual(1 / 6, value, places=3)
        self.assertEqual(1.0, result["at_most_8_chars_rate"])
        self.assertEqual("none", terminal_kind("1.5"))
        self.assertEqual("none", terminal_kind("等等..."))
        self.assertEqual("period", terminal_kind("3.14."))
        self.assertEqual("question", terminal_kind('“真的？”'))

    def test_corpus_report_flags_mismatched_counts_and_excludes_exporter_fields(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'fixture.txt'
            path.write_text("消息总数: 3\n甲:\n时间: 2026-10-20 10:00:00\n内容: [图片:abc.jpg]\n资源: 1 个文件\n\n乙:\n时间: 2026-10-20 10:00:01\n内容: 收到\n", encoding='utf-8')
            report, texts = analyze(path)
        self.assertEqual(["收到"], texts)
        self.assertEqual(2, report["parsed_messages"])
        self.assertFalse(report["count_matches_header"])
        self.assertEqual(1, report["excluded_from_text_metrics"]["media_or_symbols_only"])

    def test_log_groups_chats_by_type_and_counts_confirmed_sends_only(self):
        raw = ("AI 口吻[群聊 · 相同标题]：自然；日常聊天；接话=SHARE\n"
               "准备发送[相同标题]（AI回复）：来信 → 收到\n自动回复已发送[相同标题]: 收到\n"
               "AI 口吻[私聊 · 相同标题]：自然；日常聊天；接话=RESPOND\n"
               "准备发送[相同标题]（AI回复）：来信 → 好吗？\n自动回复已发送[相同标题]: 好吗？\n"
               "准备发送[相同标题]（AI回复）：来信 → 没发成功\n")
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'runtime.txt'
            path.write_text(raw, encoding='utf-8')
            report = analyze_log(path)
        self.assertEqual(2, report["successful_pairs"])
        self.assertEqual(2, len(report["per_chat"]))
        self.assertEqual({"群聊", "私聊"}, {x["kind"] for x in report["per_chat"].values()})
        self.assertNotIn("相同标题", json.dumps(report, ensure_ascii=False))


if __name__ == "__main__":
    unittest.main()
