# JARVIS patch: "Hey Jarvis", google_search, ask_gemini, deliver_answer

Fayllar `files/` altında öz yerlərinə kopyalanır (eyni qovluq quruluşu):
- YENİ: `wake_word.py` (main.py ilə yan-yana), `actions/gemini_tools.py`
- DƏYİŞƏN: `main.py`, `ui.py`, `tool_defs.py`, `jarvis_web/agent.py`, `jarvis_web/server.py`, `core/prompt.txt`
- Yalnız dəyişikliyi görmək/tətbiq etmək üçün: `diffs/*.diff` (`patch -p1 < diffs/x.diff`)

pip:  pip install SpeechRecognition   (yalnız səsli "Hey Jarvis" üçün; qalanı üçün əlavə paket lazım deyil)
Test: `python test_wake_and_tools.py` (layihə kökündən, wake_word.py və actions/ yanında)
