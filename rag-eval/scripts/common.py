#!/usr/bin/env python3
"""Shared helpers for the local RAG evaluation scripts."""

from __future__ import annotations

import csv
import hashlib
import json
import math
import os
import re
import statistics
import subprocess
import urllib.error
import urllib.request
from datetime import datetime
from pathlib import Path
from typing import Any, Iterable

ROOT = Path(__file__).resolve().parents[1]
LOCAL_DIR = ROOT / "local"
RESULTS_DIR = ROOT / "results"
DATASET_PATH = ROOT / "dataset" / "questions.jsonl"


def base_url() -> str:
    return os.getenv("RAG_EVAL_BASE_URL", "http://127.0.0.1:8080").rstrip("/")


def no_proxy_opener() -> urllib.request.OpenerDirector:
    return urllib.request.build_opener(urllib.request.ProxyHandler({}))


def json_request(path: str, token: str | None = None, method: str = "GET",
                 body: dict[str, Any] | None = None, timeout: int = 30) -> Any:
    headers = {"Accept": "application/json"}
    payload = None
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if body is not None:
        headers["Content-Type"] = "application/json; charset=utf-8"
        payload = json.dumps(body, ensure_ascii=False).encode("utf-8")
    request = urllib.request.Request(f"{base_url()}{path}", data=payload, headers=headers, method=method)
    try:
        with no_proxy_opener().open(request, timeout=timeout) as response:
            raw = response.read().decode("utf-8")
            return json.loads(raw) if raw else None
    except urllib.error.HTTPError as error:
        detail = error.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"HTTP {error.code} {error.reason}: {detail}") from error


def read_questions() -> list[dict[str, Any]]:
    with DATASET_PATH.open(encoding="utf-8") as handle:
        return [json.loads(line) for line in handle if line.strip()]


def latest_manifest() -> dict[str, Any]:
    pointer = LOCAL_DIR / "latest-manifest.txt"
    if not pointer.exists():
        raise RuntimeError("未找到 rag-eval/local/latest-manifest.txt，请先运行 setup.ps1。")
    path = Path(pointer.read_text(encoding="utf-8").strip())
    if not path.exists():
        raise RuntimeError(f"manifest 不存在: {path}")
    return json.loads(path.read_text(encoding="utf-8"))


def write_pointer(name: str, path: Path) -> None:
    LOCAL_DIR.mkdir(parents=True, exist_ok=True)
    (LOCAL_DIR / name).write_text(str(path.resolve()), encoding="utf-8")


def timestamp() -> str:
    return datetime.now().strftime("%Y%m%d_%H%M%S")


def percentile(values: Iterable[float], ratio: float) -> float:
    sorted_values = sorted(values)
    if not sorted_values:
        return 0.0
    index = max(0, math.ceil(len(sorted_values) * ratio) - 1)
    return round(float(sorted_values[index]), 2)


def mean(values: Iterable[float]) -> float:
    materialized = list(values)
    return round(statistics.fmean(materialized), 4) if materialized else 0.0


def write_csv(path: Path, rows: list[dict[str, Any]]) -> None:
    if not rows:
        path.write_text("", encoding="utf-8")
        return
    with path.open("w", encoding="utf-8-sig", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)


def marker_hits(matches: list[dict[str, Any]], required: list[str]) -> list[str]:
    contents = "\n".join(str(match.get("content", "")) for match in matches)
    return [marker for marker in required if marker in contents]


CITATION_PATTERN = re.compile(r"\[([1-9]\d?)\](?!\()")


def is_refusal(answer: str) -> bool:
    text = answer.lower()
    phrases = (
        "无法确认", "信息不足", "没有相关", "未检索到", "无法回答", "资料不足", "不能确定",
        "没有找到", "未找到", "没有提及", "未提及", "没有涉及", "未涉及",
    )
    return any(phrase in text for phrase in phrases)


def extract_citations(answer: str) -> list[int]:
    if not answer:
        return []
    return [int(match.group(1)) for match in CITATION_PATTERN.finditer(answer)]


def citation_metrics(answer: str, source_count: int) -> dict[str, Any]:
    citations = extract_citations(answer)
    if not citations:
        return {"citationCount": 0, "hasCitation": False, "validCitationRate": 0.0 if source_count > 0 else 1.0}
    if source_count <= 0:
        return {"citationCount": len(citations), "hasCitation": True, "validCitationRate": 0.0}
    valid = sum(1 for index in citations if 1 <= index <= source_count)
    return {
        "citationCount": len(citations),
        "hasCitation": True,
        "validCitationRate": round(valid / len(citations), 4),
    }


def parse_judge_scores(raw: str) -> dict[str, Any] | None:
    if not raw or not raw.strip():
        return None
    text = raw.strip()
    start = text.find("{")
    end = text.rfind("}")
    if start < 0 or end <= start:
        return None
    try:
        payload = json.loads(text[start:end + 1])
    except json.JSONDecodeError:
        return None
    if not isinstance(payload, dict):
        return None
    faithfulness = payload.get("faithfulness")
    relevancy = payload.get("answerRelevancy", payload.get("answer_relevancy"))
    if not isinstance(faithfulness, (int, float)) or not isinstance(relevancy, (int, float)):
        return None
    if not (0.0 <= float(faithfulness) <= 1.0 and 0.0 <= float(relevancy) <= 1.0):
        return None
    return {
        "faithfulness": round(float(faithfulness), 4),
        "answerRelevancy": round(float(relevancy), 4),
        "reason": str(payload.get("reason", ""))[:200],
    }


def judge_generation(question: str, answer: str, contexts: list[str], timeout: int = 30) -> dict[str, Any] | None:
    """Optional LLM-as-a-Judge evaluator for Faithfulness & Answer Relevancy."""
    if os.getenv("RAG_EVAL_JUDGE_ENABLED", "").strip().lower() != "true":
        return None
    judge_url = os.getenv("RAG_EVAL_JUDGE_BASE_URL", "").strip().rstrip("/")
    judge_key = os.getenv("RAG_EVAL_JUDGE_API_KEY", "").strip()
    judge_model = os.getenv("RAG_EVAL_JUDGE_MODEL", "").strip()
    if not judge_url or not judge_model:
        return None
    endpoint = judge_url if judge_url.endswith("/chat/completions") else f"{judge_url}/chat/completions"
    context_text = "\n---\n".join(f"[{idx + 1}] {ctx}" for idx, ctx in enumerate(contexts)) if contexts else "(无参考资料)"
    prompt = (
        "你是严格的 RAG 评测裁判，请根据问题、参考资料和模型回答输出 JSON（不要输出 Markdown 代码块或多余说明）：\n"
        '{"faithfulness": 0.0到1.0, "answerRelevancy": 0.0到1.0, "reason": "不超过50字的简短依据"}\n'
        "评分标准：\n"
        "- faithfulness：回答中的事实陈述是否完全有参考资料支撑（无资料时正确拒答得 1.0，编造得 0.0）。\n"
        "- answerRelevancy：回答是否直接切题回应了用户问题。\n\n"
        f"问题：{question}\n\n参考资料：\n{context_text}\n\n模型回答：\n{answer}"
    )
    body = json.dumps({
        "model": judge_model,
        "temperature": 0,
        "messages": [{"role": "user", "content": prompt}],
    }, ensure_ascii=False).encode("utf-8")
    headers = {"Content-Type": "application/json; charset=utf-8", "Accept": "application/json"}
    if judge_key:
        headers["Authorization"] = f"Bearer {judge_key}"
    request = urllib.request.Request(endpoint, data=body, headers=headers, method="POST")
    try:
        with no_proxy_opener().open(request, timeout=timeout) as response:
            payload = json.loads(response.read().decode("utf-8"))
            content = payload["choices"][0]["message"]["content"]
            return parse_judge_scores(content)
    except Exception:
        return None


def keyword_coverage(answer: str, keywords: list[str]) -> float:
    if not keywords:
        return 1.0
    text = answer.lower()
    matched = sum(1 for keyword in keywords if keyword.lower() in text)
    return round(matched / len(keywords), 4)


def run_evidence(config: Any) -> dict[str, Any]:
    """Record reproducibility fingerprints, never configuration secrets or diffs."""
    repository = ROOT.parent
    def git(*args: str) -> bytes:
        return subprocess.check_output(["git", *args], cwd=repository, stderr=subprocess.DEVNULL)
    corpus = hashlib.sha256()
    for path in sorted((ROOT / "dataset").rglob("*")):
        if path.is_file() and "__pycache__" not in path.parts:
            corpus.update(path.relative_to(ROOT).as_posix().encode())
            corpus.update(path.read_bytes())
    try:
        revision = git("rev-parse", "HEAD").decode().strip()
        changes = hashlib.sha256(git("diff", "HEAD", "--no-ext-diff", "--binary"))
        for name in git("ls-files", "--others", "--exclude-standard", "-z").split(b"\0"):
            if name:
                path = repository / os.fsdecode(name)
                if path.is_file():
                    changes.update(name)
                    changes.update(path.read_bytes())
        change_digest = changes.hexdigest()
    except (OSError, subprocess.CalledProcessError):
        revision, change_digest = "UNAVAILABLE", "UNAVAILABLE"
    return {"metricVersion": 2, "revision": revision, "worktreeSha256": change_digest,
            "datasetSha256": corpus.hexdigest(),
            "configSha256": hashlib.sha256(json.dumps(config, sort_keys=True).encode()).hexdigest(),
            "generationAssessment": "keyword/refusal heuristics; human review required"}
