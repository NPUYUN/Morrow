"""Filesystem guards shared by the Linux backup/restore entry points."""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import shutil
import stat
import sys
import tarfile
from pathlib import Path, PurePosixPath
from typing import BinaryIO


def _path(value: str | Path) -> Path:
    path = Path(value)
    if not path.is_absolute() or any(char in str(path) for char in "\r\n"):
        raise ValueError("Recovery paths must be absolute and contain no newlines.")
    if path.is_symlink():
        raise ValueError("Recovery paths must not be symlinks.")
    return path.resolve()


def _overlap(left: Path, right: Path) -> bool:
    return left == right or left in right.parents or right in left.parents


def _private_directory(path: Path) -> None:
    if not path.is_dir() or path == Path(path.anchor):
        raise ValueError("A dedicated recovery directory is required.")
    info = path.stat()
    if hasattr(os, "getuid") and info.st_uid != os.getuid():
        raise ValueError("Recovery directory must be owned by the current operator.")
    if os.name == "posix" and stat.S_IMODE(info.st_mode) & 0o077:
        raise ValueError("Recovery directory must not allow group or other access.")


def prepare_backup_root(repo: str | Path, config: str | Path, backup: str | Path) -> Path:
    repo_path, config_path, backup_path = map(_path, (repo, config, backup))
    if not repo_path.is_dir() or not config_path.is_dir():
        raise ValueError("Source checkout and protected configuration must exist.")
    if backup_path == Path(backup_path.anchor) or any(
        _overlap(backup_path, source) for source in (repo_path, config_path)
    ):
        raise ValueError("Backup root must be dedicated and separate from source/configuration trees.")
    marker = backup_path / ".morrow-db-backup-root"
    if marker.is_symlink():
        raise ValueError("Backup marker must not be a symlink.")
    if backup_path.exists():
        _private_directory(backup_path)
        if marker.exists():
            if not marker.is_file() or marker.read_text(encoding="utf-8") != "morrow-db-backup-v1\n":
                raise ValueError("Backup marker does not match.")
        elif any(backup_path.iterdir()):
            raise ValueError("Refusing to adopt a non-empty unmarked backup directory.")
    else:
        backup_path.mkdir(parents=True, mode=0o700)
        _private_directory(backup_path)
    if not marker.exists():
        with marker.open("x", encoding="utf-8") as stream:
            stream.write("morrow-db-backup-v1\n")
        marker.chmod(0o600)
    return backup_path


def prepare_restore_paths(repo: str | Path, active: str | Path, identity: str | Path,
                          archive: str | Path, report: str | Path, target: str | Path) -> None:
    repo_path, active_path, identity_path, archive_path, report_path, target_path = map(
        _path, (repo, active, identity, archive, report, target)
    )
    if not repo_path.is_dir() or not active_path.is_dir() or not archive_path.is_file():
        raise ValueError("Source checkout, active configuration and archive must exist.")
    if not identity_path.is_file() or repo_path == identity_path or repo_path in identity_path.parents:
        raise ValueError("The age identity must be a regular file outside the repository.")
    if os.name == "posix" and stat.S_IMODE(identity_path.stat().st_mode) & 0o077:
        raise ValueError("The age identity must not allow group or other access.")
    protected = (repo_path, active_path, archive_path.parent)
    if any(_overlap(target_path, source) for source in protected):
        raise ValueError("Configuration target overlaps an active/source/backup directory.")
    if target_path.exists() or not target_path.parent.is_dir():
        raise ValueError("Configuration target must be new and its parent must already exist.")
    if any(_overlap(report_path, source) for source in (*protected, target_path)):
        raise ValueError("Reports require a separate protected directory.")
    if not report_path.exists():
        report_path.mkdir(parents=True, mode=0o700)
    _private_directory(report_path)


def extract_configuration(source: BinaryIO, target: str | Path) -> None:
    destination = _path(target)
    if destination.exists() or not destination.parent.is_dir():
        raise ValueError("Configuration extraction requires a new target directory.")
    destination.mkdir(mode=0o700)
    files = 0
    with tarfile.open(fileobj=source, mode="r|") as archive:
        for member in archive:
            name = PurePosixPath(member.name)
            if name.is_absolute() or ".." in name.parts or "\\" in member.name or not name.parts:
                raise ValueError("Unsafe path in configuration archive.")
            if not (member.isdir() or member.isfile()):
                raise ValueError("Configuration archive may contain only regular files and directories.")
            path = destination.joinpath(*name.parts)
            path.parent.mkdir(parents=True, mode=0o700, exist_ok=True)
            if member.isdir():
                path.mkdir(mode=0o700, exist_ok=True)
                if not path.is_dir():
                    raise ValueError("Conflicting configuration archive entries.")
            else:
                content = archive.extractfile(member)
                if content is None:
                    raise ValueError("Configuration archive member has no contents.")
                with content, path.open("xb") as output:
                    shutil.copyfileobj(content, output)
                path.chmod(0o600)
                files += 1
    if not files:
        raise ValueError("Configuration archive contains no regular files.")


def prune_backups(root: str | Path, current: str | Path, days: int = 7,
                  now: dt.datetime | None = None) -> None:
    if days != 7:
        raise ValueError("The approved retention is exactly seven days.")
    backup_root, current_path = _path(root), _path(current)
    _private_directory(backup_root)
    marker = backup_root / ".morrow-db-backup-root"
    if marker.is_symlink() or not marker.is_file() or marker.read_text(encoding="utf-8") != "morrow-db-backup-v1\n":
        raise ValueError("Retention requires the dedicated backup marker.")
    if current_path.parent != backup_root or not current_path.is_file():
        raise ValueError("Retention requires the newly completed backup in this directory.")
    cutoff = (now or dt.datetime.now(dt.timezone.utc)) - dt.timedelta(days=days)
    for archive in backup_root.iterdir():
        match = re.fullmatch(r"morrow-db-(\d{8}T\d{6}Z)\.sql\.gz\.age", archive.name)
        if not match or archive == current_path or archive.is_symlink() or not archive.is_file():
            continue
        stamp = match[1]
        try:
            created = dt.datetime.strptime(stamp, "%Y%m%dT%H%M%SZ").replace(tzinfo=dt.timezone.utc)
        except ValueError:
            continue
        manifest = backup_root / f"morrow-db-{stamp}.manifest.json"
        config = backup_root / f"morrow-config-{stamp}.tar.gz.age"
        if any(path.is_symlink() or not path.is_file() for path in (manifest, config)):
            continue
        try:
            metadata = json.loads(manifest.read_text(encoding="utf-8"))
        except (ValueError, OSError):
            continue
        if not isinstance(metadata, dict) or metadata.get("status") != "COMPLETE" or metadata.get("createdAt") != stamp:
            continue
        if created < cutoff:
            for artifact in (archive, manifest, config):
                artifact.unlink()


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    backup = commands.add_parser("backup-root")
    for name in ("repo", "config", "backup"):
        backup.add_argument(name)
    restore = commands.add_parser("restore-paths")
    for name in ("repo", "active", "identity", "archive", "report", "target"):
        restore.add_argument(name)
    extract = commands.add_parser("extract-config")
    extract.add_argument("target")
    prune = commands.add_parser("prune")
    prune.add_argument("root")
    prune.add_argument("current")
    prune.add_argument("days", type=int)
    args = parser.parse_args()
    try:
        if args.command == "backup-root":
            print(prepare_backup_root(args.repo, args.config, args.backup))
        elif args.command == "restore-paths":
            prepare_restore_paths(args.repo, args.active, args.identity, args.archive, args.report, args.target)
        elif args.command == "extract-config":
            extract_configuration(sys.stdin.buffer, args.target)
        else:
            prune_backups(args.root, args.current, args.days)
    except (OSError, ValueError, tarfile.TarError):
        # Do not print raw archive content, identity contents or external configuration.
        raise SystemExit("Recovery filesystem validation failed; no active data was overwritten.")


if __name__ == "__main__":
    main()
