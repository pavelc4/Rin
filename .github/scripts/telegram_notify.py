#!/usr/bin/env python3
import asyncio
import html
import os
import subprocess
import sys
from datetime import datetime, timezone
from telethon import TelegramClient
from telethon.sessions import MemorySession
from telethon import Button

MAX_CAPTION = 1024
MAX_MESSAGE = 4096
DEFAULT_DESCRIPTION = "Fast native Android terminal emulator with Rust core and rpkg."


def run_git(*args: str, fallback: str = "") -> str:
    try:
        return subprocess.check_output(["git", *args], text=True).strip()
    except Exception:
        return fallback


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
        "started_at": datetime.now(timezone.utc),
        "duration": "0m 0s",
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
        f'<b>Status:</b> <b>BUILD STARTED</b>\n'
        f'<b>Type:</b> <code>{html.escape(ctx["build_type"], quote=False)}</code>\n'
        f'<b>Started:</b> {ctx["started_at"].strftime("%Y-%m-%d %H:%M UTC")}\n\n'
        f'<blockquote expandable>{ctx["safe_commit"]}</blockquote>\n\n'
        f'{source_line(ctx)}\n'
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
        f'<b>Status:</b> <b>BUILD PASSED</b>\n'
        f'<b>Workflow duration:</b> {ctx["duration"]}\n\n'
        f'{source_line(ctx)}\n'
        f'<b>Type:</b> <code>{html.escape(ctx["build_type"], quote=False)}</code>\n'
        f'{version_line(ctx)}'
        f'{commit_line(ctx)}'
    )
    if len(files) > 1:
        filename = html.escape(os.path.basename(files[index]), quote=False)
        body += f'\n<b>File:</b> <code>{filename}</code>'
    return body[:MAX_CAPTION]


def build_failure_message(ctx: dict) -> str:
    return (
        f'<b>Status:</b> <b>BUILD FAILED</b>\n'
        f'<b>Type:</b> <code>{html.escape(ctx["build_type"], quote=False)}</code>\n'
        f'<b>Workflow duration:</b> {ctx["duration"]}\n\n'
        f'<blockquote expandable>{ctx["safe_commit"]}</blockquote>\n\n'
        f'{source_line(ctx)}\n'
        f'{version_line(ctx)}'
        f'{commit_line(ctx)}'
    )


def sent_message_id(message) -> int:
    if message is None or message.id is None:
        raise RuntimeError("Telegram response did not include the sent message ID")
    return message.id


def write_output(name: str, value: str) -> None:
    github_output = os.environ.get("GITHUB_OUTPUT")
    if github_output:
        with open(github_output, "a", encoding="utf-8") as handle:
            handle.write(f"{name}={value}\n")


async def main() -> int:
    token = os.environ.get("BOT_TOKEN", "").strip()
    chat_id = os.environ.get("CHAT_ID", "").strip()
    if not token or not chat_id:
        print("BOT_TOKEN/CHAT_ID not set; skipping Telegram notification")
        return 0

    notify_type = os.environ.get("NOTIFY_TYPE", "complete")
    api_id = os.environ.get("API_ID", "").strip()
    api_hash = os.environ.get("API_HASH", "").strip()
    if not api_id or not api_hash:
        raise RuntimeError("TELEGRAM_API_ID and TELEGRAM_API_HASH are required")
    client = TelegramClient(MemorySession(), int(api_id), api_hash)
    await client.start(bot_token=token)
    try:
        peer = await client.get_input_entity(int(chat_id))
    except ValueError as error:
        await client.disconnect()
        raise ValueError("CHAT_ID must be a numeric Telegram chat ID") from error
    ctx = build_context()
    try:
        if notify_type == "start":
            buttons = [[Button.url("See commit", ctx["commit_url"]), Button.url("Open workflow", ctx["workflow_url"])]]
            message = await client.send_message(peer, build_start_message(ctx)[:MAX_MESSAGE], parse_mode="html", link_preview=False, buttons=buttons)
            message_id = sent_message_id(message)
            write_output("message_id", str(message_id))
            write_output("started_at", ctx["started_at"].isoformat())
            print(f"message_id={message_id}")
            return 0

        started_value = os.environ.get("RUN_STARTED_AT", "").strip()
        started_at = datetime.fromisoformat(started_value.replace("Z", "+00:00")) if started_value else datetime.now(timezone.utc)
        ctx["started_at"] = started_at
        elapsed = max(0, int((datetime.now(timezone.utc) - started_at).total_seconds()))
        ctx["duration"] = f"{elapsed // 60}m {elapsed % 60}s"

        if notify_type == "complete":
            paths = [p.strip() for p in os.environ.get("FILE_PATH", "").replace(",", "\n").splitlines() if p.strip()]
            files = [p for p in paths if os.path.isfile(p)]
            for path in paths:
                if path not in files:
                    print(f"Attachment not found at: {path}, skipping", file=sys.stderr)
            if not files:
                raise RuntimeError("No valid attachments to send")
            for index, path in enumerate(files):
                await client.send_file(peer, path, caption=build_complete_caption(ctx, files, index), parse_mode="html", buttons=[[Button.url("See commit", ctx["commit_url"]), Button.url("Open workflow", ctx["workflow_url"])]] )
        elif notify_type == "failure":
            buttons = [[Button.url("See commit", ctx["commit_url"]), Button.url("Open workflow", ctx["workflow_url"])]]
            await client.send_message(peer, build_failure_message(ctx)[:MAX_MESSAGE], parse_mode="html", link_preview=False, buttons=buttons)
        else:
            raise ValueError(f"Unsupported notification type: {notify_type}")

        delete_message_id = os.environ.get("DELETE_MSG_ID", "").strip()
        if delete_message_id:
            await client.delete_messages(peer, [int(delete_message_id)])
    finally:
        await client.disconnect()
    return 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
