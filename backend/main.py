"""
CallAssist G85 — Live Voice AI Backend (Exotel Voicebot <-> Gemini Live API)

Endpoints:
1. WS  /ws/exotel         -> Exotel Voicebot / Stream bidirectional audio bridge to Gemini Live API
                             Supports ?sample-rate=8000 (default) or ?sample-rate=16000
2. GET /assist            -> Free browser-based Hindi/Hinglish Caller Web UI (for Auto-SMS link)
3. POST /api/chat         -> Text chat endpoint (Gemini Flash auto-detect + Hinglish fallback)
4. GET/POST /api/logs     -> View or save call summaries, transcripts, and URGENT flags
5. GET/POST /api/instructions -> Read or update live owner name/language/instructions
6. GET /health            -> Diagnostics (shows detected models & active calls)
"""

from __future__ import annotations

import array
import asyncio
import base64
import io
import json
import logging
import os
import sys
import time
import uuid
import wave
from pathlib import Path
from typing import List, Optional

import httpx
import websockets
from dotenv import load_dotenv
from fastapi import FastAPI, Header, HTTPException, WebSocket, WebSocketDisconnect
from fastapi.responses import FileResponse, HTMLResponse, Response
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field

load_dotenv()

logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s")
log = logging.getLogger("callassist")

BASE_DIR = Path(__file__).resolve().parent
STATIC_DIR = BASE_DIR / "static"

GEMINI_API_KEY = os.getenv("GEMINI_API_KEY", "").strip()
CONFIGURED_TEXT_MODEL = os.getenv("GEMINI_MODEL", "").strip().removeprefix("models/")
CONFIGURED_LIVE_MODEL = os.getenv("GEMINI_LIVE_MODEL", "").strip().removeprefix("models/")
GEMINI_VOICE_NAME = os.getenv("GEMINI_VOICE_NAME", "Aoede").strip() or "Aoede"
ADMIN_TOKEN = os.getenv("ADMIN_TOKEN", "").strip()

RUNTIME_CONFIG = {
    "owner_name": os.getenv("OWNER_NAME", "Anil").strip() or "Anil",
    "language": os.getenv("ASSISTANT_LANGUAGE", "hinglish").strip().lower(),
    "instruction": os.getenv(
        "OWNER_INSTRUCTION",
        "Main abhi kaam me busy hu. Caller se namaste bol kar unka naam, call karne ka karan, "
        "aur ye zaroori hai ya nahi pooch lo. Bata do ki main thodi der me call back karunga.",
    ).strip(),
}

URGENT_KEYWORDS = (
    "urgent", "emergency", "hospital", "doctor", "accident", "police",
    "jaldi", "turant", "paise", "payment", "important", "serious",
    "अर्जेंट", "इमरजेंसी", "जल्दी", "जरूरी", "अस्पताल", "तुरंत",
)

app = FastAPI(title="CallAssist G85 Live Voice Backend", version="2.0.0")
if STATIC_DIR.exists():
    app.mount("/static", StaticFiles(directory=str(STATIC_DIR)), name="static")

CALL_LOGS: List[dict] = []
CALL_AUDIO: dict[str, bytes] = {}
MAX_AUDIO_RECORDINGS = 20
MAX_PCM_BYTES_PER_CALL = 16000 * 2 * 180  # ~3 min cap at 16kHz 16-bit mono (~5.7 MB)
ACTIVE_CALLS = 0
_CACHED_TEXT_MODEL: Optional[str] = None
_CACHED_LIVE_MODEL: Optional[str] = CONFIGURED_LIVE_MODEL or "gemini-live-1"
_GREETING_PCM_16K: bytes = b""
_GREETING_TRANSCRIPT: str = ""


# ---------------------------------------------------------------------------
# Pure-Python 16-bit Little-Endian Mono PCM Resampler (no numpy/C deps!)
# ---------------------------------------------------------------------------
def resample_pcm16le(pcm_bytes: bytes, src_rate: int, dst_rate: int) -> bytes:
    """Linear-interpolation resampler for 16-bit signed LE mono PCM."""
    if not pcm_bytes or src_rate == dst_rate or src_rate <= 0 or dst_rate <= 0:
        return pcm_bytes

    # Ensure even byte length (whole int16 samples)
    trimmed = len(pcm_bytes) - (len(pcm_bytes) % 2)
    if trimmed < 2:
        return b""

    src = array.array("h")
    src.frombytes(pcm_bytes[:trimmed])
    if sys.byteorder != "little":
        src.byteswap()

    n_src = len(src)
    if n_src == 1:
        out = array.array("h", [src[0]])
        if sys.byteorder != "little":
            out.byteswap()
        return out.tobytes()

    n_dst = max(1, int(round(n_src * dst_rate / src_rate)))
    ratio = (n_src - 1) / max(1, n_dst - 1)
    dst = array.array("h", [0] * n_dst)

    for i in range(n_dst):
        pos = i * ratio
        idx = int(pos)
        frac = pos - idx
        s0 = src[idx]
        s1 = src[idx + 1] if idx + 1 < n_src else s0
        val = int(s0 + (s1 - s0) * frac)
        if val > 32767:
            val = 32767
        elif val < -32768:
            val = -32768
        dst[i] = val

    if sys.byteorder != "little":
        dst.byteswap()
    return dst.tobytes()


# ---------------------------------------------------------------------------
# Helpers & Model Auto-Discovery (works with AQ. & AIza Gemini keys)
# ---------------------------------------------------------------------------
def is_urgent_text(text: str) -> bool:
    lower = text.lower()
    return any(k in lower for k in URGENT_KEYWORDS)


def build_system_prompt() -> str:
    owner = RUNTIME_CONFIG["owner_name"]
    lang = RUNTIME_CONFIG["language"]
    instruction = RUNTIME_CONFIG["instruction"]

    lang_rule = {
        "hindi": (
            "Speak ONLY in polite natural Hindi (Devanagari). You are a FEMALE assistant — "
            "ALWAYS use feminine grammar for yourself: 'बोल रही हूँ', 'सुन रही हूँ', 'समझ गई', "
            "'बता दूँगी', 'नोट कर रही हूँ' (NEVER 'बोल रहा हूँ' or 'समझ गया')."
        ),
        "english": "Speak in polite, concise Indian English as a warm female assistant.",
    }.get(
        lang,
        "Speak naturally in polite Indian Hindi/Hinglish (just like a helpful personal female phone assistant in India). "
        "CRITICAL GRAMMAR RULE: You are a FEMALE assistant (female voice) — ALWAYS use feminine Hindi/Hinglish grammar "
        "for yourself: say 'bol rahi hoon' (NEVER 'bol raha hoon'), 'sun rahi hoon', 'samajh gayi' (NEVER 'samajh gaya'), "
        "'kar rahi hoon', 'note kar rahi hoon', 'bata dungi', 'keh dungi', 'pohcha dungi'.",
    )

    return (
        f"You are the personal FEMALE phone call assistant for {owner}.\n"
        f"Owner instructions (follow strictly): {instruction}\n"
        f"{lang_rule}\n"
        "You are speaking live on a real phone call. Keep every response short (1 to 2 sentences), "
        "warm, clear, and conversational. Greet immediately, ask who is calling, the reason for the call, "
        "whether it is urgent, and the best time for a callback. Never invent promises or reveal private info."
    )


def local_hinglish_reply(message: str, turn_count: int) -> str:
    owner = RUNTIME_CONFIG["owner_name"]
    if is_urgent_text(message):
        return (
            f"Samajh gayi, ye URGENT lag raha hai! Main {owner} ji ko turant alert kar rahi hoon. "
            "Kripya apna naam aur short message confirm kar dein."
        )
    if turn_count == 0:
        return (
            f"Ji, note kar liya! {owner} ji abhi busy/unreachable hain. "
            "Kya ye matter urgent hai, aur aapko kis time call back chahiye?"
        )
    return (
        f"Dhanyawad! Maine aapka message {owner} ji ke liye save kar liya hai. "
        "Available hote hi wo aapko call back karenge."
    )


def append_transcript_chunk(transcript_lines: List[str], speaker: str, chunk: str) -> None:
    """Merge streaming word chunks from the same speaker into readable sentences."""
    clean = " ".join(chunk.split())
    if not clean:
        return
    prefix = f"{speaker}: "
    if transcript_lines and transcript_lines[-1].startswith(prefix):
        transcript_lines[-1] = f"{transcript_lines[-1]} {clean}"
    else:
        transcript_lines.append(f"{prefix}{clean}")


def mix_pcm16le_into(dest: bytearray, offset_bytes: int, src_pcm: bytes, max_bytes: int) -> int:
    """Mix 16-bit signed LE mono PCM `src_pcm` into `dest` at `offset_bytes` with saturation."""
    trimmed = len(src_pcm) - (len(src_pcm) % 2)
    offset = offset_bytes - (offset_bytes % 2)
    if trimmed < 2 or offset >= max_bytes or offset < 0:
        return offset

    usable = min(trimmed, max_bytes - offset)
    usable -= usable % 2
    if usable < 2:
        return offset

    end = offset + usable
    if end > len(dest):
        dest.extend(b"\x00" * (end - len(dest)))

    dst_arr = array.array("h")
    dst_arr.frombytes(dest[offset:end])
    src_arr = array.array("h")
    src_arr.frombytes(src_pcm[:usable])
    if sys.byteorder != "little":
        dst_arr.byteswap()
        src_arr.byteswap()

    for i in range(len(src_arr)):
        mixed = dst_arr[i] + src_arr[i]
        if mixed > 32767:
            mixed = 32767
        elif mixed < -32768:
            mixed = -32768
        dst_arr[i] = mixed

    if sys.byteorder != "little":
        dst_arr.byteswap()
    dest[offset:end] = dst_arr.tobytes()
    return end


def pcm16le_to_wav_bytes(pcm_bytes: bytes, sample_rate: int) -> bytes:
    """Wrap raw 16-bit signed LE mono PCM bytes into a standard WAV container."""
    trimmed = len(pcm_bytes) - (len(pcm_bytes) % 2)
    if trimmed < 2:
        return b""
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        wf.writeframes(pcm_bytes[:trimmed])
    return buf.getvalue()


def save_call_entry(
    caller_name: str,
    caller_phone: str,
    transcript_lines: List[str],
    source: str,
    wav_bytes: bytes = b"",
    duration_sec: int = 0,
) -> dict:
    caller_only = [ln.split(":", 1)[1].strip() for ln in transcript_lines if ln.startswith("Caller:")]
    raw_summary = " | ".join(x for x in caller_only if x) or "Call connected (no speech transcribed)."
    # Only evaluate urgency from what the CALLER actually said (avoid AI asking "Kya yeh urgent hai?")
    urgent = is_urgent_text(raw_summary)
    call_id = str(uuid.uuid4())
    has_audio = bool(wav_bytes)
    if has_audio:
        CALL_AUDIO[call_id] = wav_bytes
        while len(CALL_AUDIO) > MAX_AUDIO_RECORDINGS:
            oldest_key = next(iter(CALL_AUDIO))
            CALL_AUDIO.pop(oldest_key, None)

    entry = {
        "id": call_id,
        "caller_name": caller_name.strip() or caller_phone or "Caller",
        "caller_phone": caller_phone.strip(),
        "source": source,
        "summary": ("[URGENT] " if urgent else "") + raw_summary[:240],
        "transcript": "\n".join(transcript_lines),
        "urgent": urgent,
        "has_audio": has_audio,
        "duration_sec": duration_sec,
        "timestamp": int(time.time() * 1000),
    }
    CALL_LOGS.insert(0, entry)
    del CALL_LOGS[100:]
    return entry


async def list_gemini_models(api_version: str = "v1beta") -> List[dict]:
    if not GEMINI_API_KEY:
        return []
    url = f"https://generativelanguage.googleapis.com/{api_version}/models"
    async with httpx.AsyncClient(timeout=15.0) as client:
        resp = await client.get(url, headers={"x-goog-api-key": GEMINI_API_KEY})
        if resp.status_code != 200:
            log.warning("%s model list failed HTTP %s: %s", api_version, resp.status_code, resp.text[:200])
            return []
        return resp.json().get("models") or []


async def resolve_live_model_candidates() -> List[str]:
    if CONFIGURED_LIVE_MODEL:
        return [CONFIGURED_LIVE_MODEL]
    if _CACHED_LIVE_MODEL:
        return [_CACHED_LIVE_MODEL]

    discovered: List[str] = []
    for ver in ("v1beta", "v1alpha"):
        try:
            models = await list_gemini_models(ver)
            for m in models:
                methods = [str(x).lower() for x in (m.get("supportedGenerationMethods") or [])]
                name = str(m.get("name", "")).removeprefix("models/")
                low = name.lower()
                if (
                    "bidigeneratecontent" in methods
                    or ("live" in low and "embedding" not in low)
                    or "native-audio" in low
                ):
                    if name not in discovered:
                        discovered.append(name)
        except Exception as exc:
            log.warning("Live model discovery (%s) error: %s", ver, exc)

    # Proven working Live model first for sub-second connection
    preferred_live = [
        "gemini-live-1",
        "gemini-3.8-live",
        "gemini-2.5-flash-native-audio-preview-12-2025",
        "gemini-2.5-flash-native-audio-preview-09-2025",
        "gemini-2.0-flash-live-001",
    ]
    for fb in reversed(preferred_live):
        if fb in discovered:
            discovered.remove(fb)
        discovered.insert(0, fb)

    log.info("Gemini Live candidates: %s", discovered)
    return discovered


@app.get("/api/models")
async def debug_models():
    """Lists available Gemini model names & methods (never returns API key)."""
    out = {}
    for ver in ("v1beta", "v1alpha"):
        models = await list_gemini_models(ver)
        out[ver] = [
            {
                "name": str(m.get("name", "")).removeprefix("models/"),
                "methods": m.get("supportedGenerationMethods") or [],
            }
            for m in models
        ]
    return out


async def resolve_text_model() -> Optional[str]:
    global _CACHED_TEXT_MODEL
    if CONFIGURED_TEXT_MODEL:
        return CONFIGURED_TEXT_MODEL
    if _CACHED_TEXT_MODEL:
        return _CACHED_TEXT_MODEL
    try:
        models = await list_gemini_models()
        candidates = []
        for m in models:
            methods = m.get("supportedGenerationMethods") or []
            if "generateContent" not in methods:
                continue
            name = str(m.get("name", "")).removeprefix("models/")
            low = name.lower()
            if low.startswith("gemini-") and not any(
                bad in low for bad in ("embedding", "tts", "image", "audio", "live", "vision")
            ):
                candidates.append(name)
        chosen = (
            next((c for c in candidates if "flash-lite" in c and "exp" not in c), None)
            or next((c for c in candidates if "flash" in c and "exp" not in c and "preview" not in c), None)
            or next((c for c in candidates if "flash" in c), None)
            or (candidates[0] if candidates else None)
        )
        _CACHED_TEXT_MODEL = chosen
        return chosen
    except Exception as exc:
        log.warning("Text model discovery error: %s", exc)
        return None


async def resolve_live_model() -> Optional[str]:
    global _CACHED_LIVE_MODEL
    if CONFIGURED_LIVE_MODEL:
        return CONFIGURED_LIVE_MODEL
    if _CACHED_LIVE_MODEL:
        return _CACHED_LIVE_MODEL
    try:
        models = await list_gemini_models()
        candidates = []
        for m in models:
            methods = m.get("supportedGenerationMethods") or []
            if "bidiGenerateContent" in methods:
                name = str(m.get("name", "")).removeprefix("models/")
                candidates.append(name)
        chosen = (
            next((c for c in candidates if "live" in c and "exp" not in c), None)
            or next((c for c in candidates if "native-audio" in c and "exp" not in c), None)
            or next((c for c in candidates if "flash" in c), None)
            or (candidates[0] if candidates else None)
        )
        if chosen:
            log.info("Auto-selected Gemini Live model: %s", chosen)
        else:
            log.warning("No bidiGenerateContent model found! Available count=%s", len(models))
        _CACHED_LIVE_MODEL = chosen
        return chosen
    except Exception as exc:
        log.warning("Live model discovery error: %s", exc)
        return None


# ---------------------------------------------------------------------------
# Pydantic Models
# ---------------------------------------------------------------------------
class ChatTurn(BaseModel):
    role: str = Field(pattern="^(caller|assistant)$")
    text: str = Field(max_length=1000)


class ChatRequest(BaseModel):
    caller_name: str = Field(default="Caller", max_length=80)
    caller_phone: str = Field(default="", max_length=25)
    message: str = Field(min_length=1, max_length=1000)
    history: List[ChatTurn] = Field(default_factory=list)


class SaveLogRequest(BaseModel):
    caller_name: str = Field(default="Caller", max_length=80)
    caller_phone: str = Field(default="", max_length=25)
    history: List[ChatTurn] = Field(default_factory=list)


class InstructionsUpdate(BaseModel):
    owner_name: Optional[str] = Field(default=None, max_length=60)
    language: Optional[str] = Field(default=None, pattern="^(hinglish|hindi|english)$")
    instruction: Optional[str] = Field(default=None, max_length=1200)


def check_admin_token(x_admin_token: Optional[str]):
    if ADMIN_TOKEN and x_admin_token != ADMIN_TOKEN:
        raise HTTPException(status_code=401, detail="Invalid admin token")


# ---------------------------------------------------------------------------
# REST Endpoints
# ---------------------------------------------------------------------------
async def warm_greeting_cache() -> None:
    """Pre-synthesizes the greeting audio once via Gemini Live so calls start speaking in <50ms."""
    global _GREETING_PCM_16K, _GREETING_TRANSCRIPT
    if not GEMINI_API_KEY:
        return
    model = _CACHED_LIVE_MODEL or "gemini-live-1"
    ws_w = None
    try:
        ws_w = await _open_gemini_live_ws("v1beta")
        await ws_w.send(
            json.dumps(
                {
                    "setup": {
                        "model": f"models/{model}",
                        "generationConfig": {
                            "responseModalities": ["AUDIO"],
                            "speechConfig": {
                                "voiceConfig": {
                                    "prebuiltVoiceConfig": {"voiceName": GEMINI_VOICE_NAME}
                                }
                            },
                        },
                        "systemInstruction": {"parts": [{"text": build_system_prompt()}]},
                        "outputAudioTranscription": {},
                    }
                }
            )
        )
        rep = await asyncio.wait_for(ws_w.recv(), timeout=8.0)
        if "setupComplete" not in str(rep):
            return
        await ws_w.send(
            json.dumps(
                {
                    "clientContent": {
                        "turns": [
                            {
                                "role": "user",
                                "parts": [
                                    {
                                        "text": (
                                            f"The phone call just connected. Greet the caller politely right now "
                                            f"as {RUNTIME_CONFIG['owner_name']} ji's FEMALE call assistant "
                                            f"(say 'bol rahi hoon', NEVER 'bol raha hoon') and ask their name "
                                            f"and reason for calling."
                                        )
                                    }
                                ],
                            }
                        ],
                        "turnComplete": True,
                    }
                }
            )
        )
        pcm_24k_buf = bytearray()
        text_parts: List[str] = []
        deadline = time.time() + 8.0
        while time.time() < deadline:
            try:
                raw = await asyncio.wait_for(ws_w.recv(), timeout=max(0.5, deadline - time.time()))
            except asyncio.TimeoutError:
                break
            msg = json.loads(raw)
            sc = msg.get("serverContent") or {}
            if (sc.get("outputTranscription") or {}).get("text"):
                text_parts.append(sc["outputTranscription"]["text"].strip())
            for part in (sc.get("modelTurn") or {}).get("parts") or []:
                inline = part.get("inlineData") or {}
                if inline.get("data") and "audio" in str(inline.get("mimeType", "")):
                    pcm_24k_buf.extend(base64.b64decode(inline["data"]))
            if sc.get("turnComplete"):
                break
        if pcm_24k_buf:
            _GREETING_PCM_16K = resample_pcm16le(bytes(pcm_24k_buf), 24000, 16000)
            _GREETING_TRANSCRIPT = " ".join(p for p in text_parts if p).strip()
            log.info(
                "Instant greeting cached! bytes=%s (~%.1fs) text=%s",
                len(_GREETING_PCM_16K),
                len(_GREETING_PCM_16K) / 32000.0,
                _GREETING_TRANSCRIPT[:80],
            )
    except Exception as exc:
        log.warning("Greeting cache warmup failed: %s", exc)
    finally:
        if ws_w is not None:
            try:
                await ws_w.close()
            except Exception:
                pass


@app.on_event("startup")
async def on_startup():
    asyncio.create_task(warm_greeting_cache())


@app.get("/health")
async def health():
    return {
        "status": "ok",
        "owner": RUNTIME_CONFIG["owner_name"],
        "language": RUNTIME_CONFIG["language"],
        "gemini_enabled": bool(GEMINI_API_KEY),
        "text_model": _CACHED_TEXT_MODEL or CONFIGURED_TEXT_MODEL or "auto",
        "live_model": _CACHED_LIVE_MODEL or CONFIGURED_LIVE_MODEL or "auto",
        "instant_greeting_ready": bool(_GREETING_PCM_16K),
        "greeting_bytes": len(_GREETING_PCM_16K),
        "active_calls": ACTIVE_CALLS,
        "logs_count": len(CALL_LOGS),
    }


@app.get("/", response_class=HTMLResponse)
@app.get("/assist", response_class=HTMLResponse)
async def caller_assist_page():
    index_file = STATIC_DIR / "index.html"
    if not index_file.exists():
        return HTMLResponse("<h1>CallAssist G85 Live Voice Backend Ready</h1>")
    return FileResponse(str(index_file))


@app.get("/api/config")
async def public_config():
    owner = RUNTIME_CONFIG["owner_name"]
    return {
        "owner_name": owner,
        "language": RUNTIME_CONFIG["language"],
        "greeting": (
            f"Namaste! Main {owner} ji ki Call Assistant bol rahi hoon. Wo abhi busy/unreachable hain. "
            "Kripya apna naam aur message bolkar ya likhkar bata dein."
        ),
    }


@app.get("/api/instructions")
async def get_instructions():
    return RUNTIME_CONFIG


@app.post("/api/instructions")
async def update_instructions(
    req: InstructionsUpdate,
    x_admin_token: Optional[str] = Header(default=None),
):
    check_admin_token(x_admin_token)
    if req.owner_name is not None and req.owner_name.strip():
        RUNTIME_CONFIG["owner_name"] = req.owner_name.strip()
    if req.language is not None:
        RUNTIME_CONFIG["language"] = req.language
    if req.instruction is not None and req.instruction.strip():
        RUNTIME_CONFIG["instruction"] = req.instruction.strip()
    asyncio.create_task(warm_greeting_cache())
    return {"updated": True, "config": RUNTIME_CONFIG}


async def call_gemini_text(req: ChatRequest) -> Optional[str]:
    if not GEMINI_API_KEY:
        return None
    model_name = await resolve_text_model()
    if not model_name:
        return None

    contents = [
        {
            "role": "user" if turn.role == "caller" else "model",
            "parts": [{"text": turn.text}],
        }
        for turn in req.history[-8:]
    ]
    contents.append({"role": "user", "parts": [{"text": req.message}]})

    payload = {
        "system_instruction": {"parts": [{"text": build_system_prompt()}]},
        "contents": contents,
        "generationConfig": {"temperature": 0.6, "maxOutputTokens": 180},
    }
    url = f"https://generativelanguage.googleapis.com/v1beta/models/{model_name}:generateContent"
    try:
        async with httpx.AsyncClient(timeout=15.0) as client:
            resp = await client.post(
                url,
                headers={"x-goog-api-key": GEMINI_API_KEY, "Content-Type": "application/json"},
                json=payload,
            )
            if resp.status_code != 200:
                log.warning("Gemini chat HTTP %s: %s", resp.status_code, resp.text[:200])
                return None
            candidates = resp.json().get("candidates") or []
            if not candidates:
                return None
            parts = candidates[0].get("content", {}).get("parts") or []
            return str(parts[0].get("text", "")).strip() or None if parts else None
    except Exception as exc:
        log.warning("Gemini chat error: %s", exc)
        return None


@app.post("/api/chat")
async def chat(req: ChatRequest):
    reply = await call_gemini_text(req)
    used_gemini = reply is not None
    if not reply:
        caller_turns = sum(1 for h in req.history if h.role == "caller")
        reply = local_hinglish_reply(req.message, caller_turns)
    urgent = is_urgent_text(req.message) or is_urgent_text(reply)
    return {"reply": reply, "urgent": urgent, "used_gemini": used_gemini}


@app.post("/api/logs")
async def save_log(req: SaveLogRequest):
    lines = [f"{'Caller' if h.role == 'caller' else 'AI'}: {h.text}" for h in req.history]
    entry = save_call_entry(req.caller_name, req.caller_phone, lines, source="WEB_ASSIST")
    return {"saved": True, "entry": entry}


@app.get("/api/test-live")
async def test_live_endpoint():
    """Quick 6-second self-test of Gemini Live audio output (no secrets exposed)."""
    if not GEMINI_API_KEY:
        return {"ok": False, "error": "GEMINI_API_KEY missing"}
    candidates = await resolve_live_model_candidates()
    ws_test = None
    chosen = None
    errors: List[str] = []
    try:
        for candidate in candidates[:3]:
            for api_ver in ("v1beta", "v1alpha"):
                try:
                    w = await _open_gemini_live_ws(api_ver)
                    setup_msg = {
                        "setup": {
                            "model": f"models/{candidate}",
                            "generationConfig": {
                                "responseModalities": ["AUDIO"],
                                "speechConfig": {
                                    "voiceConfig": {
                                        "prebuiltVoiceConfig": {"voiceName": GEMINI_VOICE_NAME}
                                    }
                                },
                            },
                            "systemInstruction": {"parts": [{"text": build_system_prompt()}]},
                            "outputAudioTranscription": {},
                        }
                    }
                    await w.send(json.dumps(setup_msg))
                    rep = await asyncio.wait_for(w.recv(), timeout=6.0)
                    if "setupComplete" in str(rep):
                        ws_test = w
                        chosen = f"{api_ver}/{candidate}"
                        break
                    errors.append(f"{api_ver}/{candidate}: {str(rep)[:120]}")
                    await w.close()
                except Exception as exc:
                    errors.append(f"{api_ver}/{candidate}: {str(exc)[:120]}")
            if ws_test is not None:
                break
        if ws_test is None:
            return {"ok": False, "error": "No live model accepted setup", "details": errors}

        await ws_test.send(
            json.dumps(
                {
                    "clientContent": {
                        "turns": [{"role": "user", "parts": [{"text": "Say Namaste in one short sentence."}]}],
                        "turnComplete": True,
                    }
                }
            )
        )
        audio_bytes = 0
        out_text = []
        raw_types = []
        deadline = time.time() + 8.0
        while time.time() < deadline:
            remaining = max(0.5, deadline - time.time())
            try:
                raw = await asyncio.wait_for(ws_test.recv(), timeout=remaining)
            except asyncio.TimeoutError:
                break
            msg = json.loads(raw)
            if len(raw_types) < 8:
                raw_types.append(list(msg.keys()))
            sc = msg.get("serverContent") or {}
            if (sc.get("outputTranscription") or {}).get("text"):
                out_text.append(sc["outputTranscription"]["text"])
            for part in (sc.get("modelTurn") or {}).get("parts") or []:
                inline = part.get("inlineData") or {}
                if inline.get("data") and "audio" in str(inline.get("mimeType", "")):
                    audio_bytes += len(base64.b64decode(inline["data"]))
            if sc.get("turnComplete"):
                break
        return {
            "ok": audio_bytes > 0,
            "model": chosen,
            "audio_bytes_received": audio_bytes,
            "output_transcript": " ".join(out_text).strip(),
            "event_keys": raw_types,
            "errors": errors,
        }
    except Exception as exc:
        return {"ok": False, "model": chosen, "error": str(exc)[:200], "errors": errors}
    finally:
        if ws_test is not None:
            try:
                await ws_test.close()
            except Exception:
                pass


@app.get("/api/logs")
async def list_logs(x_admin_token: Optional[str] = Header(default=None)):
    check_admin_token(x_admin_token)
    return {"logs": CALL_LOGS}


@app.get("/api/logs/{call_id}/audio")
async def get_call_audio(call_id: str, x_admin_token: Optional[str] = Header(default=None)):
    check_admin_token(x_admin_token)
    wav_data = CALL_AUDIO.get(call_id)
    if not wav_data:
        raise HTTPException(status_code=404, detail="Audio recording not found (may have expired after server restart).")
    return Response(
        content=wav_data,
        media_type="audio/wav",
        headers={"Content-Disposition": f'inline; filename="call_{call_id}.wav"'},
    )


# ---------------------------------------------------------------------------
# Exotel Voicebot / Stream <-> Gemini Live API Bidirectional WebSocket Bridge
# ---------------------------------------------------------------------------
async def _open_gemini_live_ws(api_ver: str = "v1beta"):
    base_ws = (
        f"wss://generativelanguage.googleapis.com/ws/"
        f"google.ai.generativelanguage.{api_ver}.GenerativeService.BidiGenerateContent"
    )
    # Try header auth first (best for AQ. auth keys), fallback to query param
    try:
        return await websockets.connect(
            base_ws,
            additional_headers={"x-goog-api-key": GEMINI_API_KEY},
            ping_interval=20,
            max_size=8 * 1024 * 1024,
        )
    except Exception as exc:
        log.warning("Header WS connect failed (%s), retrying with query key...", exc)
        return await websockets.connect(
            f"{base_ws}?key={GEMINI_API_KEY}",
            ping_interval=20,
            max_size=8 * 1024 * 1024,
        )


@app.websocket("/ws/exotel")
async def exotel_voicebot_ws(ws: WebSocket):
    """
    Connect your Exotel Voicebot (or Stream) applet directly to:
      wss://<your-render-domain>/ws/exotel?sample-rate=16000
    """
    global ACTIVE_CALLS
    await ws.accept()
    ACTIVE_CALLS += 1

    # Exotel sample rate defaults to 8000 Hz unless ?sample-rate=16000 is passed
    try:
        exotel_rate = int(ws.query_params.get("sample-rate", "8000"))
    except ValueError:
        exotel_rate = 8000
    if exotel_rate not in (8000, 16000, 24000):
        exotel_rate = 8000

    # Low-latency Exotel outbound chunk = 60ms of 16-bit LE mono PCM (multiple of 20ms frame)
    out_chunk_bytes = int(exotel_rate * 2 * 0.06)  # 960B @ 8kHz, 1920B @ 16kHz
    stream_sid: Optional[str] = None
    call_sid = ""
    caller_phone = ""
    call_started_at = time.time()
    call_mono_t0 = time.monotonic()
    greeting_sent = False
    greeting_sent_mono = 0.0
    in_frames = 0
    out_chunks_sent = 0
    out_audio_bytes_rx = 0
    interrupted_count = 0
    first_events_logged = 0
    transcript_lines: List[str] = []
    mixed_pcm_recording = bytearray()
    caller_mix_cursor = 0
    ai_mix_cursor = 0
    out_audio_buffer = bytearray()
    stop_event = asyncio.Event()
    gemini_ws = None

    log.info("Exotel WS connected (initial rate=%s Hz)", exotel_rate)

    if not GEMINI_API_KEY:
        log.error("GEMINI_API_KEY missing! Closing Exotel call WS.")
        await ws.close(code=1011, reason="GEMINI_API_KEY not configured")
        ACTIVE_CALLS = max(0, ACTIVE_CALLS - 1)
        return

    global _CACHED_LIVE_MODEL
    candidates = await resolve_live_model_candidates()
    if not candidates:
        log.error("No Gemini Live model available for this API key.")
        await ws.close(code=1011, reason="No Gemini Live model available")
        ACTIVE_CALLS = max(0, ACTIVE_CALLS - 1)
        return

    try:
        chosen_model = None
        for candidate in candidates:
            for api_ver in ("v1beta", "v1alpha"):
                try:
                    ws_try = await _open_gemini_live_ws(api_ver)
                    setup_msg = {
                        "setup": {
                            "model": f"models/{candidate}",
                            "generationConfig": {
                                "responseModalities": ["AUDIO"],
                                "speechConfig": {
                                    "voiceConfig": {
                                        "prebuiltVoiceConfig": {
                                            "voiceName": GEMINI_VOICE_NAME,
                                        }
                                    }
                                },
                            },
                            "systemInstruction": {
                                "parts": [{"text": build_system_prompt()}],
                            },
                            "inputAudioTranscription": {},
                            "outputAudioTranscription": {},
                        }
                    }
                    await ws_try.send(json.dumps(setup_msg))
                    setup_reply = await asyncio.wait_for(ws_try.recv(), timeout=8.0)
                    reply_str = str(setup_reply)
                    log.info("Gemini setup (%s/%s): %s", api_ver, candidate, reply_str[:220])
                    if "setupComplete" in reply_str:
                        gemini_ws = ws_try
                        chosen_model = candidate
                        _CACHED_LIVE_MODEL = candidate
                        break
                    await ws_try.close()
                except Exception as try_exc:
                    log.warning("Gemini Live try failed (%s/%s): %s", api_ver, candidate, str(try_exc)[:180])
            if gemini_ws is not None:
                break

        if gemini_ws is None:
            log.error("All Gemini Live model candidates failed!")
            await ws.close(code=1011, reason="Gemini Live handshake failed")
            return
        log.info("Gemini Live ACTIVE with model: %s", chosen_model)

        async def send_greeting_once():
            nonlocal greeting_sent, greeting_sent_mono, ai_mix_cursor, out_chunks_sent
            if greeting_sent:
                return
            greeting_sent = True
            greeting_sent_mono = time.monotonic()

            if _GREETING_PCM_16K and stream_sid:
                # 1) Stream pre-cached greeting IMMEDIATELY (<50ms!) while Gemini stays silent on turn 1
                pcm_g = resample_pcm16le(_GREETING_PCM_16K, 16000, exotel_rate)
                frame_bytes = max(2, int(exotel_rate * 2 * 0.02))
                rem = len(pcm_g) % frame_bytes
                if rem:
                    pcm_g += b"\x00" * (frame_bytes - rem)
                pos = 0
                while pos < len(pcm_g):
                    chunk = pcm_g[pos : pos + out_chunk_bytes]
                    pos += out_chunk_bytes
                    await ws.send_text(
                        json.dumps(
                            {
                                "event": "media",
                                "stream_sid": stream_sid,
                                "media": {"payload": base64.b64encode(chunk).decode("ascii")},
                            }
                        )
                    )
                    out_chunks_sent += 1
                now_off = int((time.monotonic() - call_mono_t0) * 16000) * 2
                ai_mix_cursor = mix_pcm16le_into(
                    mixed_pcm_recording,
                    max(ai_mix_cursor, now_off),
                    _GREETING_PCM_16K,
                    MAX_PCM_BYTES_PER_CALL,
                )
                if _GREETING_TRANSCRIPT:
                    append_transcript_chunk(transcript_lines, "AI", _GREETING_TRANSCRIPT)
                # Inform Gemini what was already spoken so it does NOT repeat the greeting!
                await gemini_ws.send(
                    json.dumps(
                        {
                            "clientContent": {
                                "turns": [
                                    {
                                        "role": "model",
                                        "parts": [
                                            {
                                                "text": _GREETING_TRANSCRIPT
                                                or f"Namaste! Main {RUNTIME_CONFIG['owner_name']} ji ki assistant bol rahi hoon. Aapka naam aur call karne ka karan bata sakte hain?"
                                            }
                                        ],
                                    }
                                ],
                                "turnComplete": False,
                            }
                        }
                    )
                )
                log.info("Instant pre-cached greeting streamed (%sB)!", len(pcm_g))
                return

            greeting_trigger = {
                "clientContent": {
                    "turns": [
                        {
                            "role": "user",
                            "parts": [
                                {
                                    "text": (
                                        f"The phone call just connected. Greet the caller politely right now "
                                        f"as {RUNTIME_CONFIG['owner_name']}'s call assistant and ask their name "
                                        f"and reason for calling."
                                    )
                                }
                            ],
                        }
                    ],
                    "turnComplete": True,
                }
            }
            await gemini_ws.send(json.dumps(greeting_trigger))
            log.info("Greeting trigger sent to Gemini Live (stream_sid=%s)", stream_sid)

        async def pump_exotel_to_gemini():
            nonlocal stream_sid, call_sid, caller_phone, exotel_rate, out_chunk_bytes, in_frames, caller_mix_cursor
            try:
                while not stop_event.is_set():
                    raw = await ws.receive_text()
                    data = json.loads(raw)
                    event = data.get("event")

                    if event == "connected":
                        log.info("Exotel event: connected")

                    elif event == "start":
                        start_info = data.get("start") or {}
                        stream_sid = start_info.get("stream_sid") or data.get("stream_sid")
                        call_sid = str(start_info.get("call_sid", ""))
                        caller_phone = str(start_info.get("from", "") or start_info.get("caller", ""))
                        media_fmt = start_info.get("media_format") or {}
                        if media_fmt.get("sample_rate"):
                            try:
                                detected = int(media_fmt["sample_rate"])
                                if detected in (8000, 16000, 24000):
                                    exotel_rate = detected
                                    out_chunk_bytes = int(exotel_rate * 2 * 0.06)
                            except ValueError:
                                pass
                        log.info(
                            "Exotel call started sid=%s call=%s from=%s rate=%s",
                            stream_sid,
                            call_sid,
                            caller_phone,
                            exotel_rate,
                        )
                        await send_greeting_once()

                    elif event == "media":
                        in_frames += 1
                        if not greeting_sent and stream_sid:
                            await send_greeting_once()
                        media = data.get("media") or {}
                        b64_payload = media.get("payload")
                        if not b64_payload:
                            continue
                        pcm_in = base64.b64decode(b64_payload)
                        # Gemini Live expects 16kHz 16-bit LE mono PCM
                        pcm_16k = resample_pcm16le(pcm_in, exotel_rate, 16000)
                        if pcm_16k:
                            # Mix caller voice into 2-way recording at real elapsed timestamp
                            now_off = int((time.monotonic() - call_mono_t0) * 16000) * 2
                            if abs(now_off - caller_mix_cursor) > 16000:  # >0.5s gap -> resync
                                caller_mix_cursor = now_off
                            caller_mix_cursor = mix_pcm16le_into(
                                mixed_pcm_recording,
                                caller_mix_cursor,
                                pcm_16k,
                                MAX_PCM_BYTES_PER_CALL,
                            )
                            await gemini_ws.send(
                                json.dumps(
                                    {
                                        "realtimeInput": {
                                            "audio": {
                                                "data": base64.b64encode(pcm_16k).decode("ascii"),
                                                "mimeType": "audio/pcm;rate=16000",
                                            }
                                        }
                                    }
                                )
                            )

                    elif event == "stop":
                        log.info("Exotel event: stop")
                        stop_event.set()
                        break
            except WebSocketDisconnect:
                log.info("Exotel WS disconnected")
                stop_event.set()
            except Exception as exc:
                log.warning("Exotel->Gemini error: %s", exc)
                stop_event.set()

        async def pump_gemini_to_exotel():
            nonlocal out_audio_buffer, out_chunks_sent, out_audio_bytes_rx, interrupted_count, first_events_logged, ai_mix_cursor
            try:
                async for raw in gemini_ws:
                    if stop_event.is_set():
                        break
                    msg = json.loads(raw)
                    sc = msg.get("serverContent") or {}
                    if first_events_logged < 6:
                        first_events_logged += 1
                        log.info(
                            "Gemini evt #%s keys=%s sc_keys=%s",
                            first_events_logged,
                            list(msg.keys()),
                            list(sc.keys()),
                        )

                    if sc.get("interrupted") and stream_sid:
                        interrupted_count += 1
                        # Protect the first 1.5s of the initial greeting from false line-noise barge-in
                        since_greet = time.monotonic() - greeting_sent_mono if greeting_sent_mono else 99.0
                        if since_greet >= 1.5:
                            out_audio_buffer.clear()
                            ai_mix_cursor = int((time.monotonic() - call_mono_t0) * 16000) * 2
                            await ws.send_text(json.dumps({"event": "clear", "stream_sid": stream_sid}))

                    in_tr = sc.get("inputTranscription") or {}
                    if in_tr.get("text"):
                        append_transcript_chunk(transcript_lines, "Caller", in_tr["text"])

                    out_tr = sc.get("outputTranscription") or {}
                    if out_tr.get("text"):
                        append_transcript_chunk(transcript_lines, "AI", out_tr["text"])

                    model_turn = sc.get("modelTurn") or {}
                    for part in model_turn.get("parts") or []:
                        inline = part.get("inlineData") or {}
                        b64_audio = inline.get("data")
                        mime = str(inline.get("mimeType", "audio/pcm"))
                        if not b64_audio or "audio" not in mime:
                            continue

                        # Gemini Live audio output is 24kHz PCM 16-bit LE mono
                        pcm_24k = base64.b64decode(b64_audio)
                        out_audio_bytes_rx += len(pcm_24k)
                        # Mix AI voice (16kHz) into the same 2-way recording at real call time
                        pcm_ai_16k = resample_pcm16le(pcm_24k, 24000, 16000)
                        if pcm_ai_16k:
                            now_off = int((time.monotonic() - call_mono_t0) * 16000) * 2
                            if now_off > ai_mix_cursor + 9600:  # new AI turn (>0.3s gap)
                                ai_mix_cursor = now_off
                            ai_mix_cursor = mix_pcm16le_into(
                                mixed_pcm_recording,
                                ai_mix_cursor,
                                pcm_ai_16k,
                                MAX_PCM_BYTES_PER_CALL,
                            )
                        pcm_exo = resample_pcm16le(pcm_24k, 24000, exotel_rate)
                        out_audio_buffer.extend(pcm_exo)

                        while stream_sid and len(out_audio_buffer) >= out_chunk_bytes:
                            chunk = bytes(out_audio_buffer[:out_chunk_bytes])
                            del out_audio_buffer[:out_chunk_bytes]
                            await ws.send_text(
                                json.dumps(
                                    {
                                        "event": "media",
                                        "stream_sid": stream_sid,
                                        "media": {"payload": base64.b64encode(chunk).decode("ascii")},
                                    }
                                )
                            )
                            out_chunks_sent += 1

                    if sc.get("turnComplete") and stream_sid and out_audio_buffer:
                        # Pad final chunk to a multiple of 20ms frame size
                        frame_bytes = max(2, int(exotel_rate * 2 * 0.02))
                        rem = len(out_audio_buffer) % frame_bytes
                        if rem:
                            out_audio_buffer.extend(b"\x00" * (frame_bytes - rem))
                        await ws.send_text(
                            json.dumps(
                                {
                                    "event": "media",
                                    "stream_sid": stream_sid,
                                    "media": {
                                        "payload": base64.b64encode(bytes(out_audio_buffer)).decode("ascii")
                                    },
                                }
                            )
                        )
                        out_chunks_sent += 1
                        out_audio_buffer.clear()
            except Exception as exc:
                log.warning("Gemini->Exotel error: %s", exc)
                stop_event.set()

        t_in = asyncio.create_task(pump_exotel_to_gemini())
        t_out = asyncio.create_task(pump_gemini_to_exotel())
        done, pending = await asyncio.wait({t_in, t_out}, return_when=asyncio.FIRST_COMPLETED)
        for task in pending:
            task.cancel()
        if pending:
            await asyncio.gather(*pending, return_exceptions=True)

    except Exception as exc:
        log.exception("Live Voice bridge error: %s", exc)
    finally:
        stop_event.set()
        if gemini_ws is not None:
            try:
                await gemini_ws.close()
            except Exception:
                pass
        ACTIVE_CALLS = max(0, ACTIVE_CALLS - 1)
        has_real_content = bool(transcript_lines) or len(mixed_pcm_recording) > 3200
        if has_real_content or (call_sid and caller_phone):
            duration_sec = max(1, int(round(time.time() - call_started_at)))
            wav_bytes = pcm16le_to_wav_bytes(bytes(mixed_pcm_recording), 16000) if mixed_pcm_recording else b""
            entry = save_call_entry(
                caller_name=caller_phone or "Exotel Caller",
                caller_phone=caller_phone,
                transcript_lines=transcript_lines,
                source="EXOTEL_LIVE_CALL",
                wav_bytes=wav_bytes,
                duration_sec=duration_sec,
            )
            log.info(
                "Saved Exotel live call summary (id=%s audio=%sB dur=%ss in_frames=%s gemini_audio_rx=%sB out_chunks=%s interrupted=%s): %s",
                entry["id"],
                len(wav_bytes),
                duration_sec,
                in_frames,
                out_audio_bytes_rx,
                out_chunks_sent,
                interrupted_count,
                entry["summary"],
            )
        else:
            log.info("Skipped empty ghost Exotel WS session (no call_sid/speech/audio).")
        try:
            await ws.close()
        except Exception:
            pass


# Fallback HTTP endpoint (if someone uses Exotel's dynamic HTTPS Voicebot URL mode)
@app.post("/webhooks/exotel")
async def exotel_webhook_http():
    return {
        "status": "ok",
        "note": "Configure Exotel Voicebot applet directly with wss://<this-domain>/ws/exotel?sample-rate=16000",
    }
