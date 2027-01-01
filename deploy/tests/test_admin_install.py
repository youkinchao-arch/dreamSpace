"""Installer control flow and session cleanup. The Linux smoke test also runs the real services."""
import contextlib
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import Mock, patch
import uuid

from test_host import inputs, install, settings, system


class AdminInstall(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.cfg = settings.validate(inputs(), "all")
        self.keys = settings.identity("all")
        self.pending = self.root / "initial-admin.pending"
        (self.root / "inventory.json").write_text('{"java":"/test/java"}')

    def test_credentials_only_reach_control_setup_in_the_environment(self):
        with patch.object(system, "ETC", self.root), patch.object(system, "account"), \
             patch.object(system, "as_user", return_value={}), patch.object(system.subprocess, "run") as run:
            run.return_value = subprocess.CompletedProcess([], 0, "ADMIN_LOGIN_CHECK_REQUIRED\n")
            for mode in ("probe", "verify", "worker", "init", "bootstrap", "upgrade"):
                needs_login = mode in ("init", "bootstrap", "upgrade")
                output = io.StringIO()
                with contextlib.redirect_stdout(output):
                    self.assertEqual(system.host_check(self.root, self.cfg, self.keys, mode), needs_login)
                cmd, env = run.call_args.args[0], run.call_args.kwargs["env"]
                self.assertNotIn(self.cfg["ADMIN_PASSWORD"], output.getvalue() + str(cmd))
                for key in (*settings.ADMIN, "DS_INITIAL_ADMIN_ID"):
                    self.assertEqual(key in env, needs_login)
                self.assertNotIn("ADMIN_SIGNING_KEY", env)
                if needs_login:
                    self.assertEqual(env["DS_INITIAL_ADMIN_ID"], self.pending.read_text())
                    self.assertEqual(self.pending.stat().st_mode & 0o777, 0o600)
            for role in ("server", "user", "worker"):
                with self.assertRaises(settings.Problem):
                    system.host_check(self.root, self.cfg, {**self.keys, "DS_ROLE": role}, "bootstrap")
            run.return_value = subprocess.CompletedProcess([], 0, "no marker\n")
            with self.assertRaises(settings.Problem):
                system.host_check(self.root, self.cfg, self.keys, "init")

    def test_upgrade_with_identical_migrations_and_backup_gate(self):
        old, new = self.root / "old", self.root / "new"
        for path in (old, new):
            (path / ".runtime").mkdir(parents=True)
            (path / ".runtime/migration-manifest.json").write_text('{"migrations":[1]}')
        edit = self.root / "settings.env"
        settings.atomic(edit, settings.lines(self.cfg))
        with patch.multiple(install, ETC=self.root, LOG=self.root, EDIT=edit, SWITCHING=self.root / "switch"), \
             patch.object(install, "directory"), patch.object(install, "inputs", return_value=self.keys), \
             patch.object(install, "state", return_value=(old, None)), patch.object(install, "summary"), \
             patch.object(install, "revision", return_value="0123456789abcdef"), patch.object(install, "own_units"), \
             patch.object(install, "checked", return_value=(old, self.cfg)), patch.object(install, "prepare", return_value=new), \
             patch.object(install, "build", return_value=new), patch.object(install, "host_check") as check, \
             patch.object(install, "activate") as activate, patch.object(install.time, "strftime", side_effect=["a","b","c"]):
            check.side_effect = [False, True, False, False, False]
            settings.atomic(self.pending, str(uuid.uuid4()))
            install.run(install.arguments(["upgrade"]))
            self.assertEqual(check.call_args.args[-1], "bootstrap")
            activate.assert_called_once_with(new, self.keys, bootstrap_admin=True)
            self.assertFalse(self.pending.exists())
            (new / ".runtime/migration-manifest.json").write_text('{"migrations":[1,2]}')
            with self.assertRaisesRegex(settings.Problem, "backup-confirmed"):
                install.run(install.arguments(["upgrade"]))
            self.assertEqual(check.call_args.args[-1], "probe")
            install.run(install.arguments(["upgrade", "--backup-confirmed"]))
            self.assertEqual(check.call_args.args[-1], "upgrade")
            activate.assert_called_with(new, self.keys, migrated=True, bootstrap_admin=False)

    def test_failed_login_check_restores_previous_without_retrying_its_credentials(self):
        one, two = self.root / "one", self.root / "two"
        settings.atomic(self.pending, str(uuid.uuid4()))
        with patch.multiple(system, STATE=self.root / "state", SWITCHING=self.root / "switch", VERSIONS=self.root,
                            EDIT=self.root / "edit", UNITS=self.root), patch.object(system, "own_units"), \
             patch.object(system, "systemctl"), patch.object(system, "host_check"), \
             patch.object(system, "checked", return_value=(one, self.cfg)), \
             patch.object(system, "start_version", return_value=self.cfg) as start, \
             patch.object(system, "admin_bootstrap_smoke", side_effect=settings.Problem("login failed")) as smoke:
            system.activate(one, self.keys)
            with self.assertRaisesRegex(settings.Problem, "login failed"):
                system.activate(two, self.keys, bootstrap_admin=True)
            smoke.assert_called_once_with(self.cfg)
            self.assertEqual(system.state(), (one, None))
            self.assertEqual(start.call_args.args[0], one)
            self.assertTrue(self.pending.is_file())

    def test_failed_session_probes_log_out_and_never_print_credentials(self):
        token = str(uuid.uuid4())
        cfg = {**self.cfg, "ADMIN_BIND": "192.0.2.1", "ADMIN_PUBLIC_URL": "https://admin.example.com"}
        output = io.StringIO()
        with patch.object(system, "HTTPConnection") as client, contextlib.redirect_stdout(output):
            conn = client.return_value
            login = Mock(status=200)
            login.read.return_value = json.dumps({"token": token}).encode()
            conn.getresponse.side_effect = [login, Mock(status=403), Mock(status=204)]
            with self.assertRaisesRegex(settings.Problem, "auth/me.*403") as caught:
                system.admin_bootstrap_smoke(cfg)
            self.assertEqual(client.call_args_list[0].args, ("192.0.2.1", 9080))
            calls = conn.request.call_args_list
            self.assertEqual(calls[0].args[3]["Origin"], "https://admin.example.com")
            self.assertEqual(calls[-1].args[:2], ("POST", "/api/admin/auth/logout"))
            self.assertEqual(calls[-1].args[3]["Authorization"], "Bearer " + token)
            for value in (token, cfg["ADMIN_PASSWORD"]):
                self.assertNotIn(value, str(caught.exception) + output.getvalue())
