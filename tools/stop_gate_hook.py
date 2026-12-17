#!/usr/bin/env python3
"""Antigravity Stop hook: runs fast i18n/arch gates only when relevant files are dirty."""
import json
import subprocess
import sys
from pathlib import Path

# Editing a checker (or this hook) must re-run both gates: a checker change
# can silently stop catching what the other gate relies on, and the only
# way to notice locally is to execute the edited checker.
CHECKER_PATHS = (
    "tools/check_i18n.py",
    "tools/check_arch.py",
    "tools/stop_gate_hook.py",
)


def emit(payload: dict) -> None:
    sys.stdout.write(json.dumps(payload, ensure_ascii=False) + "\n")
    sys.stdout.flush()


def parse_porcelain_z(output: str) -> list:
    """Parse `git status --porcelain=v1 -z` output into dirty paths.

    The -z format is the machine-parsing format: filenames are never
    quoted or backslash-escaped, entries are NUL-terminated, and a
    rename/copy entry carries the destination path in the status entry
    followed by the source path as the next NUL-terminated field.
    Both sides of a rename are returned: renaming a .lua file away can
    break references just as deleting it can.
    """
    paths = []
    fields = output.split("\0")
    i = 0
    while i < len(fields):
        entry = fields[i]
        i += 1
        if len(entry) < 4:
            continue
        status, path = entry[:2], entry[3:]
        if path:
            paths.append(path.replace("\\", "/"))
        if ("R" in status or "C" in status) and i < len(fields):
            source = fields[i]
            i += 1
            if source:
                paths.append(source.replace("\\", "/"))
    return paths


def gates_for_paths(dirty_paths) -> tuple:
    """Return (need_i18n, need_arch) for a list of dirty paths."""
    lowered = [p.lower() for p in dirty_paths]
    checker_dirty = any(p.endswith(CHECKER_PATHS) for p in lowered)
    code_dirty = any(p.endswith((".lua", ".java")) for p in lowered)
    # check_i18n also validates getText/mod-key references in Lua and Java,
    # so a code-only change can break it without touching Translate JSON.
    need_i18n = checker_dirty or code_dirty or any(
        "/translate/" in p and p.endswith(".json") for p in lowered
    )
    # check_arch also enforces Java layering, so a Java-only change must
    # trigger it too.
    need_arch = checker_dirty or code_dirty
    return need_i18n, need_arch


def main() -> None:
    raw = sys.stdin.read().strip()
    if raw:
        try:
            hook_input = json.loads(raw)
        except Exception:
            emit({"decision": "allow"})
            return
    else:
        hook_input = {}

    if hook_input.get("continuationActive"):
        emit({"decision": "allow"})
        return
    term_reason = hook_input.get("terminationReason", "NO_TOOL_CALL")
    if term_reason != "NO_TOOL_CALL":
        emit({"decision": "allow"})
        return

    repo_root = Path(__file__).resolve().parent.parent
    # --untracked-files=all expands untracked directories into individual
    # files; the default "normal" mode collapses a new directory to a
    # single "dir/" entry, which hid new .lua/.java files in new folders
    # from the gate selection below.
    st = subprocess.run(
        ["git", "-C", str(repo_root), "status",
         "--porcelain=v1", "-z", "--untracked-files=all"],
        capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    if st.returncode != 0:
        emit({"decision": "allow"})
        return

    need_i18n, need_arch = gates_for_paths(parse_porcelain_z(st.stdout))

    failures = []
    if need_i18n:
        r = subprocess.run(
            [sys.executable, str(repo_root / "tools" / "check_i18n.py")],
            capture_output=True, text=True, encoding="utf-8", errors="replace",
        )
        if r.returncode != 0:
            failures.append(f"[check_i18n.py rc={r.returncode}]\n{(r.stdout + r.stderr).strip()}")

    if need_arch:
        r = subprocess.run(
            [sys.executable, str(repo_root / "tools" / "check_arch.py")],
            capture_output=True, text=True, encoding="utf-8", errors="replace",
        )
        if r.returncode != 0:
            failures.append(f"[check_arch.py rc={r.returncode}]\n{(r.stdout + r.stderr).strip()}")

    if failures:
        emit({
            "decision": "continue",
            "reason": "检测到本次修改触发的快速门禁失败，请修复后再结束：\n" + "\n\n".join(failures),
        })
        return

    emit({"decision": "allow"})


if __name__ == "__main__":
    main()
