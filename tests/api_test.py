#!/usr/bin/env python3
"""
End-to-end smoke tests for the hgest API.

Standard library only: urllib for HTTP, tkinter for the window.

    python tests/api_test.py              # GUI
    python tests/api_test.py --cli        # terminal
    python tests/api_test.py --cli --base http://localhost:8080 --user admin --password secret

The run needs a reachable API and one account with SUPERVISOR or above.
It creates its own worker and service, each named with a timestamp, so the
suite can be run repeatedly without cleaning the database in between.
"""

import argparse
import json
import queue
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, timedelta

DEFAULT_BASE = "http://localhost:8080"
DEFAULT_USER = "admin"
DEFAULT_PASSWORD = "admin"

PASS = "PASS"
FAIL = "FAIL"
SKIP = "SKIP"


class Skip(Exception):
    """Raised when a step cannot run because an earlier one did not finish."""


class Api:
    def __init__(self, base):
        self.base = base.rstrip("/")

    def call(self, method, path, body=None, token=None):
        """Return (status, parsed_body). Never raises for HTTP error codes."""
        data = json.dumps(body).encode("utf-8") if body is not None else None
        request = urllib.request.Request(self.base + path, data=data, method=method)

        if data is not None:
            request.add_header("Content-Type", "application/json")
        if token:
            request.add_header("Authorization", "Bearer " + token)

        try:
            with urllib.request.urlopen(request, timeout=15) as response:
                return response.status, _parse(response.read())
        except urllib.error.HTTPError as error:
            return error.code, _parse(error.read())
        except urllib.error.URLError as error:
            raise AssertionError("could not reach %s (%s)" % (self.base, error.reason))

    def upload(self, path, field, filename, content_type, data, token=None):
        """POST one file as multipart/form-data. Same return shape as call()."""
        boundary = "----hgest-test-" + str(int(time.time() * 1000))
        body = b"".join([
            ("--%s\r\n" % boundary).encode(),
            ('Content-Disposition: form-data; name="%s"; filename="%s"\r\n' % (field, filename)).encode(),
            ("Content-Type: %s\r\n\r\n" % content_type).encode(),
            data,
            ("\r\n--%s--\r\n" % boundary).encode(),
        ])
        request = urllib.request.Request(self.base + path, data=body, method="POST")
        request.add_header("Content-Type", "multipart/form-data; boundary=" + boundary)
        if token:
            request.add_header("Authorization", "Bearer " + token)
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return response.status, _parse(response.read())
        except urllib.error.HTTPError as error:
            return error.code, _parse(error.read())
        except urllib.error.URLError as error:
            raise AssertionError("could not reach %s (%s)" % (self.base, error.reason))


def _parse(raw):
    text = raw.decode("utf-8", errors="replace").strip()
    if not text:
        return None
    try:
        return json.loads(text)
    except ValueError:
        return text


def items(body):
    """Pull the rows out of a paged response, whatever shape it arrives in.

    Spring Data has serialized pages more than one way across versions, so
    accept a bare list, {"content": [...]} and the HAL-style wrapper.
    """
    if body is None:
        return []
    if isinstance(body, list):
        return body
    if isinstance(body, dict):
        if isinstance(body.get("content"), list):
            return body["content"]
        embedded = body.get("_embedded")
        if isinstance(embedded, dict):
            for value in embedded.values():
                if isinstance(value, list):
                    return value
    return []


def expect(status, wanted, body=None):
    """Assert a status code. `wanted` is one code or a tuple of them."""
    codes = wanted if isinstance(wanted, tuple) else (wanted,)
    if status not in codes:
        raise AssertionError(
            "expected %s, got %s%s"
            % ("/".join(str(c) for c in codes), status, "" if body is None else " body=%r" % (body,))
        )


def denied(status, body=None):
    """Spring Security answers 401 or 403 depending on the entry point."""
    expect(status, (401, 403), body)


def expect_error(status, body, wanted_status, code):
    """Assert an error answer: the status and the {"code", "message"} body."""
    expect(status, wanted_status, body)
    if not isinstance(body, dict) or body.get("code") != code or not isinstance(body.get("message"), str):
        raise AssertionError("expected {code: %s, message}, got %r" % (code, body))
    return "%s %s" % (status, code)


def has_id(body, wanted):
    return any(row.get("id") == wanted for row in items(body))


def assert_expected_start_order(rows):
    dates = [row.get("expectedStartDate") for row in rows]
    filled = [d for d in dates if d]
    if dates[:len(filled)] != filled or filled != sorted(filled):
        raise AssertionError("services not ordered by expected start (nulls last): %r" % dates)


# --------------------------------------------------------------------------
# the steps
# --------------------------------------------------------------------------

STEPS = []


def step(name):
    def register(function):
        STEPS.append((name, function))
        return function
    return register


def need(ctx, *keys):
    for key in keys:
        if ctx.get(key) is None:
            raise Skip("missing %s from an earlier step" % key)


def login(api, name, password):
    status, body = api.call("POST", "/api/auth/login/remember",
                            {"alias": name, "password": password})
    expect(status, 200, body)
    if not isinstance(body, dict) or "access" not in body or "refresh" not in body:
        raise AssertionError("login did not return a token pair: %r" % (body,))
    return body["access"], body["refresh"]


@step("reject a wrong password")
def _(api, ctx):
    status, body = api.call("POST", "/api/auth/login/remember",
                            {"alias": ctx["admin_user"], "password": "definitely-not-the-password"})
    return expect_error(status, body, 401, "BAD_CREDENTIALS")


@step("log in as admin")
def _(api, ctx):
    ctx["admin_access"], ctx["admin_refresh"] = login(api, ctx["admin_user"], ctx["admin_password"])
    return "got an access and a refresh token"


@step("log in through the deprecated endpoint")
def _(api, ctx):
    status, body = api.call("POST", "/api/auth/login",
                            {"alias": ctx["admin_user"], "password": ctx["admin_password"]})
    expect(status, 200, body)
    if not isinstance(body, dict) or "token" not in body:
        raise AssertionError("expected a token, got %r" % (body,))
    return "still issues an access token"


@step("reject a request with no token")
def _(api, ctx):
    status, body = api.call("GET", "/api/user/self")
    return expect_error(status, body, 401, "UNAUTHORIZED")


@step("read my own user")
def _(api, ctx):
    need(ctx, "admin_access")
    status, body = api.call("GET", "/api/user/self", token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("userName") != ctx["admin_user"]:
        raise AssertionError("expected %r, got %r" % (ctx["admin_user"], body.get("userName")))
    ctx["admin_role"] = body.get("role")
    ctx["admin_id"] = body.get("id")
    return "%s, role %s" % (body.get("userName"), body.get("role"))


@step("create a worker")
def _(api, ctx):
    need(ctx, "admin_access")
    status, body = api.call("POST", "/api/user/create",
                            {"name": ctx["worker_user"], "password": ctx["worker_password"], "role": "WORKER"},
                            token=ctx["admin_access"])
    expect(status, 200, body)
    if not isinstance(body, dict) or body.get("userName") != ctx["worker_user"] or not body.get("id"):
        raise AssertionError("expected the created user, got %r" % (body,))
    ctx["worker_id"] = body["id"]
    return "created %s, id %s" % (ctx["worker_user"], body["id"])


@step("reject a duplicate name on create")
def _(api, ctx):
    need(ctx, "admin_access")
    status, body = api.call("POST", "/api/user/create",
                            {"name": ctx["worker_user"], "password": ctx["worker_password"], "role": "WORKER"},
                            token=ctx["admin_access"])
    return expect_error(status, body, 409, "USER_NAME_TAKEN")


@step("reject an unknown role on create")
def _(api, ctx):
    need(ctx, "admin_access")
    status, body = api.call("POST", "/api/user/create",
                            {"name": ctx["worker_user"] + "_bogus", "password": "whatever", "role": "WIZARD"},
                            token=ctx["admin_access"])
    return expect_error(status, body, 400, "ROLE_NOT_FOUND")


@step("find the worker by name")
def _(api, ctx):
    need(ctx, "admin_access")
    status, body = api.call("GET", "/api/user?name=" + ctx["worker_user"], token=ctx["admin_access"])
    expect(status, 200, body)
    rows = [row for row in items(body) if row.get("userName") == ctx["worker_user"]]
    if not rows:
        raise AssertionError("search did not return the new worker: %r" % (body,))
    ctx["worker_id"] = rows[0]["id"]
    return "id %s" % ctx["worker_id"]


@step("read the worker by id")
def _(api, ctx):
    need(ctx, "admin_access", "worker_id")
    status, body = api.call("GET", "/api/user/%s" % ctx["worker_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("role") != "WORKER":
        raise AssertionError("expected WORKER, got %r" % body.get("role"))
    return "%s, active=%s" % (body.get("userName"), body.get("active"))


@step("404 for a user that does not exist")
def _(api, ctx):
    need(ctx, "admin_access")
    status, body = api.call("GET", "/api/user/99999999", token=ctx["admin_access"])
    return expect_error(status, body, 404, "USER_NOT_FOUND")


@step("update a user without sending a role (bug 5)")
def _(api, ctx):
    need(ctx, "admin_access", "worker_id")
    renamed = ctx["worker_user"] + "_renamed"
    status, body = api.call("PATCH", "/api/user/update/%s" % ctx["worker_id"],
                            {"name": renamed}, token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("userName") != renamed:
        raise AssertionError("expected the updated user, got %r" % (body,))
    ctx["worker_user"] = renamed
    return "renamed to %s without a 500" % renamed


@step("reject a duplicate name on update (bug 9)")
def _(api, ctx):
    need(ctx, "admin_access", "worker_id")
    status, body = api.call("PATCH", "/api/user/update/%s" % ctx["worker_id"],
                            {"name": ctx["admin_user"]}, token=ctx["admin_access"])
    return expect_error(status, body, 409, "USER_NAME_TAKEN")


@step("log in as the worker")
def _(api, ctx):
    need(ctx, "worker_id")
    ctx["worker_access"], ctx["worker_refresh"] = login(api, ctx["worker_user"], ctx["worker_password"])
    return "worker session established"


@step("reject an @ in a user name")
def _(api, ctx):
    need(ctx, "admin_access")
    status, body = api.call("POST", "/api/user/create",
                            {"name": ctx["worker_user"] + "@example.com", "password": ctx["worker_password"], "role": "WORKER"},
                            token=ctx["admin_access"])
    return expect_error(status, body, 400, "USER_NAME_HAS_AT")


@step("set a user's email")
def _(api, ctx):
    need(ctx, "admin_access", "worker_id")
    email = ctx["worker_user"].lower() + "@example.com"
    status, body = api.call("PATCH", "/api/user/update/%s" % ctx["worker_id"],
                            {"email": email}, token=ctx["admin_access"])
    expect(status, 200, body)
    ctx["worker_email"] = email
    status, body = api.call("GET", "/api/user/%s" % ctx["worker_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("email") != email:
        raise AssertionError("expected %r, got %r" % (email, body.get("email")))
    return email


@step("log in with the email, in any case")
def _(api, ctx):
    need(ctx, "worker_email")
    login(api, ctx["worker_email"].upper(), ctx["worker_password"])
    return "logged in as %s" % ctx["worker_email"].upper()


@step("reject a wrong password with the email")
def _(api, ctx):
    need(ctx, "worker_email")
    status, body = api.call("POST", "/api/auth/login/remember",
                            {"alias": ctx["worker_email"], "password": "definitely-not-the-password"})
    expect(status, 401, body)
    return "401 as expected"


@step("reject a duplicate email on create")
def _(api, ctx):
    need(ctx, "admin_access", "worker_email")
    status, body = api.call("POST", "/api/user/create",
                            {"name": ctx["worker_user"] + "_2", "password": ctx["worker_password"],
                             "role": "WORKER", "email": ctx["worker_email"].upper()},
                            token=ctx["admin_access"])
    return expect_error(status, body, 409, "EMAIL_TAKEN")


@step("reject an invalid email on create")
def _(api, ctx):
    need(ctx, "admin_access")
    status, body = api.call("POST", "/api/user/create",
                            {"name": ctx["worker_user"] + "_3", "password": ctx["worker_password"],
                             "role": "WORKER", "email": "not-an-email"},
                            token=ctx["admin_access"])
    return expect_error(status, body, 400, "VALIDATION_FAILED")


@step("change my own email")
def _(api, ctx):
    need(ctx, "worker_access", "worker_email")
    email = "self." + ctx["worker_email"]
    status, body = api.call("POST", "/api/user/self/update",
                            {"email": email, "currentPassword": ctx["worker_password"]},
                            token=ctx["worker_access"])
    expect(status, 200, body)
    login(api, email, ctx["worker_password"])
    status, body = api.call("POST", "/api/auth/login/remember",
                            {"alias": ctx["worker_email"], "password": ctx["worker_password"]})
    expect(status, 401, body)
    ctx["worker_email"] = email
    return "the new email logs in, the old one does not"


@step("a blank email removes it")
def _(api, ctx):
    need(ctx, "admin_access", "worker_id", "worker_email")
    status, body = api.call("PATCH", "/api/user/update/%s" % ctx["worker_id"],
                            {"email": ""}, token=ctx["admin_access"])
    expect(status, 200, body)
    status, body = api.call("POST", "/api/auth/login/remember",
                            {"alias": ctx["worker_email"], "password": ctx["worker_password"]})
    expect(status, 401, body)
    login(api, ctx["worker_user"], ctx["worker_password"])
    return "the email no longer logs in, the user name still does"


@step("a worker cannot list users")
def _(api, ctx):
    need(ctx, "worker_access")
    status, body = api.call("GET", "/api/user", token=ctx["worker_access"])
    denied(status, body)
    return "refused with %s" % status


@step("a worker cannot list services (bug 10)")
def _(api, ctx):
    need(ctx, "worker_access")
    status, body = api.call("GET", "/api/service", token=ctx["worker_access"])
    denied(status, body)
    return "refused with %s" % status


TEST_ADDRESS = {"street": "Rua do Teste", "number": "100", "complement": "Sala 2",
                "neighborhood": "Centro", "city": "Florianópolis"}


@step("open a service")
def _(api, ctx):
    need(ctx, "admin_access")
    status, body = api.call("POST", "/api/service/open",
                            {"title": ctx["service_title"], "description": "opened by the test suite",
                             "os": ctx["service_os"], "expectedStartDate": "2030-01-15",
                             "address": TEST_ADDRESS, "clientName": "Cliente do Teste"},
                            token=ctx["admin_access"])
    expect(status, 200, body)
    if not isinstance(body, dict) or body.get("title") != ctx["service_title"] or not body.get("id"):
        raise AssertionError("expected the created service, got %r" % (body,))
    for key, value in (("expectedStartDate", "2030-01-15"), ("address", TEST_ADDRESS),
                       ("clientName", "Cliente do Teste")):
        if body.get(key) != value:
            raise AssertionError("%s not saved: %r" % (key, body.get(key)))
    ctx["service_id"] = body["id"]
    return "opened %s, id %s" % (ctx["service_title"], body["id"])


@step("find the service by title")
def _(api, ctx):
    need(ctx, "admin_access")
    status, body = api.call("GET", "/api/service?all=true&q=" + ctx["service_title"],
                            token=ctx["admin_access"])
    expect(status, 200, body)
    rows = [row for row in items(body) if row.get("title") == ctx["service_title"]]
    if not rows:
        raise AssertionError("search did not return the new service: %r" % (body,))
    ctx["service_id"] = rows[0]["id"]
    return "id %s" % ctx["service_id"]


@step("read the service by id")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/service/%s" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("closed") is not False:
        raise AssertionError("expected an open service, got closed=%r" % body.get("closed"))
    return "open, os=%s" % body.get("os")


@step("filter services by os")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/service?all=true&os=%s" % ctx["service_os"], token=ctx["admin_access"])
    expect(status, 200, body)
    if not any(row.get("id") == ctx["service_id"] for row in items(body)):
        raise AssertionError("service not found by its exact os")
    return "found it"


@step("list services with filters")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/service?closed=false", token=ctx["admin_access"])
    expect(status, 200, body)
    if not any(row.get("id") == ctx["service_id"] for row in items(body)):
        raise AssertionError("service not in the filtered list")
    return "%s row(s)" % len(items(body))


@step("combined search: title and closed together")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/service?closed=false&q=" + ctx["service_title"].upper(),
                            token=ctx["admin_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["service_id"]):
        raise AssertionError("open service missing for q + closed=false: %r" % (body,))
    status, body = api.call("GET", "/api/service?closed=true&q=" + ctx["service_title"], token=ctx["admin_access"])
    expect(status, 200, body)
    if has_id(body, ctx["service_id"]):
        raise AssertionError("open service listed under closed=true")
    return "q and closed apply together"


@step("combined search: a numeric q also matches the os")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/service?q=%s" % ctx["service_os"], token=ctx["admin_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["service_id"]):
        raise AssertionError("service not found by its os through q")
    return "found by os"


@step("combined search: windows longer than a month, and all=true")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/service?startDate=2000-01-01&endDate=%s&q=%s"
                            % (ctx["today"], ctx["service_title"]), token=ctx["admin_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["service_id"]):
        raise AssertionError("service missing from a 2000..today window")
    status, body = api.call("GET", "/api/service?all=true&q=" + ctx["service_title"], token=ctx["admin_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["service_id"]):
        raise AssertionError("service missing with all=true")
    status, body = api.call("GET", "/api/service?startDate=2000-01-01&endDate=2000-12-31&q=" + ctx["service_title"],
                            token=ctx["admin_access"])
    expect(status, 200, body)
    if has_id(body, ctx["service_id"]):
        raise AssertionError("service listed in a window before it was opened")
    return "long windows and all=true work"


@step("update a service")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("POST", "/api/service/update/%s" % ctx["service_id"],
                            {"description": "edited by the test suite", "clientName": "Outro Cliente",
                             "expectedStartDate": "2030-02-01"}, token=ctx["admin_access"])
    expect(status, 200, body)

    status, body = api.call("GET", "/api/service/%s" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("description") != "edited by the test suite":
        raise AssertionError("description did not change: %r" % body.get("description"))
    if body.get("clientName") != "Outro Cliente" or body.get("expectedStartDate") != "2030-02-01":
        raise AssertionError("client/expected start did not change: %r" % (body,))
    if body.get("address") != TEST_ADDRESS:
        raise AssertionError("address should be kept when not sent: %r" % body.get("address"))

    status, body = api.call("POST", "/api/service/update/%s" % ctx["service_id"],
                            {"address": dict(TEST_ADDRESS, complement="  ")}, token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("address") != dict(TEST_ADDRESS, complement=None):
        raise AssertionError("address not replaced: %r" % body.get("address"))

    status, body = api.call("GET", "/api/service?all=true&q=outro%20cliente", token=ctx["admin_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["service_id"]):
        raise AssertionError("search by client name did not find the service")

    status, body = api.call("GET", "/api/service?all=true&expectedStart=2030-02-01&expectedEnd=2030-02-01",
                            token=ctx["admin_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["service_id"]):
        raise AssertionError("expected start range did not find the service")
    status, body = api.call("GET", "/api/service?all=true&expectedStart=2030-02-02", token=ctx["admin_access"])
    expect(status, 200, body)
    if has_id(body, ctx["service_id"]):
        raise AssertionError("service listed outside its expected start range")

    status, body = api.call("GET", "/api/service?all=true&size=50", token=ctx["admin_access"])
    expect(status, 200, body)
    assert_expected_start_order(items(body))
    return "description, client and expected start updated; searchable by client and expected start"


@step("create tasks and get them back")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("POST", "/api/task/create",
                            {"serviceId": ctx["service_id"],
                             "tasks": [{"description": "first task"}, {"description": "second task"}]},
                            token=ctx["admin_access"])
    expect(status, 200, body)
    if not isinstance(body, list) or [t.get("description") for t in body] != ["first task", "second task"]:
        raise AssertionError("expected the two created tasks, got %r" % (body,))
    ctx["task_id"], ctx["spare_task_id"] = body[0]["id"], body[1]["id"]
    return "ids %s, %s" % (ctx["task_id"], ctx["spare_task_id"])


@step("reject a blank task description")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("POST", "/api/task/create",
                            {"serviceId": ctx["service_id"], "tasks": [{"description": "ok"}, {"description": "  "}]},
                            token=ctx["admin_access"])
    return expect_error(status, body, 400, "TASK_DESCRIPTION_EMPTY")


@step("edit a task")
def _(api, ctx):
    need(ctx, "admin_access", "task_id")
    status, body = api.call("POST", "/api/task/update/%s" % ctx["task_id"],
                            {"description": "first task, edited"}, token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("description") != "first task, edited":
        raise AssertionError("expected the edited task, got %r" % (body,))
    return "edited"


@step("delete a task")
def _(api, ctx):
    need(ctx, "admin_access", "spare_task_id", "service_id")
    status, body = api.call("DELETE", "/api/task/%s" % ctx["spare_task_id"], token=ctx["admin_access"])
    expect(status, 204, body)
    status, body = api.call("GET", "/api/task?serviceId=%s" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if has_id(body, ctx["spare_task_id"]):
        raise AssertionError("the deleted task is still listed")
    status, body = api.call("DELETE", "/api/task/%s" % ctx["spare_task_id"], token=ctx["admin_access"])
    return "gone; again: " + expect_error(status, body, 404, "TASK_NOT_FOUND")


@step("an unassigned worker cannot see the service")
def _(api, ctx):
    need(ctx, "worker_access", "service_id")
    status, body = api.call("GET", "/api/service/self/%s" % ctx["service_id"], token=ctx["worker_access"])
    return expect_error(status, body, 404, "SERVICE_NOT_FOUND")


@step("an unassigned worker cannot open a shift")
def _(api, ctx):
    need(ctx, "worker_access", "service_id")
    status, body = api.call("POST", "/api/shift/self/open",
                            {"serviceId": ctx["service_id"], "date": ctx["today"], "time": "08:00:00"},
                            token=ctx["worker_access"])
    return expect_error(status, body, 403, "NOT_ASSIGNED")


@step("assign the worker to the service")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "worker_id")
    status, body = api.call("POST", "/api/service/assign/%s" % ctx["service_id"],
                            {"userIds": [ctx["worker_id"]]}, token=ctx["admin_access"])
    expect(status, 200, body)
    status, body = api.call("GET", "/api/user?serviceId=%s" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["worker_id"]):
        raise AssertionError("worker not among the assignees")
    return "assigned"


@step("an assigned worker reads the service")
def _(api, ctx):
    need(ctx, "worker_access", "service_id")
    status, body = api.call("GET", "/api/service/self/%s" % ctx["service_id"], token=ctx["worker_access"])
    expect(status, 200, body)
    if body.get("id") != ctx["service_id"]:
        raise AssertionError("expected the service, got %r" % (body,))
    return "got %s" % body.get("title")


@step("a worker searches their open services by client, title and OS")
def _(api, ctx):
    need(ctx, "worker_access", "service_id")
    status, service = api.call("GET", "/api/service/self/%s" % ctx["service_id"], token=ctx["worker_access"])
    expect(status, 200, service)
    client = service.get("clientName")
    if not client:
        raise AssertionError("the test service should have a client name by now")

    for q in (client.upper(), service["title"], str(service["os"])):
        status, body = api.call("GET", "/api/service/self?closed=false&q=%s" % urllib.parse.quote(q),
                                token=ctx["worker_access"])
        expect(status, 200, body)
        if not has_id(body, ctx["service_id"]):
            raise AssertionError("search %r did not find the service" % q)

    status, body = api.call("GET", "/api/service/self?closed=false&q=%s" % urllib.parse.quote("no such client %_"),
                            token=ctx["worker_access"])
    expect(status, 200, body)
    if has_id(body, ctx["service_id"]):
        raise AssertionError("a search that matches nothing still listed the service")

    expected = service.get("expectedStartDate")
    status, body = api.call("GET", "/api/service/self?closed=false&expectedStart=%s&expectedEnd=%s" % (expected, expected),
                            token=ctx["worker_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["service_id"]):
        raise AssertionError("expected start range did not find the service")
    assert_expected_start_order(items(body))
    return "found by client, title, OS and expected start"


@step("no open shift before opening one")
def _(api, ctx):
    need(ctx, "worker_access")
    status, body = api.call("GET", "/api/shift/self/open", token=ctx["worker_access"])
    expect(status, 404, body)
    return "404 as expected"


@step("open a shift")
def _(api, ctx):
    need(ctx, "worker_access", "service_id")
    status, body = api.call("POST", "/api/shift/self/open",
                            {"serviceId": ctx["service_id"], "date": ctx["today"], "time": "08:00:00",
                             "description": ctx["shift_description"], "segment": "morning"},
                            token=ctx["worker_access"])
    expect(status, 200, body)
    if not isinstance(body, dict) or not body.get("id") or body.get("serviceTitle") != ctx["service_title"]:
        raise AssertionError("expected the opened shift, got %r" % (body,))
    ctx["shift_id"] = body["id"]
    return "opened for %s 08:00, id %s" % (ctx["today"], body["id"])


@step("the open shift keeps its description (bug 6)")
def _(api, ctx):
    need(ctx, "worker_access")
    status, body = api.call("GET", "/api/shift/self/open", token=ctx["worker_access"])
    expect(status, 200, body)
    ctx["shift_id"] = body.get("id")
    if body.get("description") != ctx["shift_description"]:
        raise AssertionError("description was dropped: %r" % body.get("description"))
    return "id %s, description kept" % ctx["shift_id"]


@step("the open shift records registeredOpening (item 11)")
def _(api, ctx):
    need(ctx, "worker_access")
    status, body = api.call("GET", "/api/shift/self/open", token=ctx["worker_access"])
    expect(status, 200, body)
    if not body.get("registeredOpening"):
        raise AssertionError("registeredOpening is empty: %r" % (body,))
    if body.get("registeredClosing"):
        raise AssertionError("registeredClosing should still be empty")
    return "registeredOpening=%s" % body.get("registeredOpening")


@step("reject a second open shift")
def _(api, ctx):
    need(ctx, "worker_access", "service_id")
    status, body = api.call("POST", "/api/shift/self/open",
                            {"serviceId": ctx["service_id"], "date": ctx["today"], "time": "09:00:00",
                             "description": "should not be created", "segment": "morning"},
                            token=ctx["worker_access"])
    return expect_error(status, body, 409, "SHIFT_ALREADY_OPEN")


@step("the service lists who is working on it now")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "shift_id")
    status, body = api.call("GET", "/api/shift?serviceId=%s&closed=false&all=true" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    rows = [row for row in items(body) if row.get("id") == ctx["shift_id"]]
    if not rows or rows[0].get("userName") != ctx["worker_user"]:
        raise AssertionError("expected the worker's open shift, got %r" % (body,))
    return "%s working" % rows[0].get("userName")


@step("unassigning someone with an open shift is refused")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "worker_id", "shift_id")
    status, body = api.call("POST", "/api/service/unassign/%s" % ctx["service_id"],
                            {"userIds": [ctx["worker_id"]]}, token=ctx["admin_access"])
    return expect_error(status, body, 409, "USER_HAS_OPEN_SHIFT")


@step("mark a task done during the shift")
def _(api, ctx):
    need(ctx, "worker_access", "task_id", "shift_id", "service_id")
    status, body = api.call("POST", "/api/task/self/%s/done" % ctx["task_id"], token=ctx["worker_access"])
    expect(status, 200, body)
    status, body = api.call("GET", "/api/task/self?serviceId=%s" % ctx["service_id"], token=ctx["worker_access"])
    expect(status, 200, body)
    task = next((t for t in items(body) if t.get("id") == ctx["task_id"]), None)
    if not task or not task.get("done") or task.get("completionShiftId") != ctx["shift_id"]:
        raise AssertionError("expected the task done by the shift, got %r" % (task,))
    return "done by shift %s" % ctx["shift_id"]


@step("list my own shifts")
def _(api, ctx):
    need(ctx, "worker_access", "shift_id")
    status, body = api.call("GET", "/api/shift/self", token=ctx["worker_access"])
    expect(status, 200, body)
    if not any(row.get("id") == ctx["shift_id"] for row in items(body)):
        raise AssertionError("own shift missing from the list")
    return "%s row(s)" % len(items(body))


@step("an admin can read the shift by id")
def _(api, ctx):
    need(ctx, "admin_access", "shift_id")
    status, body = api.call("GET", "/api/shift/%s" % ctx["shift_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("userId") != ctx["worker_id"]:
        raise AssertionError("shift belongs to %r, expected %r" % (body.get("userId"), ctx["worker_id"]))
    if body.get("userName") != ctx["worker_user"] or body.get("serviceTitle") != ctx["service_title"]:
        raise AssertionError("expected userName and serviceTitle in the shift, got %r" % (body,))
    return "belongs to %s" % body.get("userName")


@step("close the shift")
def _(api, ctx):
    need(ctx, "worker_access", "shift_id")
    status, body = api.call("POST", "/api/shift/self/close/%s" % ctx["shift_id"],
                            {"date": ctx["today"], "time": "17:00:00"}, token=ctx["worker_access"])
    expect(status, 200, body)
    return "closed at 17:00"


@step("the closed shift totals 540 minutes and records registeredClosing")
def _(api, ctx):
    need(ctx, "admin_access", "shift_id")
    status, body = api.call("GET", "/api/shift/%s" % ctx["shift_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("totalMinutes") != 540:
        raise AssertionError("expected 540 minutes, got %r" % body.get("totalMinutes"))
    if not body.get("registeredClosing"):
        raise AssertionError("registeredClosing is empty")
    return "540 minutes, registeredClosing=%s" % body.get("registeredClosing")


@step("reject closing the shift twice")
def _(api, ctx):
    need(ctx, "worker_access", "shift_id")
    status, body = api.call("POST", "/api/shift/self/close/%s" % ctx["shift_id"],
                            {"date": ctx["today"], "time": "18:00:00"}, token=ctx["worker_access"])
    return expect_error(status, body, 409, "SHIFT_CLOSED")


@step("no open shift after closing")
def _(api, ctx):
    need(ctx, "worker_access")
    status, body = api.call("GET", "/api/shift/self/open", token=ctx["worker_access"])
    expect(status, 404, body)
    return "404 as expected"


@step("a task can be marked undone after the shift")
def _(api, ctx):
    need(ctx, "worker_access", "task_id")
    status, body = api.call("POST", "/api/task/self/%s/undone" % ctx["task_id"], token=ctx["worker_access"])
    expect(status, 200, body)
    return "undone"


@step("marking a task done needs an open shift")
def _(api, ctx):
    need(ctx, "worker_access", "task_id")
    status, body = api.call("POST", "/api/task/self/%s/done" % ctx["task_id"], token=ctx["worker_access"])
    return expect_error(status, body, 409, "NO_OPEN_SHIFT")


@step("the owner can send a photo after closing")
def _(api, ctx):
    need(ctx, "worker_access", "shift_id")
    png = (b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR\x00\x00\x00\x01\x00\x00\x00\x01\x08\x06\x00\x00\x00"
           b"\x1f\x15\xc4\x89\x00\x00\x00\rIDATx\x9cc\xf8\x0f\x00\x00\x01\x01\x00\x05\x18\xd8N\x00"
           b"\x00\x00\x00IEND\xaeB`\x82")
    status, body = api.upload("/api/shift/self/%s/photo" % ctx["shift_id"], "file", "shift.png", "image/png", png,
                              token=ctx["worker_access"])
    if status == 503:
        raise Skip("photo storage is not configured on this server")
    expect(status, (200, 201, 204), body)
    ctx["photo_sent"] = True
    status, body = api.upload("/api/shift/self/%s/photo" % ctx["shift_id"], "file", "shift.png", "image/png", png,
                              token=ctx["worker_access"])
    return "sent; a second one: " + expect_error(status, body, 409, "PHOTO_ALREADY_EXISTS")


@step("a supervisor can delete the photo")
def _(api, ctx):
    need(ctx, "admin_access", "shift_id")
    if ctx.get("photo_sent"):
        status, body = api.call("DELETE", "/api/shift/%s/photo" % ctx["shift_id"], token=ctx["admin_access"])
        expect(status, 204, body)
    status, body = api.call("DELETE", "/api/shift/%s/photo" % ctx["shift_id"], token=ctx["admin_access"])
    detail = expect_error(status, body, 404, "PHOTO_NOT_FOUND")
    return ("deleted; again: " if ctx.get("photo_sent") else "no photo: ") + detail


@step("a supervisor can correct a closed shift")
def _(api, ctx):
    need(ctx, "admin_access", "shift_id")
    status, body = api.call("POST", "/api/shift/update/%s" % ctx["shift_id"],
                            {"closeDate": ctx["today"], "closeTime": "18:00:00", "description": "corrected"},
                            token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("totalMinutes") != 600 or body.get("description") != "corrected":
        raise AssertionError("expected 600 minutes and the new description, got %r" % (body,))
    return "now 600 minutes"


@step("an admin can total the minutes for a service")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/shift/service/%s/total" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body != 600:
        raise AssertionError("expected 600, got %r" % (body,))
    status, body = api.call("GET", "/api/shift/service/%s/total?start=2000-01-01&end=2000-12-31"
                            % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body != 0:
        raise AssertionError("expected 0 for a range with no shifts, got %r" % (body,))
    return "600 minutes in all, 0 in 2000"


@step("a supervisor can close a forgotten shift")
def _(api, ctx):
    need(ctx, "admin_access", "worker_access", "service_id", "task_id")
    status, body = api.call("POST", "/api/shift/self/open",
                            {"serviceId": ctx["service_id"], "date": ctx["today"], "time": "19:00:00"},
                            token=ctx["worker_access"])
    expect(status, 200, body)
    ctx["forgotten_shift_id"] = body["id"]
    status, body = api.call("POST", "/api/task/self/%s/done" % ctx["task_id"], token=ctx["worker_access"])
    expect(status, 200, body)

    status, body = api.call("POST", "/api/shift/update/%s" % ctx["forgotten_shift_id"],
                            {"closeDate": ctx["today"]}, token=ctx["admin_access"])
    expect_error(status, body, 400, "REQUIRED_FIELDS")

    status, body = api.call("POST", "/api/shift/update/%s" % ctx["forgotten_shift_id"],
                            {"closeDate": ctx["today"], "closeTime": "20:00:00"}, token=ctx["admin_access"])
    expect(status, 200, body)
    if not body.get("closed") or body.get("totalMinutes") != 60 or not body.get("registeredClosing"):
        raise AssertionError("expected a closed 60 minute shift, got %r" % (body,))
    status, body = api.call("GET", "/api/shift/self/open", token=ctx["worker_access"])
    expect(status, 404, body)
    return "closed by the supervisor, 60 minutes"


@step("deleting a shift undoes the tasks it completed")
def _(api, ctx):
    need(ctx, "admin_access", "forgotten_shift_id", "task_id")
    status, body = api.call("DELETE", "/api/shift/%s" % ctx["forgotten_shift_id"], token=ctx["admin_access"])
    expect(status, 204, body)
    status, body = api.call("GET", "/api/shift/%s" % ctx["forgotten_shift_id"], token=ctx["admin_access"])
    expect_error(status, body, 404, "SHIFT_NOT_FOUND")
    status, body = api.call("GET", "/api/task?serviceId=%s" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    task = next((t for t in items(body) if t.get("id") == ctx["task_id"]), None)
    if not task or task.get("done") or task.get("completionShiftId") is not None:
        raise AssertionError("expected the task back to not done, got %r" % (task,))
    return "shift gone, task not done"


@step("a worker's own lists cannot be widened by filters")
def _(api, ctx):
    need(ctx, "worker_access", "admin_access", "admin_id", "worker_id", "service_id", "shift_id")
    status, body = api.call("GET", "/api/shift/self?userId=%s" % ctx["admin_id"], token=ctx["worker_access"])
    expect(status, 200, body)
    if items(body):
        raise AssertionError("a worker listed another user's shifts: %r" % (body,))
    status, body = api.call("GET", "/api/shift/self?all=true&size=100", token=ctx["worker_access"])
    expect(status, 200, body)
    if any(row.get("userId") != ctx["worker_id"] for row in items(body)):
        raise AssertionError("a worker listed someone else's shift: %r" % (body,))
    status, body = api.call("GET", "/api/service/self?closed=true", token=ctx["worker_access"])
    expect(status, 200, body)
    if has_id(body, ctx["service_id"]):
        raise AssertionError("open service listed as finished")
    return "scoped to the caller"


@step("a worker is refused every manager list")
def _(api, ctx):
    need(ctx, "worker_access", "service_id")
    for path in ("/api/service", "/api/shift", "/api/user", "/api/service/completion",
                 "/api/task?serviceId=%s" % ctx["service_id"]):
        status, body = api.call("GET", path, token=ctx["worker_access"])
        denied(status, body)
    return "all refused"


@step("shift filters: last month by default, all=true lifts it")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "shift_id")
    status, shift = api.call("GET", "/api/shift/%s" % ctx["shift_id"], token=ctx["admin_access"])
    expect(status, 200, shift)
    base = "/api/shift?serviceId=%s" % ctx["service_id"]

    def listed(query):
        status, body = api.call("GET", base + query, token=ctx["admin_access"])
        expect(status, 200, body)
        return has_id(body, ctx["shift_id"])

    if listed("&start=2000-01-01&end=2000-12-31"):
        raise AssertionError("shift listed outside its range")
    old = (date.today() - timedelta(days=90)).isoformat()
    path = "/api/shift/update/%s" % ctx["shift_id"]
    status, body = api.call("POST", path, {"openDate": old}, token=ctx["admin_access"])
    expect(status, 200, body)
    try:
        if listed(""):
            raise AssertionError("a 90 day old shift is listed by default")
        if not listed("&all=true"):
            raise AssertionError("all=true did not list the old shift")
        if not listed("&start=" + old):
            raise AssertionError("an explicit start did not list the old shift")
        if not listed("&end=" + old):
            raise AssertionError("an explicit end did not list the month before it")
        status, body = api.call("GET", "/api/shift/self", token=ctx["worker_access"])
        expect(status, 200, body)
        if not has_id(body, ctx["shift_id"]):
            raise AssertionError("the default window should not apply to a worker's own shifts")
    finally:
        status, body = api.call("POST", path, {"openDate": shift["openDate"]}, token=ctx["admin_access"])
    expect(status, 200, body)
    return "default window, all=true and explicit dates work"


@step("invalid filters and unknown services are refused")
def _(api, ctx):
    need(ctx, "admin_access")
    for path in ("/api/service?closed=abc", "/api/shift?start=nope", "/api/user?serviceId=x",
                 "/api/service/completion?status=NOPE", "/api/task?serviceId=x"):
        status, body = api.call("GET", path, token=ctx["admin_access"])
        expect_error(status, body, 400, "BAD_PARAMETER")
    status, body = api.call("GET", "/api/task", token=ctx["admin_access"])
    expect_error(status, body, 400, "VALIDATION_FAILED")
    for path in ("/api/task?serviceId=99999999", "/api/user?serviceId=99999999",
                 "/api/shift?serviceId=99999999&closed=false"):
        status, body = api.call("GET", path, token=ctx["admin_access"])
        expect_error(status, body, 404, "SERVICE_NOT_FOUND")
    return "400 and 404 as expected"


@step("an admin can list shifts by user")
def _(api, ctx):
    need(ctx, "admin_access", "worker_id", "shift_id")
    status, body = api.call("GET", "/api/shift?userId=%s" % ctx["worker_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if not any(row.get("id") == ctx["shift_id"] for row in items(body)):
        raise AssertionError("shift missing from the per-user list")
    return "%s row(s)" % len(items(body))


@step("an admin can total the minutes for a user")
def _(api, ctx):
    need(ctx, "admin_access", "worker_id")
    status, body = api.call("GET", "/api/shift/user/%s/total" % ctx["worker_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if not isinstance(body, int) or body < 540:
        raise AssertionError("expected at least 540, got %r" % (body,))
    return "%s minutes" % body


@step("an admin can list shifts by service")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "shift_id")
    status, body = api.call("GET", "/api/shift?serviceId=%s" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if not any(row.get("id") == ctx["shift_id"] for row in items(body)):
        raise AssertionError("shift missing from the per-service list")
    return "%s row(s)" % len(items(body))


@step("self update rejects a wrong current password")
def _(api, ctx):
    need(ctx, "worker_access")
    status, body = api.call("POST", "/api/user/self/update",
                            {"newPassword": "irrelevant", "currentPassword": "wrong"},
                            token=ctx["worker_access"])
    return expect_error(status, body, 400, "WRONG_PASSWORD")


@step("self update rejects a missing current password (bug 7)")
def _(api, ctx):
    need(ctx, "worker_access")
    status, body = api.call("POST", "/api/user/self/update",
                            {"newPassword": "irrelevant"}, token=ctx["worker_access"])
    return expect_error(status, body, 400, "WRONG_PASSWORD")


@step("self update rejects a name that is taken (bug 9)")
def _(api, ctx):
    need(ctx, "worker_access")
    status, body = api.call("POST", "/api/user/self/update",
                            {"name": ctx["admin_user"], "currentPassword": ctx["worker_password"]},
                            token=ctx["worker_access"])
    return expect_error(status, body, 409, "USER_NAME_TAKEN")


@step("self update changes my password")
def _(api, ctx):
    need(ctx, "worker_access")
    new_password = ctx["worker_password"] + "_v2"
    status, body = api.call("POST", "/api/user/self/update",
                            {"newPassword": new_password, "currentPassword": ctx["worker_password"]},
                            token=ctx["worker_access"])
    expect(status, 200, body)

    ctx["worker_password"] = new_password
    ctx["worker_access"], ctx["worker_refresh"] = login(api, ctx["worker_user"], new_password)
    return "changed and logged in again"


@step("two devices can be logged in at once (option B)")
def _(api, ctx):
    need(ctx, "worker_id")
    phone_access, phone_refresh = login(api, ctx["worker_user"], ctx["worker_password"])
    desk_access, desk_refresh = login(api, ctx["worker_user"], ctx["worker_password"])

    status, body = api.call("POST", "/api/auth/refresh", {"refreshToken": phone_refresh})
    expect(status, 200, body)
    phone_refresh = body["refresh"]

    status, body = api.call("POST", "/api/auth/refresh", {"refreshToken": desk_refresh})
    expect(status, 200, body)
    desk_refresh = body["refresh"]

    ctx["phone_refresh"] = phone_refresh
    ctx["desk_refresh"] = desk_refresh
    return "both sessions refreshed independently"


@step("logging out one device leaves the other alone")
def _(api, ctx):
    need(ctx, "phone_refresh", "desk_refresh")
    status, body = api.call("POST", "/api/auth/logout", {"refreshToken": ctx["phone_refresh"]})
    expect(status, 204, body)

    status, body = api.call("POST", "/api/auth/refresh", {"refreshToken": ctx["phone_refresh"]})
    expect(status, 401, body)

    status, body = api.call("POST", "/api/auth/refresh", {"refreshToken": ctx["desk_refresh"]})
    expect(status, 200, body)
    ctx["desk_refresh"] = body["refresh"]
    return "phone logged out, desk still refreshing"


@step("logout/all ends every session")
def _(api, ctx):
    need(ctx, "worker_id")
    _, first = login(api, ctx["worker_user"], ctx["worker_password"])
    _, second = login(api, ctx["worker_user"], ctx["worker_password"])

    status, body = api.call("POST", "/api/auth/logout/all", {"refreshToken": first})
    expect(status, 204, body)

    status, body = api.call("POST", "/api/auth/refresh", {"refreshToken": first})
    expect(status, 401, body)

    status, body = api.call("POST", "/api/auth/refresh", {"refreshToken": second})
    expect(status, 401, body)
    return "both sessions ended"


@step("replaying a rotated token kills every session (bug 13)")
def _(api, ctx):
    need(ctx, "worker_id")
    _, original = login(api, ctx["worker_user"], ctx["worker_password"])
    _, other_device = login(api, ctx["worker_user"], ctx["worker_password"])

    status, body = api.call("POST", "/api/auth/refresh", {"refreshToken": original})
    expect(status, 200, body)
    rotated = body["refresh"]

    status, body = api.call("POST", "/api/auth/refresh", {"refreshToken": original})
    expect(status, 401, body)

    status, body = api.call("POST", "/api/auth/refresh", {"refreshToken": rotated})
    expect(status, 401, body)

    status, body = api.call("POST", "/api/auth/refresh", {"refreshToken": other_device})
    expect(status, 401, body)
    return "reuse revoked the rotated chain and the other device"


@step("disable the worker")
def _(api, ctx):
    need(ctx, "admin_access", "worker_id")
    status, body = api.call("PATCH", "/api/user/disable/%s" % ctx["worker_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    return "disabled"


@step("a disabled user cannot log in")
def _(api, ctx):
    need(ctx, "worker_id")
    status, body = api.call("POST", "/api/auth/login/remember",
                            {"alias": ctx["worker_user"], "password": ctx["worker_password"]})
    return expect_error(status, body, 401, "BAD_CREDENTIALS")


@step("re-enable the worker")
def _(api, ctx):
    need(ctx, "admin_access", "worker_id")
    status, body = api.call("PATCH", "/api/user/enable/%s" % ctx["worker_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("active") is not True:
        raise AssertionError("expected an active user, got %r" % (body,))
    ctx["worker_access"], ctx["worker_refresh"] = login(api, ctx["worker_user"], ctx["worker_password"])
    return "active again and can log in"


@step("a shift always closes, whatever the service or its completion requests")
def _(api, ctx):
    need(ctx, "admin_access", "worker_access", "service_id")
    service = ctx["service_id"]

    def open_shift():
        status, body = api.call("POST", "/api/shift/self/open",
                                {"serviceId": service, "date": ctx["today"], "time": "10:00:00"},
                                token=ctx["worker_access"])
        expect(status, 200, body)
        return body["id"]

    def close_shift(shift_id):
        status, body = api.call("POST", "/api/shift/self/close/%s" % shift_id,
                                {"date": ctx["today"], "time": "11:00:00", "requestServiceDone": True},
                                token=ctx["worker_access"])
        expect(status, 200, body)
        status, body = api.call("GET", "/api/shift/%s" % shift_id, token=ctx["admin_access"])
        expect(status, 200, body)
        if body.get("closed") is not True:
            raise AssertionError("the shift is still open: %r" % (body,))

    def requests(total, pending):
        status, body = api.call("GET", "/api/service/completion?serviceId=%s&size=50" % service,
                                token=ctx["admin_access"])
        expect(status, 200, body)
        waiting = [row for row in items(body) if row["status"] == "UNDER_ANALYSIS"]
        if len(items(body)) != total or len(waiting) != pending:
            raise AssertionError("expected %s request(s), %s pending, got %r" % (total, pending, body))
        return waiting[0]["id"] if waiting else None

    def review(request_id, decision):
        status, body = api.call("POST", "/api/service/completion/%s/%s" % (request_id, decision),
                                token=ctx["admin_access"])
        expect(status, 200, body)

    close_shift(open_shift())
    request_id = requests(1, 1)

    close_shift(open_shift())
    requests(1, 1)

    working = open_shift()
    review(request_id, "accept")
    close_shift(working)
    requests(1, 0)

    status, body = api.call("POST", "/api/service/reopen/%s" % service, token=ctx["admin_access"])
    expect(status, 200, body)
    close_shift(open_shift())
    review(requests(2, 1), "deny")

    close_shift(open_shift())
    review(requests(3, 1), "deny")
    return "pending, closed, reopened and denied all close"


@step("unassign the worker")
def _(api, ctx):
    need(ctx, "admin_access", "worker_access", "service_id", "worker_id")
    status, body = api.call("POST", "/api/service/unassign/%s" % ctx["service_id"],
                            {"userIds": [ctx["worker_id"]]}, token=ctx["admin_access"])
    expect(status, 200, body)
    status, body = api.call("GET", "/api/service/self/%s" % ctx["service_id"], token=ctx["worker_access"])
    return "unassigned; the worker now gets " + expect_error(status, body, 404, "SERVICE_NOT_FOUND")


@step("close the service")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("POST", "/api/service/close/%s" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    return "closed"


@step("reject closing the service twice")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("POST", "/api/service/close/%s" % ctx["service_id"], token=ctx["admin_access"])
    return expect_error(status, body, 409, "SERVICE_CLOSED")


@step("tasks of a closed service can still be edited")
def _(api, ctx):
    need(ctx, "admin_access", "task_id")
    status, body = api.call("POST", "/api/task/update/%s" % ctx["task_id"],
                            {"description": "edited after closing"}, token=ctx["admin_access"])
    expect(status, 200, body)
    return "edited"


@step("reopen the service")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("POST", "/api/service/reopen/%s" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("closed") is not False:
        raise AssertionError("expected an open service, got %r" % (body,))
    status, body = api.call("POST", "/api/service/reopen/%s" % ctx["service_id"], token=ctx["admin_access"])
    return "open again; twice: " + expect_error(status, body, 409, "SERVICE_NOT_CLOSED")


@step("delete the service")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("DELETE", "/api/service/%s" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 204, body)
    status, body = api.call("GET", "/api/service/%s" % ctx["service_id"], token=ctx["admin_access"])
    expect_error(status, body, 404, "SERVICE_NOT_FOUND")
    status, body = api.call("GET", "/api/shift/%s" % ctx["shift_id"], token=ctx["admin_access"])
    return "service and its shifts gone: " + expect_error(status, body, 404, "SHIFT_NOT_FOUND")


# --------------------------------------------------------------------------
# runner
# --------------------------------------------------------------------------


def new_context(user, password):
    suffix = str(int(time.time()))
    return {
        "admin_user": user,
        "admin_password": password,
        "worker_user": "test_worker_" + suffix,
        "worker_password": "worker_pw_" + suffix,
        "service_title": "test_service_" + suffix,
        "service_os": int(suffix[-6:]),
        "shift_description": "opened by the test suite",
        "today": date.today().isoformat(),
    }


def run(base, user, password, report):
    """Run every step, handing (index, name, outcome, detail) to `report`."""
    api = Api(base)
    ctx = new_context(user, password)
    tally = {PASS: 0, FAIL: 0, SKIP: 0}

    for index, (name, function) in enumerate(STEPS):
        try:
            detail = function(api, ctx) or ""
            outcome = PASS
        except Skip as reason:
            outcome, detail = SKIP, str(reason)
        except AssertionError as error:
            outcome, detail = FAIL, str(error)
        except Exception as error:                  # report it, never crash the run
            outcome, detail = FAIL, "%s: %s" % (type(error).__name__, error)

        tally[outcome] += 1
        report(index, name, outcome, detail)

    return tally


# --------------------------------------------------------------------------
# terminal front end
# --------------------------------------------------------------------------


def main_cli(args):
    width = max(len(name) for name, _ in STEPS)

    def report(index, name, outcome, detail):
        print("%-4s %-*s  %s" % (outcome, width, name, detail))

    print("hgest API tests against %s as %s\n" % (args.base, args.user))
    tally = run(args.base, args.user, args.password, report)
    print("\n%s passed, %s failed, %s skipped" % (tally[PASS], tally[FAIL], tally[SKIP]))
    return 1 if tally[FAIL] else 0


# --------------------------------------------------------------------------
# window
# --------------------------------------------------------------------------


def main_gui(args):
    import tkinter as tk
    from tkinter import ttk

    root = tk.Tk()
    root.title("hgest API tests")
    root.geometry("980x620")

    form = ttk.Frame(root, padding=10)
    form.pack(fill="x")

    base_var = tk.StringVar(value=args.base)
    user_var = tk.StringVar(value=args.user)
    password_var = tk.StringVar(value=args.password)

    for column, (label, var, width, hide) in enumerate([
        ("Base URL", base_var, 30, False),
        ("User", user_var, 16, False),
        ("Password", password_var, 16, True),
    ]):
        ttk.Label(form, text=label).grid(row=0, column=column * 2, sticky="w",
                                         padx=(0 if column == 0 else 12, 4))
        entry = ttk.Entry(form, textvariable=var, width=width, show="*" if hide else "")
        entry.grid(row=0, column=column * 2 + 1, sticky="w")

    run_button = ttk.Button(form, text="Run tests")
    run_button.grid(row=0, column=6, padx=(16, 0))

    summary = ttk.Label(root, text="idle", padding=(10, 0))
    summary.pack(fill="x")

    body = ttk.Frame(root, padding=10)
    body.pack(fill="both", expand=True)

    table = ttk.Treeview(body, columns=("outcome", "name", "detail"), show="headings", height=18)
    table.heading("outcome", text="")
    table.heading("name", text="Step")
    table.heading("detail", text="Detail")
    table.column("outcome", width=60, anchor="center", stretch=False)
    table.column("name", width=360, stretch=False)
    table.column("detail", width=480)
    table.pack(side="left", fill="both", expand=True)

    scroll = ttk.Scrollbar(body, orient="vertical", command=table.yview)
    scroll.pack(side="right", fill="y")
    table.configure(yscrollcommand=scroll.set)

    table.tag_configure(PASS, foreground="#1a7f37")
    table.tag_configure(FAIL, foreground="#b42318")
    table.tag_configure(SKIP, foreground="#8a6d00")

    detail_box = tk.Text(root, height=6, wrap="word")
    detail_box.pack(fill="x", padx=10, pady=(0, 10))

    def show_detail(_event=None):
        selected = table.selection()
        detail_box.delete("1.0", "end")
        if selected:
            values = table.item(selected[0], "values")
            detail_box.insert("1.0", "%s - %s\n\n%s" % (values[0], values[1], values[2]))

    table.bind("<<TreeviewSelect>>", show_detail)

    updates = queue.Queue()

    def start():
        run_button.state(["disabled"])
        table.delete(*table.get_children())
        detail_box.delete("1.0", "end")
        summary.configure(text="running %s steps against %s ..." % (len(STEPS), base_var.get()))

        def worker():
            tally = run(base_var.get(), user_var.get(), password_var.get(),
                        lambda *row: updates.put(("row",) + row))
            updates.put(("done", tally))

        threading.Thread(target=worker, daemon=True).start()

    def drain():
        while True:
            try:
                message = updates.get_nowait()
            except queue.Empty:
                break

            if message[0] == "row":
                _, _index, name, outcome, detail = message
                table.insert("", "end", values=(outcome, name, detail), tags=(outcome,))
                table.yview_moveto(1.0)
            else:
                tally = message[1]
                summary.configure(text="%s passed, %s failed, %s skipped"
                                       % (tally[PASS], tally[FAIL], tally[SKIP]))
                run_button.state(["!disabled"])

        root.after(80, drain)

    run_button.configure(command=start)
    root.after(80, drain)
    root.mainloop()
    return 0


def parse_args(argv):
    parser = argparse.ArgumentParser(description="End-to-end tests for the hgest API.")
    parser.add_argument("--base", default=DEFAULT_BASE, help="API base URL (default %s)" % DEFAULT_BASE)
    parser.add_argument("--user", default=DEFAULT_USER, help="an account with SUPERVISOR or above")
    parser.add_argument("--password", default=DEFAULT_PASSWORD, help="that account's password")
    parser.add_argument("--cli", action="store_true", help="run in the terminal instead of a window")
    parser.add_argument("--list", action="store_true", help="list the steps and exit")
    return parser.parse_args(argv)


if __name__ == "__main__":
    options = parse_args(sys.argv[1:])
    if options.list:
        for number, (step_name, _) in enumerate(STEPS, start=1):
            print("%2d. %s" % (number, step_name))
        sys.exit(0)
    sys.exit(main_cli(options) if options.cli else main_gui(options))
