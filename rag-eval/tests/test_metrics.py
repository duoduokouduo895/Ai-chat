import importlib.util
import sys
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[1] / "scripts"
sys.path.insert(0, str(SCRIPTS))
spec = importlib.util.spec_from_file_location("retrieval", SCRIPTS / "run-retrieval-eval.py")
retrieval = importlib.util.module_from_spec(spec)
spec.loader.exec_module(retrieval)


class RetrievalMetricsTest(unittest.TestCase):
    def evaluate(self, contents, markers=("A", "B"), error=""):
        return retrieval.evaluate({"id": "test", "type": "multi", "answerable": bool(markers),
                                   "required_evidence_markers": list(markers)},
                                  retrieval.CONFIGS[0], [{"content": text} for text in contents], 1, 2, error)

    def test_multiple_markers_in_one_chunk(self):
        row = self.evaluate(["A B"])
        self.assertEqual(1, row["precisionAtK"])
        self.assertEqual(1, row["evidenceCoverage"])

    def test_repeated_evidence_does_not_inflate_coverage(self):
        row = self.evaluate(["A", "A", "irrelevant"])
        self.assertEqual(0.6667, row["precisionAtK"])
        self.assertEqual(0.5, row["evidenceCoverage"])

    def test_duplicate_required_markers_are_deduplicated(self):
        self.assertEqual(1, self.evaluate(["A"], ("A", "A"))["evidenceCoverage"])

    def test_empty_and_failed_results_are_distinct(self):
        self.assertTrue(self.evaluate([], ())["hitAtK"])
        self.assertIsNone(self.evaluate([], (), "unavailable")["hitAtK"])
        self.assertIsNone(self.evaluate([], (), "unavailable")["precisionAtK"])

    def test_failures_excluded_from_effectiveness(self):
        rows = [self.evaluate(["A B"]), self.evaluate([], error="unavailable")]
        summary = retrieval.summarize(rows)[0]
        self.assertEqual(1, summary["errors"])
        self.assertEqual(1, summary["precisionAtK"])

    def test_all_effectiveness_ratios_remain_bounded(self):
        rows = [
            self.evaluate(["A B"]),
            self.evaluate(["A", "A", "irrelevant"]),
            self.evaluate([], ()),
            self.evaluate([], error="unavailable"),
        ]
        ratio_fields = ("precisionAtK", "recallAtK", "mrr", "evidenceCoverage")
        for row in rows:
            for field in ratio_fields:
                if row[field] is not None:
                    self.assertGreaterEqual(row[field], 0)
                    self.assertLessEqual(row[field], 1)


import common

class GenerationMetricsTest(unittest.TestCase):
    def test_refusal_phrases_detect_missing_info_variants(self):
        self.assertTrue(common.is_refusal("根据提供的参考资料，我没有找到关于会员续费的相关信息。"))
        self.assertTrue(common.is_refusal("文档中未提及该配置项。"))
        self.assertFalse(common.is_refusal("默认最小相似度为 0.3 [1]。"))

    def test_citation_extraction_and_validity(self):
        self.assertEqual([1, 2], common.extract_citations("系统支持混合检索 [1][2]，不匹配 [link](https://x)。"))
        metrics = common.citation_metrics("依据 [1] 和越界 [5]", source_count=3)
        self.assertEqual(2, metrics["citationCount"])
        self.assertTrue(metrics["hasCitation"])
        self.assertEqual(0.5, metrics["validCitationRate"])

    def test_parse_judge_scores_accepts_wrapped_json_and_rejects_out_of_range(self):
        parsed = common.parse_judge_scores('```json\n{"faithfulness": 0.9, "answerRelevancy": 0.85, "reason": "ok"}\n```')
        self.assertEqual(0.9, parsed["faithfulness"])
        self.assertEqual(0.85, parsed["answerRelevancy"])
        self.assertIsNone(common.parse_judge_scores('{"faithfulness": 1.5, "answerRelevancy": 0.8}'))


if __name__ == "__main__":
    unittest.main()
