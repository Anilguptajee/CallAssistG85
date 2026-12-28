"""
CallAssist G85 — Optional FREE Backend & Caller Web AI Assistant

What this provides:
1. /assist       -> Mobile-friendly Hindi/Hinglish Caller Voice & Chat web page
                    (put this URL inside Moto G85 app's Auto-SMS template -> ₹0 cost!)
2. /api/chat     -> Talks to caller using Gemini Free Tier (or local Hinglish fallback)
3. /api/logs     -> Fetch saved call summaries from callers
4. /webhooks/*   -> Placeholder hooks for future Exotel / Twilio live virtual number integration
"""

from __future__ import annotations

import os
import time
from pathlib import Path
from typing import List, Optional

import httpx
from dotenv import load_dotenv
from fastapi import FastAPI, Header, HTTPException
from fastapi.responses import FileResponse, HTMLResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field

load_dotenv()

BASE_DIR = Path(__file__).resolve().parent
STATIC_DIR = BASE_DIR / "static"

GEMINI_API_KEY = os.getenv("GEMINI_API_KEY", "").strip()
OWNER_NAME = os.getenv("OWNER_NAME", "Owner").strip() or "Owner"
ASSISTANT_LANGUAGE = os.getenv("ASSISTANT_LANGUAGE", "hinglish").strip().lower()
OWNER_INSTRUCTION = os.getenv(
    "OWNER_INSTRUCTION",
    "Main abhi busy/unreachable hu. Caller se naam, message aur callback time pooch lo.",
).strip()
ADMIN_TOKEN = os.getenv("ADMIN_TOKEN", "").strip()

URGENT_KEYWORDS = (
    "urgent", "emergency", "hospital", "doctor", "accident", "police",
    "jaldi", "turant", "paise", "payment", "important", "serious",
    "अर्जेंट", "इमरजेंसी", "जल्दी", "जरूरी", "अस्पताल", "तुरंत",
)

app = FastAPI(title="CallAssist G85 Free Backend", version="1.0.0")
if STATIC_DIR.exists():
    app.mount("/static", StaticFiles(directory=str(STATIC_DIR)), name="static")

# Simple in-memory log store (for free demo; use SQLite/Supabase for persistence)
CALL_LOGS: List[dict] = []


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


def is_urgent_text(text: str) -> bool:
    lower = text.lower()
    return any(k in lower for k in URGENT_KEYWORDS)


def local_hinglish_reply(message: str, turn_count: int) -> str:
    if is_urgent_text(message):
        return (
            f"Samajh gaya, ye URGENT lag raha hai! Main {OWNER_NAME} ko turant alert kar raha hu. "
            "Kripya apna naam aur short message confirm kar dein."
        )
    if turn_count == 0:
        return (
            f"Ji, note kar liya! {OWNER_NAME} abhi busy/unreachable hain. "
            "Kya ye matter urgent hai, aur aapko kis time call back chahiye?"
        )
    return (
        f"Dhanyawad! Maine aapka message {OWNER_NAME} ke liye save kar liya hai. "
        "Available hote hi wo aapko call back karenge."
    )


async def call_gemini(req: ChatRequest) -> Optional[str]:
    if not GEMINI_API_KEY:
        return None

    lang_rule = {
        "hindi": "Reply ONLY in polite natural Hindi (Devanagari script).",
        "english": "Reply in polite concise Indian English.",
    }.get(
        ASSISTANT_LANGUAGE,
        "Reply in natural Hinglish (Hindi written in English letters, short and polite).",
    )

    system_prompt = (
        f"You are the personal phone call assistant for {OWNER_NAME}.\n"
        f"Owner instructions: {OWNER_INSTRUCTION}\n"
        f"{lang_rule}\n"
        "Keep answers short (1-3 sentences), suitable for voice playback. "
        "Ask for caller's name, purpose, urgency, and preferred callback time."
    )

    contents = []
    for turn in req.history[-8:]:
        contents.append(
            {
                "role": "user" if turn.role == "caller" else "model",
                "parts": [{"text": turn.text}],
            }
        )
    contents.append({"role": "user", "parts": [{"text": req.message}]})

    payload = {
        "system_instruction": {"parts": [{"text": system_prompt}]},
        "contents": contents,
        "generationConfig": {"temperature": 0.6, "maxOutputTokens": 180},
    }

    model_name = os.getenv("GEMINI_MODEL", "gemini-2.5-flash").strip().removeprefix("models/")
    url = (
        "https://generativelanguage.googleapis.com/v1beta/models/"
        f"{model_name}:generateContent"
    )
    try:
        async with httpx.AsyncClient(timeout=15.0) as client:
            resp = await client.post(
                url,
                headers={"x-goog-api-key": GEMINI_API_KEY, "Content-Type": "application/json"},
                json=payload,
            )
            if resp.status_code != 200:
                return None
            data = resp.json()
            candidates = data.get("candidates") or []
            if not candidates:
                return None
            parts = candidates[0].get("content", {}).get("parts") or []
            if not parts:
                return None
            return str(parts[0].get("text", "")).strip() or None
    except Exception:
        return None


@app.get("/health")
async def health():
    return {
        "status": "ok",
        "owner": OWNER_NAME,
        "gemini_enabled": bool(GEMINI_API_KEY),
        "language": ASSISTANT_LANGUAGE,
    }


@app.get("/", response_class=HTMLResponse)
@app.get("/assist", response_class=HTMLResponse)
async def caller_assist_page():
    index_file = STATIC_DIR / "index.html"
    if not index_file.exists():
        return HTMLResponse("<h1>CallAssist G85 Backend Ready</h1>")
    return FileResponse(str(index_file))


@app.get("/api/config")
async def public_config():
    return {
        "owner_name": OWNER_NAME,
        "language": ASSISTANT_LANGUAGE,
        "greeting": (
            f"Namaste! Main {OWNER_NAME} ka Call Assistant hu. Wo abhi busy/unreachable hain. "
            "Kripya apna naam aur message bolkar ya likhkar bata dein."
        ),
    }


@app.post("/api/chat")
async def chat(req: ChatRequest):
    reply = await call_gemini(req)
    used_gemini = reply is not None
    if not reply:
        caller_turns = sum(1 for h in req.history if h.role == "caller")
        reply = local_hinglish_reply(req.message, caller_turns)

    urgent = is_urgent_text(req.message) or is_urgent_text(reply)
    return {"reply": reply, "urgent": urgent, "used_gemini": used_gemini}


@app.post("/api/logs")
async def save_log(req: SaveLogRequest):
    caller_lines = [h.text.strip() for h in req.history if h.role == "caller" and h.text.strip()]
    summary = " | ".join(caller_lines) or "No caller message."
    urgent = is_urgent_text(summary)
    entry = {
        "caller_name": req.caller_name.strip() or "Caller",
        "caller_phone": req.caller_phone.strip(),
        "summary": ("[URGENT] " if urgent else "") + summary[:220],
        "transcript": "\n".join(
            f"{'Caller' if h.role == 'caller' else 'AI'}: {h.text}" for h in req.history
        ),
        "urgent": urgent,
        "timestamp": int(time.time() * 1000),
    }
    CALL_LOGS.insert(0, entry)
    del CALL_LOGS[100:]
    return {"saved": True, "entry": entry}


@app.get("/api/logs")
async def list_logs(x_admin_token: Optional[str] = Header(default=None)):
    if ADMIN_TOKEN and x_admin_token != ADMIN_TOKEN:
        raise HTTPException(status_code=401, detail="Invalid admin token")
    return {"logs": CALL_LOGS}


# ---------------------------------------------------------------------------
# Future Paid Telephony Webhooks (connect when you buy Exotel / Twilio number)
# ---------------------------------------------------------------------------
@app.post("/webhooks/exotel")
async def exotel_webhook_placeholder():
    return {
        "status": "placeholder",
        "note": "Configure your Exotel Passthru/Voicebot applet to stream audio to this endpoint.",
    }


@app.post("/webhooks/twilio")
async def twilio_webhook_placeholder():
    return {
        "status": "placeholder",
        "note": "Return TwiML <Gather>/<Connect><Stream> once Twilio virtual number is connected.",
    }
