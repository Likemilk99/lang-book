#!/usr/bin/env python3
"""Сервер «Мои фразы» в домашней сети: телефон сам находит Mac и присылает записи на перевод — без кабеля.

  python3 pipeline/server.py              # запустить (Ctrl+C — остановить)
  python3 pipeline/server.py --level A0   # переводить проще (по умолчанию A1)
  python3 pipeline/server.py --new-code   # сменить код для телефона
  python3 pipeline/server.py --llm local  # писать тексты локальной моделью (Ollama), даже если есть Claude

Runs on macOS and Windows (launchers: `Lectura Server.command`, `Lectura Server.bat`).
- Texts (translations, the conversation partner) come from Claude Code if it is installed and logged in,
  otherwise from a local model in Ollama (pipeline/llm.py).
- The server's own voice (Qwen3-TTS) needs MLX, i.e. a Mac with Apple silicon. Elsewhere the phone reads
  everything with its system voice.

Как устроено:
- Mac объявляет себя в сети через Bonjour (`dns-sd`, встроен в macOS) как _lectura._tcp — телефон
  находит его сам, когда вы дома в той же сети Wi-Fi. Если роутер не пропускает Bonjour, в приложении
  можно указать адрес вручную (он печатается при запуске).
- Телефон держит WebSocket /ws, пока открыта вкладка «Говорить»: сервер присылает статус
  (очередь, что сейчас делает) и «готово» по каждой записи — кружок в приложении зелёный/жёлтый/красный.
- POST /sync — телефон присылает ждущие записи, получает готовые переводы; новые встают в очередь.
  GET /audio/<имя> — озвучка фраз.
- Перевод и озвучка — тот же код и тот же кэш, что у personal.py (books/.work/personal), поэтому
  ничего не переводится дважды и personal.py через adb остаётся запасным путём.
- Без кода (печатается при запуске, хранится в books/.work/personal/server.json) сервер не отвечает:
  иначе любой в той же сети Wi-Fi мог бы тратить вашу подписку Claude.
- «Живой разговор» (pipeline/chat.py): POST /chat/start и /chat/<id>/say — реплика ученика, ответ
  персонажа стримится по тому же WebSocket (chat.delta, chat.sentence), а с голосом Mac каждое
  предложение озвучивается сразу (chat.audio → GET /chat/audio/<имя>.wav). Пока идёт разговор,
  фоновая озвучка «Моих фраз» ждёт: MLX один, и разговор важнее.
- «Проверить перевод» (pipeline/wordcheck.py): POST /words/check — карточки из повторения, в переводе
  которых ученик сомневается; ответ (верно / исправленный перевод) приходит по WebSocket (check.done).

- Веб-версия (web/, docs/web.md): GET / — страница (собирается при запуске, нужен Node), вход по тому же коду
  через POST /web/login → cookie, дальше те же /chat/* и /ws.
- POST /crash — crash report from the phone (plain text, ≤ 256 KB, CrashReports.kt): saved to books/.work/crashes/,
  one line «💥 …» in the console (docs/build-and-release.md).

ЛИЧНЫЕ ДАННЫЕ: всё лежит только в books/.work/personal (не в git) и на телефоне.
"""
from __future__ import annotations

import argparse
import asyncio
import errno
import hashlib
import hmac
import json
import os
import platform
import re
import secrets
import shutil
import signal
import socket
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
MLX = sys.platform == "darwin" and platform.machine() == "arm64"   # the server voice (Qwen3-TTS) needs MLX
AUDIO_VENV = HERE / ".cache" / "audio-venv"
SERVER_VENV = HERE / ".cache" / "server-venv"
sys.path.insert(0, str(HERE))

import llm  # noqa: E402  (standard library only)

PORT = 8765
SERVICE = "_lectura._tcp"
NAME_RE = re.compile(r"^[A-Za-z0-9_-]{1,80}$")
PROTOCOL = 1
CHAT_ID_RE = re.compile(r"^[a-f0-9]{8,32}$")
CHAT_IDLE_CLOSE = 15 * 60     # процесс claude простаивающего разговора закрываем (история остаётся)
CHAT_FORGET = 3 * 60 * 60     # совсем забываем разговор
CHAT_QUIET = 120              # столько секунд после реплики фоновая озвучка «Моих фраз» не трогает MLX


def venv_python(venv: Path) -> Path:
    return venv / ("Scripts/python.exe" if os.name == "nt" else "bin/python")


def ensure_venv(want_audio: bool) -> None:
    """Restart inside a venv with the server's dependencies.
    Mac with Apple silicon + voice: the audio venv of audio.py (mlx-audio; needs uv) plus aiohttp.
    Otherwise (Windows, Intel Mac, --no-audio without that venv): a small venv with aiohttp (+ zeroconf)."""
    if Path(sys.prefix).resolve() in (AUDIO_VENV.resolve(), SERVER_VENV.resolve()):
        return
    venv, deps = SERVER_VENV, ["aiohttp"] + ([] if sys.platform == "darwin" else ["zeroconf"])
    if MLX and (want_audio or venv_python(AUDIO_VENV).exists()):
        if venv_python(AUDIO_VENV).exists() or shutil.which("uv"):
            venv, deps = AUDIO_VENV, ["aiohttp"]
        else:
            print("⚠️  Для голоса Mac нужен uv (brew install uv) — пока без него, фразы прочитает телефон.")
    py = venv_python(venv)
    if not py.exists():
        if venv == AUDIO_VENV:
            print("📦 Готовлю окружение озвучки (один раз, несколько минут)…", flush=True)
            subprocess.run([sys.executable, str(HERE / "audio.py"), "--voices"], check=True)
        else:
            print("📦 Готовлю окружение сервера (один раз)…", flush=True)
            subprocess.run([sys.executable, "-m", "venv", str(venv)], check=True)
    imports = ", ".join(d for d in deps)
    if subprocess.run([str(py), "-c", f"import {imports}"], capture_output=True).returncode:
        print("📦 Ставлю", " ".join(deps), flush=True)
        if shutil.which("uv"):
            subprocess.run(["uv", "pip", "install", "-q", "--python", str(py), *deps], check=True)
        else:
            subprocess.run([str(py), "-m", "pip", "install", "-q", "--disable-pip-version-check", *deps], check=True)
    if os.name == "nt":  # no real exec on Windows: run the child and wait for it in the same window
        child = subprocess.Popen([str(py), __file__, *sys.argv[1:]])
        while True:
            try:
                sys.exit(child.wait())
            except KeyboardInterrupt:
                continue  # Ctrl+C reaches the child too; wait for it to stop
    os.execv(str(py), [str(py), __file__, *sys.argv[1:]])


def keep_awake() -> None:
    """Windows: don't let the computer go to sleep while the server runs (on the Mac: caffeinate in the launcher)."""
    if sys.platform == "win32":
        import ctypes

        ctypes.windll.kernel32.SetThreadExecutionState(0x80000000 | 0x00000001)  # ES_CONTINUOUS | ES_SYSTEM_REQUIRED


def drop_stale_dns_sd(port: int) -> None:
    """Stop «dns-sd -R Lectura …» left over from servers killed without cleanup: they keep announcing a dead
    address that the phone may pick. Stale = registered for our port (the port is ours now) or for a port
    nobody listens on."""
    r = subprocess.run(["pgrep", "-f", f"^dns-sd -R Lectura .* {SERVICE} local [0-9]+$"], capture_output=True,
                       text=True)
    for pid in r.stdout.split():
        cmd = subprocess.run(["ps", "-o", "command=", "-p", pid], capture_output=True, text=True).stdout.split()
        if not cmd or not cmd[-1].isdigit():
            continue
        other = int(cmd[-1])
        if other != port:
            with socket.socket() as s:
                s.settimeout(0.5)
                if s.connect_ex(("127.0.0.1", other)) == 0:
                    continue  # another live server: leave its announcement alone
        subprocess.run(["kill", pid], capture_output=True)
        log(f"🧹 убрал старое объявление в сети (порт {other})")


async def advertise(name: str, port: int):
    """Announce _lectura._tcp in the local network (the phone finds the server by it).
    macOS: the built-in dns-sd. Elsewhere: python-zeroconf. Returns a stop() coroutine function."""
    if sys.platform == "darwin":
        drop_stale_dns_sd(port)
        p = subprocess.Popen(["dns-sd", "-R", name, SERVICE, "local", str(port)],
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

        async def stop_dns_sd() -> None:
            p.terminate()
        return stop_dns_sd
    try:
        from zeroconf import IPVersion, ServiceInfo
        from zeroconf.asyncio import AsyncZeroconf

        ip = local_ip()
        info = ServiceInfo(f"{SERVICE}.local.", f"{name}.{SERVICE}.local.", port=port,
                           addresses=[socket.inet_aton(ip)], server=f"{socket.gethostname().split('.')[0]}.local.")
        zc = AsyncZeroconf(ip_version=IPVersion.V4Only, interfaces=[ip])
        await zc.async_register_service(info)
    except Exception as e:  # noqa: BLE001 — the address can still be typed in the app
        log(f"⚠️  объявить сервер в сети не получилось ({e!r}); укажите адрес в приложении вручную")

        async def nothing() -> None:
            pass
        return nothing

    async def stop_zeroconf() -> None:
        await zc.async_unregister_service(info)
        await zc.async_close()
    return stop_zeroconf


def clear_mlx_cache() -> None:
    """Сбросить кэш буферов MLX. TTS и Whisper вместе на 16 ГБ без этого замедляют друг друга в 3–5 раз
    (замер: TTS предложения 4 с → 18 с после первого распознавания Whisper)."""
    try:
        import mlx.core as mx

        mx.clear_cache()
    except Exception:  # noqa: BLE001 — старый mlx: просто без очистки
        pass


def log(msg: str) -> None:
    print(time.strftime("%H:%M:%S"), msg, flush=True)


def local_ip() -> str:
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("192.168.0.1", 9))  # пакетов не шлёт — только выбирает интерфейс
            return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"


def _s(x: object, limit: int) -> str:
    return x.strip()[:limit] if isinstance(x, str) else ""


def clean_topic(t: object) -> dict | None:
    """Тема разговора с телефона: только известные поля и разумной длины."""
    if not isinstance(t, dict):
        return None
    goals = []
    for g in t.get("goals") or []:
        if isinstance(g, dict) and _s(g.get("id"), 40) and _s(g.get("ru"), 200):
            goals.append({"id": _s(g["id"], 40), "ru": _s(g["ru"], 200)})
    out = {"title": _s(t.get("title"), 120), "scene": _s(t.get("scene"), 1500), "role": _s(t.get("role"), 300),
           "gender": t.get("gender") if t.get("gender") in ("m", "f") else "f", "usted": bool(t.get("usted")),
           "goals": goals[:8],
           "vocab": [v for v in t.get("vocab") or [] if isinstance(v, str) and re.fullmatch(r"[a-z-]{1,40}", v)][:8]}
    # Target words of a suggested topic («Для вас»): the conversation is built to teach them.
    out["targets"] = [{"es": _s(w.get("es"), 60), "ru": _s(w.get("ru"), 100)} for w in (t.get("targets") or [])[:10]
                      if isinstance(w, dict) and _s(w.get("es"), 60)]
    # The topic id keys the scene history; every custom topic («Своя тема», id "custom") gets its own by its text.
    tid = _s(t.get("id"), 40)
    if not re.fullmatch(r"[a-z0-9-]{1,40}", tid) or tid == "custom":
        tid = "custom-" + hashlib.sha1((out["title"] + "|" + out["scene"]).encode()).hexdigest()[:8]
    out["id"] = tid
    return out if out["title"] or out["scene"] else None


def clean_about(a: object) -> list[dict]:
    out = []
    for x in a if isinstance(a, list) else []:
        if isinstance(x, dict) and _s(x.get("q"), 200) and _s(x.get("a"), 600):
            out.append({"q": _s(x["q"], 200), "a": _s(x["a"], 600)})
    return out[:40]


def clean_history(h: object) -> list[dict]:
    out = []
    for x in h if isinstance(h, list) else []:
        if isinstance(x, dict) and isinstance(x.get("reply"), str):
            out.append({"user": _s(x.get("user"), 1000), "reply": _s(x["reply"], 1000)})
    return out[-40:]


def valid_entry(e: object) -> bool:
    return (isinstance(e, dict) and isinstance(e.get("id"), int) and e.get("kind") in ("about", "phrase")
            and isinstance(e.get("ru"), str) and 0 < len(e["ru"].strip()) <= 1000
            and isinstance(e.get("ref", ""), str) and len(e.get("ref", "")) <= 60
            and isinstance(e.get("question", ""), str) and len(e.get("question", "")) <= 300)


class Hub:
    """Очередь записей, один рабочий поток (MLX и claude по очереди) и рассылка статуса."""

    def __init__(self, level: str, model: str, effort: str, audio: bool, chat_model: str = "sonnet",
                 chat_effort: str = "low", backend: llm.Backend | None = None):
        import personal

        self.p = personal
        self.backend = backend
        self.chats: dict = {}
        self.chat_model, self.chat_effort = chat_model, chat_effort
        self.chat_quiet_until = 0.0
        self.profile_lock = asyncio.Lock()
        self.chat_audio = personal.WORK / "chat-audio"
        self.last_tts = 0.0
        self.level, self.model, self.effort, self.audio = level, model, effort, audio
        self.results: dict[str, dict] = personal.load_results()
        self.queue: list[dict] = []
        self.current: dict | None = None
        self.phase = ""
        self.clients: set = set()
        self.pool = ThreadPoolExecutor(max_workers=1, thread_name_prefix="work")  # один поток: MLX не любит чужие
        self.engine = None
        self.wake = asyncio.Event()
        # «Проверить перевод» (pipeline/wordcheck.py): cached answers, checks in flight, at most two at a time.
        import wordcheck

        self.wc = wordcheck
        self.checks: dict[str, dict] = wordcheck.load()
        self.checking: set[str] = set()
        self.check_slots = asyncio.Semaphore(2)

    # ---------------------------------------------------------------- состояние

    def ready(self, e: dict) -> dict | None:
        """Готовый результат: переведено и (если нужна озвучка) все файлы на месте."""
        r = self.results.get(self.p.entry_key(e))
        if r is None:
            return None
        if self.audio and any(not (self.p.AUDIO / f"{name}.m4a").exists() for name, _, _ in self.p.clips_for([r])):
            return None
        return r

    def status(self) -> dict:
        cur = self.current
        return {"type": "status", "queue": len(self.queue) + (1 if cur else 0), "busy": bool(cur or self.phase),
                "phase": self.phase, "current": (cur or {}).get("ru", "")[:80]}

    async def broadcast(self, msg: dict) -> None:
        for ws in list(self.clients):
            try:
                await ws.send_json(msg)
            except Exception:  # noqa: BLE001 — отвалившийся клиент уберёт его обработчик
                self.clients.discard(ws)

    async def set_phase(self, phase: str) -> None:
        self.phase = phase
        await self.broadcast(self.status())

    # ---------------------------------------------------------------- приём записей

    async def submit(self, entries: list[dict]) -> list[dict]:
        """Готовые результаты для присланных записей; недостающие — в очередь."""
        out, added = [], 0
        queued = {self.p.entry_key(e) for e in self.queue} | ({self.p.entry_key(self.current)} if self.current else set())
        for e in entries:
            r = self.ready(e)
            if r is not None:
                out.append(r)
            elif self.p.entry_key(e) not in queued:
                self.queue.append(e)
                queued.add(self.p.entry_key(e))
                added += 1
        if added:
            log(f"📥 новых записей: {added}, в очереди: {len(self.queue)}")
            self.wake.set()
            await self.broadcast(self.status())
        return out

    # ---------------------------------------------------------------- «Проверить перевод»

    def check_submit(self, items: list[dict]) -> tuple[list[dict], list[str]]:
        """Ready answers for the cards; the others start checking and come later as WS `check.done`."""
        out, pending = [], []
        for it in items:
            ck = self.wc.cache_key(it)
            r = self.checks.get(ck)
            if r is not None:
                out.append(self.wc.reply(it, r))
                continue
            pending.append(it["key"])
            if ck not in self.checking:
                self.checking.add(ck)
                asyncio.create_task(self.check_one(it, ck))
        return out, pending

    async def check_one(self, it: dict, ck: str) -> None:
        try:
            async with self.check_slots:
                # A local model answers one request at a time: the conversation goes first.
                while self.backend is not None and self.backend.kind == "local" and time.time() < self.chat_quiet_until:
                    await asyncio.sleep(5)
                log(f"🔎 проверяю перевод: {it['word']} — {it['ru'][:60]}")
                out = await asyncio.to_thread(self.wc.check, it, self.backend, self.model, "low")
            r = self.checks[ck] = self.wc.make_result(it, out)
            self.wc.save(self.checks)
            log(f"   {'✓ верно' if r['verdict'] == 'ok' else '✏️  ' + r['newRu']}")
            await self.broadcast({"type": "check.done", **self.wc.reply(it, r)})
        except Exception as err:  # noqa: BLE001 — one card must not bring the server down
            log(f"❌ проверка перевода: {it['word']} — {err}")
            await self.broadcast({"type": "check.error", "key": it["key"], "ru": it["ru"], "text": str(err)[:200]})
        finally:
            self.checking.discard(ck)

    # ---------------------------------------------------------------- работа

    async def run(self) -> None:
        loop = asyncio.get_running_loop()
        if self.audio:
            await self.set_phase("готовлю голос")
            try:
                await loop.run_in_executor(self.pool, self.load_engine)
                log("🎙️  голос загружен")
            except (Exception, SystemExit) as e:  # noqa: BLE001 — без озвучки сервер всё равно переводит
                log(f"⚠️  озвучка недоступна ({e}); фразы будут читаться системным голосом")
                self.audio = False
            await self.set_phase("")
        if self.backend is not None and self.backend.kind == "local":
            await self.set_phase("загружаю модель")
            await loop.run_in_executor(None, llm.warm_up, self.backend)
            log("🦙 локальная модель загружена")
            await self.set_phase("")
        while True:
            if not self.queue:
                self.wake.clear()
                await self.wake.wait()
                continue
            e = self.current = self.queue.pop(0)
            key = self.p.entry_key(e)
            try:
                if key not in self.results:
                    # A local model answers one request at a time: the conversation goes first.
                    while self.backend is not None and self.backend.kind == "local" and time.time() < self.chat_quiet_until:
                        await self.set_phase("жду конца разговора")
                        await asyncio.sleep(5)
                    await self.set_phase("перевожу")
                    log(f"✍️  {e['ru'][:70]}")
                    # Перевод — это claude, не MLX: в общем пуле потоков, чтобы не задерживать озвучку разговора.
                    out = await loop.run_in_executor(
                        None, self.p.translate, e, self.level, self.model, self.effort, self.backend)
                    self.results[key] = self.p.make_result(e, out)
                    self.p.save_results(self.results)
                    for ph in self.results[key]["phrases"]:
                        log(f"   → {ph['es']}")
                if self.audio:
                    while time.time() < self.chat_quiet_until:  # идёт разговор — MLX нужен ему
                        await self.set_phase("жду конца разговора")
                        await asyncio.sleep(5)
                    await self.set_phase("озвучиваю")
                    await loop.run_in_executor(self.pool, self.voice)
                self.current = None
                self.phase = ""
                await self.broadcast({"type": "done", "inboxId": e["id"]})
                log(f"✅ готово: {e['ru'][:70]}")
            except Exception as err:  # noqa: BLE001 — одна запись не должна ронять сервер
                log(f"❌ не получилось: {e['ru'][:70]} — {err}")
                self.current = None
                self.phase = ""
                await self.broadcast({"type": "error", "inboxId": e["id"], "text": str(err)[:200]})
            await self.broadcast(self.status())

    def load_engine(self) -> None:
        import audio

        audio.make_voices()
        self.engine = audio.Engine()
        # Прогрев: первая генерация каждым голосом и первое распознавание Whisper в разы медленнее
        # (компиляция, загрузка модели) — пусть это будет не реплика разговора.
        for v in ("f2", "m2"):
            wav = self.engine.tts("Hola, ¿qué tal?", v)
        self.engine.stt(wav)
        clear_mlx_cache()
        self.last_tts = time.time()

    def voice(self) -> None:
        """Все клипы всех результатов (готовые пропускаются по кэшу, лишние удаляются — как в personal.py)."""
        import audio

        audio.voice_set(self.engine, self.p.clips_for(list(self.results.values())), self.p.AUDIO,
                        self.p.AUDIO.parent.name + "-" + self.p.AUDIO.name)
        clear_mlx_cache()


    # ---------------------------------------------------------------- «Живой разговор»

    async def chat_event(self, chat: str, ev: dict) -> None:
        await self.broadcast({**ev, "type": "chat." + ev["type"], "chat": chat})

    def chat_turn_events(self, chat, audio: bool, whisper: bool):
        """Колбэк для ChatSession.say: пересылает дельты на телефон и ставит предложения в озвучку."""
        async def on_event(ev: dict) -> None:
            self.chat_quiet_until = time.time() + CHAT_QUIET
            await self.chat_event(chat.id, ev)
            if ev["type"] == "sentence" and audio and self.audio:
                asyncio.create_task(self.chat_tts(chat, ev["turn"], ev["seq"], ev["text"], whisper))
        return on_event

    async def chat_tts(self, chat, turn: int, seq: int, text: str, whisper: bool) -> None:
        """Озвучить одно предложение реплики голосом Mac. Задачи идут в один поток MLX по порядку."""
        loop = asyncio.get_running_loop()
        voice = "m2" if chat.topic.get("gender") == "m" else "f2"
        name = f"{chat.id}-{turn}-{seq}"
        try:
            res = await loop.run_in_executor(self.pool, self.synth, chat, turn, name, text, voice, whisper)
        except Exception as err:  # noqa: BLE001 — телефон прочитает это предложение своим голосом
            log(f"❌ озвучка реплики: {err}")
            await self.chat_event(chat.id, {"type": "audio_error", "turn": turn, "seq": seq, "text": str(err)[:200]})
            return
        if res is None:  # ученик уже ответил — старую реплику не озвучиваем
            return
        ms, errors = res
        log(f"   🔊 {ms} мс{' (Whisper: ошибок ' + str(errors) + ')' if whisper else ''}: {text[:60]}")
        await self.chat_event(chat.id, {"type": "audio", "turn": turn, "seq": seq, "name": name, "ms": ms,
                                        "whisper": whisper, "errors": errors})

    def synth(self, chat, turn: int, name: str, text: str, voice: str, whisper: bool):
        import numpy as np
        import soundfile as sf

        import audio

        if chat.turn != turn or chat.closed:
            return None
        t0 = time.time()
        errors = -1
        if whisper:
            wav, errors, _ = self.engine.segment(text, voice, attempts=3)
        else:
            wav = audio.trim(self.engine.tts(text, voice))
        clear_mlx_cache()
        voiced = wav[np.abs(wav) > 1e-3]
        if len(voiced):
            wav = wav * (0.1 / np.sqrt(np.mean(voiced ** 2)))  # ровная громкость, как в audio.encode
        wav = np.clip(wav, -0.98, 0.98)
        self.chat_audio.mkdir(parents=True, exist_ok=True)
        tmp = self.chat_audio / f"{name}.part"
        sf.write(tmp, wav, audio.SR, subtype="PCM_16", format="WAV")  # WAV: без перекодирования — быстрее
        tmp.rename(self.chat_audio / f"{name}.wav")
        self.last_tts = time.time()
        return int((time.time() - t0) * 1000), errors

    async def chat_warmup(self, voice: str) -> None:
        """Голос давно молчал — прогреть, пока модель пишет первую реплику. После простоя (особенно
        когда память занята другими программами) первая фраза озвучивалась до 20 с вместо 3–4."""
        if not self.audio or self.engine is None or time.time() - self.last_tts < 60:
            return
        self.last_tts = time.time()

        def warm() -> None:
            self.engine.tts("Vale.", voice)
            clear_mlx_cache()

        try:
            await asyncio.get_running_loop().run_in_executor(self.pool, warm)
        except Exception as err:  # noqa: BLE001
            log(f"⚠️  прогрев голоса: {err}")

    async def chat_close(self, cid: str, forget: bool, profile: bool = False) -> None:
        """profile: the conversation is over (the phone ended it, or it was forgotten) — update the learner
        profile from it in the background."""
        chat = self.chats.get(cid)
        if chat is None:
            return
        if profile and forget and sum(1 for t in chat.turns if t.get("user") != "[START]") >= 2:
            asyncio.create_task(self.profile_update(cid))
        await chat.close()
        if forget:
            chat.closed = True
            self.chats.pop(cid, None)
            for f in self.chat_audio.glob(f"{cid}-*"):
                f.unlink(missing_ok=True)

    async def profile_update(self, cid: str) -> None:
        """One model call after a conversation (pipeline/learner.py): typical mistakes, what works, what to push.
        A local model answers one request at a time, so it waits while a conversation is going on."""
        import learner

        async with self.profile_lock:
            while self.backend is not None and self.backend.kind == "local" and time.time() < self.chat_quiet_until:
                await asyncio.sleep(10)
            try:
                prof = await asyncio.to_thread(learner.update_profile, cid, self.backend, self.model, self.effort)
            except Exception as err:  # noqa: BLE001 — the next conversation just keeps the old profile
                log(f"⚠️  профиль ученика не обновлён: {err}")
                return
            if prof:
                log("🧠 профиль ученика обновлён: "
                    + ("; ".join(m["ru"] or m["pattern"] for m in prof["mistakes"]) or "без типичных ошибок"))

    async def chat_janitor(self) -> None:
        for f in self.chat_audio.glob("*"):  # остатки прошлого запуска
            f.unlink(missing_ok=True)
        while True:
            await asyncio.sleep(60)
            now = time.time()
            for cid, chat in list(self.chats.items()):
                if now - chat.used > CHAT_FORGET:
                    await self.chat_close(cid, forget=True, profile=True)
                    log(f"💬 разговор {cid} забыт")
                elif chat.alive and now - chat.used > CHAT_IDLE_CLOSE and not chat.lock.locked():
                    await chat.close()


# -------------------------------------------------------------------- web version (web/, docs/web.md)

WEB = HERE.parent / "web"
WEB_DIST = WEB / "dist"
# The browser can't put the code into a header of a WebSocket or an <audio src>, so after «Войти» it rides in
# an HttpOnly cookie. SameSite=Strict: other sites can't make the browser send it.
WEB_COOKIE = "lectura"
# Served without the code: the page itself holds no data.
WEB_PUBLIC = ("/", "/index.html", "/favicon.svg", "/web/login")


def web_sources() -> list[Path]:
    files = [WEB / n for n in ("package.json", "package-lock.json", "index.html", "vite.config.ts", "svelte.config.js")]
    return [f for f in files + [*(WEB / "src").rglob("*"), *(WEB / "public").rglob("*")] if f.is_file()]


def ensure_web() -> None:
    """Build web/dist when the sources are newer (needs Node). Without Node the server works for the phone as before."""
    if not (WEB / "package.json").exists():
        return
    index = WEB_DIST / "index.html"
    newest = max((f.stat().st_mtime for f in web_sources()), default=0)
    if index.exists() and index.stat().st_mtime >= newest:
        return
    npm = shutil.which("npm")
    if not npm:
        print("ℹ️  Веб-версия не собрана: нужен Node.js (https://nodejs.org). Телефон работает как обычно.", flush=True)
        return
    print("🔧 Собираю веб-версию…", flush=True)
    lock = WEB / "node_modules" / ".package-lock.json"
    if not lock.exists() or lock.stat().st_mtime < (WEB / "package-lock.json").stat().st_mtime:
        r = subprocess.run([npm, "ci", "--no-audit", "--no-fund"], cwd=WEB, capture_output=True, text=True)
        if r.returncode:
            print(f"⚠️  npm ci не удался — веб-версии не будет:\n{(r.stderr or r.stdout)[-1500:]}", flush=True)
            return
    r = subprocess.run([npm, "run", "build"], cwd=WEB, capture_output=True, text=True)
    if r.returncode:
        print(f"⚠️  Веб-версия не собралась:\n{(r.stderr or r.stdout)[-1500:]}", flush=True)


def stored_about() -> list[dict]:
    """«Обо мне» answers translated on this computer (personal.py results), the latest per question. The web version
    has no inbox of its own; the phone keeps sending its answers itself."""
    from personal import load_results

    latest: dict[str, dict] = {}
    for r in load_results().values():
        if r.get("kind") == "about" and r.get("ref") and r.get("ru"):
            if r["ref"] not in latest or r.get("inboxId", 0) > latest[r["ref"]].get("inboxId", 0):
                latest[r["ref"]] = r
    return clean_about([{"q": r.get("question") or r["ref"], "a": r["ru"]} for r in latest.values()])


def about_of(body: dict) -> list[dict]:
    """The phone sends «about» (maybe empty); a request without the key (the web version) gets the stored answers."""
    if "about" in body:
        return clean_about(body.get("about"))
    try:
        return stored_about()
    except Exception as err:  # noqa: BLE001 — a broken results.json must not break a conversation
        log(f"⚠️  «Обо мне»: {err}")
        return []


def vocab_words(level: str, themes: list[str]) -> list[dict]:
    """Words of the topic's vocab themes at the chat level (the 4th hint step), like HintPanel on the phone."""
    from chat import CURRICULUM

    levels = {"A0": ["A1"], "A1": ["A1"], "A2": ["A1", "A2"]}.get(level, ["A1", "A2", "B1"])
    want = set(themes or ["basic"])
    out: dict[str, dict] = {}
    for lv in levels:
        f = CURRICULUM / f"vocab_{lv}.json"
        if f.exists():
            for t in json.loads(f.read_text(encoding="utf-8"))["themes"]:
                if t["id"] in want:
                    for w in t["words"]:
                        out.setdefault(w["l"], {"l": w["l"], "ru": w.get("ru", "")})
    return list(out.values())


# Reading (docs/web.md): the books the app bundles, their narrator packs made by audio.py, the app's dictionary.
ASSETS = HERE.parent / "android" / "app" / "src" / "main" / "assets"
BOOKS = ASSETS / "books"
BOOK_AUDIO = HERE.parent / "books" / ".work" / "audio"
BOOK_ID_RE = re.compile(r"^[a-z0-9][a-z0-9-]{0,80}$")
CLIP_RE = re.compile(r"^\d{1,3}_\d{1,4}$")


def token_hash(tokens: list[dict]) -> str:
    """= audio.token_hash and BookAudio.tokenHash: a clip is used only while its sentence is unchanged."""
    return hashlib.sha1("\u0001".join(t["t"] for t in tokens).encode()).hexdigest()[:10]


def book_file(bid: str) -> Path | None:
    f = BOOKS / f"{bid}.json"
    return f if BOOK_ID_RE.match(bid) and f.is_file() else None


def book_pack(bid: str) -> Path | None:
    f = BOOK_AUDIO / f"{bid}.zip"
    return f if BOOK_ID_RE.match(bid) and f.is_file() else None


def book_list() -> list[dict]:
    """The library: what a book card needs, without the text."""
    out = []
    for f in sorted(BOOKS.glob("*.json")):
        b = json.loads(f.read_text(encoding="utf-8"))
        out.append({k: b.get(k, d) for k, d in (("id", f.stem), ("title", ""), ("author", ""), ("level", ""),
                                                 ("kind", "adapted"), ("tags", []), ("workId", ""), ("year", 0))}
                   | {"chapters": [{"title": c.get("title", ""), "titleRu": c.get("titleRu", ""),
                                    "sentences": sum(len(p["sentences"]) for p in c["paragraphs"])}
                                   for c in b["chapters"]],
                      "narrator": book_pack(f.stem) is not None})
    return out


_lexicon: dict[str, str] | None = None


def lexicon() -> dict[str, str]:
    """Dictionary translations by lemma, like Lexicon.of on the phone: assets/lemmas.json, then the curriculum vocab
    (checked by hand, so it wins; the first level's meaning stays)."""
    global _lexicon
    if _lexicon is None:
        lex = {k.strip().lower(): v for k, v in json.loads((ASSETS / "lemmas.json").read_text(encoding="utf-8")).items()}
        cur: dict[str, str] = {}
        for f in sorted((ASSETS / "curriculum").glob("vocab_*.json")):
            for t in json.loads(f.read_text(encoding="utf-8"))["themes"]:
                for w in t["words"]:
                    if w.get("pos") != "expr" and w.get("ru"):
                        cur.setdefault(w["l"].strip().lower(), w["ru"])
        _lexicon = lex | cur
    return _lexicon


def book_full(bid: str) -> dict | None:
    """A book for the reader: the JSON as the app reads it, plus `voiced` (sentences "<chapter>_<sentence>" whose
    narrator clip matches the current text) and `dict` (dictionary translations of its lemmas)."""
    f = book_file(bid)
    if f is None:
        return None
    import zipfile

    book = json.loads(f.read_text(encoding="utf-8"))
    files: dict = {}
    if pack := book_pack(bid):
        try:
            with zipfile.ZipFile(pack) as z:
                files = json.loads(z.read("manifest.json")).get("files", {})
        except (OSError, KeyError, ValueError, zipfile.BadZipFile) as err:
            log(f"⚠️  озвучка {bid}: {err}")
    voiced, lemmas = [], set()
    for ci, ch in enumerate(book["chapters"]):
        n = 0
        for p in ch["paragraphs"]:
            for s in p["sentences"]:
                if files.get(f"{ci}_{n}") == token_hash(s["tokens"]):
                    voiced.append(f"{ci}_{n}")
                lemmas.update((t.get("l") or "").strip().lower() for t in s["tokens"])
                n += 1
    lex = lexicon()
    book["voiced"] = voiced
    book["dict"] = {lm: lex[lm] for lm in sorted(lemmas) if lm in lex}
    return book


def book_clip(bid: str, name: str) -> bytes | None:
    import zipfile

    pack = book_pack(bid)
    if pack is None or not CLIP_RE.match(name):
        return None
    try:
        with zipfile.ZipFile(pack) as z:
            return z.read(f"{name}.m4a")
    except (OSError, KeyError, zipfile.BadZipFile):
        return None


def listening_pools() -> dict:
    """Material of the listening trainer, like data/Listening.kt: dictation from the phrasebooks (phrases with a space;
    the phone puts the learner's own review phrases first, the web version has no review), «понять на слух» from the
    other person's scenario lines and «понять» items, grouped by scenario for the distractors. `clip` is a narrator
    clip name or "" (then the browser voice reads it)."""
    pb_clips = {f.stem for f in (ASSETS / "phrasebook" / "audio").glob("*.m4a")}
    sc_clips = {f.stem for f in (ASSETS / "scenarios" / "audio").glob("*.m4a")}
    dictation: dict[str, list] = {}
    for f in sorted((ASSETS / "phrasebook").glob("phrasebook_*.json")):
        pb = json.loads(f.read_text(encoding="utf-8"))
        dictation[pb["level"]] = [
            {"es": p["es"], "ru": p["ru"], "clip": f"phrasebook/{p['id']}" if p["id"] in pb_clips else ""}
            for t in pb["themes"] for p in t["phrases"] if " " in p["es"].strip()]
    understand = []
    for s in json.loads((ASSETS / "scenarios" / "scenarios.json").read_text(encoding="utf-8"))["scenarios"]:
        for d in s.get("dialogs", []):
            for i, line in enumerate(d["lines"]):
                if line["who"] != "me":
                    name = f"{s['id']}_{d['id']}_{i}"
                    understand.append({"es": line["es"], "ru": line["ru"], "group": s["id"], "level": s.get("level", ""),
                                       "clip": f"scenarios/{name}" if name in sc_clips else ""})
        for i, u in enumerate(s.get("understand", [])):
            name = f"{s['id']}_u{i}"
            understand.append({"es": u["es"], "ru": u["ru"], "group": s["id"], "level": s.get("level", ""),
                               "clip": f"scenarios/{name}" if name in sc_clips else ""})
    return {"dictation": dictation, "understand": understand}


_review_pool: dict | None = None


def review_pool() -> dict:
    """Material for the web review session (ReviewViewModel.loadBookMaterial on the phone): unique book words for
    distractors, chapter dialog exercises by book and chapter (the web version takes the chapters the learner
    reached), and phrasebook phrases with their patterns and which narrator clips exist."""
    global _review_pool
    if _review_pool is not None:
        return _review_pool
    tokens: dict[str, list] = {}
    replies: dict[str, list] = {}
    for f in sorted(BOOKS.glob("*.json")):
        b = json.loads(f.read_text(encoding="utf-8"))
        for ci, ch in enumerate(b["chapters"]):
            for p in ch["paragraphs"]:
                for s in p["sentences"]:
                    for t in s["tokens"]:
                        ru, g, form = t.get("ru"), t.get("g"), t["t"]
                        if not ru or not g or not (t.get("l") is not None or any(c.isalpha() for c in form)):
                            continue
                        lemma = t.get("l") or ""
                        plain = form if lemma[:1].isupper() else form.lower()
                        tokens.setdefault(plain.lower(), [plain, ru, g])
            ok = [r for r in ch.get("replies", []) if len(r.get("options", [])) >= 2
                  and 0 <= r.get("answer", -1) < len(r["options"])]
            if ok:
                replies.setdefault(b["id"], []).append([ci, ok])
    clips = {f.stem for f in (ASSETS / "phrasebook" / "audio").glob("*.m4a")}
    phrases = {}
    for f in sorted((ASSETS / "phrasebook").glob("phrasebook_*.json")):
        for t in json.loads(f.read_text(encoding="utf-8"))["themes"]:
            for p in t["phrases"]:
                slots = [{"es": s["es"], "ru": s.get("ru", "")} for s in p.get("slots", [])]
                phrases[p["id"]] = {"id": p["id"], "es": p["es"], "ru": p["ru"], "pattern": p.get("pattern", ""),
                                    "slots": slots,
                                    "clips": [p["id"] in clips] + [f"{p['id']}_{k}" in clips for k in range(1, len(slots))]}
    _review_pool = {"tokens": list(tokens.values()), "replies": replies, "phrases": phrases}
    return _review_pool


_grammar: dict | None = None


def grammar_levels() -> dict:
    """The grammar topics the app bundles (assets/curriculum/grammar_<LEVEL>.json = CurriculumRepository): level → the
    level file as the app reads it. Read once."""
    global _grammar
    if _grammar is None:
        out = {}
        for lv in ("A1", "A2", "B1", "B2"):
            f = ASSETS / "curriculum" / f"grammar_{lv}.json"
            if f.is_file():
                out[lv] = json.loads(f.read_text(encoding="utf-8"))
        _grammar = out
    return _grammar


def grammar_index() -> dict:
    """The topic list for the web version: what the list needs, without the theory and the exercise banks."""
    return {"levels": [{"level": lv, "topics": [
        {"id": t["id"], "title": t.get("title", ""), "titleEs": t.get("titleEs", ""), "summary": t.get("summary", ""),
         "exercises": len(t.get("exercises", [])), "related": t.get("related", [])} for t in g.get("topics", [])]}
        for lv, g in grammar_levels().items()]}


def grammar_topic(tid: str) -> dict | None:
    """One topic as the app reads it, plus its level."""
    if not BOOK_ID_RE.match(tid):
        return None
    for lv, g in grammar_levels().items():
        for t in g.get("topics", []):
            if t["id"] == tid:
                return t | {"level": lv}
    return None


def asset_clip(kind: str, name: str) -> Path | None:
    """A bundled narrator clip of the phrasebooks or the scenarios (audio.py --phrasebook / --scenarios)."""
    if kind not in ("phrasebook", "scenarios") or not NAME_RE.match(name):
        return None
    f = ASSETS / kind / "audio" / f"{name}.m4a"
    return f if f.is_file() else None


# Crash reports from the phone (docs/build-and-release.md): gitignored, like all personal data.
CRASHES = HERE.parent / "books" / ".work" / "crashes"
CRASH_MAX = 256 * 1024


def save_crash(text: str, folder: Path | None = None) -> tuple[Path, str]:
    """Store one report as crash-<time>-<random>.txt; returns the file and a one-line summary for the console."""
    folder = folder or CRASHES
    folder.mkdir(parents=True, exist_ok=True)
    f = folder / f"crash-{time.strftime('%Y%m%d-%H%M%S')}-{secrets.token_hex(3)}.txt"
    f.write_text(text, encoding="utf-8")
    head, _, trace = text.partition("\n\n")
    version = next((ln[len("version: "):] for ln in head.splitlines() if ln.startswith("version: ")), "?")
    crumb = next((ln[len("breadcrumb: "):] for ln in head.splitlines() if ln.startswith("breadcrumb: ")), "")
    first = next((ln.strip() for ln in (trace or text).splitlines() if ln.strip()), "?")
    summary = f"{first[:160]} · {version}" + (f" · {crumb[:80]}" if crumb else "")
    return f, summary


# -------------------------------------------------------------------- HTTP

def make_app(hub: Hub, code: str):
    from aiohttp import WSMsgType, web

    fails: list[float] = []

    async def code_ok(given: str, request) -> bool:
        if hmac.compare_digest(given.encode(), code.encode()):
            return True
        now = time.time()
        fails[:] = [t for t in fails if now - t < 60] + [now]
        await asyncio.sleep(min(len(fails), 10) * 0.5)  # перебор кода — медленно
        log(f"🔒 неверный код от {request.remote}")
        return False

    @web.middleware
    async def auth(request, handler):
        if request.method == "GET" and (request.path in WEB_PUBLIC or request.path.startswith("/assets/")) \
                or request.path == "/web/login":
            return await handler(request)
        given = request.headers.get("X-Lectura-Code") or request.cookies.get(WEB_COOKIE, "")
        if not await code_ok(given, request):
            return web.json_response({"error": "code"}, status=401)
        return await handler(request)

    async def ws_handler(request):
        ws = web.WebSocketResponse(heartbeat=15)
        await ws.prepare(request)
        hub.clients.add(ws)
        who = "📱 телефон" if request.headers.get("X-Lectura-Code") else "💻 браузер"
        log(f"{who} подключился ({request.remote})")
        await ws.send_json({"type": "hello", "protocol": PROTOCOL, "audio": hub.audio, "chat": True, "checks": True})
        await ws.send_json(hub.status())
        try:
            async for msg in ws:
                if msg.type == WSMsgType.ERROR:
                    break
        finally:
            hub.clients.discard(ws)
            log(f"{who} отключился")
        return ws

    # ---------------------------------------------------------------- web version

    async def web_page(request):
        index = WEB_DIST / "index.html"
        if not index.is_file():
            return web.Response(
                text="<meta charset=utf-8><p style='font:16px system-ui;margin:2em'>Веб-версия ещё не собрана: "
                     "установите Node.js (https://nodejs.org) и перезапустите сервер — он соберёт её сам.</p>",
                content_type="text/html")
        return web.FileResponse(index, headers={"Cache-Control": "no-cache"})

    async def web_static(request):
        name = request.path.lstrip("/")
        f = (WEB_DIST / name).resolve()
        if not f.is_file() or not f.is_relative_to(WEB_DIST.resolve()):
            raise web.HTTPNotFound()
        # Vite puts a content hash into every /assets/ name, so they never change.
        cache = "public, max-age=31536000, immutable" if name.startswith("assets/") else "no-cache"
        return web.FileResponse(f, headers={"Cache-Control": cache})

    async def web_login(request):
        body = await body_of(request)
        if not await code_ok(_s(body.get("code"), 20), request):
            return web.json_response({"error": "code"}, status=401)
        log(f"💻 вход в веб-версию ({request.remote})")
        resp = web.json_response({"ok": True})
        resp.set_cookie(WEB_COOKIE, code, max_age=365 * 86400, httponly=True, samesite="Strict", path="/")
        return resp

    async def web_info(request):
        return web.json_response({"audio": hub.audio, "llm": hub.backend.label, "about": len(about_of({}))})

    async def web_vocab(request):
        from chat import LEVELS

        body = await body_of(request)
        level = body.get("level") if body.get("level") in LEVELS else "A1"
        themes = [_s(t, 40) for t in (body.get("themes") or [])[:10] if _s(t, 40)]
        return web.json_response({"words": await asyncio.to_thread(vocab_words, level, themes)})

    async def web_books(request):
        return web.json_response({"books": await asyncio.to_thread(book_list)})

    async def web_book(request):
        book = await asyncio.to_thread(book_full, request.match_info["bid"])
        if book is None:
            raise web.HTTPNotFound()
        return web.json_response(book)

    # ---------------------------------------------------------------- progress sync (userstate.py)

    async def state_op(request):
        """The web version's actions: {ops: [...]} → their ids. The phone applies them at its next sync."""
        import userstate

        body = await body_of(request)
        raw = body.get("ops") if isinstance(body.get("ops"), list) else []
        ops = [userstate.clean_op(o) for o in raw[:200]]
        if not ops or any(o is None for o in ops):
            return web.json_response({"error": "ops"}, status=400)
        ids = await asyncio.to_thread(userstate.add_ops, ops)
        return web.json_response({"ids": ids})

    async def state_get(request):
        import userstate

        return web.json_response(await asyncio.to_thread(userstate.web_state))

    async def state_pull(request):
        """The phone: ops after the last one it applied."""
        import userstate

        body = await body_of(request)
        after = body.get("after") if isinstance(body.get("after"), int) and body["after"] >= 0 else 0
        ops = await asyncio.to_thread(userstate.ops_after, after)
        return web.json_response({"ops": ops, "last": await asyncio.to_thread(userstate.last_op_id)})

    async def state_push(request):
        """The phone: its full snapshot (backup format) after applying ops up to `applied`."""
        import userstate

        body = await body_of(request)
        applied, backup = body.get("applied"), body.get("backup")
        if not isinstance(applied, int) or applied < 0 or not isinstance(backup, dict):
            return web.json_response({"error": "state"}, status=400)
        device_at = body.get("deviceAt") if isinstance(body.get("deviceAt"), int) else 0
        device = _s(body.get("device"), 64)
        try:
            await asyncio.to_thread(userstate.push, applied, backup, device_at, device)
        except userstate.OtherDevice:
            log(f"⚠️  снимок от другого устройства ({request.remote}) не принят: веб-версия показывает данные "
                "первого телефона. Новый телефон: python3 pipeline/userstate.py --new-phone")
            return web.json_response({"error": "device"}, status=409)
        log(f"🔄 прогресс телефона: карточек {len(backup.get('words') or [])}, применено действий до №{applied}")
        return web.json_response({"ok": True})

    async def crash_report(request):
        """The phone: one crash report (plain text, CrashReports.kt), kept in books/.work/crashes/."""
        if (request.content_length or 0) > CRASH_MAX:
            return web.json_response({"error": "size"}, status=413)
        raw = await request.read()
        if not raw.strip() or len(raw) > CRASH_MAX:
            return web.json_response({"error": "size"}, status=413 if raw.strip() else 400)
        f, summary = await asyncio.to_thread(save_crash, raw.decode("utf-8", errors="replace"))
        log(f"💥 сбой на телефоне: {summary} → {f}")
        return web.json_response({"ok": True})

    async def web_review_pool(request):
        return web.json_response(await asyncio.to_thread(review_pool))

    async def web_listening(request):
        return web.json_response(await asyncio.to_thread(listening_pools))

    async def web_grammar(request):
        return web.json_response(await asyncio.to_thread(grammar_index))

    async def web_grammar_topic(request):
        topic = await asyncio.to_thread(grammar_topic, request.match_info["tid"])
        if topic is None:
            raise web.HTTPNotFound()
        return web.json_response(topic)

    async def web_asset_clip(request):
        f = asset_clip(request.match_info["kind"], request.match_info["name"])
        if f is None:
            raise web.HTTPNotFound()
        return web.FileResponse(f, headers={"Content-Type": "audio/mp4", "Cache-Control": "private, max-age=86400"})

    async def web_book_clip(request):
        data = await asyncio.to_thread(book_clip, request.match_info["bid"], request.match_info["name"])
        if data is None:
            raise web.HTTPNotFound()
        return web.Response(body=data, content_type="audio/mp4", headers={"Cache-Control": "private, max-age=86400"})

    async def sync(request):
        try:
            body = await request.json()
        except ValueError:
            return web.json_response({"error": "json"}, status=400)
        items = body.get("items") if isinstance(body, dict) else None
        if not isinstance(items, list) or len(items) > 500 or not all(valid_entry(e) for e in items):
            return web.json_response({"error": "items"}, status=400)
        results = await hub.submit(items)
        return web.json_response({"results": results, **hub.status()})

    async def words_check(request):
        """«Проверить перевод»: {items: [card]} → {results: [ready answers], pending: [card keys being checked]}."""
        items = (await body_of(request)).get("items")
        if not isinstance(items, list) or len(items) > 100:
            return web.json_response({"error": "items"}, status=400)
        cards = [c for c in map(hub.wc.clean_item, items) if c is not None]
        results, pending = hub.check_submit(cards)
        return web.json_response({"results": results, "pending": pending})

    async def progress(request):
        """The phone's progress snapshot → learner.db (pipeline/learner.py); sent before every conversation."""
        import learner

        snap = learner.clean_snapshot(await body_of(request))
        if snap is None:
            return web.json_response({"error": "progress"}, status=400)
        cov = await asyncio.to_thread(learner.store, snap)
        log(f"📊 прогресс: {learner.describe(cov)}")
        return web.json_response({"ok": True, **cov})

    async def audio_file(request):
        name = request.match_info["name"]
        f = hub.p.AUDIO / f"{name}.m4a"
        if not NAME_RE.match(name) or not f.is_file():
            raise web.HTTPNotFound()
        return web.FileResponse(f, headers={"Content-Type": "audio/mp4"})

    async def body_of(request) -> dict:
        try:
            body = await request.json()
        except ValueError:
            raise web.HTTPBadRequest(text='{"error": "json"}', content_type="application/json")
        if not isinstance(body, dict):
            raise web.HTTPBadRequest(text='{"error": "json"}', content_type="application/json")
        return body

    async def chat_turn(chat, text: str, body: dict):
        audio = bool(body.get("audio"))
        whisper = bool(body.get("whisper"))
        log(f"💬 {text[:80]}")
        try:
            out = await chat.say(text, hub.chat_turn_events(chat, audio, whisper))
        except Exception as err:  # noqa: BLE001
            log(f"❌ разговор: {err}")
            return web.json_response({"error": "chat", "text": str(err)[:300]}, status=502)
        log(f"🤖 {out['reply'][:80]}  ({out['firstMs']} / {out['totalMs']} мс)")
        import learner

        try:
            await asyncio.to_thread(learner.record_turn, chat.id, chat.topic.get("title") or chat.topic.get("scene", ""),
                                    chat.level, text, out)
        except Exception as err:  # noqa: BLE001 — the journal must not break the conversation
            log(f"⚠️  журнал разговора: {err}")
        return web.json_response({"chat": chat.id, "audio": hub.audio and audio, **out})

    async def chat_start(request):
        from chat import LEVELS, make_session

        body = await body_of(request)
        cid = body.get("chat")
        topic = clean_topic(body.get("topic"))
        level = body.get("level")
        if not isinstance(cid, str) or not CHAT_ID_RE.match(cid) or topic is None or level not in LEVELS:
            return web.json_response({"error": "chat"}, status=400)
        await hub.chat_close(cid, forget=True)
        for old in sorted(hub.chats.values(), key=lambda c: c.used)[:-2]:  # больше трёх процессов не держим
            await old.close()
        import learner

        await asyncio.to_thread(learner.record_chat_start, cid, topic, level)
        words, tags = await asyncio.to_thread(learner.chat_context, level, topic["vocab"], True, topic["id"], cid,
                                              topic["targets"])
        chat = make_session(hub.backend, cid, level, topic, about_of(body), hub.chat_model,
                            hub.chat_effort, words)
        chat.learner_words = tags
        chat.history = clean_history(body.get("history"))
        hub.chats[cid] = chat
        log(f"💬 новый разговор: {topic['title'] or topic['scene'][:60]} · {level}")
        text = _s(body.get("text"), 1000) or "[START]"
        if body.get("audio"):
            asyncio.create_task(hub.chat_warmup("m2" if topic["gender"] == "m" else "f2"))
        return await chat_turn(chat, text, body)

    async def chat_say(request):
        chat = hub.chats.get(request.match_info["cid"])
        if chat is None:
            return web.json_response({"error": "nochat"}, status=404)
        body = await body_of(request)
        text = _s(body.get("text"), 1000)
        if not text:
            return web.json_response({"error": "text"}, status=400)
        return await chat_turn(chat, text, body)

    async def chat_suggest(request):
        """«Для вас»: scenes built from the learner's vocab gaps, profile, history, life and the date (~20 s)."""
        import learner
        from chat import LEVELS

        body = await body_of(request)
        level = body.get("level") if body.get("level") in LEVELS else "A1"
        have = [_s(x, 120) for x in (body.get("have") or [])[:80] if _s(x, 120)]
        n = body.get("n") if isinstance(body.get("n"), int) and 1 <= body.get("n") <= 6 else 4
        log(f"✨ подбираю темы ({level})")
        try:
            topics = await asyncio.to_thread(learner.suggest_topics, hub.backend, hub.chat_model, level,
                                             about_of(body), have, n)
        except Exception as err:  # noqa: BLE001
            log(f"❌ темы: {err}")
            return web.json_response({"error": "suggest", "text": str(err)[:300]}, status=502)
        log("✨ " + " · ".join(t["title"] for t in topics))
        try:
            await asyncio.to_thread(learner.store_suggested, topics)
        except Exception as err:  # noqa: BLE001 — the phone keeps its own copy anyway
            log(f"⚠️  темы не сохранились: {err}")
        return web.json_response({"topics": topics})

    async def chat_suggested(request):
        """The kept «Для вас» topics (from the phone and the web version), newest first, with their day."""
        import learner

        return web.json_response({"topics": await asyncio.to_thread(learner.suggested)})

    async def chat_suggested_dismiss(request):
        import learner

        body = await body_of(request)
        tid = _s(body.get("id"), 80)
        if not tid:
            return web.json_response({"error": "id"}, status=400)
        await asyncio.to_thread(learner.dismiss_suggested, tid)
        return web.json_response({"ok": True})

    async def chat_chains(request):
        """Story chains with progress (episodes done / unlocked, the current one)."""
        import learner

        return web.json_response({"chains": await asyncio.to_thread(learner.chains_progress)})

    async def chat_chain_new(request):
        """A new story chain from the learner's gaps and life (one model call, ~30–60 s)."""
        import learner
        from chat import LEVELS

        body = await body_of(request)
        level = body.get("level") if body.get("level") in LEVELS else "A1"
        log(f"🎬 придумываю историю ({level})")
        try:
            chain = await asyncio.to_thread(learner.new_chain, hub.backend, hub.chat_model, level,
                                            about_of(body))
        except Exception as err:  # noqa: BLE001
            log(f"❌ история: {err}")
            return web.json_response({"error": "chain", "text": str(err)[:300]}, status=502)
        log(f"🎬 {chain['title']}: " + " → ".join(e["title"] for e in chain["episodes"]))
        return web.json_response({"chain": chain})

    async def chat_chain_delete(request):
        import learner

        body = await body_of(request)
        cid = _s(body.get("id"), 20)
        if not re.fullmatch(r"[0-9a-f]{8}", cid):
            return web.json_response({"error": "id"}, status=400)
        await asyncio.to_thread(learner.delete_chain, cid)
        return web.json_response({"ok": True})

    async def chat_stats(request):
        """Per topic id: times practised, last time (ms), best goals — for the topic list on the phone."""
        import learner

        return web.json_response({"topics": await asyncio.to_thread(learner.topic_stats)})

    async def chat_ask(request):
        """❓ during the chat: «how do I say…» (kind how) or a tapped word (kind word), with the dialogue as context.
        A separate model call (chat.ask_tutor): the character's process never sees it, the turn does not move."""
        import learner
        from chat import ask_tutor

        cid = request.match_info["cid"]
        body = await body_of(request)
        kind = body.get("kind") if body.get("kind") in ("how", "word") else "how"
        q, sentence = _s(body.get("q"), 500), _s(body.get("sentence"), 1000)
        if not q or not CHAT_ID_RE.match(cid):
            return web.json_response({"error": "q"}, status=400)
        chat = hub.chats.get(cid)
        if chat is not None:
            turns = chat.history + [{"user": t["user"], "reply": t["reply"]} for t in chat.turns]
            level, topic = chat.level, chat.topic
        else:  # the Mac restarted mid-chat: the journal still has the learner's turns
            turns = [{"user": t["said"], "reply": t["reply"]} for t in await asyncio.to_thread(learner.chat_turns, cid)]
            level = body.get("level") if body.get("level") in ("A0", "A1", "A2", "B1") else "A1"
            topic = clean_topic(body.get("topic")) or {}
        log(f"❓ {q[:80]}")
        try:
            out = await asyncio.to_thread(ask_tutor, hub.backend, hub.chat_model, level, topic, turns, kind, q, sentence)
        except Exception as err:  # noqa: BLE001
            log(f"❌ вопрос: {err}")
            return web.json_response({"error": "ask", "text": str(err)[:300]}, status=502)
        try:
            await asyncio.to_thread(learner.record_ask, cid, kind, q, out)
        except Exception as err:  # noqa: BLE001
            log(f"⚠️  журнал вопросов: {err}")
        return web.json_response(out)

    async def chat_end(request):
        await hub.chat_close(request.match_info["cid"], forget=True, profile=True)
        hub.chat_quiet_until = 0
        return web.json_response({"ok": True})

    async def chat_audio(request):
        name = request.match_info["name"]
        f = hub.chat_audio / f"{name}.wav"
        if not NAME_RE.match(name) or not f.is_file():
            raise web.HTTPNotFound()
        return web.FileResponse(f, headers={"Content-Type": "audio/wav"})

    app = web.Application(middlewares=[auth], client_max_size=32 * 1024 * 1024)  # the phone's full snapshot (/state/push)
    app.router.add_post("/crash", crash_report)
    app.add_routes([web.get("/ws", ws_handler), web.post("/sync", sync), web.post("/progress", progress),
                    web.post("/words/check", words_check),
                    web.get("/audio/{name}", audio_file),
                    web.post("/chat/start", chat_start), web.post("/chat/{cid}/say", chat_say),
                    web.post("/chat/{cid}/ask", chat_ask), web.post("/chat/stats", chat_stats),
                    web.post("/chat/suggest", chat_suggest), web.post("/chat/suggested", chat_suggested),
                    web.post("/chat/suggested/dismiss", chat_suggested_dismiss), web.post("/chat/chains", chat_chains),
                    web.post("/chat/chain/new", chat_chain_new), web.post("/chat/chain/delete", chat_chain_delete),
                    web.post("/chat/{cid}/end", chat_end), web.get("/chat/audio/{name}", chat_audio),
                    web.get("/", web_page), web.get("/index.html", web_page), web.get("/favicon.svg", web_static),
                    web.get("/assets/{path:.+}", web_static), web.post("/web/login", web_login),
                    web.get("/web/info", web_info), web.post("/web/vocab", web_vocab),
                    web.get("/web/books", web_books), web.get("/web/book/{bid}", web_book),
                    web.get("/web/book/{bid}/audio/{name}.m4a", web_book_clip),
                    web.get("/web/listening", web_listening), web.get("/web/review-pool", web_review_pool),
                    web.get("/web/grammar", web_grammar), web.get("/web/grammar/{tid}", web_grammar_topic),
                    web.post("/state/op", state_op), web.get("/state", state_get),
                    web.post("/state/pull", state_pull), web.post("/state/push", state_push), web.get("/web/clip/{kind}/{name}.m4a", web_asset_clip)])
    return app


def load_code(new: bool) -> str:
    from personal import WORK

    f = WORK / "server.json"
    data = json.loads(f.read_text()) if f.exists() else {}
    if new or not re.fullmatch(r"\d{6}", data.get("code", "")):
        data["code"] = f"{secrets.randbelow(10 ** 6):06d}"
        WORK.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(data))
        os.chmod(f, 0o600)
    return data["code"]


async def serve(args) -> None:
    from aiohttp import web

    import personal

    code = load_code(args.new_code)
    ensure_web()
    hub = Hub(args.level, args.model, args.effort, not args.no_audio and MLX, args.chat_model, args.chat_effort,
              args.backend)
    runner = web.AppRunner(make_app(hub, code), access_log=None)
    await runner.setup()
    try:
        await web.TCPSite(runner, "0.0.0.0", args.port).start()
    except OSError as e:
        await runner.cleanup()
        if e.errno == errno.EADDRINUSE:
            print(f"\n🟡 Порт {args.port} уже занят — скорее всего, сервер уже запущен в другом окне Терминала.\n"
                  "   Второй не нужен: телефон работает с тем, что уже запущен.")
            return
        raise
    stop_advertising = await advertise(f"Lectura {socket.gethostname().split('.')[0]}", args.port)
    keep_awake()
    voice = "голос Mac (Qwen3-TTS)" if hub.audio else "голос телефона"
    web_note = "" if (WEB_DIST / "index.html").is_file() else "  — ещё не собрана"
    firewall = ("\n   Windows спросит про брандмауэр — разрешите Python доступ к частным сетям."
                if sys.platform == "win32" else "")
    print(f"""
🟢 Сервер «Мои фразы» запущен. Остановить — Ctrl+C.
   Код для телефона:  {code}
   Адрес (если телефон не найдёт сам):  {local_ip()}:{args.port}
   Веб-версия на этом компьютере:  http://localhost:{args.port}  (тот же код){web_note}
   Тексты пишет: {args.backend.label}; озвучка: {voice}
   Данные: {personal.WORK}{firewall}
""", flush=True)
    worker = asyncio.create_task(hub.run())
    janitor = asyncio.create_task(hub.chat_janitor())
    try:
        await asyncio.Event().wait()
    finally:
        worker.cancel()
        janitor.cancel()
        for cid in list(hub.chats):
            await hub.chat_close(cid, forget=True)
        await stop_advertising()
        await runner.cleanup()


def stop_on_term(*_) -> None:
    raise KeyboardInterrupt


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--port", type=int, default=PORT)
    ap.add_argument("--level", default="A1", choices=["A0", "A1"])
    ap.add_argument("--model", default="opus")
    ap.add_argument("--effort", default="medium")
    ap.add_argument("--no-audio", action="store_true", help="без озвучки (в приложении будет системный голос)")
    ap.add_argument("--chat-model", default="sonnet", help="модель «Живого разговора» (по умолчанию sonnet)")
    ap.add_argument("--chat-effort", default="low")
    ap.add_argument("--llm", default="auto", choices=["auto", "claude", "local"],
                    help="кто пишет тексты: auto — Claude, если Claude Code установлен и выполнен вход, иначе "
                         "локальная модель (Ollama)")
    ap.add_argument("--local-model", default=llm.DEFAULT_LOCAL_MODEL, help="модель Ollama для --llm local/auto")
    ap.add_argument("--mac-voice", action="store_true",
                    help="голос Mac и с локальной моделью (на машине меньше 24 ГБ всё станет медленнее)")
    ap.add_argument("--new-code", action="store_true", help="сменить код для телефона")
    args = ap.parse_args()
    if os.name == "nt":
        for stream in (sys.stdout, sys.stderr):
            stream.reconfigure(encoding="utf-8", errors="replace")
    ensure_venv(not args.no_audio)
    if hasattr(signal, "SIGTERM"):
        signal.signal(signal.SIGTERM, stop_on_term)  # `kill` cleans up like Ctrl+C (no orphaned dns-sd)
    args.backend = llm.choose(args.llm, args.local_model)
    if args.backend.kind == "local" and MLX and not args.no_audio and not args.mac_voice and llm.ram_gb() < 24:
        # Measured on a 16 GB M1 Pro (2026-11): with the voice loaded, gemma4:e4b's first sentence took 4.5–7 s
        # instead of 0.3–0.7 s, and a voiced sentence 17–24 s instead of ~3.5 s.
        print("ℹ️  Локальная модель и голос Mac вместе не помещаются в память — озвучивать будет телефон "
              "(включить голос Mac: --mac-voice).", flush=True)
        args.no_audio = True
    try:
        asyncio.run(serve(args))
    except KeyboardInterrupt:
        print("\n🔴 Сервер остановлен.")


if __name__ == "__main__":
    main()
