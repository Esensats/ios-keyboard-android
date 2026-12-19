#!/usr/bin/env python3
"""Lists the English text the app shows (settings screens + tr("…") calls) for translation.
Writes app/src/main/assets/i18n/keys.txt. Kotlin "$x"/"${x}" parts become {0}, {1}…"""
import re, glob, json, sys
from pathlib import Path
ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/org/iosclone/keyboard"
WHOLE = [SRC / "settings/ui/IOSSettingsScreen.kt", SRC / "settings/ui/UpdateSheet.kt", SRC / "settings/ui/AppearanceSettings.kt", SRC / "settings/KeyCustomizationActivity.kt",
         SRC / "emoji/EmojiCategory.kt", SRC / "settings/ui/SettingsComponents.kt", SRC / "settings/ui/ExtraSettings.kt", SRC / "settings/ui/AiAdvancedSettingsUi.kt"]
LIT = re.compile(r'"((?:[^"\\$]|\\.|\$\{[^}]*\}|\$[A-Za-z_][A-Za-z0-9_]*)*)"')
CODEY = re.compile(r'^(https?:|www\.|[a-z_]+(\.[a-z_]+)+|#|ic_|sans-serif|fonts/|dictionaries/|[a-z]+_[a-z_]+$|[a-z]+$|%)')

def norm(s):
    n = [0]
    def sub(m):
        r = "{%d}" % n[0]; n[0] += 1; return r
    s = re.sub(r'\$\{[^}]*\}|\$[A-Za-z_][A-Za-z0-9_]*', sub, s)
    return s.replace('\\n', '\n').replace('\\"', '"').replace("\\'", "'")

keys = []
SKIP = {"{0}_{1}.png", "package:{0}", "{0}dp", "Apache 2.0", "iOS Keyboard", "iOS Keyboard {0}", "page_{0}",
        "keyboard-theme.json", ".fileprovider", "letters_", "{0}.txt"}
def add(s, force=False):
    s = norm(s)
    if force and s not in keys: keys.append(s); return
    if not re.search(r'[A-Za-z]{2,}', s) or CODEY.match(s) or s in keys or s in SKIP or "/" in s and " " not in s: return
    keys.append(s)

for f in WHOLE:
    for line in open(f, encoding="utf-8"):
        t = line.strip()
        if t.startswith("//") or t.startswith("*") or "Log." in t or "getString(\"" in t or "putString(" in t or "getBoolean(" in t or "contentDescription" in t and False:
            continue
        for m in LIT.finditer(line): add(m.group(1))
for f in glob.glob(str(SRC / "**/*.kt"), recursive=True):
    txt = open(f, encoding="utf-8").read()
    for m in re.finditer(r'\btr\(\s*"((?:[^"\\]|\\.)*)"', txt): add(m.group(1))
    for m in re.finditer(r'ui\.text\(\s*"((?:[^"\\]|\\.)*)"', txt): add(m.group(1))
    for m in re.finditer(r'(?:pill|item)\(\s*"((?:[^"\\]|\\.)*)"', txt): add(m.group(1))
extra = ["Writing Tools", "Proofread", "Rewrite", "Friendly", "Professional", "Concise", "Summary", "Key Points", "List", "Table",
         "Your Change", "Describe your change", "No text came back — try again.",
         "You’re offline. Connect to the internet, or use the on-device tools.",
         "Your Gemini API key was rejected. Check it in Keyboard Settings › Gemini API Key.",
         "Gemini is rate-limiting your key right now. Try again in a minute.", "Something went wrong.",
         "Copy your API key first (it starts with “AIza”).",
         "e.g. https://api.openai.com/v1 or http://192.168.1.20:11434/v1",
         "Couldn't reach {0}. Check the address and that the server is running.",
         "Couldn't reach {0}. Check the address and your connection.",
         "Set the server address and model in Keyboard Settings › AI Service.",
         "The AI service sent an empty answer.", "The AI service answered {0}: {1}",
         "Smileys & People", "Dictation", "Floating Keyboard", "Dock Keyboard", "Move keyboard", "space", "return", "search", "go", "send", "next", "done", "insert", "join",
"search", "go", "send", "next", "done", "insert", "join", "return", "System", "Light", "Dark", "Off", "Left", "Right",
         "Link", "Email", "Code", "Phone", "Number", "Text", "{0} min ago", "{0} h ago", "{0} d ago", "Yesterday",
         "OpenAI", "Groq", "OpenRouter", "Mistral", "Ollama (on your computer)", "LM Studio (on your computer)", "Other (OpenAI-compatible)",
         "Ollama", "LM Studio", "Other",
         "The key was rejected (HTTP {0}). Check it and try again.", "The service didn't list any models.", "Set the server address first.",
         "Later", "Update", "Allow", "Try Again",
         "You’re offline. Connect to the internet, or use the on-device tools.",
         "Set up an AI key first (Keyboard Settings › Writing Tools), or use the on-device tools.",
         "Your AI key was rejected. Check it in Keyboard Settings › Writing Tools.",
         "The AI service is busy with your key right now. Try again in a minute.",
         "Your AI key has no credit or quota left. Check your plan with the provider.",
         "That AI model isn’t available any more. Pick another model in Keyboard Settings.",
         "The AI service is having trouble right now. Try again in a moment.",
         "The AI service took too long to answer. Try again.",
         "Couldn’t make a secure connection to the AI service. Check the address and your network.",
         "The AI service declined to answer this text. Try rewording it, or use the on-device tools.",
         "No text came back. Try again.",
         "Couldn’t reach the AI service. Check the address and your connection.",
         "The AI service couldn’t answer right now. Try again, or use the on-device tools.",
         "The AI service redirected to a different address. Put the final address in Keyboard Settings › AI Service.",
         "Emoji font", "Word converter", "Autocorrect and predictions", "iOS Emoji", "Delete {0}?",
         "Reset", "Copy Link", "Share…", "Custom theme and colours", "Theme (iOS look)", "Import Font…",
         "Default", "Light", "Medium", "Bold", "Condensed", "Serif", "Monospace", "Casual", "Material You", "Dock Keyboard",
         "The layout is empty.", "Use at most 5 rows.", "A row has no keys.", "Use at most 14 keys in a row.",
         "Keys need a short label (up to 8 characters).", "That JSON isn't a list of rows.", "Each row must be a list of keys."]
for e in extra: add(e, force=True)
out = ROOT / "app/src/main/assets/i18n/keys.txt"
out.parent.mkdir(parents=True, exist_ok=True)
# Keep the existing order (translations are line-aligned with it): old keys first, new ones
# appended at the end. Keys no longer used stay, so line numbers never shift.
if out.exists():
    old_keys = [k.replace("\\n", "\n") for k in out.read_text(encoding="utf-8").rstrip("\n").split("\n")]
    keys = old_keys + [k for k in keys if k not in old_keys]
out.write_text("\n".join(k.replace("\n", "\\n") for k in keys) + "\n", encoding="utf-8")
print(len(keys), "strings ->", out.relative_to(ROOT))
