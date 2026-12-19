# server.py patch (2 sətir)

`ws_agent` funksiyasından **sonra** əlavə et:

```python
from remote_gateway import install as install_remote
install_remote(app, agent_hub, lambda: TOKEN, config_getter=load_web_config)
```

`remote_gateway.py` faylını `server.py` ilə eyni qovluğa (jarvis_web/) at. Yenidən başlat.
İstəsən `web_config.json`-a `"remote_allow_shell": true` yaz (telefonda təsdiqlənmiş, allowlist-də olmayan shell əmrlərinə icazə; BLOCKED siyahı həmişə qüvvədədir).
Audit: `jarvis_web/remote_audit.log`.
