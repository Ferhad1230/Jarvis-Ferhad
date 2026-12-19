"""
"Hey Jarvis" oyanma sözü.

PAUSED vəziyyətində mikrofon kadrları feed() ilə bu sinfə verilir; səs fəaliyyəti (enerji VAD) ilə
ifadə kəsilir və arxa fonda SpeechRecognition (Google Web Speech) ilə mətnə çevrilir.
"Hey Jarvis, Google-da X-i araşdır" kimi birləşik cümlədə əmr hissəsi ayrılıb on_wake(command) ilə verilir.

pip:  SpeechRecognition   (yoxdursa səsli oyanma söndürülür; mətnlə "Hey Jarvis" yenə işləyir)
Qeyd: tanıma üçün qısa ifadələr Google-un pulsuz Web Speech xidmətinə göndərilir (yalnız PAUSED olarkən).
"""

from __future__ import annotations

import array
import re
import threading
import time

# ── Mətn tərəfi (səsdən asılı deyil, test edilə bilər) ───────────────────────
_TR = str.maketrans({"ı": "i", "İ": "i", "ç": "c", "ş": "s", "ğ": "g", "ö": "o", "ü": "u", "ə": "e",
                     "Ç": "c", "Ş": "s", "Ğ": "g", "Ö": "o", "Ü": "u", "Ə": "e"})

_WAKE_RE = re.compile(
    r"^\W*(?:(?:hey|hay|hei|ey|hi|ok|okay|alo|salam|merhaba)\W+)?"
    r"(?:[jcg]arv[iy][sz]|cerv[iy][sz]|jarvi|j\W?a\W?r\W?v\W?i\W?s)\b[\s,.:;!?\-–]*(?P<cmd>.*)$",
    re.I | re.S,
)


def _fold(text: str) -> str:
    return (text or "").translate(_TR).lower()


def extract_command(text: str) -> tuple[bool, str]:
    """(oyanma sözü var?, ondan sonrakı əmr). Orijinal mətnin hərf-registrini saxlayır."""
    raw = (text or "").strip()
    if not raw:
        return False, ""
    folded = _fold(raw)           # translate tək simvolu tək simvola çevirir → uzunluq eyni qalır
    m = _WAKE_RE.match(folded)
    if not m:
        return False, ""
    cmd = raw[m.start("cmd"):].strip()
    return True, cmd


# ── Səs tərəfi ───────────────────────────────────────────────────────────────
class WakeWordListener:
    def __init__(self, on_wake, sample_rate: int = 16000, language: str = "tr-TR",
                 fallback_languages: tuple[str, ...] = ("en-US",), log=print):
        self.on_wake = on_wake
        self.rate = sample_rate
        self.langs = (language,) + tuple(fallback_languages)
        self.log = log
        self._buf = bytearray()
        self._speaking = False
        self._last_voice = 0.0
        self._started = 0.0
        self._noise = 300.0           # uyğunlaşan səs-küy səviyyəsi (RMS)
        self._busy = threading.Lock()
        self._cooldown_until = 0.0
        try:
            import speech_recognition as sr   # noqa: F401
            self.available = True
        except Exception:
            self.available = False
            self.log("[Wake] SpeechRecognition qurulu deyil — səsli oyanma söndürülüb "
                     "(pip install SpeechRecognition).")

    @staticmethod
    def _rms(chunk: bytes) -> float:
        if len(chunk) < 2:
            return 0.0
        a = array.array("h")
        a.frombytes(chunk[: len(chunk) // 2 * 2])
        return (sum(x * x for x in a) / len(a)) ** 0.5

    def reset(self):
        self._buf = bytearray()
        self._speaking = False

    def feed(self, chunk: bytes):
        """PAUSED olarkən hər mikrofon kadrı üçün çağır (16 kHz, mono, int16)."""
        if not self.available or time.time() < self._cooldown_until:
            return
        now = time.time()
        level = self._rms(chunk)
        threshold = max(self._noise * 2.2, 500.0)
        if level > threshold:
            if not self._speaking:
                self._speaking = True
                self._started = now
            self._last_voice = now
        else:
            self._noise = 0.98 * self._noise + 0.02 * level
        if self._speaking:
            self._buf.extend(chunk)
            ended = (now - self._last_voice) > 0.8
            too_long = (now - self._started) > 8.0
            if ended or too_long:
                pcm = bytes(self._buf)
                self.reset()
                if len(pcm) > self.rate * 2 * 0.35:      # ≥0.35 san
                    threading.Thread(target=self._recognize, args=(pcm,), daemon=True).start()
        elif len(self._buf) > self.rate * 2:             # təhlükəsizlik
            self.reset()

    def _recognize(self, pcm: bytes):
        if not self._busy.acquire(blocking=False):
            return
        try:
            import speech_recognition as sr
            rec = sr.Recognizer()
            audio = sr.AudioData(pcm, self.rate, 2)
            for lang in self.langs:
                try:
                    text = rec.recognize_google(audio, language=lang)
                except sr.UnknownValueError:
                    continue
                except Exception as e:  # şəbəkə və s.
                    self.log(f"[Wake] tanıma xətası: {e}")
                    return
                hit, cmd = extract_command(text)
                self.log(f"[Wake] ({lang}) {text!r} → wake={hit} cmd={cmd!r}")
                if hit:
                    self._cooldown_until = time.time() + 1.5
                    self.on_wake(cmd)
                    return
        finally:
            self._busy.release()
