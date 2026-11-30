#!/usr/bin/env python3
"""«Проверить перевод»: the learner doubts a card's Russian translation during review → the Mac re-checks it.

  python3 pipeline/wordcheck.py           # list the checks that changed a translation (to move into the dictionary)
  python3 pipeline/wordcheck.py --all     # every check, also «ok»

How it works (docs/review.md, «Проверка перевода»):
- The phone sends the card (dictionary form, current translation, grammar, a few examples) to
  POST /words/check on pipeline/server.py; the answer comes back over the WebSocket (`check.done`).
- The model says whether the translation is right and leads with the most frequent meaning in Spain:
  verdict ok | incomplete | wrong, plus the corrected translation and a one-line reason in Russian.
- Each (card, translation) pair is checked once: the cache is books/.work/word-checks.json, which is also
  the list of fixes to move into pipeline/vocab_fixes.json or assets/lemmas.json before a release.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
CACHE = ROOT / "books" / ".work" / "word-checks.json"

sys.path.insert(0, str(HERE))
import llm  # noqa: E402

VERDICTS = ("ok", "incomplete", "wrong")

SCHEMA = {
    "type": "object",
    "properties": {
        "verdict": {"type": "string", "enum": list(VERDICTS)},
        "ru": {"type": "string"},
        "note": {"type": "string"},
    },
    "required": ["verdict", "ru", "note"],
}

SYSTEM = """You check Spanish→Russian dictionary translations on review cards of a Russian-speaking learner
(A0–A1) who lives in Spain and wants to speak in everyday situations. Spanish is Peninsular (Spain).

A card is a dictionary entry: a word in its dictionary form (or a fixed phrase) and its Russian translation.
The examples come from the books and chats where the learner met the word; their translations are contextual.

Verdict:
- "ok": the translation is correct and its first meaning is the one people in Spain use most. Do NOT change a
  correct translation for style or a synonym — then `ru` repeats it exactly and `note` is "".
- "incomplete": correct, but the most frequent meaning in Spain is missing or not first
  (e.g. «tiempo — погода» → «время; погода»).
- "wrong": incorrect — a different word or part of speech, a contextual form instead of the dictionary one
  («руку» for «mano»), a meaning used in Latin America but not in Spain, a false friend.

`ru` (when not ok): the dictionary translation in the app's style — the most frequent meaning in Spain first,
then at most two more, separated by "; ", short, lowercase, no Spanish. Nouns in the nominative singular,
verbs in the infinitive, adjectives in the masculine. A short clarification in brackets is fine
(«вкусный (о еде)»). For a phrase: the natural Russian equivalent of how it is used.
If the meaning in the examples is not the most frequent one, keep the most frequent first and add the
example's meaning after it.
`note`: one short sentence in Russian on what was wrong or missing; "" when ok."""


def cache_key(it: dict) -> str:
    """One check per card word and translation: a fixed translation is a new question."""
    return hashlib.sha1(f"{it['kind']}|{it['word'].strip().lower()}|{it['ru'].strip()}".encode()).hexdigest()[:16]


def load() -> dict[str, dict]:
    return json.loads(CACHE.read_text(encoding="utf-8")) if CACHE.exists() else {}


def save(results: dict[str, dict]) -> None:
    CACHE.parent.mkdir(parents=True, exist_ok=True)
    tmp = CACHE.with_suffix(".tmp")
    tmp.write_text(json.dumps(results, ensure_ascii=False, indent=1), encoding="utf-8")
    tmp.replace(CACHE)


def _s(x: object, limit: int) -> str:
    return x.strip()[:limit] if isinstance(x, str) else ""


def clean_item(x: object) -> dict | None:
    """A card from the phone (contract: data/WordChecks.kt CheckItem), or None if it is not one."""
    if not isinstance(x, dict):
        return None
    key, word, ru = _s(x.get("key"), 120), _s(x.get("word"), 200), _s(x.get("ru"), 300)
    kind = x.get("kind") if x.get("kind") in ("word", "phrase") else None
    if not key or not word or not ru or kind is None:
        return None
    examples = []
    for e in x.get("examples") or []:
        if isinstance(e, dict) and _s(e.get("es"), 400):
            examples.append({"es": _s(e.get("es"), 400), "ru": _s(e.get("ru"), 400)})
    return {"key": key, "word": word, "ru": ru, "kind": kind, "lemma": _s(x.get("lemma"), 200),
            "grammar": _s(x.get("grammar"), 200), "examples": examples[:4]}


def prompt_for(it: dict) -> str:
    lines = [f"Card ({'phrase' if it['kind'] == 'phrase' else 'word'}): {it['word']}",
             f"Current Russian translation: {it['ru']}"]
    if it.get("grammar"):
        lines.append(f"Grammar note on the card: {it['grammar']}")
    if it.get("examples"):
        lines.append("Examples where the learner met it:")
        lines += [f"- {e['es']}" + (f" — {e['ru']}" if e.get("ru") else "") for e in it["examples"]]
    lines.append("\nCheck the translation.")
    return "\n".join(lines)


def check(it: dict, backend: llm.Backend | None, model: str = "opus", effort: str = "low") -> dict:
    return llm.json_call(backend, prompt_for(it), SYSTEM, SCHEMA, model, effort)


def make_result(it: dict, out: dict) -> dict:
    """The model's answer → the cached result. A local model may skip keys: tolerate it."""
    verdict = out.get("verdict") if out.get("verdict") in VERDICTS else "ok"
    new = _s(out.get("ru"), 300)
    if verdict == "ok" or not new or new == it["ru"]:
        verdict, new = "ok", it["ru"]
    return {"word": it["word"], "kind": it["kind"], "ru": it["ru"], "verdict": verdict, "newRu": new,
            "note": _s(out.get("note"), 400) if verdict != "ok" else "", "at": int(time.time())}


def reply(it: dict, r: dict) -> dict:
    """What the phone gets (WS `check.done` and POST /words/check results)."""
    return {"key": it["key"], "ru": it["ru"], "verdict": r["verdict"], "newRu": r["newRu"], "note": r.get("note", "")}


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--all", action="store_true", help="also the checks that kept the translation")
    args = ap.parse_args()
    rows = sorted(load().values(), key=lambda r: r.get("at", 0))
    shown = [r for r in rows if args.all or r["verdict"] != "ok"]
    for r in shown:
        mark = {"ok": "✓", "incomplete": "＋", "wrong": "✗"}.get(r["verdict"], "?")
        line = f"{mark} {r['word']}: {r['ru']}"
        if r["verdict"] != "ok":
            line += f" → {r['newRu']}" + (f"  ({r['note']})" if r.get("note") else "")
        print(line)
    print(f"\nChecks: {len(rows)}, changed: {sum(r['verdict'] != 'ok' for r in rows)}. Cache: {CACHE}")


if __name__ == "__main__":
    main()
