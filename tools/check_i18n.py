#!/usr/bin/env python3
"""Verify 100% CN/EN key parity, placeholder parity (%1..%9), forbid Java printf
specifiers (%d/%s/%f) and bare % (since B42 42.20.2 a literal percent in mod
translation files must be written %%; the temporary shim accepting a bare %
logs an error and will be removed), reject duplicate keys within/across files
of one language,
and verify every referenced mod key exists: literal getText("...") in Lua plus any
mod-namespaced (_ER_) key literal in Lua/Java (KEYS tables, getTextOrNull,
Translator.getText), which a getText-only scan cannot see."""
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
MOD_LUA = ROOT / "Contents" / "mods" / "EmberRoutes" / "42" / "media" / "lua"
TRANS_DIR = MOD_LUA / "shared" / "Translate"
JAVA_SRC = ROOT / "java-src" / "src" / "main" / "java"

GETTEXT_RE = re.compile(r'getText\s*\(\s*["\']([^"\']+)["\']')
# Mod-owned keys carry the _ER_ namespace segment; vanilla keys (ContextMenu_Trade,
# IGUI_InventoryTooltip, ...) are referenced via getTextOrNull and must not be
# required to exist in the mod's own translation files.
MOD_KEY_LITERAL_RE = re.compile(r'["\']([A-Za-z][A-Za-z0-9_]*_ER_[A-Za-z0-9_]+)["\']')


def find_bad_percent(value: str) -> tuple[int, str] | None:
    """Return (index, snippet) of the first % that is neither the %% escape
    nor a %1..%9 placeholder, else None. %0 and %10+ are not valid B42
    placeholders (%10 renders as arg 1 followed by a literal 0), and a
    placeholder directly followed by $ (%1$s) is Java printf syntax that
    would render the $s literally."""
    i = 0
    while i < len(value):
        if value[i] != "%":
            i += 1
            continue
        nxt = value[i + 1] if i + 1 < len(value) else ""
        if nxt == "%":
            i += 2
            continue
        if nxt != "" and nxt in "123456789":
            after = value[i + 2] if i + 2 < len(value) else ""
            if after.isdigit() or after == "$":
                return i, value[i : i + 4]
            i += 2
            continue
        return i, value[i : i + 2]
    return None


def placeholders(value: str) -> set[str]:
    """Placeholder numbers (%1..%9) in a translation value, %% aware.

    A regex findall cannot tell %%1 (literal percent + digit 1) from %1
    (placeholder): it counts the escaped form too, so CN %%1 vs EN %1
    passed parity while CN %%1 vs EN %% failed it. Scan left to right,
    consuming %% escapes as a unit, like find_bad_percent.
    """
    found: set[str] = set()
    i = 0
    while i < len(value):
        if value[i] == "%" and i + 1 < len(value):
            nxt = value[i + 1]
            if nxt == "%":
                i += 2
                continue
            if nxt in "123456789":
                found.add(nxt)
                i += 2
                continue
        i += 1
    return found


def has_bad_printf(value: str) -> bool:
    """True if value contains an unescaped Java printf specifier
    (%d/%s/%f or %.Nf-style). %%s/%%d/%%.2f are literal text (escaped
    percent followed by letters) and must pass: a plain regex search
    matched the second % of the escape and rejected them, making a
    literal %s impossible to ship in either spelling."""
    i = 0
    while i < len(value):
        if value[i] != "%":
            i += 1
            continue
        nxt = value[i + 1] if i + 1 < len(value) else ""
        if nxt == "%":
            i += 2
            continue
        if nxt in "dsf":
            return True
        if nxt == ".":
            j = i + 2
            while j < len(value) and value[j].isdigit():
                j += 1
            if j > i + 2 and j < len(value) and value[j] in "dsf":
                return True
        i += 1
    return False


def load_lang(lang: str) -> dict[str, str]:
    merged: dict[str, str] = {}
    origin: dict[str, str] = {}
    lang_dir = TRANS_DIR / lang
    if not lang_dir.is_dir():
        print(f"[check_i18n] MISSING language directory: {lang_dir}", file=sys.stderr)
        sys.exit(1)
    for jf in sorted(lang_dir.glob("*.json")):
        pairs = json.loads(
            jf.read_text(encoding="utf-8"), object_pairs_hook=lambda p: p
        )
        if not isinstance(pairs, list):
            print(f"[check_i18n] Top level of {lang}/{jf.name} is not a JSON object", file=sys.stderr)
            sys.exit(1)
        for k, v in pairs:
            if k in origin:
                print(
                    f"[check_i18n] Duplicate key '{k}' in {lang}: defined in "
                    f"{origin[k]} and again in {jf.name}; the later definition "
                    "silently shadows the earlier one",
                    file=sys.stderr,
                )
                sys.exit(1)
            if not isinstance(v, str) or not v.strip():
                print(f"[check_i18n] Empty translation value for {lang}/{jf.name}:{k}", file=sys.stderr)
                sys.exit(1)
            if has_bad_printf(v):
                print(
                    f"[check_i18n] Forbidden printf specifier in {lang}/{jf.name}:{k} -> '{v}' "
                    "(use %1, %2... for B42 Translator.getText)",
                    file=sys.stderr,
                )
                sys.exit(1)
            bad = find_bad_percent(v)
            if bad is not None:
                print(
                    f"[check_i18n] Bare/invalid percent '{bad[1]}' at index {bad[0]} in "
                    f"{lang}/{jf.name}:{k} -> '{v}' (write %% for a literal percent, "
                    "%1..%9 for placeholders; B42 42.20.2+ logs bare % as an error)",
                    file=sys.stderr,
                )
                sys.exit(1)
            merged[k] = v
            origin[k] = jf.name
    return merged


def main() -> int:
    cn = load_lang("CN")
    en = load_lang("EN")

    only_cn = sorted(set(cn) - set(en))
    only_en = sorted(set(en) - set(cn))
    if only_cn or only_en:
        print(f"[check_i18n] Key parity mismatch! only_CN={only_cn}, only_EN={only_en}", file=sys.stderr)
        return 1

    for k in sorted(cn):
        p_cn = placeholders(cn[k])
        p_en = placeholders(en[k])
        if p_cn != p_en:
            print(f"[check_i18n] Placeholder mismatch on '{k}': CN={p_cn} vs EN={p_en}", file=sys.stderr)
            return 1

    missing_refs: list[tuple[str, str]] = []
    seen_refs: set[tuple[str, str]] = set()

    def check_ref(path: pathlib.Path, key: str) -> None:
        rel = str(path.relative_to(ROOT))
        if key not in cn and (rel, key) not in seen_refs:
            seen_refs.add((rel, key))
            missing_refs.append((rel, key))

    for lua_file in sorted(MOD_LUA.rglob("*.lua")):
        if "Translate" in lua_file.parts:
            continue
        content = lua_file.read_text(encoding="utf-8")
        for m in GETTEXT_RE.finditer(content):
            check_ref(lua_file, m.group(1))
        for m in MOD_KEY_LITERAL_RE.finditer(content):
            check_ref(lua_file, m.group(1))

    if JAVA_SRC.is_dir():
        for java_file in sorted(JAVA_SRC.rglob("*.java")):
            content = java_file.read_text(encoding="utf-8")
            for m in MOD_KEY_LITERAL_RE.finditer(content):
                check_ref(java_file, m.group(1))

    if missing_refs:
        for path, key in missing_refs:
            print(f"[check_i18n] Missing translation key '{key}' referenced in {path}", file=sys.stderr)
        return 1

    print(f"[check_i18n] OK: {len(cn)} keys symmetric across CN/EN, %1..%N placeholders & getText() verified.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
