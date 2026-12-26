#!/usr/bin/env python3
"""ASHA Companion deployment smoke test (Phase 3.23).

Simple explanation: after deploying, run this once to check the basics are
alive and the login/permission rules behave - the public health endpoint
answers, the admin can log in and read their own profile, a pharmacist is
refused clinical data, and a supervisor only sees users from their own PHC.

Configuration comes from environment variables only. Credentials are never
hard-coded, never printed, and tokens are never printed:

    ASHA_BASE_URL                  Base URL of the API gateway as reached by
                                   users, e.g. https://api.example.com
                                   (default: http://localhost:8081)
    ASHA_ADMIN_USERNAME            Required. Admin username (usually "admin").
    ASHA_ADMIN_PASSWORD            Required. That admin's current password.
    ASHA_SMOKE_PHARMACIST_USERNAME Optional. Enables the pharmacist RBAC
    ASHA_SMOKE_PHARMACIST_PASSWORD checks when both are set.
    ASHA_SMOKE_SUPERVISOR_USERNAME Optional. Enables the supervisor PHC-scope
    ASHA_SMOKE_SUPERVISOR_PASSWORD check when both are set.
    ASHA_SMOKE_TIMEOUT_SECONDS     Optional per-request timeout (default 15).

Safety: this script is read-only. It creates, updates and deletes nothing,
so there is nothing to clean up after it. Use synthetic/demo accounts only,
never real patient data or a password you use anywhere else. If a future
check ever needs to create data, it must use clearly synthetic values and
delete them again in the same run.

Note on first login: the initial admin (and any admin/supervisor-created
account) must change its temporary password before the API can be used
(Phase 3.23). If the admin account is still in that state this script says
so and stops - log in through the web app, set a new password, then re-run.

Exit code 0 means every check that ran passed (skipped optional checks do
not fail the run). Exit code 1 means at least one check failed or required
configuration was missing. Standard library only; no packages to install.
"""

import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

DEFAULT_BASE_URL = "http://localhost:8081"
DEFAULT_TIMEOUT_SECONDS = 15.0


def build_url(base_url, path):
    """Join a base URL and an API path without doubling or dropping slashes."""
    base = (base_url or DEFAULT_BASE_URL).strip().rstrip("/")
    suffix = "/" + (path or "").strip().lstrip("/")
    return base + suffix


class SmokeFailure(Exception):
    pass


class Client:
    def __init__(self, base_url, timeout):
        self.base_url = base_url
        self.timeout = timeout

    def request(self, method, path, token=None, body=None):
        """Return (status, parsed_json_or_none). Never raises for HTTP errors."""
        url = build_url(self.base_url, path)
        data = None
        headers = {"Accept": "application/json"}
        if body is not None:
            data = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json"
        if token:
            headers["Authorization"] = "Bearer " + token
        request = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                return response.status, _parse_json(response.read())
        except urllib.error.HTTPError as error:
            return error.code, _parse_json(error.read())
        except (urllib.error.URLError, TimeoutError, OSError) as error:
            raise SmokeFailure(f"cannot reach {url}: {error}") from error


def _parse_json(raw):
    if not raw:
        return None
    try:
        return json.loads(raw.decode("utf-8", errors="replace"))
    except (ValueError, UnicodeDecodeError):
        return None


class Reporter:
    def __init__(self):
        self.passed = 0
        self.failed = 0
        self.skipped = 0

    def ok(self, name, detail=""):
        self.passed += 1
        print(f"PASS  {name}" + (f" - {detail}" if detail else ""))

    def fail(self, name, detail=""):
        self.failed += 1
        print(f"FAIL  {name}" + (f" - {detail}" if detail else ""))

    def skip(self, name, detail=""):
        self.skipped += 1
        print(f"SKIP  {name}" + (f" - {detail}" if detail else ""))


def login(client, reporter, label, username, password):
    """Log in and return (token, user_dict) or (None, None) after reporting."""
    status, payload = client.request(
        "POST", "/auth/login", body={"username": username, "password": password})
    if status != 200 or not isinstance(payload, dict) or not payload.get("token"):
        reporter.fail(f"{label} login", f"expected HTTP 200 with a token, got HTTP {status}")
        return None, None
    user = payload.get("user") or {}
    if user.get("mustChangePassword"):
        reporter.fail(
            f"{label} login",
            "account must change its temporary password first "
            "(log in via the web app, set a new password, then re-run)")
        return None, None
    reporter.ok(f"{label} login", f"role={user.get('role', 'unknown')}")
    return payload["token"], user


def check_health(client, reporter):
    status, payload = client.request("GET", "/health")
    if status == 200:
        reporter.ok("public gateway health (GET /health)", "HTTP 200")
    else:
        reporter.fail("public gateway health (GET /health)",
                      f"expected HTTP 200, got HTTP {status}")


def check_profile(client, reporter, token, expected_username):
    status, payload = client.request("GET", "/users/profile", token=token)
    if status != 200 or not isinstance(payload, dict):
        reporter.fail("admin profile (GET /users/profile)",
                      f"expected HTTP 200, got HTTP {status}")
        return
    actual = str(payload.get("username") or "")
    if actual.lower() == (expected_username or "").strip().lower():
        reporter.ok("admin profile (GET /users/profile)", "username matches")
    else:
        reporter.fail("admin profile (GET /users/profile)",
                      "returned username does not match the login username")


def check_pharmacist_denied(client, reporter):
    username = os.environ.get("ASHA_SMOKE_PHARMACIST_USERNAME", "").strip()
    password = os.environ.get("ASHA_SMOKE_PHARMACIST_PASSWORD", "")
    if not username or not password:
        reporter.skip("pharmacist RBAC checks",
                      "set ASHA_SMOKE_PHARMACIST_USERNAME/PASSWORD to enable")
        return
    token, _user = login(client, reporter, "pharmacist", username, password)
    if not token:
        return
    for path, label in (("/ehr-records", "EHR records"),
                        ("/priority-visits", "priority visits")):
        status, _payload = client.request("GET", path, token=token)
        if status == 403:
            reporter.ok(f"pharmacist denied {label} (GET {path})", "HTTP 403")
        else:
            reporter.fail(f"pharmacist denied {label} (GET {path})",
                          f"expected HTTP 403, got HTTP {status}")


def check_supervisor_scope(client, reporter):
    username = os.environ.get("ASHA_SMOKE_SUPERVISOR_USERNAME", "").strip()
    password = os.environ.get("ASHA_SMOKE_SUPERVISOR_PASSWORD", "")
    if not username or not password:
        reporter.skip("supervisor PHC-scope check",
                      "set ASHA_SMOKE_SUPERVISOR_USERNAME/PASSWORD to enable")
        return
    token, user = login(client, reporter, "supervisor", username, password)
    if not token:
        return
    own_phc = user.get("phcId")
    status, payload = client.request("GET", "/users", token=token)
    if status != 200 or not isinstance(payload, list):
        reporter.fail("supervisor user list (GET /users)",
                      f"expected HTTP 200 with a list, got HTTP {status}")
        return
    if not own_phc:
        reporter.skip("supervisor PHC-scope check",
                      "supervisor account has no PHC assigned")
        return
    foreign = [entry for entry in payload
               if isinstance(entry, dict) and entry.get("phcId") not in (None, own_phc)]
    if foreign:
        reporter.fail("supervisor PHC-scope check",
                      f"{len(foreign)} listed user(s) belong to another PHC")
    else:
        reporter.ok("supervisor PHC-scope check",
                    f"{len(payload)} user(s) listed, all in the supervisor's PHC")


def main(argv=None):
    if argv and any(arg in ("-h", "--help") for arg in argv):
        print(__doc__)
        return 0

    base_url = os.environ.get("ASHA_BASE_URL", DEFAULT_BASE_URL).strip() or DEFAULT_BASE_URL
    admin_username = os.environ.get("ASHA_ADMIN_USERNAME", "").strip()
    admin_password = os.environ.get("ASHA_ADMIN_PASSWORD", "")
    try:
        timeout = float(os.environ.get("ASHA_SMOKE_TIMEOUT_SECONDS",
                                       DEFAULT_TIMEOUT_SECONDS))
    except ValueError:
        timeout = DEFAULT_TIMEOUT_SECONDS

    parsed = urllib.parse.urlparse(base_url)
    if parsed.scheme not in ("http", "https") or not parsed.netloc:
        print(f"FAIL  ASHA_BASE_URL is not a valid http(s) URL: {base_url!r}")
        return 1
    if not admin_username or not admin_password:
        print("FAIL  ASHA_ADMIN_USERNAME and ASHA_ADMIN_PASSWORD must be set "
              "(environment only - never hard-code credentials in this file)")
        return 1

    print(f"ASHA Companion smoke test against {base_url} (read-only, synthetic accounts only)")
    client = Client(base_url, timeout)
    reporter = Reporter()
    try:
        check_health(client, reporter)
        token, _user = login(client, reporter, "admin", admin_username, admin_password)
        if token:
            check_profile(client, reporter, token, admin_username)
        check_pharmacist_denied(client, reporter)
        check_supervisor_scope(client, reporter)
    except SmokeFailure as error:
        reporter.fail("connectivity", str(error))

    print(f"Result: {reporter.passed} passed, {reporter.failed} failed, "
          f"{reporter.skipped} skipped")
    return 0 if reporter.failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
