"""
remote_standalone.py — telefon üçün MÜSTƏQİL körpü.

PC-də başqa bir JARVIS (server.py) artıq işləyirsə, portu doludursa, ya da /ws/remote yamasını
almayıbsa belə telefon bununla qoşula bilər: öz portunda (8790-dan başlayaraq ilk boş port)
/ws/remote açır və alətləri birbaşa agent.execute_tool ilə icra edir. Digər JARVIS-ə toxunmur.

İşə sal (jarvis_web/ qovluğunda, remote_gateway.py ilə yan-yana):
    python remote_standalone.py              # token remote_token.txt-də saxlanır
    python remote_standalone.py --port 8800  # xüsusi başlanğıc port
Çıxışdakı "Telefon ünvanı" sətrini telefonda PC tab-ına yapışdır (və ya QR kimi istifadə et).
"""
from __future__ import annotations

import argparse
import asyncio
import os
import secrets
import socket
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent))

import uvicorn
from fastapi import FastAPI

from remote_gateway import install


def _free_port(start: int, host: str = "0.0.0.0") -> int:
    for p in range(start, start + 60):
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
            try:
                s.bind((host, p))
                return p
            except OSError:
                continue
    raise SystemExit("Boş port tapılmadı.")


def _lan_ip() -> str:
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("10.255.255.255", 1))
            return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"


def _token() -> str:
    env = os.environ.get("JARVIS_REMOTE_TOKEN", "").strip()
    if env:
        return env
    f = HERE / "remote_token.txt"
    try:
        t = f.read_text(encoding="utf-8").strip()
        if t:
            return t
    except Exception:
        pass
    t = secrets.token_hex(16)
    try:
        f.write_text(t, encoding="utf-8")
    except Exception:
        pass
    return t


class LocalHub:
    """server.AgentHub əvəzi: alətlər eyni prosesdə icra olunur (ayrı agent.py lazım deyil)."""
    connected = True

    async def call_tool(self, name: str, args: dict) -> str:
        from agent import execute_tool  # gec import: yalnız lazım olanda ağır modullar yüklənir
        return await asyncio.to_thread(execute_tool, name, args)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8790)
    args = ap.parse_args()

    tok = _token()
    port = _free_port(args.port)
    app = FastAPI()
    install(app, LocalHub(), lambda: tok)
    print(f"\nTelefon ünvanı:  http://{_lan_ip()}:{port}/?t={tok}\n(Başqa JARVIS işləsə də bu ayrıca portda qoşulur.)\n")
    uvicorn.run(app, host="0.0.0.0", port=port, log_level="warning")


if __name__ == "__main__":
    main()
