from __future__ import annotations

import datetime as dt
import importlib.util
import io
import json
import os
import tarfile
import tempfile
import unittest
from pathlib import Path


MODULE = Path(__file__).resolve().parents[1] / "backup_safety.py"
SPEC = importlib.util.spec_from_file_location("backup_safety", MODULE)
assert SPEC and SPEC.loader
safety = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(safety)


class BackupFilesystemTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory(prefix="morrow-backup-offline-")
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name).resolve()
        self.repo = self.root / "repo"
        self.config = self.root / "active-config"
        self.repo.mkdir()
        self.config.mkdir()

    def archive(self, members: list[tuple[str, bytes | str]]) -> io.BytesIO:
        output = io.BytesIO()
        with tarfile.open(fileobj=output, mode="w") as archive:
            for name, content in members:
                info = tarfile.TarInfo(name)
                if isinstance(content, str):
                    info.type = tarfile.SYMTYPE
                    info.linkname = content
                    archive.addfile(info)
                else:
                    info.size = len(content)
                    archive.addfile(info, io.BytesIO(content))
        output.seek(0)
        return output

    def test_dedicated_backup_root_and_marker_are_required(self) -> None:
        target = self.root / "database-backups"
        self.assertEqual(target, safety.prepare_backup_root(self.repo, self.config, target))
        self.assertEqual(target, safety.prepare_backup_root(self.repo, self.config, target))
        for invalid in (self.repo / "backups", self.config / "backups", self.root, Path(self.root.anchor)):
            with self.subTest(path=invalid), self.assertRaises(ValueError):
                safety.prepare_backup_root(self.repo, self.config, invalid)
        unrelated = self.root / "unrelated"
        unrelated.mkdir(mode=0o700)
        keep = unrelated / "keep.txt"
        keep.write_text("keep")
        with self.assertRaises(ValueError):
            safety.prepare_backup_root(self.repo, self.config, unrelated)
        self.assertEqual("keep", keep.read_text())

    def test_restore_checks_identity_and_normalized_directory_boundaries(self) -> None:
        identity = self.root / "age-identity"
        identity.write_text("offline fixture, not an age key")
        identity.chmod(0o600)
        archives = self.root / "archives"
        archives.mkdir()
        archive = archives / "morrow-db-fixture.sql.gz.age"
        archive.write_bytes(b"offline fixture")
        report = self.root / "reports"
        target = self.root / "restored-config"
        safety.prepare_restore_paths(self.repo, self.config, identity, archive, report, target)
        for invalid in (self.config / "../active-config/restore", archives / "../archives/restore", self.repo / "restore"):
            with self.subTest(path=invalid), self.assertRaises(ValueError):
                safety.prepare_restore_paths(self.repo, self.config, identity, archive, report, invalid)
        inside_identity = self.repo / "identity"
        inside_identity.write_text("fixture")
        with self.assertRaises(ValueError):
            safety.prepare_restore_paths(self.repo, self.config, inside_identity, archive, report, target)

    def test_regular_configuration_extracts_to_new_directory_only(self) -> None:
        target = self.root / "restored"
        safety.extract_configuration(self.archive([("morrow/runtime.env", b"fixture-only")]), target)
        self.assertEqual(b"fixture-only", (target / "morrow/runtime.env").read_bytes())
        with self.assertRaises(ValueError):
            safety.extract_configuration(self.archive([("overwrite", b"no")]), target)

    def test_links_and_parent_paths_never_escape_the_target(self) -> None:
        for index, member in enumerate((
            ("../outside", b"bad"), ("/outside", b"bad"),
            ("morrow/link", "../../outside"),
        )):
            with self.subTest(member=member), self.assertRaises(ValueError):
                safety.extract_configuration(self.archive([member]), self.root / f"target-{index}")
        self.assertFalse((self.root / "outside").exists())

    def test_hardlinks_and_duplicate_files_are_rejected(self) -> None:
        source = io.BytesIO()
        with tarfile.open(fileobj=source, mode="w") as archive:
            member = tarfile.TarInfo("morrow/hardlink")
            member.type = tarfile.LNKTYPE
            member.linkname = "../../outside"
            archive.addfile(member)
        source.seek(0)
        with self.assertRaises(ValueError):
            safety.extract_configuration(source, self.root / "hardlink-target")
        with self.assertRaises(FileExistsError):
            safety.extract_configuration(self.archive([("same", b"1"), ("same", b"2")]), self.root / "duplicates")

    def test_retention_preserves_seven_days_and_unrelated_or_incomplete_files(self) -> None:
        backups = safety.prepare_backup_root(self.repo, self.config, self.root / "backups")
        now = dt.datetime(2026, 12, 9, tzinfo=dt.timezone.utc)

        def group(days: int) -> Path:
            stamp = (now - dt.timedelta(days=days)).strftime("%Y%m%dT%H%M%SZ")
            archive = backups / f"morrow-db-{stamp}.sql.gz.age"
            archive.write_bytes(b"encrypted fixture")
            (backups / f"morrow-db-{stamp}.manifest.json").write_text(json.dumps({"status": "COMPLETE", "createdAt": stamp}))
            (backups / f"morrow-config-{stamp}.tar.gz.age").write_bytes(b"encrypted configuration fixture")
            return archive

        old, boundary, current = group(8), group(7), group(0)
        unrelated = backups / "keep.txt"
        unrelated.write_text("keep")
        incomplete = backups / "morrow-db-20260101T000000Z.sql.gz.age"
        incomplete.write_bytes(b"no manifest or paired configuration")
        safety.prune_backups(backups, current, now=now)
        self.assertFalse(old.exists())
        self.assertTrue(boundary.exists())
        self.assertTrue(current.exists())
        self.assertTrue(incomplete.exists())
        self.assertEqual("keep", unrelated.read_text())
        with self.assertRaises(ValueError):
            safety.prune_backups(backups, current, 1, now)


if __name__ == "__main__":
    unittest.main()
