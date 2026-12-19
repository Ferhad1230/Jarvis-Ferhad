#!/usr/bin/env python3
"""
apply_android_patch.py — PC JARVIS-ini Android telefonu üçün hazırlayır (bir dəfə işlət).

    python apply_android_patch.py "C:\\yol\\JARVIS"          # layihə qovluğu (jarvis_web/ olan)
    python apply_android_patch.py "C:\\yol\\JARVIS" --check   # heç nə dəyişmədən yoxla

Nə edir (təkrar işlətmək təhlükəsizdir):
  1. remote_gateway.py + remote_standalone.py faylını jarvis_web/ qovluğuna kopyalayır
  2. jarvis_web/server.py-də ws_agent-dən sonra /ws/remote qeydiyyatını əlavə edir (əvvəl .bak_android yedək)
  3. Telefon ünvanını (LAN) çap edir. server.py yamaq olunmasa belə remote_standalone.py ilə işləyir.
"""
from __future__ import annotations

import argparse
import re
import shutil
import socket
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
MARK = "# --- android remote (apply_android_patch) ---"
SNIPPET = f'''
{MARK}
try:
    from remote_gateway import install as install_remote
    install_remote(app, agent_hub, lambda: TOKEN, config_getter=load_web_config)
    print("[Sunucu] 📱 Android körpüsü aktiv: /ws/remote")
except Exception as _e:  # noqa: BLE001
    print(f"[Sunucu] Android körpüsü yüklənmədi: {{_e}}")
'''


def lan_ip() -> str:
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("10.255.255.255", 1))
            return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("project", help="JARVIS layihə qovluğu (içində jarvis_web/ var)")
    ap.add_argument("--check", action="store_true")
    a = ap.parse_args()

    web = Path(a.project).expanduser().resolve() / "jarvis_web"
    server = web / "server.py"
    if not server.is_file():
        print(f"XƏTA: {server} tapılmadı. Layihə qovluğunu düz göstər."); return 1
    src = server.read_text(encoding="utf-8")
    already = MARK in src or "install_remote(" in src
    print(f"server.py: {'artıq yamaqlıdır' if already else 'yamaq lazımdır'}")
    if a.check:
        return 0

    for f in ("remote_gateway.py", "remote_standalone.py"):
        shutil.copy2(HERE / f, web / f)
        print(f"kopyalandı: jarvis_web/{f}")

    if not already:
        m = re.search(r'@app\.websocket\("/ws/agent"\)\s*\nasync def ws_agent\(.*?\n(?=\n\n(?:#|@|def |async def |class |\S)|\Z)', src, re.S)
        if not m:
            print("XƏTA: ws_agent funksiyası tapılmadı — əl ilə SERVER_PATCH.md-ni tətbiq et, "
                  "və ya sadəcə `python remote_standalone.py` işlət."); return 2
        shutil.copy2(server, server.with_name("server.py.bak_android"))
        server.write_text(src[:m.end()] + SNIPPET + src[m.end():], encoding="utf-8")
        print("server.py yamaqlandı (yedək: server.py.bak_android)")

    print("\nİndi JARVIS-i yenidən başlat. Telefonda PC tab-ına bunu yaz:")
    print(f"   http://{lan_ip()}:8765/?t=<token>   (token: web_config.json → \"token\")")
    print("Sonra Settings → PC → Connect. Port tutulubsa: python remote_standalone.py")
    return 0


if __name__ == "__main__":
    sys.exit(main())
