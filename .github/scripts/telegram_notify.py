#!/usr/bin/env python3
import html
import asyncio
import json
import mimetypes
import os
import subprocess
import sys
import urllib.parse
import urllib.request
import uuid
from telethon import TelegramClient
from telethon.sessions import StringSession

API_TEMPLATE = "{base}/bot{token}/{method}"
TELEGRAM_API_URL = "https://api.telegram.org"
MAX_CAPTION = 1024
MAX_MESSAGE = 4096
DEFAULT_DESCRIPTION = "Fast native Android terminal emulator with Rust core and rpkg."


def run_git(*args: str, fallback: str = "") -> str:
    try:
        return subprocess.check_output(["git", *args], text=True).strip()
    except Exception:
        return fallback


def api_call(method: str, token: str, fields: dict, file_path: str | None = None, base_url: str = TELEGRAM_API_URL) -> dict:
    url = API_TEMPLATE.format(base=base_url.rstrip("/"), token=token, method=method)
    headers = {}
    if file_path:
        boundary = uuid.uuid4().hex
        parts = []
        for key, value in fields.items():
            parts.append(
                f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode()
            )
        filename = os.path.basename(file_path)
        with open(file_path, "rb") as handle:
            content = handle.read()
        mime = mimetypes.guess_type(filename)[0] or "application/octet-stream"
        parts.append(
            f'--{boundary}\r\nContent-Disposition: form-data; name="document"; filename="{filename}"\r\n'
            f"Content-Type: {mime}\r\n\r\n".encode()
            + content
            + b"\r\n"
        )
        parts.append(f"--{boundary}--\r\n".encode())
        body = b"".join(parts)
        headers["Content-Type"] = f"multipart/form-data; boundary={boundary}"
    else:
        body = urllib.parse.urlencode(fields).encode()
        headers["Content-Type"] = "application/x-www-form-urlencoded"

    request = urllib.request.Request(url, data=body, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(request, timeout=120) as response:
            text = response.read().decode("utf-8", errors="replace")
    except Exception as error:
        print(f"Telegram request failed: {error}", file=sys.stderr)
        return {}


def send_large_document(token: str, chat_id: str, path: str, caption: str) -> bool:
    async def send() -> bool:
        async with TelegramClient(
            StringSession(), int(os.environ["API_ID"]), os.environ["API_HASH"]
        ) as client:
            await client.start(bot_token=token)
            message = await client.send_file(chat_id, path, caption=caption, parse_mode="html")
            return message is not None

    try:
        return asyncio.run(send())
    except Exception as error:
        print(f"Telethon upload failed for {path}: {error}", file=sys.stderr)
        return False
    print(f"Telegram Response: {text}")
    try:
        return json.loads(text)
    except Exception:
        return {}


def human_size(size: int) -> str:
    value = float(size)
    for unit in ("B", "KiB", "MiB", "GiB"):
        if value < 1024 or unit == "GiB":
            return f"{value:.1f} {unit}" if unit != "B" else f"{int(value)} B"
        value /= 1024
    return f"{size} B"


def build_context() -> dict:
    app_name = os.environ.get("APP_NAME", "Rin").strip() or "Rin"
    version = os.environ.get("VERSION", "").strip()
    tag = os.environ.get("TAG", "").strip()
    if not tag and version:
        tag = version if version.startswith("v") else f"v{version}"
    commit_msg = os.environ.get("COMMIT_MSG") or run_git("log", "-1", "--pretty=%s", fallback="CI Build")
    commit_hash = os.environ.get("COMMIT_HASH") or run_git("rev-parse", "--short", "HEAD", fallback="")
    return {
        "app_name": app_name,
        "version": version,
        "tag": tag,
        "version_label": tag or version,
        "build_type": os.environ.get("BUILD_TYPE", "CI Build").strip() or "CI Build",
        "description": os.environ.get("APP_DESCRIPTION", DEFAULT_DESCRIPTION).strip() or DEFAULT_DESCRIPTION,
        "release_url": os.environ.get("RELEASE_URL", "").strip(),
        "fallback_url": os.environ.get("FALLBACK_URL", "").strip(),
        "run_number": os.environ.get("RUN_NUMBER", ""),
        "commit_url": os.environ.get("COMMIT_URL", ""),
        "workflow_url": os.environ.get("WORKFLOW_URL", ""),
        "commit_msg": commit_msg,
        "safe_commit": html.escape(commit_msg, quote=False),
        "commit_hash": commit_hash,
    }


def source_line(ctx: dict) -> str:
    if ctx["release_url"]:
        return f'<b>Source:</b> <a href="{ctx["release_url"]}">GitHub Release</a>'
    return f'<b>Source:</b> <a href="{ctx["workflow_url"]}">Workflow #{ctx["run_number"]}</a>'


def version_line(ctx: dict) -> str:
    return f'\n<b>Version:</b> <code>{html.escape(ctx["version_label"], quote=False)}</code>' if ctx["version_label"] else ""


def commit_line(ctx: dict) -> str:
    return f'\n<b>Commit:</b> <a href="{ctx["commit_url"]}">{html.escape(ctx["commit_hash"], quote=False)}</a>'


def build_start_message(ctx: dict) -> str:
    return (
        f'<blockquote expandable>{ctx["safe_commit"]}</blockquote>\n\n'
        f'{source_line(ctx)}\n'
        f'<b>Type:</b> <code>{html.escape(ctx["build_type"], quote=False)}</code>'
        f'{version_line(ctx)}'
        f'{commit_line(ctx)}'
    )


def build_complete_caption(ctx: dict, files: list[str], index: int) -> str:
    header = f'<blockquote expandable><b>{html.escape(ctx["app_name"], quote=False)}'
    if ctx["version_label"]:
        header += f' {html.escape(ctx["version_label"], quote=False)}'
    header += f' {html.escape(ctx["build_type"], quote=False)}</b>\n'
    header += f'{html.escape(ctx["description"], quote=False)}</blockquote>'
    body = (
        f'{header}\n\n'
        f'{source_line(ctx)}\n'
        f'<b>Type:</b> <code>{html.escape(ctx["build_type"], quote=False)}</code>'
        f'{version_line(ctx)}'
        f'{commit_line(ctx)}'
    )
    if len(files) > 1:
        filename = html.escape(os.path.basename(files[index]), quote=False)
        body += f'\n<b>File:</b> <code>{filename}</code>'
    return body[:MAX_CAPTION]


def build_failure_message(ctx: dict) -> str:
    return (
        f'<blockquote expandable>{ctx["safe_commit"]}</blockquote>\n\n'
        f'{source_line(ctx)}\n'
        f'<b>Type:</b> <code>{html.escape(ctx["build_type"], quote=False)}</code>\n'
        f'<b>Status:</b> <b>FAILED</b>'
        f'{version_line(ctx)}'
        f'{commit_line(ctx)}'
    )


def main() -> int:
    token = os.environ.get("BOT_TOKEN", "").strip()
    chat_id = os.environ.get("CHAT_ID", "").strip()
    if not token or not chat_id:
        print("BOT_TOKEN/CHAT_ID not set; skipping Telegram notification")
        return 0

    notify_type = os.environ.get("NOTIFY_TYPE", "complete")
    delete_message_id = os.environ.get("DELETE_MSG_ID", "").strip()
    api_base = os.environ.get("TELEGRAM_API_BASE", "").strip() or TELEGRAM_API_URL
    ctx = build_context()

    if notify_type == "start":
        response = api_call(
            "sendMessage",
            token,
            {
                "chat_id": chat_id,
                "text": build_start_message(ctx)[:MAX_MESSAGE],
                "parse_mode": "HTML",
                "disable_web_page_preview": "true",
            },
            base_url=api_base,
        )
        message_id = response.get("result", {}).get("message_id")
        if message_id is not None:
            github_output = os.environ.get("GITHUB_OUTPUT")
            if github_output:
                with open(github_output, "a", encoding="utf-8") as handle:
                    handle.write(f"message_id={message_id}\n")
            print(f"message_id={message_id}")

    elif notify_type == "complete":
        use_telethon = bool(os.environ.get("API_ID", "").strip() and os.environ.get("API_HASH", "").strip())
        default_limit = 2000 if use_telethon or api_base.rstrip("/") != TELEGRAM_API_URL else 50
        limit_mb = int(os.environ.get("TELEGRAM_UPLOAD_LIMIT_MB", str(default_limit)))
        limit_bytes = limit_mb * 1024 * 1024
        files = [
            item.strip()
            for item in os.environ.get("FILE_PATH", "").replace(",", "\n").splitlines()
            if item.strip()
        ]
        usable: list[str] = []
        skipped: list[str] = []
        for path in files:
            if not os.path.isfile(path):
                print(f"Attachment not found at: {path}, skipping")
                continue
            size = os.path.getsize(path)
            if size > limit_bytes:
                print(f"Skipping {path}: {human_size(size)} exceeds Telegram limit {limit_mb} MiB")
                skipped.append(path)
                continue
            usable.append(path)

        sent = 0
        for index, path in enumerate(usable):
            caption = build_complete_caption(ctx, usable, index)
            if os.path.getsize(path) > 50 * 1024 * 1024 and use_telethon:
                delivered = send_large_document(token, chat_id, path, caption)
            else:
                response = api_call(
                    "sendDocument",
                    token,
                    {
                        "chat_id": chat_id,
                        "caption": caption,
                        "parse_mode": "HTML",
                    },
                    file_path=path,
                    base_url=api_base,
                )
                delivered = response.get("ok", False)
            if delivered:
                sent += 1

        if not files:
            print("No attachments provided, skipping upload")
        if skipped:
            lines = "\n".join(
                f"• <code>{html.escape(os.path.basename(p), quote=False)}</code> "
                f"({human_size(os.path.getsize(p))})"
                for p in skipped
            )
            text = (
                f"<b>⚠️ {html.escape(ctx['app_name'], quote=False)} attachment too large "
                f"for Telegram ({limit_mb} MiB limit)</b>\n{lines}"
            )
            fallback_url = ctx["fallback_url"] or ctx["release_url"]
            if fallback_url:
                text += f'\n\n<b>Download:</b> <a href="{fallback_url}">{html.escape(fallback_url)}</a>'
            api_call(
                "sendMessage",
                token,
                {
                    "chat_id": chat_id,
                    "text": text[:MAX_MESSAGE],
                    "parse_mode": "HTML",
                    "disable_web_page_preview": "false",
                },
                base_url=api_base,
            )
        if sent == 0 and not skipped:
            print("No Telegram attachments were sent")

    elif notify_type == "failure":
        api_call(
            "sendMessage",
            token,
            {
                "chat_id": chat_id,
                "text": build_failure_message(ctx)[:MAX_MESSAGE],
                "parse_mode": "HTML",
                "disable_web_page_preview": "true",
            },
            base_url=api_base,
        )

    if delete_message_id:
        api_call(
            "deleteMessage",
            token,
            {"chat_id": chat_id, "message_id": delete_message_id},
            base_url=api_base,
        )
    return 0


if __name__ == "__main__":
    sys.exit(main())
