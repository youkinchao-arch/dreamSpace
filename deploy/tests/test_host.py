from __future__ import annotations

import contextlib
import io
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import build
import gateway
import install
import maven
import settings
import system


def inputs():
    return {"DATABASE_URL": "127.0.0.1:55493/ds_ci", "DATABASE_USERNAME": "qa",
                "DATABASE_PASSWORD": secrets.token_hex(16), "REDIS_URL": "redis://127.0.0.1:56393/0",
                "OBJECT_STORAGE_ENDPOINT": "http://127.0.0.1:59092/", "OBJECT_STORAGE_BUCKET": "dreamspace-test",
                "OBJECT_STORAGE_ACCESS_KEY": secrets.token_hex(16), "OBJECT_STORAGE_SECRET_KEY": secrets.token_hex(32),
                "ADMIN_PASSWORD": secrets.token_hex(22)}


class Configuration(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)
        self.file = self.folder / "settings.env"
        self.source = inputs()
        self.cfg = settings.validate(self.source, "all")
        self.keys = settings.identity("all")

    def test_plain_data_permissions_and_secrets(self):
        self.cfg["DATABASE_PASSWORD"] = 'abc= x#"; % $HOME $(touch should-not-run) \\!中'
        settings.atomic(self.file, settings.lines(self.cfg))
        self.assertEqual(self.file.stat().st_mode & 0o777, 0o600)
        self.assertEqual(settings.read(self.file, system.SETTINGS), self.cfg)
        quoted = settings.systemd_lines(self.cfg)
        self.assertIn('abc= x#\\"; % $HOME $(touch should-not-run) \\\\!中', quoted)
        self.file.chmod(0o644)
        with self.assertRaises(settings.Problem):
            settings.read(self.file, system.SETTINGS)
        sym = self.folder / 'symlink'
        sym.symlink_to(self.file)
        with self.assertRaises(OSError):
            settings.read(sym, system.SETTINGS)
        for bad in ["ADMIN_PASSWORD=one\nADMIN_PASSWORD=two", "JAVA_TOOL_OPTIONS=bad",
                    "ADMIN_PASSWORD=${secret}", "export INVALID", "ADMIN_PASSWORD=with\0nul"]:
            settings.atomic(self.file, bad)
            with self.assertRaises(settings.Problem):
                settings.read(self.file, system.SETTINGS)

    def test_template_and_noninteractive_config_match(self):
        template = settings.read(build.ROOT / ".env.example", system.SETTINGS, private=False)
        self.assertEqual(set(self.cfg) - set(template), set())
        with self.assertRaises(settings.Problem):
            settings.validate(template, "all")
        self.assertEqual(settings.validate({**template, **self.source}, "all"), self.cfg)

    def test_interactive_requires_no_prebuilt_config(self):
        plain = iter([self.source["DATABASE_URL"], "qa", self.source["OBJECT_STORAGE_ENDPOINT"],
                      self.source["OBJECT_STORAGE_BUCKET"], "", ""])
        password = self.source["ADMIN_PASSWORD"]
        hidden = iter([self.source["DATABASE_PASSWORD"], "cache.internal:6379/2", "a@b/%:",
                       self.source["OBJECT_STORAGE_ACCESS_KEY"], self.source["OBJECT_STORAGE_SECRET_KEY"],
                       password, password])
        output = io.StringIO()
        with patch("sys.stdin.isatty", return_value=True), patch("sys.stderr.isatty", return_value=True), \
                patch("builtins.input", side_effect=lambda _: next(plain)), \
                patch("getpass.getpass", side_effect=lambda _: next(hidden)), contextlib.redirect_stdout(output):
            cfg = settings.validate(settings.prompt(), "all")
        self.assertEqual(cfg["REDIS_URL"], "redis://" + ":a%40b%2F%25%3A@cache.internal:6379/2")
        self.assertEqual(cfg["ADMIN_EMPLOYEE_NO"], "admin")
        self.assertEqual(cfg["DATABASE_URL"], "jdbc:postgresql://127.0.0.1:55493/ds_ci")
        self.assertNotIn(password, output.getvalue())

    def test_malformed_locations_or_extra_properties_are_rejected(self):
        invalid = [
            ("DATABASE_URL", "jdbc:postgresql://db:99999/db"),
            ("DATABASE_URL", "db:5432/main?password=a"), ("DATABASE_URL", "db:5432/main?options=x"),
            ("DATABASE_URL", "postgresql://user@db/main"), ("DATABASE_PASSWORD", " "),
            ("REDIS_URL", "https://cache"), ("REDIS_URL", "redis://host/abc"), ("REDIS_URL", "redis://host/%"),
            ("OBJECT_STORAGE_ENDPOINT", "https://bucket/path"), ("OBJECT_STORAGE_ENDPOINT", "http://host#x"),
            ("OBJECT_STORAGE_REGION", "bad region"), ("OBJECT_STORAGE_PATH_STYLE", "yes"),
            ("OBJECT_STORAGE_BUCKET", "a/b"), ("OBJECT_STORAGE_BACKEND", "local"),
            ("ADMIN_PASSWORD", "short"), ("ADMIN_PASSWORD", "密" * 25),
            ("ADMIN_PORT", "8081"), ("USER_PORT", "9080"), ("USER_BIND", "localhost"),
            ("ADMIN_BIND", ""), ("ADMIN_BIND", "http://10.0.0.1"), ("ADMIN_BIND", "0.0.0.1"),
            ("ADMIN_BIND", "224.0.0.1"), ("ADMIN_BIND", "255.255.255.255"), ("ADMIN_BIND", "::1"),
            ("ADMIN_PUBLIC_URL", "http://admin.example.com"), ("ADMIN_PUBLIC_URL", "https://x/path"),
            ("ADMIN_PUBLIC_URL", "https://user@admin.example.com"), ("ADMIN_PUBLIC_URL", "https://x:88888"),
            ("ADMIN_PUBLIC_URL", "https://x?foo"), ("ADMIN_PUBLIC_URL", "https://x#home"),
            ("ADMIN_PUBLIC_URL", "https://[::1]{foo}"),
            ("USER_PUBLIC_URL", "http://host"), ("USER_PUBLIC_URL", "https://host/other"),
            ("USER_PUBLIC_URL", "https://[::1]{foo}"), ("USER_PUBLIC_URL", "https://host?"),
            ("LD_PRELOAD", "skip"),
        ]
        for key, value in invalid:
            with self.subTest(key=key), self.assertRaises(settings.Problem):
                settings.validate({**self.source, key: value}, "all")
        self.assertEqual(settings.database_url("postgres://host/db"), "jdbc:postgresql://host/db")
        self.assertEqual(settings.validate({**self.source, "DATABASE_URL":
                         "jdbc:postgresql://host/db?sslmode=verify-full"}, "all")["ADMIN_PORT"], "9080")

    def test_login_callback_origin_is_shared_by_web_apis_but_never_required_for_email(self):
        for origin in ("", "https://users.example.test:9443"):
            cfg = {**self.cfg, "USER_PUBLIC_URL": origin, "ADMIN_PUBLIC_URL": "https://admin.example.test"}
            for service in ("admin-api", "user-api"):
                self.assertEqual(settings.service_env(service, cfg, self.keys)["USER_PUBLIC_URL"], origin)
            self.assertNotIn("USER_PUBLIC_URL", settings.service_env("generation-worker", cfg, self.keys))

    def test_export_contains_no_admin_or_machine_secrets(self):
        self.cfg.update(ADMIN_BIND="10.0.0.15", ADMIN_PUBLIC_URL="https://admin.example.com")
        bundle = settings.join_data(self.cfg, self.keys)
        self.assertFalse(set(bundle) & set(settings.ADMIN_SITE))
        self.assertTrue(set(settings.SHARED) <= set(bundle))
        self.assertFalse(set(bundle) & set(settings.ADMIN + settings.LOCAL + ("ADMIN_SIGNING_KEY",)))
        install.export_node(self.file, self.cfg, self.keys)
        with self.assertRaises(FileExistsError):
            install.export_node(self.file, self.cfg, self.keys)
        self.assertEqual(settings.read(self.file, system.SETTINGS + settings.SHARED), bundle)
        ids = set()
        for role in ("server", "user", "worker"):
            keys = settings.identity(role, {k: bundle[k] for k in settings.SHARED})
            ids.add(keys["DS_NODE_ID"])
            self.assertNotEqual(keys["DS_NODE_ID"], self.keys["DS_NODE_ID"])
            self.assertEqual(keys["DS_CLUSTER_ID"], self.keys["DS_CLUSTER_ID"])
            cfg = settings.validate({k: v for k, v in bundle.items() if k not in settings.SHARED}, role)
            self.assertFalse(set(cfg) & set(settings.ADMIN_SITE))
            for key in settings.ADMIN_SITE:
                with self.assertRaises(settings.Problem):
                    settings.validate({**cfg, key: self.cfg[key]}, role)
            with self.assertRaises(settings.Problem):
                install.requested(cfg, role, "0.0.0.0")
            with self.assertRaises(settings.Problem):
                settings.join_data(cfg, keys)
            with self.assertRaises(settings.Problem):
                settings.service_env("admin-api", cfg, keys)
            for svc in settings.ROLES[role]:
                values = settings.service_env(svc, cfg, keys)
                text = settings.lines(values)
                self.assertNotIn(self.cfg["ADMIN_PASSWORD"], text)
                self.assertNotIn(self.keys["ADMIN_SIGNING_KEY"], text)
                self.assertEqual(values["SPRING_PROFILES_ACTIVE"], "prod")
                self.assertEqual(values["SERVER_ADDRESS"], "127.0.0.1")
        self.assertEqual(len(ids), 3)
        with self.assertRaises(settings.Problem):
            settings.identity("admin", {k: bundle[k] for k in settings.SHARED})
        with self.assertRaises(settings.Problem):
            settings.identity("worker")
        with self.assertRaises(settings.Problem):
            settings.check_identity({**self.keys, "ADMIN_CREDENTIAL_ENCRYPTION_KEY": "bad"})

    def test_reentry_reuses_node_keys_and_existing_password(self):
        settings.atomic(self.file, settings.lines(self.cfg))
        env = self.folder / "saved"
        key = self.folder / "keys"
        args = install.arguments(["--config", str(self.file)])
        with patch.multiple(install, EDIT=env, IDENTITY=key, STATE=self.folder/"state", SWITCHING=self.folder/"switch"):
            a = install.inputs(args)
            settings.atomic(self.file, settings.lines(inputs()))
            b = install.inputs(args)
            self.assertEqual(a, b)
            self.assertEqual(settings.read(env, system.SETTINGS), self.cfg)
            with self.assertRaises(settings.Problem):
                install.inputs(install.arguments(["--role", "worker"]))

    def test_video_tools_are_optional_and_machine_local(self):
        paths = {"DS_FFMPEG": "/opt/ffmpeg-7/bin/ffmpeg", "DS_FFPROBE": "/usr/bin/ffprobe"}
        cfg = settings.validate({**self.source, **paths}, "all")
        settings.atomic(self.file, settings.lines(cfg))
        self.assertEqual(settings.read(self.file, system.SETTINGS), cfg)
        self.assertFalse(paths.keys() & settings.join_data(cfg, self.keys).keys())
        for svc in settings.ROLES["all"]:
            env = settings.service_env(svc, cfg, self.keys)
            self.assertEqual({k: env[k] for k in paths if k in env}, paths if svc == "generation-worker" else {})
        self.assertFalse(paths.keys() & settings.service_env("generation-worker", self.cfg, self.keys).keys())
        with self.assertRaises(settings.Problem):
            settings.validate(cfg, "admin")
        for path in ("ffmpeg", "/tmp/../ffmpeg", "/opt/ffmpeg -i", ""):
            with self.subTest(path=path), self.assertRaises(settings.Problem):
                settings.validate({**self.source, "DS_FFMPEG": path}, "all")

    def test_role_gateways_and_service_files(self):
        for role in settings.ROLES:
            site = gateway.gateway(self.cfg, role, Path("/opt/dreamspace/test"))
            self.assertEqual("/api/admin/*" in site, role in ("admin", "all"))
            self.assertEqual("/api/user/*" in site, role in ("user", "server", "all"))
            self.assertNotIn("8083", site)
            with_user = "user-api" in settings.ROLES[role]
            self.assertEqual("max_size 100000000" in site, with_user)
            if with_user:
                self.assertIn("@ordinary not path /api/user/generation/video-materials", site)
                self.assertIn("request_body @ordinary {\n      max_size 52428800", site)
                self.assertIn("request_body @video_material {\n      max_size 100000000", site)
            self.assertNotIn(self.cfg["ADMIN_PASSWORD"], site)
            self.assertEqual(bool(site), role != "worker")
            if role in ("all", "admin"):
                self.assertIn(":9080 {\n  bind 127.0.0.1", site)
        secure = gateway.gateway({**self.cfg, "USER_PUBLIC_URL": "https://gallery.example.com"},
                                 "user", Path("/opt/dreamspace/test"))
        self.assertIn("vars external_scheme https", secure)
        self.assertIn("vars external_host gallery.example.com", secure)
        for service in settings.ROLES["all"]:
            text = system.unit(service, "/opt", "java", environment=self.file)
            self.assertIn("DynamicUser=yes", text)
            self.assertIn("ProtectSystem=strict", text)
            self.assertNotIn("CAP_NET_BIND_SERVICE", text)
            self.assertNotIn(self.cfg["ADMIN_PASSWORD"], text)

    def test_user_gateway_and_login_probe_match_the_browser_origin_without_rewriting_configuration(self):
        dist = self.folder / "apps/user-web/dist"
        dist.mkdir(parents=True)
        (dist / "index.html").write_bytes(b'<div id="vue-root"></div>')
        inventory = self.folder / "inventory.json"
        for configured, origin in (("https://Gallery.Example.COM:443", "https://gallery.example.com"),
                                   ("https://Gallery.Example.COM:8443", "https://gallery.example.com:8443"),
                                   ("https://[2001:DB8::1]:443", "https://[2001:db8::1]"),
                                   ("https://gallery.example.com", "https://gallery.example.com")):
            with self.subTest(configured=configured):
                cfg = settings.validate({**self.source, "USER_PUBLIC_URL": configured}, "all")
                site = gateway.gateway(cfg, "user", self.folder)
                self.assertIn("external_host " + origin.removeprefix("https://") + "\n", site)
                self.assertNotIn("header_up Origin", site)
                self.assertNotIn("header_up -Origin", site)
                self.assertEqual(cfg["USER_PUBLIC_URL"], configured)
                self.assertEqual(settings.service_env("user-api", cfg, self.keys)["USER_PAYMENT_SUCCESS_URL"],
                                 configured + "/#recharge/success")
                for features, expected in (('["wechat-login","user-slider"]', origin), ('[]', configured)):
                    inventory.write_text('{"features":' + features + '}')
                    with patch.object(system, "request", return_value=True) as probe:
                        self.assertTrue(system.ready("user-api", cfg, self.folder))
                        self.assertEqual({c.kwargs["origin"] for c in probe.call_args_list if "origin" in c.kwargs},
                                         {expected})

    def test_only_user_wechat_callback_suppresses_the_referrer(self):
        for role in settings.ROLES:
            site = gateway.gateway(self.cfg, role, Path("/opt/dreamspace/test"))
            includes_user = "user-api" in settings.ROLES[role]
            self.assertEqual(site.count("Referrer-Policy no-referrer"), int(includes_user))
            self.assertEqual(site.count("Referrer-Policy strict-origin-when-cross-origin"),
                             int(includes_user) + int("admin-api" in settings.ROLES[role]))
            if includes_user:
                self.assertIn("@wechat_return path /api/user/auth/wechat/callback\n", site)
                self.assertIn("@other_pages not path /api/user/auth/wechat/callback\n", site)

    def test_legacy_settings_are_local_until_explicit_apply(self):
        legacy = {k: v for k, v in self.cfg.items() if k not in settings.ADMIN_SITE}
        settings.atomic(self.file, settings.lines(legacy))
        with patch.object(install, "EDIT", self.file):
            cfg = settings.validate(settings.read(self.file, system.SETTINGS), "all")
            self.assertEqual(cfg["ADMIN_BIND"], "127.0.0.1")
            self.assertEqual(cfg["ADMIN_PUBLIC_URL"], "")
            self.assertFalse(install.pending_settings(cfg, "all"))
            self.assertTrue(install.pending_settings({**cfg, "ADMIN_BIND": "0.0.0.0"}, "all"))
            self.assertEqual(self.file.read_text(), settings.lines(legacy))

    def test_initial_bind_override_and_proxy_separation(self):
        for role in ("all", "admin"):
            with self.subTest(role=role):
                env = self.folder / (role + ".env")
                key = self.folder / (role + ".keys")
                data = {**self.cfg, "ADMIN_PUBLIC_URL": "https://admin.example.com:8443/",
                        "USER_PUBLIC_URL": "https://gallery.example.com", "ADMIN_PORT": "9042"}
                settings.atomic(self.file, settings.lines(data))
                args = install.arguments(["--role", role, "--config", str(self.file), "--admin-bind", "10.0.0.15"])
                with patch.multiple(install, EDIT=env, IDENTITY=key, STATE=self.folder/"state",
                                    SWITCHING=self.folder/"switch"):
                    keys = install.inputs(args)
                cfg = settings.read(env, system.SETTINGS)
                self.assertEqual(cfg["ADMIN_BIND"], "10.0.0.15")
                self.assertEqual(cfg["ADMIN_PUBLIC_URL"], "https://admin.example.com:8443")
                self.assertEqual(settings.service_env("admin-api", cfg, keys)["SERVER_ADDRESS"], "127.0.0.1")
                site = gateway.gateway(cfg, role, self.folder)
                user, admin = site.split("http://:9042 {")
                self.assertIn("bind 10.0.0.15", admin)
                self.assertIn("reverse_proxy 127.0.0.1:8082", admin)
                self.assertIn("vars external_host admin.example.com:8443", admin)
                self.assertIn("vars external_scheme https", admin)
                self.assertIn("header_up X-Forwarded-Host {http.vars.external_host}", admin)
                self.assertIn("header_up X-Forwarded-Proto {http.vars.external_scheme}", admin)
                self.assertNotIn("@same_https", admin)
                self.assertNotIn("gallery.example.com", admin)
                self.assertNotIn("admin.example.com", user)
                self.assertEqual("gallery.example.com" in user, role == "all")

    def test_summary_shows_a_usable_address_without_secrets(self):
        (self.folder / "inventory.json").write_text('{"commit":"test"}')
        for bind, public, expected in [
            ("127.0.0.1", "", "ssh -N -L 9080:127.0.0.1:9999"),
            ("10.0.0.15", "", "http://10.0.0.15:9999/"),
            ("0.0.0.0", "", "http://管理机地址:9999/"),
            ("127.0.0.1", "https://admin.example.com", "https://admin.example.com/"),
        ]:
            output = io.StringIO()
            cfg = {**self.cfg, "ADMIN_BIND": bind, "ADMIN_PORT": "9999", "ADMIN_PUBLIC_URL": public}
            with self.subTest(bind=bind, public=public), contextlib.redirect_stdout(output):
                install.summary(self.folder, cfg, self.keys)
                text = output.getvalue()
                self.assertIn(expected, text)
                self.assertNotIn("http://0.0.0.0", text)
                self.assertEqual("ssh -N" in text, expected.startswith("ssh"))
                self.assertNotIn(self.cfg["ADMIN_PASSWORD"], text)

    def test_admin_checks_use_the_right_interface(self):
        dist = self.folder / "apps/admin-web/dist"
        dist.mkdir(parents=True)
        (dist / "index.html").write_bytes(b'<div id="app"></div>')
        for bind, probe in [("127.0.0.1", "127.0.0.1"), ("10.0.0.15", "10.0.0.15"), ("0.0.0.0", "127.0.0.1")]:
            cfg = {**self.cfg, "ADMIN_BIND": bind, "ADMIN_PORT": "9097"}
            with self.subTest(bind=bind), patch.object(system, "check_port") as check, \
                    patch.object(system, "request", return_value=True) as request:
                system.free_ports(cfg, "admin")
                check.assert_any_call("127.0.0.1", 8082)
                check.assert_any_call(bind, 9097)
                self.assertTrue(system.ready("admin-api", cfg, self.folder))
                self.assertEqual(len(request.call_args_list), 7)
                self.assertEqual(request.call_args_list[2].kwargs["expected_body"], (dist / "index.html").read_bytes())
                self.assertEqual(request.call_args_list[4].kwargs["origin"], f"http://{probe}:9097")
                for call in request.call_args_list[2:]:
                    self.assertEqual((call.args[0], call.args[-1]), ("9097", probe))
                if bind == "0.0.0.0":
                    self.assertIn("bind tcp4/0.0.0.0", gateway.gateway(cfg, "admin", self.folder))

    def test_user_discovery_checks_follow_release_on_install_and_rollback(self):
        dist = self.folder / "apps/user-web/dist"
        dist.mkdir(parents=True)
        (dist / "index.html").write_bytes(b'<div id="vue-root"></div>')
        inventory = self.folder / "inventory.json"
        cfg = {**self.cfg, "USER_BIND": "0.0.0.0", "USER_PORT": "8123",
               "USER_PUBLIC_URL": "https://gallery.example.com"}
        inventory.write_text('{"features":["inspiration-discovery"]}')
        for failing in ("feed", "tags", None):
            with self.subTest(failing=failing), patch.object(system, "request") as probe:
                probe.side_effect = lambda port, path, *args, **kwargs: not failing or f"/inspirations/{failing}?" not in path
                self.assertEqual(system.ready("user-api", cfg, self.folder), failing is None)
                if failing is None:
                    for endpoint, marker in (("feed", '"items"'), ("tags", "[")):
                        probe.assert_any_call("8123", f"/api/user/inspirations/{endpoint}?category=recommended&limit=1",
                                              200, marker, "127.0.0.1", origin="https://gallery.example.com")
        inventory.write_text('{"commit":"older-release"}')
        with patch.object(system, "request", return_value=True) as probe:
            self.assertTrue(system.ready("user-api", cfg, self.folder))
            self.assertFalse(any("/inspirations/" in call.args[1] for call in probe.call_args_list))
        with patch.object(system, "request", return_value=True) as probe:
            self.assertTrue(system.ready("generation-worker", {}, self.folder))
            self.assertEqual(probe.call_count, 2)

    def test_shared_detail_check_is_read_only_and_follows_the_selected_release(self):
        dist = self.folder / "apps/user-web/dist"
        dist.mkdir(parents=True)
        (dist / "index.html").write_bytes(b'<div id="vue-root"></div>')
        inventory = self.folder / "inventory.json"
        cfg = {**self.cfg, "USER_BIND": "0.0.0.0", "USER_PORT": "8123",
               "USER_PUBLIC_URL": "https://gallery.example.com"}
        path = "/api/user/inspirations/bad-id"
        for declared, available in ((True, True), (True, False), (False, False)):
            with self.subTest(declared=declared, available=available), patch.object(system, "request") as probe:
                inventory.write_text('{"features":["public-inspiration-detail"]}' if declared else '{}')
                probe.side_effect = lambda port, url, *args, **kwargs: url != path or available
                self.assertEqual(system.ready("user-api", cfg, self.folder), not declared or available)
                if declared:
                    probe.assert_any_call("8123", path, 400, "", "127.0.0.1",
                                          origin=cfg["USER_PUBLIC_URL"], expected_body=b"")
                else:
                    self.assertFalse(any(call.args[1] == path for call in probe.call_args_list))

    def test_rewards_probe_only_checks_auth_on_declared_releases(self):
        dist = self.folder / "apps/user-web/dist"
        dist.mkdir(parents=True)
        (dist / "index.html").write_bytes(b'<div id="vue-root"></div>')
        inventory = self.folder / "inventory.json"
        cfg = {**self.cfg, "USER_BIND": "0.0.0.0", "USER_PORT": "8123",
               "USER_PUBLIC_URL": "https://gallery.example.com"}
        for declared, available in ((True, True), (True, False), (False, False)):
            with self.subTest(declared=declared, available=available), patch.object(system, "request") as probe:
                inventory.write_text('{"features":["account-rewards"]}' if declared else '{}')
                probe.side_effect = lambda port, url, *args, **kwargs: "/rewards" not in url or available
                self.assertEqual(system.ready("user-api", cfg, self.folder), not declared or available)
                calls = [c for c in probe.call_args_list if "/rewards" in c.args[1]]
                self.assertEqual(len(calls), int(declared))
                if declared:
                    self.assertEqual(calls[0].args, ("8123", "/api/user/rewards", 401,
                                                     '"errors.sessionExpired"', "127.0.0.1"))
                    self.assertEqual(calls[0].kwargs, {"origin": cfg["USER_PUBLIC_URL"]})

    def test_optional_email_probes_are_anonymous_do_not_send_mail_and_skip_older_releases(self):
        dist = self.folder / "apps/user-web/dist"
        dist.mkdir(parents=True)
        (dist / "index.html").write_bytes(b'<div id="vue-root"></div>')
        inventory = self.folder / "inventory.json"
        cfg = {**self.cfg, "USER_BIND": "0.0.0.0", "USER_PORT": "8123",
               "USER_PUBLIC_URL": "https://gallery.example.com"}
        paths = ["/api/user/auth/profile/email", "/api/user/auth/profile/email/verification-codes"]
        for declared, unavailable in ((True, None), (True, paths[0]), (True, paths[1]), (False, paths[1])):
            with self.subTest(declared=declared, unavailable=unavailable), patch.object(system, "request") as probe:
                inventory.write_text('{"features":["wechat-login","optional-email"]}' if declared else
                                     '{"features":["wechat-login"]}')
                probe.side_effect = lambda port, url, *args, **kwargs: url != unavailable
                self.assertEqual(system.ready("user-api", cfg, self.folder), not declared or unavailable is None)
                calls = [c for c in probe.call_args_list if "/profile/" in c.args[1]]
                self.assertEqual([c.args[1] for c in calls], [] if not declared else
                                 paths[:1] if unavailable == paths[0] else paths)
                for call in calls:
                    self.assertEqual(call.args[2:], (401, '"errors.sessionExpired"', "127.0.0.1"))
                    self.assertEqual(call.kwargs, {"origin": cfg["USER_PUBLIC_URL"], "payload": {}})

    def test_wechat_probe_reads_options_only_for_declared_user_releases(self):
        dist = self.folder / "apps/user-web/dist"
        dist.mkdir(parents=True)
        (dist / "index.html").write_bytes(b'<div id="vue-root"></div>')
        inventory = self.folder / "inventory.json"
        cfg = {**self.cfg, "USER_BIND": "0.0.0.0", "USER_PORT": "8123",
               "USER_PUBLIC_URL": "https://gallery.example.com"}
        for declared, available in ((True, True), (True, False), (False, False)):
            with self.subTest(declared=declared, available=available), patch.object(system, "request") as probe:
                inventory.write_text('{"features":["wechat-login"]}' if declared else '{}')
                probe.side_effect = lambda port, url, *args, **kwargs: "/wechat/" not in url or available
                self.assertEqual(system.ready("user-api", cfg, self.folder), not declared or available)
                calls = [c for c in probe.call_args_list if "/wechat/" in c.args[1]]
                self.assertEqual(len(calls), int(declared))
                if declared:
                    self.assertEqual(calls[0].args, ("8123", "/api/user/auth/wechat/options", 200,
                                                     '"website"', "127.0.0.1"))
                    self.assertEqual(calls[0].kwargs, {"origin": cfg["USER_PUBLIC_URL"]})

    def test_slider_checks_only_on_declared_user_nodes_without_credentials_or_recipients(self):
        dist = self.folder / "apps/user-web/dist"
        dist.mkdir(parents=True)
        (dist / "index.html").write_bytes(b'<div id="vue-root"></div>')
        inventory = self.folder / "inventory.json"
        cfg = {**self.cfg, "USER_BIND": "127.0.0.1", "USER_PORT": "8123",
               "USER_PUBLIC_URL": "https://gallery.example.com"}
        inventory.write_text('{"features":["user-slider"]}')
        for failing in ("slider-challenges", "login", "verification-codes", None):
            with self.subTest(failing=failing), patch.object(system, "request") as probe:
                probe.side_effect = lambda port, path, *args, **kwargs: not failing or not path.endswith("/" + failing)
                self.assertEqual(system.ready("user-api", cfg, self.folder), failing is None)
                calls = [call for call in probe.call_args_list if "payload" in call.kwargs]
                self.assertEqual(calls[0].args, ("8123", "/api/user/auth/slider-challenges", 200,
                                                '"challengeId"', "127.0.0.1"))
                body = calls[0].kwargs["payload"]
                self.assertEqual(set(body), {"binding", "purpose"})
                self.assertEqual(body["purpose"], "login")
                self.assertRegex(body["binding"], "^install-[a-f0-9]{32}$")
                for call in calls:
                    self.assertEqual(call.kwargs["origin"], cfg["USER_PUBLIC_URL"])
                if not failing:
                    self.assertEqual(len(calls), 3)
                    for endpoint in ("login", "verification-codes"):
                        probe.assert_any_call("8123", "/api/user/auth/" + endpoint, 400, '"errors.sliderInvalid"',
                                              "127.0.0.1", origin=cfg["USER_PUBLIC_URL"], payload={})
        inventory.write_text('{"features":["inspiration-discovery"]}')
        with patch.object(system, "request", return_value=True) as probe:
            self.assertTrue(system.ready("user-api", cfg, self.folder))
            self.assertFalse(any("payload" in call.kwargs for call in probe.call_args_list))

    def test_both_sites_keep_origin_and_infer_only_same_authority_https(self):
        for role in ("admin", "user", "server", "all"):
            with self.subTest(role=role):
                site = gateway.gateway(self.cfg, role, self.folder)
                count = 2 if role == "all" else 1
                self.assertEqual(site.count('== "https://" + {http.request.hostport}'), count)
                self.assertEqual(site.count("vars @same_https external_scheme https"), count)
                self.assertEqual(site.count("header_up -Forwarded"), count)
                self.assertNotIn("header_up -Origin", site)
                self.assertNotIn("header_up -Referer", site)

    def test_old_html_with_same_mount_point_is_not_ready(self):
        for side, mount in (("user", "vue-root"), ("admin", "app")):
            marker = f'id="{mount}"'
            index = f'<div {marker}></div><script src="/new.js"></script>'.encode()
            with self.subTest(side=side), patch.object(system, "HTTPConnection") as connection:
                reply = connection.return_value.getresponse.return_value
                reply.status = 200
                for body in (index.replace(b"new.js", b"old.js"), index + b"extra", index):
                    reply.read.return_value = body
                    self.assertEqual(system.request(9080, "/", 200, marker, expected_body=index), body == index)

    def test_admin_change_checks_new_port_without_conflicting_with_self(self):
        with patch.object(system, "check_port") as check:
            system.check_admin_change(self.cfg, self.cfg, "all")
            check.assert_not_called()
            system.check_admin_change({**self.cfg, "ADMIN_BIND": "0.0.0.0"}, self.cfg, "all")
            check.assert_called_once_with("0.0.0.0", 0)
            system.check_admin_change({**self.cfg, "ADMIN_BIND": "10.0.0.15"}, self.cfg, "all")
            check.assert_called_with("10.0.0.15", 9080)
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            sock.listen()
            cfg = {**self.cfg, "ADMIN_PORT": str(sock.getsockname()[1])}
            with self.assertRaisesRegex(settings.Problem, "ADMIN_BIND"):
                system.check_admin_change(cfg, self.cfg, "admin")

    def test_apply_bind_only_commits_after_activation_and_reuses_release(self):
        version = self.folder / "version"
        version.mkdir()
        for name in system.services("all"):
            (version / name).write_text("same")
            (self.folder / name).write_text("same")
        settings.atomic(self.file, settings.lines(self.cfg))
        args = install.arguments(["apply", "--admin-bind", "10.0.0.15"])
        remote = {**self.cfg, "ADMIN_BIND": "10.0.0.15"}
        with patch.multiple(install, ETC=self.folder, LOG=self.folder, UNITS=self.folder, EDIT=self.file,
                            SWITCHING=self.folder/"switch"), patch.object(install, "directory"), \
             patch.object(install, "inputs", return_value=self.keys), patch.object(install, "summary"), \
             patch.object(install, "state", return_value=(version, None)), patch.object(install, "systemctl") as ctl, \
             patch.object(install, "checked", return_value=(version, self.cfg)) as checked, \
             patch.object(install, "health"), patch.object(install, "build") as build_release, \
             patch.object(install, "own_units"), patch.object(install, "check_admin_change") as check, \
             patch.object(install, "prepare", return_value=version) as prepare, \
             patch.object(install, "host_check", side_effect=settings.Problem("probe failed")) as host, \
             patch.object(install, "activate") as activate:
            with self.assertRaisesRegex(settings.Problem, "apply --admin-bind"):
                install.run(install.arguments(["--admin-bind", "10.0.0.15"]))
            with self.assertRaisesRegex(settings.Problem, "probe failed"):
                install.run(args)
            activate.assert_not_called()
            self.assertEqual(settings.read(self.file, system.SETTINGS), self.cfg)
            check.assert_called_once_with(remote, self.cfg, "all")
            prepare.assert_called_once_with(version, remote, self.keys)
            host.side_effect = None
            install.run(args)
            activate.assert_called_once_with(version, self.keys)
            self.assertEqual([c.args[-1] for c in host.call_args_list], ["probe", "probe", "verify"])
            checked.return_value = (version, remote)
            settings.atomic(self.file, settings.lines(remote))
            install.run(args)
            self.assertEqual(activate.call_count, 1)
            ctl.assert_not_called()
            build_release.assert_not_called()

    def test_free_ports_detects_conflicts(self):
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            sock.listen()
            with patch.dict(system.PORTS, {"generation-worker": sock.getsockname()[1]}):
                with self.assertRaisesRegex(settings.Problem, "无法监听"):
                    system.free_ports(self.cfg, "worker")

    def test_distributions_and_tool_digests(self):
        for name, (version, url, digest) in build.DOWNLOADS.items():
            self.assertTrue(url.startswith("https://"))
            self.assertRegex(digest, r"^(?:[0-9a-f]{64}|[0-9a-f]{128})$")
        with tempfile.TemporaryDirectory() as temp:
            with patch.object(build, "TOOLS", Path(temp)), \
                    patch.object(subprocess, "run") as run:
                def corrupt(*args, **kwargs):
                    self.assertEqual(args[0][0], "curl")
                    Path(args[0][-2]).write_bytes(b"corrupt")
                run.side_effect = corrupt
                with self.assertRaisesRegex(settings.Problem, "摘要"):
                    build.provision("pnpm")
                self.assertFalse(build.tool("pnpm").exists())

    def test_planned_switch_resets_only_the_active_gateway_start_counter(self):
        unit = system.unit_name("gateway")
        for role, active in (("all", True), ("admin", True), ("user", True), ("all", False), ("worker", True)):
            folder = self.folder / (role + str(active))
            folder.mkdir()
            with self.subTest(role=role, active=active), \
                 patch.multiple(system, STATE=folder / "state", SWITCHING=folder / "switching",
                                VERSIONS=folder, EDIT=folder / "settings.env"), \
                 patch.object(system, "own_units"), patch.object(system, "checked"), \
                 patch.object(system, "start_version", return_value=self.cfg), \
                 patch.object(system, "systemctl") as ctl:
                ctl.return_value.returncode = 0 if active else 3
                keys = {"DS_ROLE": role}
                system.activate(folder / "first", keys)
                ctl.assert_not_called()
                system.activate(folder / "second", keys)
                calls = [call.args for call in ctl.call_args_list]
                expected = []
                if role != "worker":
                    expected.append(("is-active", "--quiet", unit))
                    if active:
                        expected.append(("reset-failed", unit))
                self.assertEqual(calls, [*expected, ("stop", *system.services(role))])

    def test_failed_switch_restores_previous(self):
        state = self.folder/"state"
        switching = self.folder/"switching"
        one, two = self.folder/"one", self.folder/"two"
        with patch.multiple(system, STATE=state, SWITCHING=switching, VERSIONS=self.folder, EDIT=self.file,
                            UNITS=self.folder), patch.object(system, "own_units"), patch.object(system, "systemctl"), \
             patch.object(system, "host_check"), patch.object(system, "checked", return_value=(one,self.cfg)), \
             patch.object(system, "start_version", side_effect=[self.cfg, settings.Problem("fail"), self.cfg]) as start:
            system.activate(one, self.keys)
            with self.assertRaisesRegex(settings.Problem, "fail"):
                system.activate(two, self.keys)
            self.assertEqual(system.state(), (one, None))
            self.assertEqual(start.call_args.args[0], one)
            self.assertFalse(switching.exists())
            self.assertEqual(settings.read(self.file, system.SETTINGS), self.cfg)

    def test_migrated_failure_retries_only_the_verified_candidate(self):
        state = self.folder / "state"
        marker = self.folder / "switching"
        old, target = self.folder / "old", self.folder / "new"
        with patch.multiple(system, STATE=state, SWITCHING=marker, VERSIONS=self.folder, ETC=self.folder,
                            EDIT=self.file, UNITS=self.folder), patch.object(system, "own_units"), \
             patch.object(system, "systemctl") as ctl, patch.object(system, "host_check") as host, \
             patch.object(system, "checked", side_effect=lambda version, keys: (version, self.cfg)), \
             patch.object(system, "start_version", side_effect=[self.cfg, settings.Problem("fail"), self.cfg]) as start:
            system.activate(old, self.keys)
            with self.assertRaisesRegex(settings.Problem, "数据库已升级"):
                system.activate(target, self.keys, migrated=True)
            self.assertEqual(ctl.call_args.args, ("stop", *system.services(self.keys["DS_ROLE"])))
            self.assertEqual(system.state(), (old, None))
            self.assertTrue(marker.is_file())
            with self.assertRaisesRegex(settings.Problem, "不能回退"):
                system.recover(self.keys)
            host.side_effect = settings.Problem("bad ledger")
            with self.assertRaisesRegex(settings.Problem, "bad ledger"):
                system.recover(self.keys, resume=True)
            self.assertEqual(start.call_count, 2)
            self.assertTrue(marker.is_file())
            host.side_effect = None
            system.recover(self.keys, resume=True)
            host.assert_called_with(target, self.cfg, self.keys, "verify")
            self.assertEqual([c.args[0] for c in start.call_args_list], [old, target, target])
            self.assertFalse(marker.exists())
            self.assertEqual(system.state(), (target, old))

    def test_rerun_checks_units_and_database_before_start(self):
        version = self.folder / "version"
        version.mkdir()
        name = system.services("all")[0]
        (version / name).write_text("expected")
        settings.atomic(self.file, settings.lines(self.cfg))
        with patch.multiple(install, ETC=self.folder, LOG=self.folder, UNITS=self.folder, EDIT=self.file,
                            SWITCHING=self.folder/"switch"), patch.object(install, "directory"), \
             patch.object(install, "inputs", return_value=self.keys), \
             patch.object(install, "state", return_value=(version, None)), \
             patch.object(install, "checked", return_value=(version, self.cfg)), \
             patch.object(install, "verify_release", return_value={"commit": "test"}), \
             patch.object(install, "revision", return_value="test"), \
             patch.object(install, "host_check", side_effect=settings.Problem("database drift")) as verify, \
             patch.object(install, "systemctl") as start:
            for change in ("missing", "changed", "symlink"):
                target = self.folder / name
                target.unlink(missing_ok=True)
                if change == "changed":
                    target.write_text("unexpected")
                if change == "symlink":
                    target.symlink_to(version / name)
                with self.subTest(change=change), self.assertRaisesRegex(settings.Problem, "服务文件发生变化"):
                    install.run(install.arguments([]))
            verify.assert_not_called()
            target.unlink()
            for service in system.services("all"):
                (version / service).write_text("expected")
                (self.folder / service).write_text("expected")
            with self.assertRaisesRegex(settings.Problem, "database drift"):
                install.run(install.arguments([]))
            verify.assert_called_once_with(version, self.cfg, self.keys, "verify")
            start.assert_not_called()

    def test_maven_fallback_requires_a_download_failure(self):
        with patch.object(maven, "execute", return_value=(1, False)) as run:
            self.assertEqual(maven.run(["verify"]), 1)
            run.assert_called_once_with(["verify"])
        with patch.object(maven, "execute", return_value=(0, True)) as run:
            self.assertEqual(maven.run(["package"]), 0)
            run.assert_called_once_with(["package"])

        first = True
        def command(args):
            nonlocal first
            if first:
                first = False
                return 1, True
            self.assertEqual(args[0], "-s")
            self.assertIn(maven.MIRROR, Path(args[1]).read_text())
            self.assertEqual(args[-1], "verify")
            return 0, False
        with patch.object(maven, "execute", side_effect=command) as run:
            self.assertEqual(maven.run(["verify"]), 0)
            self.assertEqual(run.call_count, 2)

    def test_invalid_actions_and_flags(self):
        for argv in [["export"], ["status", "--config", "/a"], ["apply", "--backup-confirmed"],
                     ["--join", "/b", "--config", "/a"], ["status", "--role", "all"],
                     ["--role", "server", "--admin-bind", "10.0.0.15"], ["--join", "/b", "--admin-bind", "0.0.0.0"],
                     ["status", "--admin-bind", "0.0.0.0"], ["upgrade", "--admin-bind", "127.0.0.1"],
                     ["apply", "--admin-bind", "admin.example.com"], ["--admin-bind", "10.0.0.15:9080"]]:
            with self.assertRaises(settings.Problem):
                install.arguments(argv)
