"""Versioned, cumulative HTML files and their stable offline directory."""
from dataclasses import dataclass
from datetime import date, datetime
import re

from archive import SEOUL, checkpoint

DIRECTORY = ".specstroy/history.html"
NUMBER = r"(?:0|[1-9][0-9]*)"
VERSION = re.compile(rf"v{NUMBER}(?:\.{NUMBER})+")
FILENAME = re.compile(rf"\.specstroy/specstory_(?P<day>[0-9]{{8}})(?P<label>{VERSION.pattern})\.html")


def version_key(label):
    if not VERSION.fullmatch(label):
        raise ValueError(f"Expected a version like v1.9 or v1.10.1, got {label!r}")
    return tuple(map(int, label[1:].split(".")))


@dataclass(frozen=True)
class Edition:
    day: date
    label: str

    @property
    def filename(self):
        return f"specstory_{self.day:%Y%m%d}{self.label}.html"

    @property
    def path(self):
        return ".specstroy/" + self.filename


def directory_html(editions):
    rows = []
    for i in range(len(editions) - 1, -1, -1):
        edition = editions[i]
        status = "현재 기록" if i == len(editions) - 1 else "보관본"
        parent = f' · <a href="{editions[i-1].filename}">{editions[i-1].label}에서 복사</a>' if i else ""
        rows.append(f'<li><a href="{edition.filename}">{edition.filename}</a>'
                    f'<div>{edition.day.isoformat()} · {status}{parent}</div></li>')
    body = "\n".join(rows)
    return f"""<!doctype html>
<html lang="ko"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'">
<title>버전별 대화 기록 · Fold Remote</title>
<style>
*{{box-sizing:border-box}}body{{max-width:780px;margin:0 auto;padding:48px 22px;color:#202124;font:16px/1.7 Inter,"Segoe UI","Malgun Gothic",sans-serif}}
h1{{font-size:1.65rem;margin:0 0 1rem}}ol{{list-style:none;padding:0}}li{{padding:16px 0;border-top:1px solid #e1e4e8}}
a{{color:#0968b6;text-underline-offset:3px;overflow-wrap:anywhere}}li>a{{font-weight:600}}li>div{{font-size:.9rem;color:#58636c}}
</style></head><body><main><h1>버전별 대화 기록</h1><ol>
{body}
</ol></main></body></html>
""".encode("utf-8")


def plan(paths, read, branch, *, requested=None, render=None, today=None):
    """Plan one atomic update. An explicit next version starts as an exact byte copy."""
    paths = set(paths)
    editions = []
    for path in paths:
        if match := FILENAME.fullmatch(path):
            day = datetime.strptime(match["day"], "%Y%m%d").date()
            editions.append(Edition(day, match["label"]))
    editions.sort(key=lambda e: version_key(e.label))
    if len({e.label for e in editions}) != len(editions):
        raise ValueError("Multiple history files have the same version")

    day = today or datetime.now(SEOUL).date()
    branch_label = branch.removeprefix("refs/heads/")
    branch_version = branch_label if VERSION.fullmatch(branch_label) else None
    if requested is not None:
        version_key(requested)

    index = read(DIRECTORY) if DIRECTORY in paths else None
    changed = {}
    if editions:
        previous = read(editions[-1].path)
    else:
        # The original history.html is a complete transcript, including any late final reply.
        previous = index
        initial = (branch_version or requested) if previous else (requested or branch_version)
        editions.append(Edition(day, initial or "v1.0"))
        if previous is not None:
            changed[editions[0].path] = previous
    if previous is not None:
        checkpoint(previous)

    current = editions[-1]
    target = requested or branch_version or current.label
    if version_key(target) > version_key(current.label):
        current = Edition(day, target)
        editions.append(current)
    elif requested and version_key(target) < version_key(current.label):
        raise ValueError(f"{requested} precedes the active history {current.label}")

    if render is not None:
        content, last = render(previous)
    elif previous is not None:
        content, last = previous, None
    else:
        raise ValueError("Export the first conversation before copying it")
    if current.path not in paths or content != previous:
        changed[current.path] = content
    directory = directory_html(editions)
    if index != directory:
        changed[DIRECTORY] = directory
    return changed, current, last
