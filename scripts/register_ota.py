#!/usr/bin/env python3
"""Upload a MonsterROM OTA ZIP to SourceForge and register it on the updater branch."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile
from datetime import datetime, timezone
from pathlib import Path

SOURCEFORGE_PROJECT_DEFAULT = "monsterrom"
SOURCEFORGE_URL_TEMPLATE = (
    "https://sourceforge.net/projects/{project}/files/{sf_dir}/{zip_name}/download"
)


def parse_build_info(zip_path: Path) -> dict[str, str]:
    with zipfile.ZipFile(zip_path, "r") as zf:
        try:
            raw = zf.read("build_info.txt").decode("utf-8", errors="replace")
        except KeyError as exc:
            raise SystemExit(f"Error: build_info.txt not found in {zip_path}") from exc

    info: dict[str, str] = {}
    for line in raw.splitlines():
        line = line.strip()
        if not line or "=" not in line:
            continue
        k, v = line.split("=", 1)
        info[k.strip()] = v.strip()
    return info


def compute_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def format_size(num_bytes: int) -> str:
    mb = num_bytes / (1024 * 1024)
    if mb >= 1024:
        return f"{mb / 1024:.2f} GB"
    return f"{round(mb)} MB"


def format_rom_date(timestamp_str: str | None) -> str:
    if timestamp_str and timestamp_str.isdigit():
        dt = datetime.fromtimestamp(int(timestamp_str), tz=timezone.utc)
    else:
        dt = datetime.now(tz=timezone.utc)
    return f"{dt.strftime('%B')} {dt.day}, {dt.year}"


def run_git(repo: Path, args: list[str], capture: bool = False) -> str:
    res = subprocess.run(
        ["git", "-C", str(repo), *args],
        check=True,
        text=True,
        stdout=subprocess.PIPE if capture else None,
    )
    return res.stdout.strip() if capture else ""


def get_git_commits(repo: Path, since_ref: str | None, limit: int = 10) -> list[str]:
    args = ["log", "--pretty=format:- %s"]
    if since_ref:
        args.append(f"{since_ref}..HEAD")
    else:
        args.extend(["-n", str(limit)])
    out = run_git(repo, args, capture=True)
    return [line for line in out.splitlines() if line.strip()]


def prompt_changelog(suggested: list[str]) -> str:
    print("\nRecent commits on current branch:")
    for line in suggested:
        print(f"  {line}")
    print(
        "\nEnter English changelog lines (finish with an empty line, "
        "or press Enter immediately to use the commits above):"
    )
    lines: list[str] = []
    while True:
        try:
            line = input()
        except EOFError:
            break
        if not line.strip():
            break
        lines.append(line if line.lstrip().startswith("-") else f"- {line}")
    return "\n".join(lines) if lines else "\n".join(suggested)


def resolve_sf_user(repo: Path, cli_user: str | None) -> str:
    if cli_user:
        return cli_user
    env_user = os.environ.get("SF_USER", "").strip()
    if env_user:
        return env_user
    res = subprocess.run(
        ["git", "-C", str(repo), "config", "--get", "sourceforge.user"],
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.DEVNULL,
    )
    if res.returncode == 0 and res.stdout.strip():
        return res.stdout.strip()
    user = input("SourceForge username (saved to git config sourceforge.user): ").strip()
    if not user:
        raise SystemExit("Error: SourceForge username is required for upload (or pass --no-upload)")
    subprocess.run(["git", "-C", str(repo), "config", "sourceforge.user", user], check=True)
    return user


def upload_to_sourceforge(zip_path: Path, sf_user: str, sf_project: str, sf_dir: str) -> None:
    remote_dest = f"{sf_user}@frs.sourceforge.net:/home/frs/project/{sf_project}/{sf_dir}/"
    if shutil.which("rsync"):
        cmd = ["rsync", "-avP", "-e", "ssh", str(zip_path), remote_dest]
    elif shutil.which("scp"):
        cmd = ["scp", str(zip_path), remote_dest]
    else:
        raise SystemExit("Error: neither rsync nor scp is installed")

    print(f"Uploading {zip_path.name} to {remote_dest} ...")
    subprocess.run(cmd, check=True)


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Upload a MonsterROM OTA ZIP to SourceForge and register it on the updater branch."
    )
    parser.add_argument("zip_path", type=Path, help="Path to the signed OTA .zip file")
    parser.add_argument("--url", help="Custom download URL (defaults to SourceForge path)")
    parser.add_argument("--changelog", help="Changelog text (markdown bullets)")
    parser.add_argument("--changelog-file", type=Path, help="Read changelog from file")
    parser.add_argument(
        "--from-git",
        nargs="?",
        const="AUTO",
        help="Auto-generate changelog from git commits (optionally pass base ref, e.g. 15533a58)",
    )
    parser.add_argument("--rom-name", help="Override rom_name (e.g. 'MonsterROM 9.6.0')")
    parser.add_argument("--sf-user", help="SourceForge username (or set SF_USER / git config sourceforge.user)")
    parser.add_argument(
        "--sf-project",
        default=SOURCEFORGE_PROJECT_DEFAULT,
        help=f"SourceForge project name (default: {SOURCEFORGE_PROJECT_DEFAULT})",
    )
    parser.add_argument("--sf-dir", help="SourceForge subfolder (defaults to device codename)")
    parser.add_argument("--no-upload", action="store_true", help="Skip SourceForge upload")
    parser.add_argument("--remote", default="fork", help="Git remote (default: fork)")
    parser.add_argument("--branch", default="updater", help="Target branch (default: updater)")
    parser.add_argument("--no-push", action="store_true", help="Commit locally without pushing")
    parser.add_argument("--dry-run", action="store_true", help="Print upload command + JSON entry and exit")
    args = parser.parse_args()

    zip_path = args.zip_path.resolve()
    if not zip_path.is_file():
        raise SystemExit(f"Error: ZIP not found: {zip_path}")

    repo_root = Path(__file__).resolve().parent.parent
    info = parse_build_info(zip_path)
    device = info.get("device")
    rom_version = info.get("version")
    if not device or not rom_version:
        raise SystemExit("Error: build_info.txt must contain 'device' and 'version'")

    sf_dir = args.sf_dir or device
    base_ver = rom_version.split("-", 1)[0]
    rom_name = args.rom_name or f"MonsterROM {base_ver}"
    zip_name = zip_path.name
    download_url = args.url or SOURCEFORGE_URL_TEMPLATE.format(
        project=args.sf_project, sf_dir=sf_dir, zip_name=zip_name
    )
    rom_date = format_rom_date(info.get("timestamp"))
    file_size = format_size(zip_path.stat().st_size)

    print(f"Calculating SHA-256 for {zip_name} ({file_size})...")
    sha256 = compute_sha256(zip_path)

    if args.changelog_file:
        changelog_md = args.changelog_file.read_text(encoding="utf-8").strip()
    elif args.changelog is not None:
        changelog_md = args.changelog.strip()
    elif args.from_git is not None:
        since_ref = None if args.from_git == "AUTO" else args.from_git
        changelog_md = "\n".join(get_git_commits(repo_root, since_ref))
    else:
        changelog_md = prompt_changelog(get_git_commits(repo_root, None))

    entry = {
        "zip_name": zip_name,
        "rom_version": rom_version,
        "rom_date": rom_date,
        "file_size": file_size,
        "download_url": download_url,
        "sha256": sha256,
        "changelog_md": changelog_md,
    }

    if args.dry_run:
        if not args.no_upload:
            sf_user = args.sf_user or os.environ.get("SF_USER") or "<sf-user>"
            print(
                f"[dry-run] Would upload: rsync -avP -e ssh {zip_path} "
                f"{sf_user}@frs.sourceforge.net:/home/frs/project/{args.sf_project}/{sf_dir}/"
            )
        print(json.dumps(entry, indent=2, ensure_ascii=False))
        return 0

    if not args.no_upload:
        sf_user = resolve_sf_user(repo_root, args.sf_user)
        upload_to_sourceforge(zip_path, sf_user, args.sf_project, sf_dir)

    print(f"Fetching {args.remote}/{args.branch}...")
    run_git(repo_root, ["fetch", args.remote, args.branch])

    wt_dir = Path(tempfile.mkdtemp(prefix="monsterrom_ota_wt_"))
    try:
        run_git(
            repo_root,
            ["worktree", "add", "--detach", str(wt_dir), f"{args.remote}/{args.branch}"],
        )
        ota_dir = wt_dir / "ota"
        ota_dir.mkdir(parents=True, exist_ok=True)
        manifest_path = ota_dir / f"update_{device}.json"

        if manifest_path.is_file():
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        else:
            manifest = {"rom_name": rom_name, "rom_device": device, "updates": []}

        manifest["rom_name"] = rom_name
        manifest["rom_device"] = device
        updates = [
            u
            for u in manifest.get("updates", [])
            if u.get("zip_name") != zip_name and u.get("rom_version") != rom_version
        ]
        updates.insert(0, entry)
        manifest["updates"] = updates

        manifest_path.write_text(
            json.dumps(manifest, indent=2, ensure_ascii=False) + "\n",
            encoding="utf-8",
        )

        rel_manifest = str(manifest_path.relative_to(wt_dir))
        run_git(wt_dir, ["add", rel_manifest])
        run_git(wt_dir, ["commit", "-m", f"ota: {device}: register {rom_version}"])

        if not args.no_push:
            run_git(wt_dir, ["push", args.remote, f"HEAD:{args.branch}"])
            print(f"Pushed {rel_manifest} ({rom_version}) to {args.remote}/{args.branch}.")
        else:
            commit_sha = run_git(wt_dir, ["rev-parse", "HEAD"], capture=True)
            print(f"Committed {rel_manifest} locally at {commit_sha} (--no-push).")
    finally:
        subprocess.run(
            ["git", "-C", str(repo_root), "worktree", "remove", "--force", str(wt_dir)],
            stderr=subprocess.DEVNULL,
        )
        shutil.rmtree(wt_dir, ignore_errors=True)

    return 0


if __name__ == "__main__":
    sys.exit(main())
