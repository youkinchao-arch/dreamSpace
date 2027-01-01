"""Exercise real shallow clones and the host maintenance boundary without a deployment database."""
from __future__ import annotations

from contextlib import ExitStack, redirect_stdout
import fcntl
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from test_host import build, inputs, install, settings, system
import update


def git(path, *args):
    # These repositories disappear as soon as the test exits. Do not leave a detached
    # Git maintenance process writing in .git while TemporaryDirectory removes it.
    return subprocess.check_output(["git", "-C", path, "-c", "user.name=Fixture", "-c",
                                    "user.email=host@example.invalid", "-c", "core.hooksPath=/dev/null",
                                    "-c", "commit.gpgSign=false", "-c", "maintenance.auto=false",
                                    "-c", "gc.auto=0", *args], text=True,
                                   env={**build.BASE_ENV, "GIT_CONFIG_NOSYSTEM": "1",
                                        "GIT_CONFIG_GLOBAL": "/dev/null"}).strip()


class SourceUpdate(unittest.TestCase):
    def setUp(self):
        self.stack = ExitStack()
        self.addCleanup(self.stack.close)
        base = Path(self.stack.enter_context(tempfile.TemporaryDirectory())).resolve()
        self.remote, self.node = base / "remote", base / "node"
        self.remote.mkdir()
        git(self.remote, "init", "-q", "-b", "main")
        self.sql = "database/migrations/V1__first.sql"
        (self.remote / self.sql).parent.mkdir(parents=True)
        (self.remote / self.sql).write_bytes(b"SELECT 1;\n")
        (self.remote / ".gitignore").write_text("*.env\n")
        self.old = self.commit("initial")
        git(base, "clone", "-q", "--depth", "1", "--branch", "main", "--config", "maintenance.auto=false",
            "--config", "gc.auto=0", self.remote.as_uri(), self.node)
        self.stack.enter_context(patch.object(build, "ROOT", self.node))
        self.stack.enter_context(patch.multiple(update, ROOT=self.node, OFFICIAL=self.remote.as_uri()))
        self.log = self.stack.enter_context(redirect_stdout(io.StringIO()))
        self.handoff = self.stack.enter_context(patch.object(update, "handoff"))
        self.manifest = [{"path": self.sql, "sizeBytes": 10, "sha256": hashlib.sha256(b"SELECT 1;\n").hexdigest()}]
        self.stack.enter_context(patch.object(update, "migrations", return_value=self.manifest))

    def commit(self, note):
        (self.remote / "release").write_text(note)
        git(self.remote, "add", "-A")
        git(self.remote, "commit", "-qm", note)
        return git(self.remote, "rev-parse", "HEAD")

    def sync(self, *argv, role="all", running=None, resumed=False):
        return update.synchronize(install.arguments(["update", *argv]), None, resumed, role, None, running or self.old)

    def head(self):
        return git(self.node, "rev-parse", "HEAD")

    def test_pin_middle_release_then_latest_from_shallow_clone(self):
        one = self.commit("one")
        two = self.commit("two")
        self.assertEqual(git(self.node, "rev-parse", "--is-shallow-repository"), "true")
        self.assertEqual(self.sync("--commit", one.upper()), (one, self.manifest))
        self.assertEqual(self.head(), one)
        self.handoff.assert_called_once_with(None, one, False)
        with patch.object(update, "fetch_main", side_effect=AssertionError):
            self.assertEqual(self.sync("--commit", one, resumed=True)[0], one)
        self.assertEqual(self.sync(running=one)[0], two)
        self.assertEqual(self.head(), two)
        self.assertIn(two, self.log.getvalue())
        self.assertEqual(git(self.node, "branch", "--show-current"), "main")
        self.assertEqual(self.sync(running=two)[0], two)
        self.assertEqual(self.handoff.call_count, 2)
        with self.assertRaisesRegex(settings.Problem, "早于"):
            self.sync("--commit", one, running=two)

    def test_detached_requires_explicit_commit_and_remains_detached(self):
        git(self.node, "checkout", "-q", "--detach", self.old)
        new = self.commit("next")
        with self.assertRaisesRegex(settings.Problem, "分离"):
            self.sync()
        self.assertEqual(self.sync("--commit", new, role="user")[0], new)
        self.assertEqual(self.head(), new)
        self.assertEqual(git(self.node, "branch", "--show-current"), "")

    def test_reject_side_commit_diverged_source_and_newer_running_version(self):
        git(self.remote, "checkout", "-qb", "feature")
        side = self.commit("side")
        git(self.remote, "checkout", "-q", "main")
        git(self.remote, "merge", "-q", "--no-ff", "-m", "release", side)
        latest = git(self.remote, "rev-parse", "HEAD")
        for sha in (side, "e" * 40):
            with self.assertRaisesRegex(settings.Problem, "发布历史"):
                self.sync("--commit", sha)
        with self.assertRaisesRegex(settings.Problem, "早于"):
            self.sync("--commit", self.old, running=latest)
        git(self.node, "commit", "-q", "--allow-empty", "-m", "local")
        with self.assertRaisesRegex(settings.Problem, "历史分叉"):
            self.sync()
        self.handoff.assert_not_called()

    def test_dirty_tree_and_in_progress_operations_block_before_fetch(self):
        with patch.object(update, "fetch_main") as fetch:
            for path in ("unexpected", ".git/CHERRY_PICK_HEAD", ".git/index.lock"):
                (self.node / path).write_text("local")
                with self.assertRaises(settings.Problem):
                    self.sync()
                self.assertEqual((self.node / path).read_text(), "local")
                (self.node / path).unlink()
            git(self.node, "checkout", "-qb", "work")
            with self.assertRaises(settings.Problem):
                self.sync()
            git(self.node, "checkout", "-q", "main")
            git(self.node, "update-index", "--assume-unchanged", "release")
            (self.node / "release").write_text("my changes")
            with self.assertRaisesRegex(settings.Problem, "索引"):
                self.sync()
            git(self.node, "update-index", "--no-assume-unchanged", "release")
            for staged in (False, True):
                if staged:
                    git(self.node, "add", "release")
                with self.assertRaisesRegex(settings.Problem, "本地修改"):
                    self.sync()
            fetch.assert_not_called()
        self.assertEqual((self.node / "release").read_text(), "my changes")
        self.assertEqual(self.head(), self.old)

    def test_ignored_files_survive_even_if_target_starts_tracking_them(self):
        (self.node / "local.env").write_text("private")
        (self.remote / "local.env").write_text("new")
        git(self.remote, "add", "-f", "local.env")
        self.commit("collision")
        with self.assertRaises((settings.Problem, subprocess.CalledProcessError)):
            self.sync()
        self.assertEqual((self.node / "local.env").read_text(), "private")
        self.assertEqual(self.head(), self.old)

    def test_untrusted_origin_rewrite_fetch_failure_and_concurrent_edit(self):
        git(self.node, "config", "url.https://example.invalid/.insteadOf", self.remote.as_uri())
        with self.assertRaisesRegex(settings.Problem, "官方 HTTPS"):
            self.sync()
        git(self.node, "config", "--remove-section", "url.https://example.invalid/")
        self.commit("second")
        fetch = update.fetch_main

        def change():
            fetch()
            (self.node / "extra").write_text("operator's note")

        with patch.object(update, "fetch_main", side_effect=change), self.assertRaises(settings.Problem):
            self.sync()
        self.assertEqual((self.node / "extra").read_text(), "operator's note")
        (self.node / "extra").unlink()
        self.remote.rename(self.remote.with_name("offline"))
        with self.assertRaisesRegex(settings.Problem, "无法获取"):
            self.sync()
        self.assertEqual(self.head(), self.old)
        self.handoff.assert_not_called()

    def test_changed_or_removed_history_rejected_even_when_confirmed(self):
        for content in (b"SELECT 2;\n", b""):
            (self.remote / self.sql).write_bytes(content)
            latest = self.commit("changed")
            with self.assertRaisesRegex(settings.Problem, "迁移"):
                self.sync("--commit", latest, "--backup-confirmed")
        (self.remote / self.sql).unlink()
        (self.remote / "database/migrations/V2__new.sql").write_text("SELECT 2;")
        latest = self.commit("removed")
        with self.assertRaisesRegex(settings.Problem, "历史清单"):
            self.sync("--commit", latest, "--backup-confirmed")
        self.assertEqual(self.head(), self.old)
        self.handoff.assert_not_called()

    def test_new_migration_gate_is_before_checkout_and_requires_specific_user_confirmation(self):
        (self.remote / "database/migrations/V10__new.sql").write_text("SELECT 10;")
        (self.remote / "database/migrations/V2__new.sql").write_text("SELECT 2;")
        new = self.commit("migrations")
        with patch("sys.stdin.isatty", return_value=False), patch("builtins.input") as ask:
            with self.assertRaisesRegex(settings.Problem, new + " --backup-confirmed"):
                self.sync()
            ask.assert_not_called()
        with patch("sys.stdin.isatty", return_value=True), patch("sys.stderr.isatty", return_value=True):
            with patch("builtins.input", return_value="yes"), self.assertRaisesRegex(settings.Problem, "未确认"):
                self.sync()
            self.assertEqual(self.head(), self.old)
            with patch("builtins.input", return_value=new[:12]):
                plan = self.sync()[1]
        self.assertTrue(plan[1]["path"].endswith("V2__new.sql"))
        self.assertEqual(self.head(), new)
        self.handoff.assert_called_once_with(None, new, True)

    def test_service_nodes_never_confirm_migrations(self):
        (self.remote / "database/migrations/V2__new.sql").write_text("SELECT 2;")
        new = self.commit("migration")
        with patch.object(update, "confirm_migrations", side_effect=AssertionError):
            with self.assertRaisesRegex(settings.Problem, "仅原管理机"):
                self.sync("--commit", new, "--backup-confirmed", role="worker")
            self.assertEqual(self.sync("--commit", new, role="server")[0], new)
        self.handoff.assert_called_once_with(None, new, False)

    def test_same_commit_with_a_shortened_installed_manifest_is_not_healthy(self):
        (self.remote / "database/migrations/V2__new.sql").write_text("SELECT 2;")
        new = self.commit("migration")
        with self.assertRaisesRegex(settings.Problem, "同一提交"):
            self.sync("--commit", new, running=new)
        self.assertEqual(self.head(), self.old)
        self.handoff.assert_not_called()


class HostUpdate(unittest.TestCase):
    def setUp(self):
        stack = ExitStack()
        self.addCleanup(stack.close)
        self.root = Path(stack.enter_context(tempfile.TemporaryDirectory()))
        self.active, self.candidate = self.root / "active", self.root / "candidate"
        self.units = self.root / "units"
        self.edit = self.root / "settings.env"
        self.versions = self.root / "state"
        self.old, self.new = "a" * 40, "b" * 40
        self.active.mkdir()
        self.units.mkdir()
        self.saved = settings.validate(inputs(), "all")
        self.keys = settings.identity("all")
        settings.atomic(self.edit, settings.lines(self.saved))
        for name in system.services("all"):
            (self.active / name).write_text(name)
            (self.units / name).write_text(name)
        for path in (self.active, self.candidate):
            (path / ".runtime").mkdir(parents=True)
            (path / ".runtime/migration-manifest.json").write_text('{"migrations":[1]}')
        self.run_log = stack.enter_context(redirect_stdout(io.StringIO()))
        stack.enter_context(patch.multiple(install, ETC=self.root, LOG=self.root, EDIT=self.edit, STATE=self.versions,
                                           UNITS=self.units, SWITCHING=self.root / "switching"))
        for name in ("directory", "inputs", "state", "checked", "systemctl", "verify_release", "synchronize",
                     "revision", "own_units", "build", "prepare", "host_check", "health", "activate", "summary"):
            setattr(self, name, stack.enter_context(patch.object(install, name)))
        self.inputs.return_value = self.keys
        self.state.return_value = (self.active, self.root / "previous")
        self.checked.return_value = (self.active, self.saved)
        self.systemctl.return_value.returncode = 0
        self.verify_release.side_effect = lambda p: {"commit": self.old if p == self.active else self.new}
        self.synchronize.return_value = (self.new, [1])
        self.revision.return_value = self.new
        self.build.return_value = self.prepare.return_value = self.candidate
        self.host_check.return_value = False

    def test_arguments_reject_ambiguous_or_unpinned_confirmation(self):
        for argv in (["update", "--backup-confirmed"], ["status", "--commit", self.new],
                     ["update", "--commit", "a" * 12], ["update", "--commit", "x" * 40],
                     ["update", "--admin-bind", "127.0.0.1"], ["update", "--role", "admin"],
                     ["update", "--config", "/root/file"], ["update", "--join", "/root/join"]):
            with self.subTest(argv=argv), self.assertRaises(settings.Problem):
                install.arguments(argv)
        self.assertTrue(install.arguments(["upgrade", "--backup-confirmed"]).backup_confirmed)

    def test_no_install_incomplete_switch_pending_config_or_unhealthy_unit(self):
        self.state.return_value = (None, None)
        with self.assertRaisesRegex(settings.Problem, "首装"):
            install.run(install.arguments(["update"]))
        self.state.return_value = (self.active, None)
        install.SWITCHING.touch()
        with self.assertRaisesRegex(settings.Problem, "中断"):
            install.run(install.arguments(["update"]))
        install.SWITCHING.unlink()
        settings.atomic(self.edit, settings.lines({**self.saved, "USER_PORT": "18080"}))
        with self.assertRaisesRegex(settings.Problem, "应用 settings"):
            install.run(install.arguments(["update"]))
        settings.atomic(self.edit, settings.lines(self.saved))
        self.systemctl.return_value.returncode = 3
        with self.assertRaisesRegex(settings.Problem, "未运行"):
            install.run(install.arguments(["update"]))
        (self.units / system.services("all")[0]).write_text("unauthorized")
        with self.assertRaisesRegex(settings.Problem, "服务文件"):
            install.run(install.arguments(["update"]))
        self.synchronize.assert_not_called()
        self.build.assert_not_called()
        self.activate.assert_not_called()

    def test_existing_version_checks_database_and_health_without_restarting(self):
        self.synchronize.return_value = (self.old, [1])
        install.run(install.arguments(["update"]))
        self.host_check.assert_called_once_with(self.active, self.saved, self.keys, "verify")
        self.health.assert_called_once_with(self.active, self.saved, self.keys, wait=3)
        self.build.assert_not_called()
        self.prepare.assert_not_called()
        self.activate.assert_not_called()

    def test_control_bootstrap_and_confirmed_migration(self):
        install.run(install.arguments(["update"]))
        self.assertEqual([call.args[-1] for call in self.host_check.call_args_list], ["probe", "bootstrap"])
        self.activate.assert_called_once_with(self.candidate, self.keys)
        self.synchronize.return_value = (self.new, [1, 2])
        (self.candidate / ".runtime/migration-manifest.json").write_text('{"migrations":[1,2]}')
        with patch.object(install.time, "strftime", return_value="next"):
            install.run(install.arguments(["update", "--commit", self.new, "--backup-confirmed"]))
        self.assertEqual(self.host_check.call_args.args[-1], "upgrade")
        self.assertTrue(self.activate.call_args.kwargs["migrated"])
        self.assertEqual(self.activate.call_count, 2)

    def test_service_only_checks_target_and_never_applies_sql(self):
        for role in ("server", "worker", "user"):
            self.keys["DS_ROLE"] = role
            self.saved = settings.validate({k: v for k, v in self.saved.items()
                                            if k not in settings.ADMIN_SITE and k not in settings.ADMIN}, role)
            settings.atomic(self.edit, settings.lines(self.saved))
            self.checked.return_value = (self.active, self.saved)
            self.synchronize.return_value = (self.new, [1, 2])
            (self.candidate / ".runtime/migration-manifest.json").write_text('{"migrations":[1,2]}')
            with patch.object(install.time, "strftime", return_value=role):
                install.run(install.arguments(["update", "--commit", self.new]))
            self.assertTrue(self.activate.call_args.kwargs["migrated"])
            self.assertEqual([(c.args[0], c.args[-1]) for c in self.host_check.call_args_list],
                             [(self.candidate, "probe"), (self.candidate, "verify")])
            self.host_check.reset_mock()
        self.assertEqual(self.activate.call_count, 3)

    def test_git_race_and_build_manifest_mismatch_never_reach_database(self):
        self.revision.return_value = self.old
        with self.assertRaisesRegex(settings.Problem, "源码已变化"):
            install.run(install.arguments(["update"]))
        self.build.assert_not_called()
        self.revision.return_value = self.new
        self.synchronize.return_value = (self.new, [1, 2])
        with self.assertRaisesRegex(settings.Problem, "清单"):
            install.run(install.arguments(["update", "--commit", self.new, "--backup-confirmed"]))
        self.host_check.assert_not_called()
        self.activate.assert_not_called()

    def test_edit_during_build_preserved_before_migration(self):
        new_settings = settings.lines({**self.saved, "ADMIN_PORT": "9090"})

        def operator_edit(*args):
            settings.atomic(self.edit, new_settings)
            return self.candidate

        self.build.side_effect = operator_edit
        with self.assertRaisesRegex(settings.Problem, "配置发生变化"):
            install.run(install.arguments(["update"]))
        self.assertEqual(self.edit.read_text(), new_settings)
        self.host_check.assert_called_once_with(self.candidate, self.saved, self.keys, "probe")
        self.activate.assert_not_called()

    def test_failed_build_or_wrong_node_ledger_never_switches(self):
        self.build.side_effect = subprocess.CalledProcessError(1, ["build"])
        with self.assertRaises(subprocess.CalledProcessError):
            install.run(install.arguments(["update"]))
        self.host_check.assert_not_called()
        self.build.side_effect = None
        self.host_check.side_effect = [False, settings.Problem("账本不一致")]
        with patch.object(install.time, "strftime", return_value="second"), self.assertRaisesRegex(settings.Problem, "账本"):
            install.run(install.arguments(["update"]))
        self.activate.assert_not_called()
        self.assertEqual(self.edit.read_text(), settings.lines(self.saved))

    def test_lock_excludes_concurrent_install_and_validates_inherited_descriptor(self):
        path = self.root / ".lock"
        with path.open("a") as lock, (self.root / "unrelated").open("a") as wrong:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            with self.assertRaisesRegex(settings.Problem, "另一安装"):
                install.run(install.arguments(["update"]))
            with self.assertRaisesRegex(settings.Problem, "升级锁"):
                install.maintenance_lock(path, str(wrong.fileno()))
            self.synchronize.return_value = (self.old, [1])
            fd = os.dup(lock.fileno())
            with patch.dict(os.environ, {update.LOCK_FD: str(fd)}):
                install.run(install.arguments(["update", "--commit", self.old]))
            self.assertTrue(self.synchronize.call_args.args[2])
            with self.assertRaises(OSError):
                os.fstat(fd)

    def test_handoff_passes_only_target_explicit_confirmation_and_locked_fd(self):
        with (self.root / ".lock").open("a") as lock:
            def inspect(binary, argv, env):
                self.assertTrue(os.get_inheritable(lock.fileno()))
                self.assertEqual(env, {**build.BASE_ENV, update.LOCK_FD: str(lock.fileno())})
                self.assertEqual(argv[2:], ["update", "--commit", self.new])
                raise OSError("handoff interrupted")

            with patch.object(os, "execve", side_effect=inspect), self.assertRaises(OSError):
                update.handoff(lock, self.new, False)
            self.assertFalse(os.get_inheritable(lock.fileno()))
