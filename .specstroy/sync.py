"""Bind this checkout to one chat and attach its transcript to ordinary Git pushes."""
import argparse
import ctypes
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import uuid

sys.dont_write_bytecode = True
from archive import render
from versions import DIRECTORY, plan

INNER = "SPECSTROY_INNER"
OWNER = "# Installed by Fold Remote .specstroy"
SCRIPT = Path(__file__).resolve()
ROOT = SCRIPT.parent.parent


def git(*args, data=None, env=None, check=True):
    return subprocess.run(["git", *args], cwd=ROOT, input=data, stdout=subprocess.PIPE,
                          check=check, env=env)


def value(*args):
    return git(*args).stdout.decode("utf-8").strip()


def setting(key):
    return value("config", "--local", "--get", "specstroy." + key)


def branch_ref():
    ref = git("symbolic-ref", "-q", "HEAD", check=False)
    return ref.stdout.decode().strip() if ref.returncode == 0 else ""


def state_dir():
    path = Path(value("rev-parse", "--absolute-git-dir")) / "specstroy-state"
    path.mkdir(exist_ok=True)
    return path


def atomic_file(path, data):
    path = Path(path)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        tmp = Path(f.name)
        try:
            f.write(data)
        except BaseException:
            f.close()
            tmp.unlink(missing_ok=True)
            raise
    try:
        os.replace(tmp, path)
    finally:
        tmp.unlink(missing_ok=True)


def working_plan(source, thread, title):
    paths = [p.relative_to(ROOT).as_posix() for p in SCRIPT.parent.glob("*.html")]
    return plan(paths, lambda p: (ROOT / p).read_bytes(), branch_ref(),
                render=lambda old: render(source, thread, title, previous=old))


def committed_plan(base, branch, **options):
    names = git("ls-tree", "-r", "--name-only", "-z", base, "--", ".specstroy").stdout
    paths = names.decode("utf-8").split("\0")
    return plan(paths, lambda p: git("cat-file", "blob", f"{base}:{p}").stdout, branch, **options)


def write_html(changes):
    # Save snapshots first so an interrupted migration can still recover the legacy transcript.
    for path in sorted(changes, key=lambda p: p == DIRECTORY):
        atomic_file(ROOT / path, changes[path])
    if changes:
        digests = {p: hashlib.sha256(content).hexdigest() for p, content in changes.items()}
        atomic_file(state_dir() / "preview.json", json.dumps([branch_ref(), digests]).encode())


def install(args):
    if Path(value("rev-parse", "--show-toplevel")).resolve() != ROOT:
        raise ValueError("Run from the checkout containing .specstroy")
    source = Path(args.session).resolve(strict=True)
    thread = str(uuid.UUID(args.thread))
    changes, edition, _ = working_plan(source, thread, args.title)
    url = value("remote", "get-url", "--push", args.remote)
    if git("config", "--get", "core.hooksPath", check=False).returncode == 0:
        raise ValueError("This checkout has a custom hooksPath. Its hooks need to be composed explicitly.")
    hooks = Path(value("rev-parse", "--path-format=absolute", "--git-path", "hooks"))
    hooks.mkdir(exist_ok=True)
    names = ("pre-push", "reference-transaction")
    for name in names:
        h = hooks / name
        if h.exists() and OWNER.encode() not in h.read_bytes()[:300]:
            raise ValueError(f"Existing {name} hook at {h}")
    # A direct native shebang gives both callbacks the same parent Git process on Windows.
    for key, val in (("sessionFile", str(source)), ("thread", thread), ("title", args.title),
                     ("remote", args.remote), ("pushUrl", url)):
        git("config", "--local", "specstroy." + key, val)
    for name in names:
        shim = "\n".join((
            "#!" + Path(sys.executable).as_posix(), OWNER,
            "import os, runpy, sys", "from pathlib import Path",
            "if os.environ.get('SPECSTROY_INNER'): sys.exit(0)",
            "if 'reference-transaction' in sys.argv[0] and sys.argv[1:] != ['committed']: sys.exit(0)",
            "script = Path.cwd() / '.specstroy' / 'sync.py'",
            "if script.is_file():",
            f"    sys.argv = [str(script), 'hook', '{name}', *sys.argv[1:]]",
            "    sys.path.insert(0, str(script.parent))",
            "    runpy.run_path(str(script), run_name='__main__')", "",
        ))
        h = hooks / name
        atomic_file(h, shim.encode("utf-8"))
        h.chmod(0o755)
    write_html(changes)
    print("Installed chat history hooks and exported " + edition.path)


def parent_identity():
    """Distinguish this push from a concurrent fetch, dry run, or a reused process ID."""
    pid = os.getppid()
    if os.name == "nt":
        from ctypes import wintypes as w
        api = ctypes.WinDLL("kernel32", use_last_error=True)
        api.OpenProcess.argtypes = (w.DWORD, w.BOOL, w.DWORD)
        api.OpenProcess.restype = w.HANDLE
        api.GetProcessTimes.argtypes = (w.HANDLE,) + (ctypes.POINTER(w.FILETIME),) * 4
        api.CloseHandle.argtypes = (w.HANDLE,)
        handle = api.OpenProcess(0x1000, False, pid)
        if not handle:
            raise ctypes.WinError(ctypes.get_last_error())
        try:
            times = [w.FILETIME() for _ in range(4)]
            if not api.GetProcessTimes(handle, *(ctypes.byref(t) for t in times)):
                raise ctypes.WinError(ctypes.get_last_error())
            start = str(times[0].dwHighDateTime << 32 | times[0].dwLowDateTime)
        finally:
            api.CloseHandle(handle)
    elif Path(f"/proc/{pid}/stat").exists():
        start = Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()[19]
    else:
        start = subprocess.check_output(["ps", "-o", "lstart=", "-p", str(pid)], text=True).strip()
    return hashlib.sha256(f"{pid}/{start}".encode()).hexdigest()[:32]


def bound_target(remote):
    if remote != setting("remote"):
        return False
    urls = value("remote", "get-url", "--push", "--all", remote).splitlines()
    return urls == [setting("pushUrl")]


def on_push(remote, url, updates):
    if not bound_target(remote) or url != setting("pushUrl"):
        return
    branch = branch_ref()
    if not branch.startswith("refs/heads/"):
        return
    base = value("rev-parse", "HEAD")
    if updates and not any(len(row) == 4 and row[1] == base and row[2] == branch for row in updates):
        return
    state = state_dir()
    # A dry run or rejected push has no committed tracking-ref callback.
    for old in state.glob("push-*.json"):
        try:
            if old.stat().st_mtime < time.time() - 86400:
                old.unlink(missing_ok=True)
        except FileNotFoundError:
            pass
    receipt = state / ("push-" + parent_identity() + ".json")
    atomic_file(receipt, json.dumps([remote, branch, base]).encode())


def private_git_env():
    env = dict(os.environ, SPECSTROY_INNER="1", GIT_TERMINAL_PROMPT="0", GCM_INTERACTIVE="Never")
    for k in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_PREFIX"):
        env.pop(k, None)
    return env


def history_commit(base, changes, env, message):
    # Build from the pushed tree using a private index, even when other files are staged.
    with tempfile.TemporaryDirectory(dir=state_dir()) as tmp:
        local = dict(env, GIT_INDEX_FILE=str(Path(tmp) / "index"))
        git("read-tree", base, env=local)
        for path, content in changes.items():
            blob = git("hash-object", "-w", "--stdin", data=content, env=local).stdout.decode().strip()
            git("update-index", "--add", "--cacheinfo", f"100644,{blob},{path}", env=local)
        tree = git("write-tree", env=local).stdout.decode().strip()
        return git("commit-tree", tree, "-p", base, "-m", message, env=local).stdout.decode().strip()


def apply_history_commit(branch, base, changes, message, *, advance_preview=False):
    env = private_git_env()
    ready, refresh, preview = [], {}, {}
    receipt = state_dir() / "preview.json"
    if advance_preview and receipt.exists():
        preview_branch, digests = json.loads(receipt.read_bytes())
        if preview_branch == branch:
            preview = digests
    for path, content in changes.items():
        status = git("status", "--porcelain=v1", "-z", "--untracked-files=all", "--", path).stdout
        if not status:
            continue
        if status[:2] not in (b" M", b"??", b"M ", b"A "):
            raise ValueError(f"Local changes to {path} were preserved")
        existing = (ROOT / path).read_bytes()
        if existing != content:
            # More messages can arrive between a local export and the next push.
            if hashlib.sha256(existing).hexdigest() != preview.get(path):
                raise ValueError(f"Local changes to {path} were preserved")
            refresh[path] = existing
        if path in refresh or status[:2] in (b" M", b"??"):
            ready.append(path)
    tip = history_commit(base, changes, env, message)
    if branch_ref() != branch or value("rev-parse", "HEAD") != base:
        raise ValueError("The branch changed during export. Retry on the intended branch.")
    for path, existing in refresh.items():
        if (ROOT / path).read_bytes() != existing:
            raise ValueError(f"Local changes to {path} were preserved")
        atomic_file(ROOT / path, changes[path])
    if ready:
        git("add", "--", *ready, env=env)
    git("merge", "--ff-only", "--no-edit", "--no-autostash", tip, env=env)
    return tip


def next_edition(version):
    branch = branch_ref()
    if not branch:
        raise ValueError("Check out the branch that will hold the versioned history")
    base = value("rev-parse", "HEAD")
    changes, edition, _ = committed_plan(base, branch, requested=version)
    if changes:
        apply_history_commit(branch, base, changes, "Start conversation history " + version)
    print("Active conversation history " + edition.path)


def publish(remote, branch, base, through=None):
    if not bound_target(remote) or branch_ref() != branch or value("rev-parse", "HEAD") != base:
        return
    tracked = "refs/remotes/" + remote + "/" + branch.removeprefix("refs/heads/")
    if value("rev-parse", tracked) != base:
        return
    source, thread, title = setting("sessionFile"), setting("thread"), setting("title")
    changes, edition, last = committed_plan(base, branch,
        render=lambda old: render(source, thread, title, through, previous=old))
    tip = base
    if changes:
        env = private_git_env()
        tip = apply_history_commit(branch, base, changes, "Update Codex conversation history " + edition.label,
                                   advance_preview=True)
        # This commit has exactly one parent, base. Require that exact parent at the remote too.
        git("push", "--no-follow-tags", "--recurse-submodules=no", f"--force-with-lease={branch}:{base}",
            remote, f"{tip}:{branch}", env=env)
        print(f"[.specstroy] Published {edition.path} at {tip[:10]}", file=sys.stderr)
    if not through and not last["done"]:
        start_finisher(remote, branch, tip, last)


def on_tracking_update(rows):
    if not any(len(row) == 3 and row[2].startswith("refs/remotes/") for row in rows):
        return
    receipt = state_dir() / ("push-" + parent_identity() + ".json")
    if not receipt.is_file():
        return
    remote, branch, base = json.loads(receipt.read_bytes())
    tracking = "refs/remotes/" + remote + "/" + branch.removeprefix("refs/heads/")
    if not any(len(row) == 3 and row[1] == base and row[2] == tracking for row in rows):
        return
    receipt.unlink()
    publish(remote, branch, base)


def start_finisher(remote, branch, base, turn):
    # This push may precede its own final reply. Follow only this already-started turn.
    key = hashlib.sha256(f'{branch}/{base}/{turn["id"]}'.encode()).hexdigest()[:24]
    marker = state_dir() / ("finish-" + key)
    try:
        marker.touch(exist_ok=False)
    except FileExistsError:
        if time.time() - marker.stat().st_mtime < 86400:
            return
        marker.touch()
    args = [sys.executable, "-B", str(SCRIPT), "finish", remote, branch, base, turn["id"], str(turn["offset"]), str(marker)]
    options = {"creationflags":subprocess.CREATE_NO_WINDOW | subprocess.CREATE_NEW_PROCESS_GROUP} if os.name == "nt" else {"start_new_session":True}
    try:
        with (state_dir() / "finish.log").open("ab") as output:
            subprocess.Popen(args, cwd=ROOT, stdin=subprocess.DEVNULL, stdout=output, stderr=output,
                             close_fds=True, env=private_git_env(), **options)
    except BaseException:
        marker.unlink(missing_ok=True)
        raise


def finish(remote, branch, base, turn, offset, marker):
    try:
        with open(setting("sessionFile"), "rb") as source:
            source.seek(int(offset))
            deadline = time.monotonic() + 86400
            while time.monotonic() < deadline:
                start = source.tell()
                line = source.readline()
                if not line.endswith(b"\n"):
                    source.seek(start)
                    if not Path(marker).is_file():
                        return
                    time.sleep(2)
                    continue
                if b"task_complete" not in line and b"turn_aborted" not in line:
                    continue
                row = json.loads(line)
                p = row.get("payload") or {}
                if row.get("type") == "event_msg" and p.get("type") in ("task_complete", "turn_aborted") and p.get("turn_id") == turn:
                    publish(remote, branch, base, through=turn)
                    return
    finally:
        Path(marker).unlink(missing_ok=True)


def main():
    args = sys.argv[1:]
    if args[:2] == ["hook", "pre-push"]:
        on_push(args[2], args[3], [l.split() for l in sys.stdin])
    elif args[:3] == ["hook", "reference-transaction", "committed"]:
        on_tracking_update([l.split() for l in sys.stdin])
    elif args[:1] == ["finish"]:
        finish(*args[1:])
    else:
        parser = argparse.ArgumentParser(description=__doc__)
        commands = parser.add_subparsers(dest="command", required=True)
        bind = commands.add_parser("install")
        bind.add_argument("--session", required=True)
        bind.add_argument("--thread", required=True)
        bind.add_argument("--title", required=True)
        bind.add_argument("--remote", default="origin")
        commands.add_parser("export")
        next_parser = commands.add_parser("next", help="Copy the active archive into a new version and commit it locally")
        next_parser.add_argument("version", metavar="vMAJOR.MINOR")
        result = parser.parse_args()
        if result.command == "install":
            install(result)
        elif result.command == "next":
            next_edition(result.version)
        else:
            changes, edition, _ = working_plan(setting("sessionFile"), setting("thread"), setting("title"))
            write_html(changes)
            print("Exported " + edition.path)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, subprocess.CalledProcessError) as exc:
        print(f"[.specstroy] {exc}", file=sys.stderr)
        sys.exit(1)
