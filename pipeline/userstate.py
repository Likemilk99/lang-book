#!/usr/bin/env python3
"""Progress sync between the phone and the web version (docs/progress-sync.md).

The phone stays the source of truth: it writes its data only through UserData.
- The web version doesn't change data itself: each action (a review answer, «＋ учить», a day stat, the reading
  position) is appended here as an op with its time.
- At home the phone pulls the ops it hasn't applied (POST /state/pull), applies them through UserData in one
  transaction together with the number of the last applied op (in its `meta` table), then pushes a full snapshot of
  its data in the backup format (POST /state/push).
- The web version shows that snapshot with the ops the phone hasn't applied yet on top (GET /state).

Storage: books/.work/personal/state.db (ops) and state.json (the last snapshot) — personal data, not in git.

  python3 pipeline/userstate.py                 # what is stored: the snapshot's age and size, pending ops
  python3 pipeline/userstate.py --new-phone     # accept the next snapshot from another phone (a new phone)

One phone owns the snapshot: the first one that pushes. Another device with the same code (a second phone, the
Android emulator) gets 409 on push, so it can't replace the real phone's data that the web version shows.
"""
from __future__ import annotations

import json
import sqlite3
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from personal import WORK  # noqa: E402

DB_FILE = WORK / "state.db"
STATE_FILE = WORK / "state.json"

# Op kinds the phone can apply (data/ProgressSync.kt WebOp). A new kind needs a new app version: an older phone stops
# at an op it doesn't know (and applies it after the update), so the web version must not send it before that.
KINDS = ("review", "practice", "free", "speaking", "read", "progress", "save_word", "add_phrases", "delete_word", "grammar", "time")
GRAMMAR_LEVELS = ("A1", "A2", "B1", "B2")
# «Время занятий» kinds = StudyKind keys in data/StudyTimer.kt (ProgressSyncTest checks it).
STUDY_KINDS = ("review", "pairs", "grammar", "reading", "listening", "speaking", "chat")
MAX_TIME_OP_MS = 6 * 3_600_000  # one op carries the time of one day and kind since the last send
KEEP_APPLIED = 2000  # applied ops kept for checking what happened
DAY_MS = 86_400_000


def _s(x: object, limit: int) -> str:
    return x.strip()[:limit] if isinstance(x, str) else ""


def _int(x: object, lo: int, hi: int) -> int | None:
    return x if isinstance(x, int) and not isinstance(x, bool) and lo <= x <= hi else None


def _example(e: object) -> dict | None:
    if not isinstance(e, dict) or not _s(e.get("sentence"), 1000):
        return None
    return {"form": _s(e.get("form"), 120), "sentence": _s(e.get("sentence"), 1000),
            "sentenceRu": _s(e.get("sentenceRu"), 1000), "ru": _s(e.get("ru"), 300), "g": _s(e.get("g"), 300),
            "bookId": _s(e.get("bookId"), 100), "createdAt": _int(e.get("createdAt"), 0, 10 ** 14) or 0}


def clean_op(o: object, now_ms: int | None = None) -> dict | None:
    """Known fields of sane size only; None for anything the phone couldn't apply."""
    if not isinstance(o, dict) or o.get("kind") not in KINDS:
        return None
    now_ms = now_ms or int(time.time() * 1000)
    at = _int(o.get("at"), now_ms - 365 * DAY_MS, now_ms + DAY_MS)
    if at is None:
        return None
    kind = o["kind"]
    out: dict = {"kind": kind, "at": at}
    if kind in ("review", "practice", "delete_word"):
        out["key"] = _s(o.get("key"), 300)
        if not out["key"]:
            return None
    if kind == "review":
        grade, stage = _int(o.get("grade"), 0, 3), _int(o.get("stage"), -1, 1)
        if grade is None or stage is None:
            return None
        out |= {"grade": grade, "stage": stage}
    elif kind in ("practice", "free"):
        if not isinstance(o.get("correct"), bool):
            return None
        out["correct"] = o["correct"]
    elif kind == "read":
        n = _int(o.get("n"), 1, 1000)
        if n is None:
            return None
        out["n"] = n
    elif kind == "progress":
        book, chapter, sentence = _s(o.get("book"), 100), _int(o.get("chapter"), 0, 10_000), _int(o.get("sentence"), 0, 100_000)
        if not book or chapter is None or sentence is None:
            return None
        out |= {"book": book, "chapter": chapter, "sentence": sentence}
    elif kind == "save_word":
        c = o.get("card")
        if not isinstance(c, dict) or not _s(c.get("key"), 300) or not _s(c.get("word"), 300):
            return None
        examples = [e for e in map(_example, (c.get("examples") or [])[:20]) if e]
        out["card"] = {"key": _s(c["key"], 300), "word": _s(c["word"], 300), "lemma": _s(c.get("lemma"), 300),
                       "ru": _s(c.get("ru"), 500), "grammar": _s(c.get("grammar"), 300),
                       "sentence": _s(c.get("sentence"), 1000), "sentenceRu": _s(c.get("sentenceRu"), 1000),
                       "bookId": _s(c.get("bookId"), 100), "examples": examples}
        out["known"] = o.get("known") is True
    elif kind == "add_phrases":
        phrases = []
        for p in (o.get("phrases") or [])[:50]:
            if isinstance(p, dict) and _s(p.get("es"), 500):
                phrases.append({"id": _s(p.get("id"), 100), "es": _s(p["es"], 500), "ru": _s(p.get("ru"), 500)})
        if not phrases:
            return None
        out |= {"phrases": phrases, "label": _s(o.get("label"), 120) or "веб"}
    elif kind == "grammar":
        topic, level = _s(o.get("topic"), 100), o.get("level")
        total = _int(o.get("total"), 1, 50)
        right = _int(o.get("right"), 0, total) if total is not None else None
        if not topic or level not in GRAMMAR_LEVELS or right is None:
            return None
        shown = [x for x in (_s(i, 120) for i in (o.get("shown") or [])[:20]) if x]
        out |= {"topic": topic, "level": level, "right": right, "total": total, "shown": shown}
    elif kind == "time":
        study, ms = o.get("study"), _int(o.get("ms"), 1, MAX_TIME_OP_MS)
        if study not in STUDY_KINDS or ms is None:
            return None
        out |= {"study": study, "ms": ms}
    return out


def connect(path: Path | None = None) -> sqlite3.Connection:
    path = path or DB_FILE
    path.parent.mkdir(parents=True, exist_ok=True)
    db = sqlite3.connect(path)
    db.execute("CREATE TABLE IF NOT EXISTS ops(id INTEGER PRIMARY KEY AUTOINCREMENT, added INT, json TEXT)")
    return db


def add_ops(ops: list[dict], path: Path | None = None) -> list[int]:
    """Append cleaned ops; returns their ids (increasing — the phone applies them in this order)."""
    db = connect(path)
    try:
        with db:
            now = int(time.time() * 1000)
            return [db.execute("INSERT INTO ops(added, json) VALUES (?, ?)",
                               (now, json.dumps(o, ensure_ascii=False))).lastrowid for o in ops]
    finally:
        db.close()


def ops_after(after: int, limit: int = 5000, path: Path | None = None) -> list[dict]:
    db = connect(path)
    try:
        rows = db.execute("SELECT id, json FROM ops WHERE id > ? ORDER BY id LIMIT ?", (after, limit)).fetchall()
    finally:
        db.close()
    return [{"id": i, **json.loads(j)} for i, j in rows]


def last_op_id(path: Path | None = None) -> int:
    db = connect(path)
    try:
        return db.execute("SELECT COALESCE(MAX(id), 0) FROM ops").fetchone()[0]
    finally:
        db.close()


def load_state(path: Path | None = None) -> dict:
    f = path or STATE_FILE
    try:
        return json.loads(f.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {"applied": 0, "at": 0, "backup": None}


class OtherDevice(Exception):
    pass


def push(applied: int, backup: dict, device_at: int, device: str = "", db_path: Path | None = None,
         path: Path | None = None) -> None:
    """The phone's snapshot after it applied ops up to `applied`. Older applied ops are pruned.
    Raises OtherDevice when another phone owns the snapshot."""
    f = path or STATE_FILE
    owner = load_state(f).get("device") or ""
    if owner and device and owner != device:
        raise OtherDevice(owner)
    f.parent.mkdir(parents=True, exist_ok=True)
    tmp = f.with_suffix(".tmp")
    tmp.write_text(json.dumps({"applied": applied, "at": int(time.time() * 1000), "deviceAt": device_at,
                               "device": owner or device, "backup": backup}, ensure_ascii=False), encoding="utf-8")
    tmp.replace(f)
    db = connect(db_path)
    try:
        with db:
            db.execute("DELETE FROM ops WHERE id <= ? AND id <= (SELECT MAX(id) FROM ops) - ?", (applied, KEEP_APPLIED))
    finally:
        db.close()


def web_state(db_path: Path | None = None, path: Path | None = None) -> dict:
    """What the web version shows: the snapshot, which ops it already contains, and the ones still pending."""
    st = load_state(path)
    applied = st.get("applied", 0)
    return {"backup": st.get("backup"), "applied": applied, "at": st.get("at", 0), "deviceAt": st.get("deviceAt", 0),
            "pending": ops_after(applied, path=db_path)}


def forget_device(path: Path | None = None) -> None:
    f = path or STATE_FILE
    st = load_state(f)
    if st.get("device"):
        st["device"] = ""
        f.write_text(json.dumps(st, ensure_ascii=False), encoding="utf-8")


def main() -> None:
    if "--new-phone" in sys.argv:
        forget_device()
        print("The next phone that syncs becomes the owner of the snapshot.")
        return
    st = web_state()
    b = st["backup"] or {}
    age = (time.time() * 1000 - st["at"]) / 60_000 if st["at"] else None
    cards = len(b.get("words", []))
    print(("snapshot: none" if not b else f"snapshot: {cards} cards")
          + (f", {age:.0f} min ago" if age is not None else "")
          + f"; applied up to op {st['applied']}; pending {len(st['pending'])}")
    for o in st["pending"][-10:]:
        print("  ", o)


if __name__ == "__main__":
    main()
