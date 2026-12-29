#!/usr/bin/env python3
"""Static architecture boundary checks for EmberRoutesV2 Lua & Java layout."""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
LUA_ROOT = ROOT / "Contents" / "mods" / "EmberRoutes" / "42" / "media" / "lua"
JAVA_ROOT = ROOT / "java-src" / "src" / "main" / "java" / "emberroutes"
BRIDGE_JAVA = JAVA_ROOT / "EmberRoutesBridge.java"
LUA_STUB = ROOT / "java-src" / "lua-stubs" / "EmberRoutes_Java_Globals.lua"

# String literals are replaced by quoted index placeholders ("0", "1", ...)
# in the cleaned source, so require targets can be recovered from the
# literal table while pattern checks never see string contents.
#
# Lua access forms are interchangeable (5.1 manual §2.3/§2.5.8): a.name is
# sugar for a["name"], v:name(...) for v.name(v, ...), and a literal key or
# module name may be split with .. concatenation. Every rule below must
# therefore recognise dot, bracket, colon and concatenated-literal forms
# plus same-file aliases (local b = EmberRoutesJava), or the bracketed
# spelling silently bypasses the gate. Two more spellings count: the
# table-call sugar f{...} (registerModule{...} never sees a parenthesis)
# and taking a banned member as a value instead of calling it in place
# (local r = EmberRoutesJava.reset; r() / local add = Events.OnTick.Add),
# plus rawset(t, "disableWorldMenu", v) for the flag write. A parenthesised
# prefixexp is the same value (§2.5: prefixexp ::= '(' exp ')'), so
# (EmberRoutesJava).reset / (Events.OnTick).Add / local b = (Kernel) are
# normalised by _strip_redundant_parens before any rule runs. Dynamic
# names (variables, calls)
# and aliases passed in as parameters or across files are not tracked.
LITERAL_CHAIN = r'"\d+"(?:\s*\.\.\s*"\d+")*'
LONG_BRACKET_OPEN_RE = re.compile(r"\[(=*)\[")
DISABLE_MENU_WRITE_RE = re.compile(r"\bdisableWorldMenu\s*=(?!=)")
HOT_EVENTS = ("OnTick", "OnTickEvenPaused", "LoadGridsquare", "ReuseGridsquare")
# EmberRoutesJava is EmberRoutesBridge exposed reflectively (Main.java
# Exposer.exposeClass), so a Lua reference to a method that does not exist
# is nil at runtime and only fails when that code path runs in game.
# Java modifier order is free (static public, public final static, ...)
# and annotations may sit between modifiers and the return type, so the
# modifier blob is captured and filtered for public+static in code.
JAVA_METHOD_RE = re.compile(
    r"\b((?:(?:public|static|final|synchronized|native|strictfp)\s+"
    r"|@[\w.]+(?:\s*\([^)]*\))?\s+)+)"
    r"(?:<[^>]+>\s+)?[\w.$]+(?:<[^;{}()]*>)?(?:\[\])*\s+([A-Za-z_]\w*)\s*\("
)
JAVA_BRIDGE_REF_RE = re.compile(r"\bEmberRoutesBridge\b")
STUB_FUNCTION_RE = re.compile(r"\bfunction\s+EmberRoutesJava\s*\.\s*([A-Za-z_]\w*)")

CLIENT_ONLY_PREFIXES = (
    "EmberRoutes/Boot",
    "EmberRoutes/UI",
    "EmberRoutes/Warehouse",
    "EmberRoutes/Npc",
    "EmberRoutes/Work",
    "EmberRoutes/Squad",
    "EmberRoutes/Caravan",
    "EmberRoutes/Compat",
    "EmberUI",
)
CORE_DOMAINS = ("Settlement", "Warehouse", "Npc", "Work", "Squad", "Caravan")

# 严格域级 DAG 单向拓扑阶：低层域严禁反向依赖高层域
DOMAIN_RANK = {
    "Settlement": 10,
    "Warehouse": 20,
    "Npc": 30,
    "Work": 40,
    "Squad": 50,
    "Caravan": 60,
    "UI": 70,
    "Compat": 80,
}


def _blank(text: str) -> str:
    return "".join("\n" if c == "\n" else " " for c in text)


def _long_bracket_end(src: str, start: int) -> tuple[int, str] | None:
    """If a long bracket [=*[ opens at start, return (end_index, content)."""
    m = LONG_BRACKET_OPEN_RE.match(src, start)
    if not m:
        return None
    close = "]" + m.group(1) + "]"
    content_start = m.end()
    # Lua drops a newline immediately after the opening bracket.
    if src.startswith("\r\n", content_start):
        content_start += 2
    elif src.startswith("\n", content_start):
        content_start += 1
    idx = src.find(close, content_start)
    if idx == -1:
        return len(src), src[content_start:]
    return idx + len(close), src[content_start:idx]


# Lua 5.1 short-string escapes (manual §2.1): the C-like letter escapes,
# a backslash before a real newline, and \ddd decimal (up to three digits).
# The literal table must hold the decoded value: require("EmberRoutes\47UI")
# loads EmberRoutes/UI, so keeping the raw "47" silently bypassed every
# rule that compares literal values (require domains, member names, event
# names, disableWorldMenu, compat globals, module keys).
_LUA_ESCAPES = {
    "a": "\a",
    "b": "\b",
    "f": "\f",
    "n": "\n",
    "r": "\r",
    "t": "\t",
    "v": "\v",
    "\\": "\\",
    '"': '"',
    "'": "'",
    "\n": "\n",
    "\r": "\n",
}


_PAREN_CHAIN_RE = re.compile(
    r"\(\s*([A-Za-z_]\w*(?:\s*[.:]\s*[A-Za-z_]\w*"
    r'|\s*\[\s*"\d+"(?:\s*\.\.\s*"\d+")*\s*\])*)\s*\)'
)
_LUA_KEYWORDS = frozenset(
    "and break do else elseif end false for function goto if in local nil "
    "not or repeat return then true until while".split()
)


def _strip_redundant_parens(clean: str) -> str:
    """Drop parentheses wrapping a plain name/member chain.

    (EmberRoutesJava).reset, ((Events.OnTick)).Add and local b = (Kernel)
    are the same values as the unparenthesised spellings, so every rule
    would need a parenthesised variant otherwise. Parentheses that are a
    call's argument list are kept: in foo(EmberRoutesJava).reset the
    receiver is foo's result, not EmberRoutesJava, and stripping would
    invent a bridge reference. A '(' directly after a non-keyword name,
    ')' , ']' , '}' or a string placeholder is such a call/index tail;
    after an operator, separator, '(' or keyword it is grouping.
    """
    while True:
        out: list[str] = []
        pos = 0
        changed = False
        for m in _PAREN_CHAIN_RE.finditer(clean):
            before = clean[: m.start()].rstrip()
            prev = re.search(r"[A-Za-z_]\w*$", before)
            is_call_tail = bool(before) and (
                before[-1] in ")]}\""
                or (prev is not None and prev.group(0) not in _LUA_KEYWORDS)
            )
            if is_call_tail:
                continue
            out.append(clean[pos : m.start()])
            out.append(f" {m.group(1)} ")
            pos = m.end()
            changed = True
        if not changed:
            return clean
        out.append(clean[pos:])
        clean = "".join(out)


def scan_lua(src: str) -> tuple[str, list[str], list[str]]:
    """Blank comments and string contents; return (clean, require targets).

    A regex-only comment strip is not string-aware: "--" inside a string
    hid the rest of the line from every check, "--[[" inside a string hid
    following lines, and violation-shaped text inside a string was a
    false positive. Long-string requires (require[[mod]]) were missed.
    """
    out: list[str] = []
    literals: list[str] = []
    i, n = 0, len(src)
    while i < n:
        if src.startswith("--", i):
            long = _long_bracket_end(src, i + 2)
            if long is not None:
                end, _ = long
                out.append(_blank(src[i:end]))
                i = end
            else:
                nl = src.find("\n", i)
                end = n if nl == -1 else nl
                out.append(_blank(src[i:end]))
                i = end
        elif src[i] in "\"'":
            quote = src[i]
            j = i + 1
            chars: list[str] = []
            while j < n and src[j] != quote and src[j] != "\n":
                if src[j] == "\\" and j + 1 < n:
                    esc = src[j + 1]
                    if "0" <= esc <= "9":
                        k = j + 1
                        while k < n and k < j + 4 and "0" <= src[k] <= "9":
                            k += 1
                        chars.append(chr(int(src[j + 1 : k]) & 0xFF))
                        j = k
                    else:
                        # Unknown escapes keep the escaped character,
                        # matching the previous behaviour.
                        chars.append(_LUA_ESCAPES.get(esc, esc))
                        j += 2
                else:
                    chars.append(src[j])
                    j += 1
            end = j + 1 if j < n and src[j] == quote else j
            out.append(f'"{len(literals)}"')
            literals.append("".join(chars))
            i = end
        elif src[i] == "[" and (long := _long_bracket_end(src, i)) is not None:
            end, content = long
            out.append(f'"{len(literals)}"')
            literals.append(content)
            i = end
        else:
            out.append(src[i])
            i += 1
    clean = _strip_redundant_parens("".join(out))
    return clean, require_targets(clean, literals), literals


def _chain_value(chain: str, literals: list[str]) -> str:
    return "".join(literals[int(i)] for i in re.findall(r'"(\d+)"', chain))


def _aliases(clean: str, global_name: str) -> set[str]:
    """Same-file aliases: local b = <global> (not b = <global>.field)."""
    pattern = rf"\b([A-Za-z_]\w*)\s*=(?!=)\s*{global_name}\b(?!\s*[.\[:(\"'])"
    return set(re.findall(pattern, clean))


def require_targets(clean: str, literals: list[str]) -> list[str]:
    """Module names from require calls in every literal form:
    require "m", require("m"), require(("m")), require("a" .. "b"),
    and the same through a same-file alias (local r = require)."""
    targets: list[str] = []
    for callee in ["require", *_aliases(clean, "require")]:
        name = re.escape(callee)
        parenthesised = rf"\b{name}\s*(?:\(\s*)+({LITERAL_CHAIN})\s*(?:\)\s*)+"
        bare = rf'\b{name}\s*("\d+")'
        for chain in re.findall(parenthesised, clean):
            targets.append(_chain_value(chain, literals))
        for chain in re.findall(bare, clean):
            targets.append(_chain_value(chain, literals))
    return list(dict.fromkeys(targets))


def member_refs(clean: str, literals: list[str], global_name: str) -> list[str]:
    """Field names read off a global (or its same-file aliases) via
    .name, :name and ["name"] / ["na" .. "me"] forms."""
    refs: list[str] = []
    for base in [global_name, *_aliases(clean, global_name)]:
        name = re.escape(base)
        refs += re.findall(rf"\b{name}\s*[.:]\s*([A-Za-z_]\w*)", clean)
        for chain in re.findall(rf"\b{name}\s*\[\s*({LITERAL_CHAIN})\s*\]", clean):
            refs.append(_chain_value(chain, literals))
    return refs


def calls_member(clean: str, literals: list[str], global_name: str, member: str) -> bool:
    """True if <global>.member / :member / ["member"] (or via alias) is called."""
    for base in [global_name, *_aliases(clean, global_name)]:
        name = re.escape(base)
        if re.search(rf"\b{name}\s*[.:]\s*{member}\s*\(", clean):
            return True
        for chain in re.findall(
            rf"\b{name}\s*\[\s*({LITERAL_CHAIN})\s*\]\s*\(", clean
        ):
            if _chain_value(chain, literals) == member:
                return True
    return False


def events_add_call(clean: str, literals: list[str]) -> bool:
    """Events.<Name>.Add referenced in dot/bracket/alias forms.

    A reference counts, not only an immediate call: taking Add as a
    value (local add = Events.OnTick.Add; add(fn)) registers the same
    handler while never spelling Add( at the registration site."""
    for base in ["Events", *_aliases(clean, "Events")]:
        name = re.escape(base)
        pattern = (
            rf"\b{name}\s*(?:\.\s*[A-Za-z_]\w*|\[\s*{LITERAL_CHAIN}\s*\])"
            rf"\s*(?:\.\s*Add\b|\[\s*({LITERAL_CHAIN})\s*\])"
        )
        for chain in re.findall(pattern, clean):
            if not chain or _chain_value(chain, literals) == "Add":
                return True
    return False


def bypass_hot_event(clean: str, literals: list[str]) -> bool:
    """:on(Events.<hot>) in dot/bracket/alias forms."""
    for base in ["Events", *_aliases(clean, "Events")]:
        name = re.escape(base)
        if re.search(
            rf":on\s*\(\s*{name}\s*\.\s*(?:{'|'.join(HOT_EVENTS)})\b", clean
        ):
            return True
        for chain in re.findall(
            rf":on\s*\(\s*{name}\s*\[\s*({LITERAL_CHAIN})\s*\]", clean
        ):
            if _chain_value(chain, literals) in HOT_EVENTS:
                return True
    return False


def disable_menu_write(clean: str, literals: list[str]) -> bool:
    if DISABLE_MENU_WRITE_RE.search(clean):
        return True
    for chain in re.findall(rf"\[\s*({LITERAL_CHAIN})\s*\]\s*=(?!=)", clean):
        if _chain_value(chain, literals) == "disableWorldMenu":
            return True
    # rawset(t, "disableWorldMenu", v) writes the same flag without an
    # assignment spelling, as does a same-file alias (local rs = rawset).
    # Only the second argument is the key: the literal as a value
    # (rawset(t, "x", "disableWorldMenu")) is data.
    # Arguments are split at top-level commas; string contents are
    # already placeholders, so depth tracking over (){}[] suffices.
    callees = ["rawset", *_aliases(clean, "rawset")]
    for m in re.finditer(
        r"\b(?:" + "|".join(re.escape(c) for c in callees) + r")\s*\(", clean
    ):
        args, depth, cur = [], 0, []
        for ch in clean[m.end():]:
            if ch in "([{":
                depth += 1
            elif ch in ")]}":
                if depth == 0:
                    break
                depth -= 1
            if ch == "," and depth == 0:
                args.append("".join(cur))
                cur = []
            else:
                cur.append(ch)
        args.append("".join(cur))
        if len(args) >= 2:
            key = args[1].strip()
            if re.fullmatch(LITERAL_CHAIN, key) and \
                    _chain_value(key, literals) == "disableWorldMenu":
                return True
    return False


MODULE_DEF_KEYS = frozenset(
    {
        "id",
        "onModDataReady",
        "onWorldReady",
        "onPlayerCreated",
        "onTickPaused",
        "onTeardown",
        "tick",
        "ticks",
    }
)
_LUA_TOKEN_RE = re.compile(
    r'"\d+"|[A-Za-z_]\w*|\.\.|==|~=|<=|>=|::|[{}()\[\],;=<>+\-*/%^#.:]'
)


def unknown_module_keys(clean: str, literals: list[str]) -> list[str]:
    """Top-level keys of Kernel.registerModule({...}) that Kernel never reads.

    Module defs are plain Lua tables: a misspelled lifecycle key
    (onInitModData for onModDataReady) is stored and silently never
    dispatched -- no error at registration or at the event. Only the
    Kernel receiver counts (Theme.registerModule has its own schema),
    in dot/bracket/concatenated/alias forms. Keys are read at the def
    table's top level only: nested tick={stage=..., fn=...} keys and
    assignments inside hook bodies are not module keys. Dynamic keys
    (variables, calls) are not tracked, matching the other rules.
    """
    starts: list[int] = []  # index just past the def table's opening brace
    for base in ["Kernel", *_aliases(clean, "Kernel")]:
        name = re.escape(base)
        # Parenthesised and table-call-sugar spellings alike:
        # registerModule({...}), registerModule(({...})) and
        # registerModule{...} pass the same def table; the sugar form
        # has no parenthesis to anchor on.
        for m in re.finditer(
            rf"\b{name}\s*[.:]\s*registerModule\s*(?:\(\s*)*\{{", clean
        ):
            starts.append(m.end())
        for m in re.finditer(
            rf"\b{name}\s*\[\s*({LITERAL_CHAIN})\s*\]\s*(?:\(\s*)*\{{", clean
        ):
            if _chain_value(m.group(1), literals) == "registerModule":
                starts.append(m.end())

    unknown: list[str] = []
    for start in starts:
        brace_depth = 1
        block_depth = 0
        pending_loop_do = 0
        prev = "{"
        tokens = list(_LUA_TOKEN_RE.finditer(clean, start))
        i = 0
        while i < len(tokens) and brace_depth > 0:
            tok = tokens[i].group(0)
            at_top = brace_depth == 1 and block_depth == 0
            if at_top and prev in ("{", ",", ";"):
                key = None
                consumed = 0
                if re.fullmatch(r"[A-Za-z_]\w*", tok) and i + 1 < len(tokens) \
                        and tokens[i + 1].group(0) == "=":
                    key, consumed = tok, 1
                elif tok == "[":
                    chain = []
                    j = i + 1
                    while j < len(tokens) and (
                        re.fullmatch(r'"\d+"', tokens[j].group(0))
                        or tokens[j].group(0) == ".."
                    ):
                        chain.append(tokens[j].group(0))
                        j += 1
                    if chain and j + 1 < len(tokens) \
                            and tokens[j].group(0) == "]" \
                            and tokens[j + 1].group(0) == "=":
                        key = _chain_value(" ".join(chain), literals)
                        consumed = j - i + 1
                if key is not None:
                    if key not in MODULE_DEF_KEYS and key not in unknown:
                        unknown.append(key)
                    prev = "="
                    i += consumed + 1
                    continue
            if tok == "{":
                brace_depth += 1
            elif tok == "}":
                brace_depth -= 1
            elif tok in ("function", "if", "repeat"):
                block_depth += 1
            elif tok in ("for", "while"):
                block_depth += 1
                pending_loop_do += 1
            elif tok == "do":
                if pending_loop_do > 0:
                    pending_loop_do -= 1
                else:
                    block_depth += 1
            elif tok in ("end", "until"):
                block_depth = max(0, block_depth - 1)
            prev = tok
            i += 1
    return unknown


def compat_leak(clean: str, literals: list[str]) -> bool:
    """getActivatedMods as a whole identifier or bracket key; a longer
    identifier merely containing the substring is not a call."""
    if re.search(r"\bgetActivatedMods\b", clean):
        return True
    for chain in re.findall(rf"\[\s*({LITERAL_CHAIN})\s*\]", clean):
        if _chain_value(chain, literals) == "getActivatedMods":
            return True
    return False


def strip_java_comments_and_strings(src: str) -> str:
    """Blank // and /* */ comments, string/char literals and text blocks,
    so a Patch_ mention in a comment or string is not a layer violation."""
    out: list[str] = []
    i, n = 0, len(src)
    while i < n:
        if src.startswith("//", i):
            nl = src.find("\n", i)
            end = n if nl == -1 else nl
            out.append(_blank(src[i:end]))
            i = end
        elif src.startswith("/*", i):
            idx = src.find("*/", i + 2)
            end = n if idx == -1 else idx + 2
            out.append(_blank(src[i:end]))
            i = end
        elif src.startswith('\"\"\"', i):
            idx = src.find('\"\"\"', i + 3)
            end = n if idx == -1 else idx + 3
            out.append(_blank(src[i:end]))
            i = end
        elif src[i] in "\"'":
            quote = src[i]
            j = i + 1
            while j < n and src[j] != quote and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            end = j + 1 if j < n and src[j] == quote else j
            out.append(_blank(src[i:end]))
            i = end
        else:
            out.append(src[i])
            i += 1
    return "".join(out)


def extract_target_domain(mod_name: str) -> str | None:
    if not mod_name.startswith("EmberRoutes/"):
        return None
    parts = mod_name.split("/")
    if len(parts) >= 3 and parts[1] in DOMAIN_RANK:
        return parts[1]
    return None


def detect_require_cycles(graph: dict[str, list[str]]) -> list[str]:
    errors: list[str] = []
    state: dict[str, int] = {}  # 0=unvisited, 1=visiting, 2=done
    stack: list[str] = []

    def dfs(node: str) -> None:
        state[node] = 1
        stack.append(node)
        for nxt in graph.get(node, ()):
            st = state.get(nxt, 0)
            if st == 1:
                idx = stack.index(nxt)
                cycle = " -> ".join(stack[idx:] + [nxt])
                errors.append(f"[lua-cycle] Circular require detected: {cycle}")
            elif st == 0 and nxt in graph:
                dfs(nxt)
        stack.pop()
        state[node] = 2

    for node in sorted(graph.keys()):
        if state.get(node, 0) == 0:
            dfs(node)
    return errors


def java_public_static_methods(text: str) -> set[str]:
    """Public static method names in comment/string-blanked Java source,
    whatever the modifier order or annotations between them."""
    names = set()
    for modifiers, name in JAVA_METHOD_RE.findall(text):
        words = set(re.findall(r"[A-Za-z]+", modifiers))
        if "public" in words and "static" in words:
            names.add(name)
    return names


def bridge_method_names() -> set[str]:
    if not BRIDGE_JAVA.is_file():
        return set()
    text = strip_java_comments_and_strings(BRIDGE_JAVA.read_text(encoding="utf-8"))
    return java_public_static_methods(text)


def bridge_refs(clean: str, literals: list[str]) -> list[str]:
    """Method names referenced via EmberRoutesJava in one Lua file,
    in dot, colon, bracket and concatenated-literal forms, directly or
    through a same-file alias."""
    return member_refs(clean, literals, "EmberRoutesJava")


def check_bridge_stub(bridge_methods: set[str]) -> list[str]:
    """The EmmyLua stub is generated by the local Gradle build only, so a
    Bridge change merged without rebuilding leaves editors (and anyone
    reading the stub as the API list) with a stale surface."""
    if not LUA_STUB.is_file():
        return [f"[bridge-stub] {LUA_STUB.relative_to(ROOT)} is missing; run the Gradle build to regenerate it"]
    stub_names = set(STUB_FUNCTION_RE.findall(LUA_STUB.read_text(encoding="utf-8")))
    errors: list[str] = []
    for name in sorted(bridge_methods - stub_names):
        errors.append(
            f"[bridge-stub] EmberRoutesJava.{name} exists in EmberRoutesBridge but not in "
            f"java-src/lua-stubs/EmberRoutes_Java_Globals.lua; regenerate via the Gradle build"
        )
    for name in sorted(stub_names - bridge_methods):
        errors.append(
            f"[bridge-stub] EmberRoutesJava.{name} is in java-src/lua-stubs/EmberRoutes_Java_Globals.lua "
            f"but not in EmberRoutesBridge; regenerate via the Gradle build"
        )
    return errors


def check_lua_boundaries(bridge_methods: set[str]) -> list[str]:
    errors: list[str] = []
    client_dir = LUA_ROOT / "client"
    client_mods: set[str] = set()
    if client_dir.is_dir():
        for p in client_dir.rglob("*.lua"):
            rel = p.relative_to(client_dir).as_posix()[:-4]
            client_mods.add(rel)

    req_graph: dict[str, list[str]] = {}

    for lf in sorted(LUA_ROOT.rglob("*.lua")):
        if "Translate" in lf.parts:
            continue
        rel = lf.relative_to(LUA_ROOT).as_posix()
        parts = lf.relative_to(LUA_ROOT).parts  # e.g. ('shared', 'EmberRoutes', 'Settlement', 'SettlementStore.lua')
        side = parts[0]
        mod_key = "/".join(parts[1:])[:-4]
        domain = parts[2] if len(parts) >= 4 else None
        clean, reqs, literals = scan_lua(lf.read_text(encoding="utf-8"))
        req_graph[mod_key] = [r for r in reqs if r.startswith("EmberRoutes/")]

        if side == "shared":
            for mod in reqs:
                if mod in client_mods or any(mod == p or mod.startswith(p + "/") for p in CLIENT_ONLY_PREFIXES):
                    errors.append(f"[shared->client] {rel} must not require client module '{mod}'")

        if rel == "shared/EmberRoutes/Kernel.lua":
            for mod in reqs:
                if mod.startswith("EmberRoutes/") or mod == "EmberUI" or mod.startswith("EmberUI/"):
                    errors.append(f"[kernel-purity] Kernel.lua must not require '{mod}'")

        if domain in CORE_DOMAINS:
            for mod in reqs:
                if (
                    mod.startswith("EmberRoutes/UI")
                    or mod.startswith("EmberRoutes/Compat")
                    or mod == "EmberUI"
                    or mod.startswith("EmberUI/")
                ):
                    errors.append(f"[domain->ui/compat] {rel} must not require '{mod}'")

        if domain in DOMAIN_RANK:
            src_rank = DOMAIN_RANK[domain]
            for mod in reqs:
                target_domain = extract_target_domain(mod)
                if target_domain and DOMAIN_RANK[target_domain] > src_rank:
                    errors.append(
                        f"[domain-dag] {rel} ({domain}) must not require higher-layer domain '{target_domain}' ({mod})"
                    )

        if domain != "Compat" and compat_leak(clean, literals):
            errors.append(f"[compat-leak] {rel} must not call getActivatedMods outside Compat/")

        if rel != "shared/EmberRoutes/Kernel.lua":
            # Any reference counts, not only an immediate call: taking
            # reset as a value (local r = EmberRoutesJava.reset; r())
            # performs the same global reset past a call-only check.
            if "reset" in bridge_refs(clean, literals):
                errors.append(
                    f"[raw-global-reset] {rel} must not reference EmberRoutesJava.reset; use domain-scoped reset*()"
                )

        for key in unknown_module_keys(clean, literals):
            errors.append(
                f"[module-lifecycle] {rel} registers Kernel module key '{key}', "
                f"which Kernel never dispatches (known keys: "
                f"{', '.join(sorted(MODULE_DEF_KEYS))})"
            )

        for name in sorted(set(bridge_refs(clean, literals))):
            if name not in bridge_methods:
                errors.append(
                    f"[bridge-ref] {rel} references EmberRoutesJava.{name}, "
                    f"which is not a public static method of EmberRoutesBridge"
                )

        if rel not in ("shared/EmberRoutes/Kernel.lua", "client/EmberRoutes/Boot.lua"):
            if events_add_call(clean, literals):
                errors.append(f"[raw-events] {rel} must register Events via Kernel/scope instead of Events.*.Add")
            if disable_menu_write(clean, literals):
                errors.append(f"[raw-flag] {rel} must use scope:acquireGlobalFlag instead of writing disableWorldMenu")
            if bypass_hot_event(clean, literals):
                errors.append(
                    f"[bypass-pipeline] {rel} must use Kernel tick stages / Java Patch_IsoChunk instead of scope:on hot events"
                )

    errors.extend(detect_require_cycles(req_graph))
    return errors


def check_java_boundaries() -> list[str]:
    errors: list[str] = []
    if not JAVA_ROOT.is_dir():
        return errors
    for jf in sorted(JAVA_ROOT.glob("*.java")):
        if jf.name not in ("Main.java", "EmberRoutesBridge.java") and not jf.name.startswith("Patch_"):
            errors.append(f"[java-root] Non-entry/non-patch class {jf.name} should live in a domain package")
    for sub in sorted(JAVA_ROOT.iterdir()):
        if not sub.is_dir():
            continue
        for jf in sorted(sub.rglob("*.java")):
            text = strip_java_comments_and_strings(jf.read_text(encoding="utf-8"))
            if JAVA_BRIDGE_REF_RE.search(text) or "Patch_" in text:
                errors.append(f"[java-layer] {jf.relative_to(ROOT)} must not depend on Bridge or Patch_*")
    return errors


def main() -> int:
    bridge_methods = bridge_method_names()
    errors = (
        check_lua_boundaries(bridge_methods)
        + check_bridge_stub(bridge_methods)
        + check_java_boundaries()
    )
    if errors:
        for e in errors:
            print(f"[check_arch] VIOLATION: {e}", file=sys.stderr)
        return 1
    print("[check_arch] OK: Lua & Java layered DAG boundaries and EmberRoutesJava bridge references verified.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
