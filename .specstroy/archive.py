"""Export the visible messages of one Codex desktop chat as a standalone HTML file."""
import base64
import hashlib
from collections import deque
from datetime import datetime, timedelta, timezone
from html import escape, unescape
from pathlib import Path, PureWindowsPath
import json
import re
from urllib.parse import quote, urlsplit

HERE = Path(__file__).resolve().parent
SEOUL = timezone(timedelta(hours=9))
ATTACHMENT = re.compile(r"data:(image/(?:png|jpeg|webp|gif));base64,([A-Za-z0-9+/=\r\n]+)\Z")
TOKENS = re.compile(r"\b(?:github_pat_[A-Za-z0-9_]{20,}|gh[pousr]_[A-Za-z0-9]{20,}|tskey-[A-Za-z0-9_-]{16,}|sk-[A-Za-z0-9_-]{20,})\b")
CREDENTIAL = re.compile(r"(?i)(\bBearer[ \t]+|(?:password|비밀번호|access_token|api[_-]?key)[ \t]*[:=][ \t]*[\"'`]?)([A-Za-z0-9+/_=.!@#%$-]{6,})")
PRIVATE_KEY = re.compile(r"-----BEGIN ([A-Z ]*PRIVATE KEY)-----.*?-----END \1-----", re.S)


def public_text(value):
    value = PRIVATE_KEY.sub("[인증정보 가림]", value)
    return CREDENTIAL.sub(r"\1[인증정보 가림]", TOKENS.sub("[인증정보 가림]", value))


def safe_target(raw):
    target = raw.strip("<>").strip()
    if not target or any(ord(char) < 32 for char in target):
        return None
    if re.match(r"^https?://", target, re.I):
        try:
            parsed = urlsplit(target)
            return target if parsed.hostname and not parsed.username and not parsed.password else None
        except ValueError:
            return None
    # A link into this checkout continues to work when the checkout is moved.
    local = target.replace("\\", "/")
    if "/fold-remote/" in local:
        local = local.split("/fold-remote/", 1)[1]
    elif local.startswith(("/", "#")) or ":" in local:
        return None
    if not local or any(part in ("", ".", "..") for part in local.split("/")):
        return None
    return "../" + quote(re.sub(r":\d+$", "", local), safe="/-._~")


INLINE = re.compile(r"(`+)(.+?)\1|!?\[([^\]\n]+)\]\((<[^>\n]+>|(?:[^()\s]|\([^()\s]*\))+)\)|\*\*(.+?)\*\*|(?<!\w)(https?://[^\s<>]+)", re.I)


def inline(value, depth=0):
    if depth > 3:
        return escape(value)
    out, pos = [], 0
    for m in INLINE.finditer(value):
        out.append(escape(value[pos:m.start()]))
        if m[1]:
            out.append("<code>" + escape(m[2]) + "</code>")
        elif m[3]:
            label = inline(m[3], depth + 1)
            dest = safe_target(m[4])
            out.append(f'<a href="{escape(dest, quote=True)}">{label}</a>' if dest else label)
        elif m[5]:
            out.append("<strong>" + inline(m[5], depth + 1) + "</strong>")
        else:
            url = m[6].rstrip(".,;)]")
            dest = safe_target(url)
            out.append((f'<a href="{escape(dest, quote=True)}">{escape(url)}</a>' if dest else escape(url)) + escape(m[6][len(url):]))
        pos = m.end()
    return "".join(out) + escape(value[pos:])


LIST = re.compile(r"^\s*([-*+]|\d+[.)])\s+(.*)")
HEADING = re.compile(r"^(#{1,6})\s+(.*)")
SEP = re.compile(r"^\s*\|?\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)+\|?\s*$")


def markdown(text):
    lines = public_text(unescape(text)).strip().splitlines()
    out, paragraph = [], []

    def flush():
        if paragraph:
            out.append("<p>" + "<br>".join(inline(s) for s in paragraph) + "</p>")
            paragraph.clear()

    i = 0
    while i < len(lines):
        line = lines[i]
        i += 1
        stripped = line.strip()
        if not stripped:
            flush()
        elif stripped.startswith(("```", "~~~")):
            flush()
            delimiter = stripped[:3]
            block = []
            while i < len(lines) and not lines[i].strip().startswith(delimiter):
                block.append(lines[i])
                i += 1
            i += 1
            out.append("<pre><code>" + escape("\n".join(block)) + "</code></pre>")
        elif "|" in line and i < len(lines) and SEP.match(lines[i]):
            flush()
            rows = [line]
            i += 1
            while i < len(lines) and "|" in lines[i] and lines[i].strip():
                rows.append(lines[i])
                i += 1
            out.append('<div class="table"><table>')
            for index, row in enumerate(rows):
                tag = "td" if index else "th"
                cells = row.strip().strip("|").split("|")
                out.append("<tr>" + "".join(f"<{tag}>{inline(c.strip())}</{tag}>" for c in cells) + "</tr>")
            out.append("</table></div>")
        elif (h := HEADING.match(stripped)):
            flush()
            level = min(6, len(h[1]) + 1)
            out.append(f"<h{level}>{inline(h[2])}</h{level}>")
        elif (match := LIST.match(line)):
            flush()
            tag = "ol" if match[1][0].isdigit() else "ul"
            attrs = f' start="{int(match[1][:-1])}"' if tag == "ol" and match[1][:-1] != "1" else ""
            out.append(f"<{tag}{attrs}><li>{inline(match[2])}</li>")
            while i < len(lines) and (m := LIST.match(lines[i])) and m[1][0].isdigit() == (tag == "ol"):
                out.append(f"<li>{inline(m[2])}</li>")
                i += 1
            out.append(f"</{tag}>")
        elif stripped.startswith("> "):
            flush()
            out.append("<blockquote>" + inline(stripped[2:]) + "</blockquote>")
        elif stripped in ("---", "***"):
            flush()
            out.append("<hr>")
        else:
            paragraph.append(line)
    flush()
    return "\n".join(out)


def user_text(text, has_images):
    if has_images and text.lstrip().startswith("# Files mentioned by the user:") and "\n## My request:" in text:
        text = text.split("\n## My request:", 1)[1]
    if text.strip().startswith("<send_user_message_question_reply>"):
        try:
            answers = json.loads(text.strip().split(">", 1)[1].rsplit("</", 1)[0])
            return "\n\n".join(str(item["answer"]) for item in answers)
        except (ValueError, KeyError, TypeError):
            pass
    return text.strip()


def media_url(value):
    # Only raster data explicitly attached to a user message or displayed by ImageGen.
    match = ATTACHMENT.fullmatch(value)
    if not match:
        raise ValueError("Unsupported attachment encoding")
    raw = base64.b64decode(match[2], validate=True)
    if raw.startswith(b"\x89PNG\r\n\x1a\n"):
        mime = "image/png"
    elif raw.startswith(b"\xff\xd8\xff"):
        mime = "image/jpeg"
    elif raw.startswith((b"GIF87a", b"GIF89a")):
        mime = "image/gif"
    elif raw.startswith(b"RIFF") and raw[8:12] == b"WEBP":
        mime = "image/webp"
    else:
        raise ValueError("Unsupported attachment format")
    return "data:" + mime + ";base64," + base64.b64encode(raw).decode("ascii")


def image_block(url, label):
    return f'<figure class="attachment"><img src="{url}" alt="{escape(label, quote=True)}" loading="lazy"><figcaption>{escape(label)}</figcaption></figure>'


def file_edits(turn, changes):
    for path, change in changes.items():
        name = path.replace("\\", "/")
        name = name.split("/fold-remote/", 1)[-1] if "/fold-remote/" in name else PureWindowsPath(name).name
        if name.startswith((".release-work/", ".git/")):
            continue
        counts = turn["files"].setdefault(name, [0, 0])
        if change.get("type") == "add":
            counts[0] += len(change.get("content", "").splitlines())
        elif change.get("type") == "delete":
            counts[1] += len(change.get("content", "").splitlines())
        else:
            for line in change.get("unified_diff", "").splitlines():
                if line.startswith("+") and not line.startswith("+++ "):
                    counts[0] += 1
                elif line.startswith("-") and not line.startswith("--- "):
                    counts[1] += 1


def load_turns(source, thread, through=None):
    turns, seen, saved_images = {}, set(), {}
    active = None
    matched = False
    consumed = 0
    with Path(source).open("rb") as log:
        log.seek(0, 2)
        end = log.tell()
        log.seek(0)
        while log.tell() < end:
            line = log.readline()
            if not line.endswith(b"\n"):
                break  # The desktop app can still be writing its last record.
            consumed = log.tell()
            record = json.loads(line)
            kind, p = record.get("type"), record.get("payload") or {}
            t = p.get("type")
            if kind == "session_meta":
                if p.get("id") != thread:
                    raise ValueError("This log belongs to a different chat")
                matched = True
            elif kind == "response_item" and t == "message" and p.get("role") == "user":
                parts = p.get("content", [])
                images = [x["image_url"] for x in parts if x.get("type") == "input_image" and isinstance(x.get("image_url"), str)]
                if images:
                    body = next((x.get("text") for x in parts if x.get("type") == "input_text"), "")
                    saved_images.setdefault((active, body), deque()).append(images)
            elif kind == "event_msg" and t in ("task_started", "turn_started"):
                active = p.get("turn_id")
                turns.setdefault(active, dict(id=active, start=p.get("started_at"), events=[], files={}, done=False, duration=None))
            elif kind == "event_msg" and (turn := turns.get(p.get("turn_id", active))):
                if t in ("task_complete", "turn_aborted"):
                    turn["done"] = True
                    turn["duration"] = p.get("duration_ms")
                    if through == turn["id"]:
                        break
                elif t == "item_completed":
                    item = p.get("item") or {}
                    it = item.get("type")
                    key = (turn["id"], item.get("id"))
                    if key in seen:
                        continue
                    seen.add(key)
                    content = item.get("content") or []
                    stamp = record.get("timestamp", "")
                    if it == "UserMessage":
                        raw = "".join(b.get("text", "") for b in content if b.get("type") in ("text", "input_text"))
                        media = [b for b in content if b.get("type") in ("local_image", "image", "input_image")]
                        queue = saved_images.get((turn["id"], raw))
                        stored = queue.popleft() if queue else []
                        pictures = []
                        for i, part in enumerate(media):
                            name = PureWindowsPath(part.get("path", "")).name or f"첨부 이미지 {i+1}"
                            url = stored[i] if i < len(stored) else part.get("image_url") or part.get("url")
                            if not url and part.get("path"):
                                url = "data:image/png;base64," + base64.b64encode(Path(part["path"]).read_bytes()).decode("ascii")
                            pictures.append((media_url(url or ""), name))
                        turn["events"].append(("user", user_text(raw, bool(media)), pictures, stamp))
                    elif it == "AgentMessage" and item.get("phase") in ("commentary", "final_answer", None):
                        text = "".join(b.get("text", "") for b in content if b.get("type") in ("Text", "text", "output_text"))
                        if text:
                            role = "progress" if item.get("phase") == "commentary" else "reply"
                            turn["events"].append((role, text, [], stamp))
                    elif it == "Extension" and item.get("kind") == "image_gen.generation" and item.get("status") == "completed":
                        value = item.get("result")
                        if value:
                            url = value if value.startswith("data:") else "data:image/png;base64," + value
                            turn["events"].append(("image", "", [(media_url(url), "생성 이미지")], stamp))
                    elif it == "FileChange" and item.get("status") == "completed":
                        file_edits(turn, item.get("changes") or {})
    if not matched or not turns or not any(t["events"] for t in turns.values()):
        raise ValueError("No visible conversation found in the bound chat")
    if through and (through not in turns or not turns[through]["done"]):
        raise ValueError("Requested turn has not finished")
    result = list(turns.values())
    result[-1]["offset"] = consumed
    return result


def date_label(turn):
    stamp = datetime.fromtimestamp(turn["start"], SEOUL) if turn["start"] else datetime.fromisoformat(turn["events"][0][3].replace("Z", "+00:00")).astimezone(SEOUL)
    hour = stamp.hour % 12 or 12
    return stamp.isoformat(), f"{stamp:%Y년 %m월 %d일} {'오전' if stamp.hour < 12 else '오후'} {hour}:{stamp:%M}"


def duration_label(ms):
    if ms is None:
        return "진행 기록"
    sec = max(0, ms // 1000)
    minutes, seconds = divmod(sec, 60)
    hours, minutes = divmod(minutes, 60)
    return (f"{hours}시간 " if hours else "") + (f"{minutes}분 " if minutes else "") + f"{seconds}초 작업함"


def turn_html(turn, number):
    iso, date = date_label(turn)
    events = turn["events"]
    parts = [f'<section class="turn" id="turn-{number}"><time class="when" datetime="{iso}">{date}</time>']
    last_progress = max((i for i, e in enumerate(events) if e[0] == "progress"), default=-1)
    progress = []
    for i, (role, text, images, stamp) in enumerate(events):
        if role == "progress":
            clock = datetime.fromisoformat(stamp.replace("Z", "+00:00")).astimezone(SEOUL).strftime("%H:%M") if stamp else ""
            progress.append(f'<li><time class="time">{clock}</time>{markdown(text)}</li>')
            if i + 1 < len(events) and events[i+1][0] == "progress":
                continue
            label = duration_label(turn["duration"]) if i == last_progress else "진행 메시지"
            parts.append(f'<details class="work"><summary>{label}</summary><ol>{"".join(progress)}</ol></details>')
            progress.clear()
        else:
            body = markdown(text) + "".join(image_block(url, name) for url, name in images)
            if role == "user":
                parts.append(f'<article class="user" aria-label="사용자"><div class="bubble">{body}</div></article>')
            else:
                parts.append(f'<article class="reply" aria-label="Codex">{body}</article>')
    files = turn["files"]
    if files:
        summary = (next(iter(files)) + " 수정됨") if len(files) == 1 else f"변경 파일 {len(files)}개"
        added = sum(v[0] for v in files.values())
        removed = sum(v[1] for v in files.values())
        totals = f'<span class="totals"><span class="plus">+{added}</span> <span class="minus">−{removed}</span></span>'
        rows = "".join(f'<li>{escape(name)} <span class="plus">+{added}</span> <span class="minus">−{removed}</span></li>' for name, (added, removed) in files.items())
        parts.append(f'<details class="files"><summary>{escape(summary)}{totals}</summary><ul>{rows}</ul></details>')
    return "\n".join(parts) + "\n</section>"


CHECKPOINT = re.compile(rb'<main data-checkpoint="([0-9a-f]{64}):(\d+):(\d+)"(?: data-sealed="(\d+)")?>')
INDEX_START = '<details class="directory"><summary>대화 목차</summary><ol>'
INDEX_END = '</ol></details></header>\n'
TEXT_START = '\n<details class="plain"><summary>전체 대화 원문</summary><pre>'
TEXT_END = '</pre></details>\n</main></body></html>\n'


def checkpoint(page):
    match = CHECKPOINT.search(page, 0, 12000)
    if not match:
        raise ValueError("Unrecognized conversation HTML")
    sealed = int(match[4]) if match[4] is not None else None
    return match[1], int(match[2]), int(match[3]), sealed


def snapshot_parts(page):
    html = page.decode("utf-8").replace("\r\n", "\n")
    _, has_index, rest = html.partition(INDEX_START)
    toc, has_turns, rest = rest.partition(INDEX_END)
    body, has_text, plain = rest.partition(TEXT_START)
    if not (has_index and has_turns and has_text and plain.endswith(TEXT_END)):
        raise ValueError("Incomplete conversation HTML")
    sections = re.split(r'\n(?=<section class="turn" id="turn-\d+">)', body)
    index = toc.splitlines()
    if len(index) != len(sections):
        raise ValueError("Conversation index and sections disagree")
    for n, (entry, section) in enumerate(zip(index, sections), 1):
        if not (entry.startswith(f'<li><a href="#turn-{n}">')
                and section.startswith(f'<section class="turn" id="turn-{n}">')
                and section.endswith("\n</section>")):
            raise ValueError("Conversation sections are out of order")
    return index, sections, plain.removesuffix(TEXT_END)


def render(source, thread, title, through=None, *, previous=None):
    loaded = load_turns(source, thread, through)
    turns = [t for t in loaded if t["events"]]
    turns[-1]["offset"] = loaded[-1]["offset"]
    first_hash = hashlib.sha256(turns[0]["events"][0][1].encode()).hexdigest()
    messages = sum(len(t["events"]) for t in turns)
    transcript = []
    for turn in turns:
        transcript.append(date_label(turn)[1])
        for role, text, images, _ in turn["events"]:
            speaker = {"user":"사용자", "progress":"Codex · 진행", "reply":"Codex", "image":"Codex"}[role]
            body = public_text(text)
            attachment_names = "\n".join(name for _, name in images)
            transcript.append(speaker + "\n" + "\n".join(part for part in (body, attachment_names) if part))
    plain = escape("\n\n".join(transcript))
    index, sections = [], []
    if previous is not None:
        old_hash, count, events, sealed = checkpoint(previous)
        old_index, old_sections, old_plain = snapshot_parts(previous)
        if (old_hash.decode() != first_hash or count != len(old_sections) or not 1 <= count <= len(turns)
                or events > messages or (plain != old_plain and not plain.startswith(old_plain + "\n\n"))):
            raise ValueError("Session source would shorten or replace the saved conversation")
        if sealed is None:  # The original exporter did not mark its last turn as complete.
            last_old = turns[count - 1]
            sealed = count if last_old["done"] and turn_html(last_old, count) == old_sections[-1] else count - 1
        if sealed not in (count - 1, count):
            raise ValueError("Invalid completed-turn count")
        index, sections = old_index[:sealed], old_sections[:sealed]
    for n in range(len(sections) + 1, len(turns) + 1):
        turn = turns[n - 1]
        label = next((ev[1] for ev in turn["events"] if ev[0] == "user"), "대화")
        label = " ".join(unescape(public_text(label)).replace("**", "").split())
        index.append(f'<li><a href="#turn-{n}">{escape(label[:82])}{"…" if len(label)>82 else ""}</a></li>')
        sections.append(turn_html(turn, n))
    first, last = (date_label(t)[0][:10].replace("-", ".") for t in (turns[0], turns[-1]))
    completed = len(turns) if turns[-1]["done"] else len(turns) - 1
    values = {"TITLE":escape(title), "META":f"{first} – {last} · {len(turns)}개 대화 · 한국 시간",
              "INDEX":"\n".join(index), "TURNS":"\n".join(sections), "TEXT":plain,
              "CHECKPOINT":f"{first_hash}:{len(turns)}:{messages}", "SEALED":str(completed)}
    template = (HERE / "template.html.in").read_text(encoding="utf-8")
    output = re.sub(r"{{(TITLE|META|INDEX|TURNS|TEXT|CHECKPOINT|SEALED)}}", lambda m: values[m[1]], template).encode()
    if previous and b' data-sealed="' not in previous[:12000]:
        if previous == output.replace(f' data-sealed="{completed}"'.encode(), b"", 1):
            return previous, turns[-1]
    return output, turns[-1]
