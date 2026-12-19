"""
Google araması + Gemini cevabı + cevabı başka yere iletme.

Araçlar:
  google_search(query, ...)   → Google'da (Gemini Search grounding ile) arar; özet + kaynak linkleri döndürür.
  ask_gemini(question, ...)   → Ayrı bir Gemini çağrısı (istenirse Google araması ile); cevabı istenen yere iletir.
  deliver_answer(text, ...)   → Hazır bir metni (örn. Gemini cevabı) chat/WhatsApp/dosya/panoya iletir.

Ek pip paketi GEREKMEZ: google-genai ve requests zaten requirements'ta.
Anahtar: app_config "gemini_api_key" (veya GEMINI_API_KEY ortam değişkeni).
"""

from __future__ import annotations

import base64
import datetime
import html
import os
import re
import subprocess
import sys
import urllib.parse
from pathlib import Path

try:
    from app_config import get_app_config_value
except Exception:  # tek başına kullanım
    def get_app_config_value(key, default=None):
        return default

DEFAULT_SEARCH_MODEL = "gemini-2.5-flash"
MAX_SOURCES = 8
MAX_ANSWER_CHARS = 6000
_UA = "Mozilla/5.0 (JARVIS)"


# ── Ortak ────────────────────────────────────────────────────────────────────
def _api_key() -> str:
    key = str(get_app_config_value("gemini_api_key", "") or "").strip()
    return key or os.environ.get("GEMINI_API_KEY", "").strip()


def _model() -> str:
    return str(get_app_config_value("search_model", DEFAULT_SEARCH_MODEL) or DEFAULT_SEARCH_MODEL)


def _gemini_generate(prompt: str, use_search: bool, system: str = "") -> tuple[str, list[tuple[str, str]]]:
    """(metin, [(başlık, url), ...]). Hata olursa istisna fırlatır."""
    key = _api_key()
    if not key:
        raise RuntimeError("Gemini API anahtarı yok.")
    from google import genai
    from google.genai import types

    client = genai.Client(api_key=key)
    cfg_kwargs = {"temperature": 0.3}
    if system:
        cfg_kwargs["system_instruction"] = system
    if use_search:
        cfg_kwargs["tools"] = [types.Tool(google_search=types.GoogleSearch())]
    resp = client.models.generate_content(
        model=_model(), contents=prompt, config=types.GenerateContentConfig(**cfg_kwargs)
    )
    text = (getattr(resp, "text", "") or "").strip()
    sources: list[tuple[str, str]] = []
    try:
        gm = resp.candidates[0].grounding_metadata
        for ch in (gm.grounding_chunks or []):
            web = getattr(ch, "web", None)
            if web and getattr(web, "uri", None):
                item = ((getattr(web, "title", "") or "").strip(), web.uri)
                if item[1] not in [s[1] for s in sources]:
                    sources.append(item)
    except Exception:
        pass
    return text, sources[:MAX_SOURCES]


# ── DuckDuckGo yedeği (Gemini kullanılamazsa) ────────────────────────────────
def _ddg_search(query: str, n: int) -> list[tuple[str, str, str]]:
    import requests

    r = requests.post(
        "https://html.duckduckgo.com/html/", data={"q": query},
        headers={"User-Agent": _UA}, timeout=12,
    )
    r.raise_for_status()
    out = []
    pat = re.compile(
        r'class="result__a"[^>]*href="(?P<u>[^"]+)"[^>]*>(?P<t>.*?)</a>.*?'
        r'class="result__snippet"[^>]*>(?P<s>.*?)</a>', re.S)
    for m in pat.finditer(r.text):
        url = html.unescape(m.group("u"))
        if "uddg=" in url:
            url = urllib.parse.unquote(url.split("uddg=", 1)[1].split("&", 1)[0])
        strip = lambda x: html.unescape(re.sub(r"<[^>]+>", "", x)).strip()
        out.append((strip(m.group("t")), strip(m.group("s")), url))
        if len(out) >= n:
            break
    return out


def _format_sources(sources: list[tuple[str, str]]) -> str:
    if not sources:
        return ""
    lines = [f"{i}. {t or 'Mənbə'} — {u}" for i, (t, u) in enumerate(sources, 1)]
    return "\nMənbələr:\n" + "\n".join(lines)


# ── google_search ────────────────────────────────────────────────────────────
def google_search(query: str, max_results: int = 5, open_browser: bool = False) -> str:
    query = (query or "").strip()
    if not query:
        return "Axtarış sorğusu boşdur."
    try:
        n = max(1, min(int(max_results or 5), MAX_SOURCES))
    except Exception:
        n = 5

    result = ""
    try:
        text, sources = _gemini_generate(
            f"Google-da araşdır və dəqiq, qısa xülasə ver: {query}",
            use_search=True,
            system=("Sən araşdırma köməkçisisən. Yalnız axtarış nəticələrinə əsaslan, uydurma. "
                    "Sualın dilində cavab ver. Əsas faktları 3-6 cümlə və ya qısa maddələrlə yaz. "
                    "Tarix/rəqəm varsa göstər; əmin deyilsənsə bunu de."),
        )
        if text:
            result = f"Axtarış: {query}\n\nXülasə:\n{text[:MAX_ANSWER_CHARS]}{_format_sources(sources[:n])}"
    except Exception as e:  # noqa: BLE001
        print(f"[google_search] Gemini grounding alınmadı: {e}")

    if not result:
        try:
            rows = _ddg_search(query, n)
        except Exception as e:  # noqa: BLE001
            return f"Axtarış alınmadı: {e}"
        if not rows:
            return f"'{query}' üçün nəticə tapılmadı."
        lines = [f"{i}. {t}\n   {s}\n   {u}" for i, (t, s, u) in enumerate(rows, 1)]
        result = f"Axtarış (DuckDuckGo yedəyi): {query}\n\n" + "\n".join(lines)

    if open_browser:
        try:
            from actions.browser import browser_control
            browser_control("search", None, query)
        except Exception:
            pass
    return result


# ── deliver_answer ───────────────────────────────────────────────────────────
_ALLOWED_SUFFIX = {".txt", ".md"}


def _safe_note_path(path: str) -> Path:
    home = Path.home().resolve()
    desktop = home / "Desktop"
    base = desktop if desktop.exists() else home
    stamp = datetime.datetime.now().strftime("%Y%m%d_%H%M%S")
    if not path:
        p = base / f"JARVIS_cavab_{stamp}.txt"
    else:
        p = Path(os.path.expanduser(path))
        if not p.is_absolute():
            p = base / p
    if p.suffix.lower() not in _ALLOWED_SUFFIX:
        p = p.with_name(p.name + ".txt")
    p = p.resolve()
    if home not in p.parents:
        raise ValueError("Fayl yalnız istifadəçi qovluğu daxilində yazıla bilər.")
    return p


def _copy_to_clipboard(text: str) -> None:
    text = text[:8000]
    if sys.platform == "darwin":
        subprocess.run(["pbcopy"], input=text.encode("utf-8"), check=True, timeout=5)
    elif sys.platform == "win32":
        b64 = base64.b64encode(text.encode("utf-8")).decode()
        cmd = ("Set-Clipboard -Value ([Text.Encoding]::UTF8.GetString("
               f"[Convert]::FromBase64String('{b64}')))")
        flags = 0x08000000
        subprocess.run(["powershell", "-NoProfile", "-Command", cmd], check=True,
                       timeout=10, creationflags=flags)
    else:
        for tool in (["wl-copy"], ["xclip", "-selection", "clipboard"]):
            try:
                subprocess.run(tool, input=text.encode("utf-8"), check=True, timeout=5)
                return
            except Exception:
                continue
        raise RuntimeError("wl-copy / xclip tapılmadı.")


def deliver_answer(text: str, destination: str = "chat", recipient_name: str = "",
                   phone_number: str = "", file_path: str = "", send_now: bool = False,
                   ui_write=None) -> str:
    """destination: chat | whatsapp | file | clipboard.
    ui_write: masaüstündə ui.write_answer (chat için). Yoksa (ajan/web) metin sonuçla döner,
    server.py onu web log'una yazar."""
    text = (text or "").strip()
    if not text:
        return "İletiləcək mətn boşdur."
    dest = (destination or "chat").strip().lower()
    dest = {"bura": "chat", "here": "chat", "sohbet": "chat", "söhbət": "chat", "log": "chat",
            "wa": "whatsapp", "dosya": "file", "fayl": "file", "pano": "clipboard",
            "buffer": "clipboard", "copy": "clipboard"}.get(dest, dest)

    if dest == "chat":
        if ui_write:
            ui_write(f"JARVIS: {text}")
        return "Cavab söhbət pəncərəsinə yazıldı."

    if dest == "whatsapp":
        from actions.whatsapp import send_whatsapp_message
        return send_whatsapp_message(text, phone_number, recipient_name, bool(send_now), "auto") \
            or "WhatsApp əməliyyatı tamamlandı."

    if dest == "file":
        try:
            p = _safe_note_path(file_path)
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(text + "\n", encoding="utf-8")
            return f"Cavab fayla yazıldı: {p}"
        except Exception as e:  # noqa: BLE001
            return f"Fayla yazıla bilmədi: {e}"

    if dest == "clipboard":
        try:
            _copy_to_clipboard(text)
            return "Cavab panoya kopyalandı."
        except Exception as e:  # noqa: BLE001
            return f"Panoya kopyalanmadı: {e}"

    return f"Naməlum təyinat: {destination}. chat | whatsapp | file | clipboard istifadə et."


# ── ask_gemini ───────────────────────────────────────────────────────────────
def ask_gemini(question: str, use_search: bool = True, deliver_to: str = "chat",
               recipient_name: str = "", phone_number: str = "", file_path: str = "",
               send_now: bool = False, ui_write=None) -> str:
    question = (question or "").strip()
    if not question:
        return "Gemini üçün sual boşdur."
    try:
        text, sources = _gemini_generate(
            question, use_search=bool(use_search),
            system="Sualın dilində dəqiq və qısa cavab ver. Uydurma; bilmirsənsə bunu de.",
        )
    except Exception as e:  # noqa: BLE001
        return f"Gemini cavab verə bilmədi: {e}"
    if not text:
        return "Gemini boş cavab qaytardı."
    full = text[:MAX_ANSWER_CHARS] + (_format_sources(sources) if use_search else "")
    dest = (deliver_to or "").strip().lower()
    if not dest or dest in {"model", "none", "yox", "yoxdur"}:
        return full
    status = deliver_answer(full, dest, recipient_name, phone_number, file_path, send_now, ui_write)
    return f"{status}\n\n{full}"
