"""
remote_gateway.py — J.A.R.V.I.S Android telefonu üçün /ws/remote endpoint-i.

Niyə lazımdır: server.py yalnız brauzer (/ws/client) və PC agent (/ws/agent) qəbul edir.
Telefon isə Gemini-ni özü işlədir, yalnız PC alətlərini (shell_run, analyze_screen, ...) çağırmaq istəyir.
Bu modul telefonun alət çağırışlarını mövcud agent_hub.call_tool(...) üzərindən agent.py-yə ötürür.

Quraşdırma (server.py-də, ws_agent funksiyasından SONRA):

    from remote_gateway import install as install_remote
    install_remote(app, agent_hub, lambda: TOKEN)

Protokol (JSON mətn mesajları):
  server → phone : {"type":"hello","agent":bool,"host":str,"proto":1}
                   {"type":"agent_status","connected":bool}
                   {"type":"tool_result","id":str,"result":str}
                   {"type":"pong"}
  phone  → server: {"type":"tool_call","id":str,"name":str,"args":{}}
                   {"type":"ping"}
  Bağlanma kodları: 4401 yanlış token, 4403 uzaq giriş söndürülüb.

Təhlükəsizlik: token məcburidir; yalnız ALLOWED_TOOLS; shell_run server tərəfdə təkrar yoxlanır
(BLOCKED → rədd, riskli → yalnız web_config.json-da "remote_allow_shell": true olarsa və allowlist-dədirsə);
hər çağırış auditə yazılır.
"""
from __future__ import annotations

import asyncio
import datetime
import hmac
import json
import re
import socket
from pathlib import Path

from fastapi import WebSocket, WebSocketDisconnect

PROTO = 1

# agent.py execute_tool-un dəstəklədikləri (get_weather/save_memory/toggle_webcam telefonda yerli icra olunur)
ALLOWED_TOOLS = {
    "open_app", "sys_info", "get_calendar_events", "add_calendar_event", "delete_calendar_event",
    "get_reminders", "add_reminder", "browser_control", "shell_run", "play_media", "control_media",
    "get_youtube_channel_report", "analyze_screen", "send_whatsapp_message", "save_whatsapp_contact",
}

_BLOCKED = [
    "mkfs", "dd if=", ":(){:|:&};:", "shutdown", "reboot", "halt", ">:", "rm -rf /", "sudo rm -rf",
    "diskutil erase", "diskutil apfs deletecontainer", "format ", "diskpart", "bcdedit", "vssadmin delete",
    "cipher /w", "del /s", "rd /s", "rmdir /s", "remove-item -recurse", "clear-disk", "remove-partition",
    "restart-computer", "stop-computer", "set-executionpolicy", "reg delete", "sc delete",
]
_UNSAFE_PREFIXES = (
    "rm ", "mv ", "cp ", "chmod ", "chown ", "sudo ", "del ", "erase ", "rd ", "rmdir ", "move ", "ren ",
    "rename ", "icacls ", "takeown ", "attrib ", "runas ", "remove-item", "move-item", "rename-item", "set-acl",
)
_ALLOW_FIRST = {
    "ls", "dir", "pwd", "whoami", "hostname", "date", "uname", "df", "uptime", "ipconfig", "ifconfig",
    "tasklist", "systeminfo", "ver", "echo", "cat", "type", "head", "tail", "wc", "free", "ps",
    "get-date", "get-childitem", "get-process", "get-location", "get-content", "get-computerinfo",
    "write-output", "get-volume", "get-netipaddress",
}
_META = re.compile(r"[;&|<>`\n\r]|\$\(")


def _check_shell(cmd: str, allow_confirmed: bool) -> str | None:
    """None → icazə; str → rədd səbəbi. Telefon artıq təsdiq alıb (allow_confirmed) amma BLOCK həmişə qüvvədədir."""
    c = (cmd or "").strip()
    if not c:
        return "Boş əmr."
    low = c.lower()
    for b in _BLOCKED:
        if b in low:
            return f"Təhlükəli nümunə bloklandı: {b.strip()}"
    first = low.split()[0]
    safe = (first in _ALLOW_FIRST) and not _META.search(c) and not low.startswith(_UNSAFE_PREFIXES)
    if safe:
        return None
    if allow_confirmed:
        return None  # web_config.json: remote_allow_shell=true → telefonda təsdiqlənmiş əmrlər icra olunur
    return "Bu əmr allowlist-də deyil. PC-də web_config.json-da \"remote_allow_shell\": true et və ya əmri sadələşdir."


def _audit(path: Path | None, line: str) -> None:
    stamp = datetime.datetime.now().isoformat(timespec="seconds")
    print(f"[Remote] {line}", flush=True)
    if path is None:
        return
    try:
        with path.open("a", encoding="utf-8") as f:
            f.write(f"{stamp} {line}\n")
    except Exception:
        pass


def install(app, agent_hub, token_getter, config_getter=None, audit_path: str | None = None) -> None:
    """app: FastAPI; agent_hub: server.AgentHub; token_getter: () -> str; config_getter: () -> dict (ixtiyari)."""
    audit = Path(audit_path) if audit_path else Path(__file__).with_name("remote_audit.log")
    clients: set[WebSocket] = set()

    def cfg() -> dict:
        try:
            return dict(config_getter()) if config_getter else {}
        except Exception:
            return {}

    async def _status_pusher():
        last = None
        while True:
            await asyncio.sleep(1.0)
            cur = bool(agent_hub.connected)
            if cur != last:
                last = cur
                msg = json.dumps({"type": "agent_status", "connected": cur})
                for ws in list(clients):
                    try:
                        await ws.send_text(msg)
                    except Exception:
                        clients.discard(ws)

    started = {"v": False}

    @app.websocket("/ws/remote")
    async def ws_remote(ws: WebSocket):
        token = token_getter() or ""
        given = ws.query_params.get("token", "")
        if not token or not hmac.compare_digest(given.encode(), token.encode()):
            await ws.close(code=4401)
            return
        await ws.accept()
        if not started["v"]:
            started["v"] = True
            asyncio.get_event_loop().create_task(_status_pusher())
        clients.add(ws)
        who = ws.client.host if ws.client else "?"
        _audit(audit, f"telefon qoşuldu: {who}")
        try:
            await ws.send_text(json.dumps({
                "type": "hello", "agent": bool(agent_hub.connected),
                "host": socket.gethostname(), "proto": PROTO,
            }))
            while True:
                text = await ws.receive_text()
                try:
                    obj = json.loads(text)
                except Exception:
                    continue
                t = obj.get("type")
                if t == "ping":
                    await ws.send_text(json.dumps({"type": "pong"}))
                elif t == "tool_call":
                    asyncio.create_task(_handle_call(ws, obj, who))
        except (WebSocketDisconnect, asyncio.CancelledError):
            pass
        finally:
            clients.discard(ws)
            _audit(audit, f"telefon ayrıldı: {who}")

    async def _handle_call(ws: WebSocket, obj: dict, who: str):
        cid = str(obj.get("id", ""))
        name = str(obj.get("name", ""))
        args = obj.get("args") or {}
        if not isinstance(args, dict):
            args = {}
        args.pop("target", None)

        async def reply(result: str):
            try:
                await ws.send_text(json.dumps({"type": "tool_result", "id": cid, "result": result}))
            except Exception:
                pass

        if name not in ALLOWED_TOOLS:
            _audit(audit, f"{who} RƏDD (icazəsiz alət): {name}")
            await reply(f"Bu alət uzaqdan icra oluna bilməz: {name}")
            return
        if name == "shell_run":
            why = _check_shell(str(args.get("command", "")), bool(cfg().get("remote_allow_shell", False)))
            if why:
                _audit(audit, f"{who} shell RƏDD: {args.get('command')!r} — {why}")
                await reply(f"Komut PC tarafında engellendi: {why}")
                return
        _audit(audit, f"{who} → {name} {json.dumps(args, ensure_ascii=False)[:300]}")
        try:
            result = await agent_hub.call_tool(name, args)
        except Exception as e:  # noqa: BLE001
            result = f"Hata: {e}"
        await reply(str(result))
