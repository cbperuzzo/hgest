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
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timedelta, timezone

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
    expect_error(status, body, 409, "USER_NAME_TAKEN")
    status, body = api.call("PATCH", "/api/user/update/%s" % ctx["worker_id"],
                            {"name": ctx["admin_user"].swapcase()}, token=ctx["admin_access"])
    expect_error(status, body, 409, "USER_NAME_TAKEN")
    status, body = api.call("POST", "/api/user/create",
                            {"name": ctx["worker_user"].swapcase(), "password": ctx["worker_password"], "role": "WORKER"},
                            token=ctx["admin_access"])
    return expect_error(status, body, 409, "USER_NAME_TAKEN")


@step("log in as the worker")
def _(api, ctx):
    need(ctx, "worker_id")
    ctx["worker_access"], ctx["worker_refresh"] = login(api, ctx["worker_user"], ctx["worker_password"])
    return "worker session established"


@step("log in with the user name, in any case")
def _(api, ctx):
    need(ctx, "worker_access")
    for name in (ctx["worker_user"].upper(), ctx["worker_user"].lower(), ctx["worker_user"].swapcase()):
        login(api, name, ctx["worker_password"])
    status, body = api.call("POST", "/api/auth/login/remember",
                            {"alias": ctx["worker_user"].upper(), "password": "definitely-not-the-password"})
    expect(status, 401, body)
    return "logged in as %s" % ctx["worker_user"].upper()


@step("change only the case of a user name")
def _(api, ctx):
    need(ctx, "admin_access", "worker_id")
    for name in (ctx["worker_user"].upper(), ctx["worker_user"]):
        status, body = api.call("PATCH", "/api/user/update/%s" % ctx["worker_id"], {"name": name},
                                token=ctx["admin_access"])
        expect(status, 200, body)
        if body.get("userName") != name:
            raise AssertionError("expected %r, got %r" % (name, body))
    return "renamed and back"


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


def cpf(seed):
    digits = [int(d) for d in str(seed)[-9:].zfill(9)]
    for size in (10, 11):
        rest = sum(d * w for d, w in zip(digits, range(size, 1, -1))) % 11
        digits.append(0 if rest < 2 else 11 - rest)
    return "".join(map(str, digits))


@step("register a client with an address")
def _(api, ctx):
    need(ctx, "admin_access")
    ctx["client_document"] = cpf(int(time.time()))
    d = ctx["client_document"]
    status, body = api.call("POST", "/api/client/create",
                            {"client": {"name": "  " + ctx["client_name"] + " ", "phone": "48 99999-0000",
                                        "email": "cliente@teste.com",
                                        "document": "%s.%s.%s-%s" % (d[:3], d[3:6], d[6:9], d[9:])},
                             "address": TEST_ADDRESS}, token=ctx["admin_access"])
    expect(status, 200, body)
    wanted = {"name": ctx["client_name"], "phone": "48 99999-0000", "email": "cliente@teste.com", "document": d}
    for key, value in wanted.items():
        if body.get(key) != value:
            raise AssertionError("%s not saved: %r" % (key, body.get(key)))
    address = body["addresses"][0]
    if {k: address.get(k) for k in TEST_ADDRESS} != TEST_ADDRESS or not address.get("id"):
        raise AssertionError("address not saved: %r" % (address,))
    ctx["client_id"], ctx["address_id"] = body["id"], address["id"]
    return "id %s" % body["id"]


@step("client data is validated")
def _(api, ctx):
    need(ctx, "admin_access", "client_id")

    def create(client, address=None):
        return api.call("POST", "/api/client/create", {"client": client, "address": address}, token=ctx["admin_access"])

    for document in ("123.456.789-00", "111.111.111-11", "11.222.333/0001-80", "12.ABC.345/01DE-34", "123"):
        status, body = create({"name": "x", "document": document})
        expect_error(status, body, 400, "INVALID_DOCUMENT")
    status, body = create({"name": "x", "document": ctx["client_document"]})
    expect_error(status, body, 409, "DOCUMENT_TAKEN")
    for client in ({"name": " "}, {"name": "x", "email": "nope"}, None):
        status, body = create(client)
        expect_error(status, body, 400, "VALIDATION_FAILED")
    status, body = create({"name": "rolled_back_" + ctx["client_name"]}, {"street": " "})
    expect_error(status, body, 400, "ADDRESS_EMPTY")
    status, body = api.call("GET", "/api/client?q=rolled_back_" + ctx["client_name"], token=ctx["admin_access"])
    expect(status, 200, body)
    if items(body):
        raise AssertionError("a client was kept after its address was refused")
    return "bad documents, duplicates and blanks refused"


@step("numeric and alphanumeric CNPJ are accepted")
def _(api, ctx):
    need(ctx, "admin_access")
    done = []
    for document in ("11.222.333/0001-81", "12.ABC.345/01DE-35"):
        status, body = api.call("POST", "/api/client/create", {"client": {"name": "cnpj", "document": document}},
                                token=ctx["admin_access"])
        if status == 409:
            continue
        expect(status, 200, body)
        done.append(body["document"])
        status, body = api.call("DELETE", "/api/client/%s" % body["id"], token=ctx["admin_access"])
        expect(status, 204, body)
    return ", ".join(done)


@step("search clients by name and document")
def _(api, ctx):
    need(ctx, "admin_access", "client_id")
    d = ctx["client_document"]
    for q in (ctx["client_name"].upper(), d, "%s.%s" % (d[:3], d[3:6])):
        status, body = api.call("GET", "/api/client?size=100&q=" + urllib.parse.quote(q), token=ctx["admin_access"])
        expect(status, 200, body)
        if not has_id(body, ctx["client_id"]):
            raise AssertionError("search %r did not find the client" % q)
    return "found"


@step("edit a client and its addresses")
def _(api, ctx):
    need(ctx, "admin_access", "client_id")
    base = "/api/client/%s" % ctx["client_id"]
    status, body = api.call("POST", "/api/client/update/%s" % ctx["client_id"],
                            {"name": ctx["client_name"], "document": ctx["client_document"]}, token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("phone") is not None or body.get("document") != ctx["client_document"]:
        raise AssertionError("client not replaced: %r" % (body,))
    status, body = api.call("POST", base + "/address/create", {"street": "Rua B"}, token=ctx["admin_access"])
    expect(status, 200, body)
    ctx["second_address_id"] = body["id"]
    status, body = api.call("POST", base + "/address/create", {"street": "Rua C"}, token=ctx["admin_access"])
    expect(status, 200, body)
    spare = body["id"]
    status, body = api.call("POST", base + "/address/update/%s" % spare, {"street": "Rua D"}, token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("street") != "Rua D":
        raise AssertionError("address not updated: %r" % (body,))
    status, body = api.call("DELETE", base + "/address/%s" % spare, token=ctx["admin_access"])
    expect(status, 204, body)
    status, body = api.call("GET", base, token=ctx["admin_access"])
    expect(status, 200, body)
    if [a["id"] for a in body["addresses"]] != [ctx["address_id"], ctx["second_address_id"]]:
        raise AssertionError("unexpected addresses: %r" % (body["addresses"],))
    return "2 addresses"


@step("a worker cannot reach the clients")
def _(api, ctx):
    need(ctx, "worker_access", "client_id")
    for path in ("/api/client", "/api/client/%s" % ctx["client_id"]):
        status, body = api.call("GET", path, token=ctx["worker_access"])
        denied(status, body)
    status, body = api.call("POST", "/api/client/create", {"client": {"name": "x"}}, token=ctx["worker_access"])
    denied(status, body)
    return "refused"


@step("create a bundle")
def _(api, ctx):
    need(ctx, "admin_access", "client_id", "address_id")
    status, body = api.call("POST", "/api/service-bundle/create",
                            {"serialNumber": ctx["bundle_serial"],
                             "client": {"id": ctx["client_id"], "addressId": ctx["address_id"]}},
                            token=ctx["admin_access"])
    expect(status, 200, body)
    for key, value in (("serialNumber", ctx["bundle_serial"]), ("address", TEST_ADDRESS),
                       ("clientName", ctx["client_name"]), ("clientId", ctx["client_id"]),
                       ("addressId", ctx["address_id"]), ("closed", False), ("nextServiceSerial", 1)):
        if body.get(key) != value:
            raise AssertionError("%s not saved: %r" % (key, body.get(key)))
    ctx["bundle_id"] = body["id"]
    return "bundle %s, id %s" % (ctx["bundle_serial"], body["id"])


@step("bundle data is validated")
def _(api, ctx):
    need(ctx, "admin_access", "worker_access", "bundle_id", "client_id", "address_id")

    def create(serial, client):
        return api.call("POST", "/api/service-bundle/create", {"serialNumber": serial, "client": client},
                        token=ctx["admin_access"])

    known = {"id": ctx["client_id"]}
    for serial in (None, 0, -1, 100000):
        expect_error(*create(serial, known), 400, "INVALID_BUNDLE_SERIAL")
    expect_error(*create(ctx["bundle_serial"], known), 409, "BUNDLE_SERIAL_TAKEN")
    other = ctx["bundle_serial"] + 1
    for client, code, wanted in (
            (None, "VALIDATION_FAILED", 400),
            ({"id": 99999999}, "CLIENT_NOT_FOUND", 404),
            ({"id": ctx["client_id"], "addressId": 99999999}, "ADDRESS_NOT_FOUND", 404),
            ({"addressId": ctx["address_id"]}, "VALIDATION_FAILED", 400),
            ({"id": ctx["client_id"], "create": {"name": "x"}}, "VALIDATION_FAILED", 400),
            ({"create": {"name": ""}}, "VALIDATION_FAILED", 400)):
        expect_error(*create(other, client), wanted, code)
    status, body = api.call("GET", "/api/service-bundle/99999999", token=ctx["admin_access"])
    expect_error(status, body, 404, "BUNDLE_NOT_FOUND")
    for method, path in (("GET", ""), ("GET", "/%s" % ctx["bundle_id"]), ("POST", "/close/%s" % ctx["bundle_id"])):
        denied(*api.call(method, "/api/service-bundle" + path, token=ctx["worker_access"]))
    return "serial, client and role checked"


@step("register a client and an address while creating a bundle")
def _(api, ctx):
    need(ctx, "admin_access", "client_id")
    name = "fly_" + ctx["client_name"]
    status, first = api.call("POST", "/api/service-bundle/create",
                             {"serialNumber": ctx["bundle_serial"] + 1,
                              "client": {"create": {"name": name}, "createAddress": TEST_ADDRESS}},
                             token=ctx["admin_access"])
    expect(status, 200, first)
    if first.get("clientName") != name or first.get("address") != TEST_ADDRESS:
        raise AssertionError("client not registered: %r" % (first,))
    path = "/api/client/%s" % first["clientId"]
    status, body = api.call("DELETE", "%s/address/%s" % (path, first["addressId"]), token=ctx["admin_access"])
    expect_error(status, body, 409, "ADDRESS_IN_USE")
    status, body = api.call("DELETE", path, token=ctx["admin_access"])
    expect_error(status, body, 409, "CLIENT_IN_USE")
    status, body = api.call("DELETE", "/api/service-bundle/%s" % first["id"], token=ctx["admin_access"])
    expect(status, 204, body)
    status, body = api.call("DELETE", path, token=ctx["admin_access"])
    expect(status, 204, body)
    return "registered on the fly; in-use client and address are protected"


@step("update a bundle")
def _(api, ctx):
    need(ctx, "admin_access", "bundle_id", "client_id", "second_address_id", "address_id")

    def update(fields):
        status, body = api.call("POST", "/api/service-bundle/update/%s" % ctx["bundle_id"], fields, token=ctx["admin_access"])
        expect(status, 200, body)
        return body

    body = update({"serialNumber": ctx["bundle_serial"] + 2})
    if body["serialNumber"] != ctx["bundle_serial"] + 2 or body["address"] != TEST_ADDRESS:
        raise AssertionError("only the serial number should change: %r" % (body,))
    body = update({"serialNumber": ctx["bundle_serial"], "client": {"id": ctx["client_id"]}})
    if body["address"] is not None:
        raise AssertionError("address should be cleared: %r" % (body,))
    body = update({"client": {"id": ctx["client_id"], "addressId": ctx["second_address_id"]}})
    if body["addressId"] != ctx["second_address_id"] or body["address"].get("street") != "Rua B":
        raise AssertionError("address not replaced: %r" % (body,))
    update({"client": {"id": ctx["client_id"], "addressId": ctx["address_id"]}})
    return "serial number, client and address"


@step("search bundles")
def _(api, ctx):
    need(ctx, "admin_access", "bundle_id")
    for query, wanted in (("q=" + ctx["client_name"].upper(), True), ("q=%s" % ctx["bundle_serial"], True),
                          ("q=%05d" % ctx["bundle_serial"], True), ("serialNumber=%s" % ctx["bundle_serial"], True),
                          ("closed=false", True), ("closed=true", False), ("q=nobody-has-this", False)):
        status, body = api.call("GET", "/api/service-bundle?size=100&" + query, token=ctx["admin_access"])
        expect(status, 200, body)
        if has_id(body, ctx["bundle_id"]) != wanted:
            raise AssertionError("wrong answer for %r" % query)
    return "by client, serial number and status"


def new_service(api, ctx, description="test service", bundle_id=None, serial=None):
    return api.call("POST", "/api/service/open",
                    {"bundleId": bundle_id or ctx["bundle_id"], "serialNumber": serial, "description": description},
                    token=ctx["admin_access"])


@step("open a service")
def _(api, ctx):
    need(ctx, "admin_access", "bundle_id")
    status, body = new_service(api, ctx, "  first test service ")
    expect(status, 200, body)
    for key, value in (("serialNumber", 1), ("description", "first test service"), ("nextTaskSerial", 1),
                       ("bundleId", ctx["bundle_id"]), ("bundleSerial", ctx["bundle_serial"]), ("bundleClosed", False),
                       ("clientId", ctx["client_id"]), ("clientName", ctx["client_name"]), ("address", TEST_ADDRESS)):
        if body.get(key) != value:
            raise AssertionError("%s: expected %r, got %r" % (key, value, body.get(key)))
    if "os" in body:
        raise AssertionError("removed fields are still answered: %r" % (body,))
    ctx["service_id"] = body["id"]
    expect_error(*new_service(api, ctx, "  "), 400, "SERVICE_DESCRIPTION_EMPTY")
    expect_error(*new_service(api, ctx, None), 400, "SERVICE_DESCRIPTION_EMPTY")
    expect_error(*new_service(api, ctx, "x" * 256), 400, "VALIDATION_FAILED")
    expect_error(*new_service(api, ctx, bundle_id=99999999), 404, "BUNDLE_NOT_FOUND")
    status, body = api.call("POST", "/api/service/open", {"description": "x"}, token=ctx["admin_access"])
    expect_error(status, body, 400, "VALIDATION_FAILED")
    return "service 1 of bundle %s, id %s" % (ctx["bundle_serial"], ctx["service_id"])


def temporary_bundle(api, ctx, offset):
    status, body = api.call("POST", "/api/service-bundle/create",
                            {"serialNumber": ctx["bundle_serial"] + offset, "client": {"id": ctx["client_id"]}},
                            token=ctx["admin_access"])
    expect(status, 200, body)
    return body["id"]


def delete_all(api, ctx, bundle_id, services):
    for service in services:
        api.call("DELETE", "/api/service/%s" % service, token=ctx["admin_access"])
    status, body = api.call("DELETE", "/api/service-bundle/%s" % bundle_id, token=ctx["admin_access"])
    expect(status, 204, body)


def at_once(count, call):
    with ThreadPoolExecutor(max_workers=count) as pool:
        answers = list(pool.map(call, range(count)))
    for status, body in answers:
        expect(status, 200, body)
    return [body for _, body in answers]


@step("serial numbers: in sequence, never repeated or reused")
def _(api, ctx):
    need(ctx, "admin_access", "client_id", "admin_id")
    bundle = temporary_bundle(api, ctx, 3)
    services = []

    def preview(path, key):
        status, body = api.call("GET", path, token=ctx["admin_access"])
        expect(status, 200, body)
        return body[key]

    try:
        created = at_once(20, lambda n: new_service(api, ctx, "at once %s" % n, bundle))
        services += [body["id"] for body in created]
        if sorted(body["serialNumber"] for body in created) != list(range(1, 21)):
            raise AssertionError("wrong service serials: %r" % sorted(body["serialNumber"] for body in created))

        last = next(body["id"] for body in created if body["serialNumber"] == 20)
        status, body = api.call("DELETE", "/api/service/%s" % last, token=ctx["admin_access"])
        expect(status, 204, body)
        announced = preview("/api/service-bundle/%s" % bundle, "nextServiceSerial")
        status, body = new_service(api, ctx, "after deleting", bundle)
        expect(status, 200, body)
        services.append(body["id"])
        if (announced, body["serialNumber"]) != (21, 21):
            raise AssertionError("announced %s, created %s, expected 21" % (announced, body["serialNumber"]))

        tasks = at_once(20, lambda n: new_task(api, ctx, "at once %s" % n, serviceId=services[0]))
        if sorted(body["serialNumber"] for body in tasks) != list(range(1, 21)):
            raise AssertionError("wrong task serials: %r" % sorted(body["serialNumber"] for body in tasks))
        status, body = new_task(api, ctx, "refused", serviceId=services[0], userIds=[999999999])
        expect_error(status, body, 404, "USER_NOT_FOUND")
        announced = preview("/api/service/%s" % services[0], "nextTaskSerial")
        status, body = new_task(api, ctx, "next", serviceId=services[0])
        expect(status, 200, body)
        if (announced, body["serialNumber"]) != (21, 21):
            raise AssertionError("announced %s, created %s, expected 21" % (announced, body["serialNumber"]))
        status, body = new_task(api, ctx, "other service", serviceId=services[1])
        expect(status, 200, body)
        if body["serialNumber"] != 1:
            raise AssertionError("each service should count its own tasks: %r" % (body,))
    finally:
        delete_all(api, ctx, bundle, services)
    return "20 at once for services and tasks, previews match"


@step("a service number can be typed")
def _(api, ctx):
    need(ctx, "admin_access", "client_id")
    bundle, other = temporary_bundle(api, ctx, 5), temporary_bundle(api, ctx, 6)
    services, others = [], []

    def create(serial, bundle_id=bundle, created=services):
        status, body = new_service(api, ctx, "typed", bundle_id, serial)
        expect(status, 200, body)
        created.append(body["id"])
        return body

    def update(service, **fields):
        return api.call("POST", "/api/service/update/%s" % service, dict({"description": "typed"}, **fields),
                        token=ctx["admin_access"])

    def upcoming(wanted):
        status, body = api.call("GET", "/api/service-bundle/%s" % bundle, token=ctx["admin_access"])
        expect(status, 200, body)
        if body["nextServiceSerial"] != wanted:
            raise AssertionError("expected %s as the next number, got %s" % (wanted, body["nextServiceSerial"]))

    try:
        if create(7)["serialNumber"] != 7:
            raise AssertionError("the typed number was not kept")
        upcoming(8)
        create(3)
        upcoming(8)
        for serial in (0, -1, 1000):
            expect_error(*new_service(api, ctx, "x", bundle, serial), 400, "INVALID_SERVICE_SERIAL")
        expect_error(*new_service(api, ctx, "x", bundle, 7), 409, "SERVICE_SERIAL_TAKEN")
        create(7, other, others)

        for serial, wanted in ((7, services[:1]), (4, [])):
            status, body = api.call("GET", "/api/service?all=true&bundleId=%s&serialNumber=%s" % (bundle, serial),
                                    token=ctx["admin_access"])
            expect(status, 200, body)
            if [row["id"] for row in items(body)] != wanted:
                raise AssertionError("wrong answer for number %s: %r" % (serial, body))

        expect_error(*update(services[1], serialNumber=7), 409, "SERVICE_SERIAL_TAKEN")
        expect_error(*update(services[1], serialNumber=1000), 400, "INVALID_SERVICE_SERIAL")
        expect(update(services[1], serialNumber=3)[0], 200)
        status, body = update(services[1])
        if status != 200 or body["serialNumber"] != 3:
            raise AssertionError("the number should be kept: %r" % (body,))
        status, body = update(services[1], serialNumber=900)
        expect(status, 200, body)
        upcoming(901)
        expect(update(services[1], serialNumber=9)[0], 200)
        upcoming(10)

        with ThreadPoolExecutor(max_workers=10) as pool:
            answers = list(pool.map(lambda n: new_service(api, ctx, "typed", bundle, 50), range(10)))
        services += [body["id"] for status, body in answers if status == 200]
        if sorted(status for status, _ in answers) != [200] + [409] * 9:
            raise AssertionError("the same number at once: %r" % [status for status, _ in answers])

        create(999)
        upcoming(None)
        expect_error(*new_service(api, ctx, "x", bundle), 409, "SERIAL_LIMIT_REACHED")
        create(1)
    finally:
        delete_all(api, ctx, bundle, services)
        delete_all(api, ctx, other, others)
    return "typed, edited, and refused when repeated"


@step("closing and reopening a bundle")
def _(api, ctx):
    need(ctx, "admin_access", "client_id")
    bundle = temporary_bundle(api, ctx, 4)
    services = []

    def post(path):
        return api.call("POST", path, token=ctx["admin_access"])

    try:
        for _ in range(2):
            status, body = new_service(api, ctx, bundle_id=bundle)
            expect(status, 200, body)
            services.append(body["id"])
        expect_error(*post("/api/service-bundle/reopen/%s" % bundle), 409, "BUNDLE_NOT_CLOSED")
        expect(*post("/api/service/close/%s" % services[0])[:1], 200)
        status, body = post("/api/service-bundle/close/%s" % bundle)
        expect_error(status, body, 409, "BUNDLE_HAS_OPEN_SERVICES")
        if not body["message"].endswith(": 002"):
            raise AssertionError("expected the open service in the message: %r" % (body,))
        expect(*post("/api/service/close/%s" % services[1])[:1], 200)
        status, body = post("/api/service-bundle/close/%s" % bundle)
        expect(status, 200, body)
        if not body["closed"] or not body["closeDate"]:
            raise AssertionError("not closed: %r" % (body,))
        expect_error(*post("/api/service-bundle/close/%s" % bundle), 409, "BUNDLE_CLOSED")
        expect_error(*new_service(api, ctx, bundle_id=bundle), 409, "BUNDLE_CLOSED")
        expect_error(*post("/api/service/reopen/%s" % services[0]), 409, "BUNDLE_CLOSED")
        status, body = api.call("DELETE", "/api/service-bundle/%s" % bundle, token=ctx["admin_access"])
        expect_error(status, body, 409, "BUNDLE_IN_USE")
        expect(*post("/api/service-bundle/reopen/%s" % bundle)[:1], 200)
        expect(*post("/api/service/reopen/%s" % services[0])[:1], 200)
    finally:
        delete_all(api, ctx, bundle, services)
    return "refused with open services; a closed bundle takes no service"


@step("read the service by id")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/service/%s" % ctx["service_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("closed") is not False:
        raise AssertionError("expected an open service, got closed=%r" % body.get("closed"))
    return "open, bundle %s" % body.get("bundleSerial")


@step("filter services by bundle")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    code = "%05d-001" % ctx["bundle_serial"]
    for query, wanted in (("bundleId=%s" % ctx["bundle_id"], True), ("bundleSerial=%s" % ctx["bundle_serial"], True),
                          ("bundleId=99999999", False), ("q=" + code, True), ("q=" + code[:-1] + "9", False),
                          ("q=FIRST%20TEST", True)):
        status, body = api.call("GET", "/api/service?all=true&size=100&" + query, token=ctx["admin_access"])
        expect(status, 200, body)
        if has_id(body, ctx["service_id"]) != wanted:
            raise AssertionError("wrong answer for %r" % query)
    return "by id, serial number, code and description"


@step("list services with filters")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/service?closed=false&size=1000", token=ctx["admin_access"])
    expect(status, 200, body)
    if not any(row.get("id") == ctx["service_id"] for row in items(body)):
        raise AssertionError("service not in the filtered list")
    return "%s row(s)" % len(items(body))


@step("combined search: client and closed together")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/service?closed=false&q=" + ctx["client_name"].upper(),
                            token=ctx["admin_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["service_id"]):
        raise AssertionError("open service missing for q + closed=false: %r" % (body,))
    status, body = api.call("GET", "/api/service?closed=true&q=" + ctx["client_name"], token=ctx["admin_access"])
    expect(status, 200, body)
    if has_id(body, ctx["service_id"]):
        raise AssertionError("open service listed under closed=true")
    return "q and closed apply together"


@step("combined search: a numeric q also matches the bundle")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/service?q=%s" % ctx["bundle_serial"], token=ctx["admin_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["service_id"]):
        raise AssertionError("service not found by its bundle through q")
    return "found by bundle"


@step("combined search: windows longer than a month, and all=true")
def _(api, ctx):
    need(ctx, "admin_access", "service_id")
    status, body = api.call("GET", "/api/service?startDate=2000-01-01&endDate=%s&q=%s"
                            % (ctx["today"], ctx["client_name"]), token=ctx["admin_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["service_id"]):
        raise AssertionError("service missing from a 2000..today window")
    status, body = api.call("GET", "/api/service?all=true&q=" + ctx["client_name"], token=ctx["admin_access"])
    expect(status, 200, body)
    if not has_id(body, ctx["service_id"]):
        raise AssertionError("service missing with all=true")
    status, body = api.call("GET", "/api/service?startDate=2000-01-01&endDate=2000-12-31&q=" + ctx["client_name"],
                            token=ctx["admin_access"])
    expect(status, 200, body)
    if has_id(body, ctx["service_id"]):
        raise AssertionError("service listed in a window before it was opened")
    return "long windows and all=true work"


@step("update a service")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "bundle_id")
    path = "/api/service/update/%s" % ctx["service_id"]
    status, body = api.call("POST", path, {"description": "edited service"}, token=ctx["admin_access"])
    expect(status, 200, body)
    if body["description"] != "edited service" or body["serialNumber"] != 1 or body["bundleId"] != ctx["bundle_id"]:
        raise AssertionError("only the description should change: %r" % (body,))
    status, body = api.call("POST", path, {"description": " "}, token=ctx["admin_access"])
    expect_error(status, body, 400, "SERVICE_DESCRIPTION_EMPTY")

    status, body = api.call("GET", "/api/service?all=true&size=50", token=ctx["admin_access"])
    expect(status, 200, body)
    ids = [row["id"] for row in items(body)]
    if ids != sorted(ids, reverse=True):
        raise AssertionError("services not listed newest first: %r" % ids)
    return "description updated"


def new_task(api, ctx, description, **fields):
    body = {"serviceId": ctx["service_id"], "description": description,
            "expectedStart": "2030-01-15T08:00", "expectedEnd": "2030-01-15T12:00",
            "userIds": [ctx["admin_id"]]}
    body.update(fields)
    return api.call("POST", "/api/task/create", body, token=ctx["admin_access"])


@step("create tasks and get them back")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "admin_id")
    created = []
    for description in ("first task", "second task"):
        status, body = new_task(api, ctx, description)
        expect(status, 200, body)
        if body.get("description") != description or [user["id"] for user in body.get("assignees", [])] != [ctx["admin_id"]] \
                or not body.get("expectedStart", "").startswith("2030-01-15T08:00") \
                or not body.get("expectedEnd", "").startswith("2030-01-15T12:00") \
                or (body.get("bundleSerial"), body.get("serviceSerial"), body.get("serviceDescription")) != \
                (ctx["bundle_serial"], 1, "edited service") \
                or body.get("serialNumber") != len(created) + 1:
            raise AssertionError("expected the created task, got %r" % (body,))
        created.append(body["id"])
    ctx["task_id"], ctx["spare_task_id"] = created
    return "ids %s, %s" % tuple(created)


@step("reject a blank description or an invalid period")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "task_id")
    status, body = new_task(api, ctx, "  ")
    expect_error(status, body, 400, "TASK_DESCRIPTION_EMPTY")
    for fields in ({"expectedStart": None}, {"expectedEnd": None}, {"expectedEnd": "2030-01-15T08:00"},
                   {"expectedEnd": "2030-01-14T12:00"}):
        status, body = new_task(api, ctx, "x", **fields)
        expect_error(status, body, 400, "INVALID_EXPECTED_PERIOD")
    status, body = api.call("POST", "/api/task/update/%s" % ctx["task_id"], {"expectedStart": "2030-02-01T08:00"},
                            token=ctx["admin_access"])
    return expect_error(status, body, 400, "INVALID_EXPECTED_PERIOD")


@step("a new task needs at least one user")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "admin_id")
    for user_ids in ([], None):
        status, body = new_task(api, ctx, "x", userIds=user_ids)
        expect_error(status, body, 400, "NO_USERS")
    return "refused with NO_USERS"


@step("reject an unknown user on a task")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "task_id")
    status, body = new_task(api, ctx, "x", userIds=[999999999])
    expect_error(status, body, 404, "USER_NOT_FOUND")
    status, body = api.call("POST", "/api/task/update/%s" % ctx["task_id"], {"userIds": [999999999]},
                            token=ctx["admin_access"])
    return expect_error(status, body, 404, "USER_NOT_FOUND")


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


@step("assigning a worker to a task also assigns them to its service")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "worker_id", "task_id")

    def on_service():
        status, body = api.call("GET", "/api/user?serviceId=%s" % ctx["service_id"], token=ctx["admin_access"])
        expect(status, 200, body)
        return has_id(body, ctx["worker_id"])

    if on_service():
        raise AssertionError("the worker was on the service before the task")
    status, created = new_task(api, ctx, "brings the worker in", userIds=[ctx["worker_id"]])
    expect(status, 200, created)
    if not on_service():
        raise AssertionError("creating the task did not assign the worker to the service")
    status, body = api.call("POST", "/api/service/unassign/%s" % ctx["service_id"],
                            {"userIds": [ctx["worker_id"]]}, token=ctx["admin_access"])
    expect(status, 200, body)
    if on_service():
        raise AssertionError("the worker is still on the service")
    status, body = api.call("DELETE", "/api/task/%s" % created["id"], token=ctx["admin_access"])
    expect(status, 204, body)
    status, body = api.call("POST", "/api/task/update/%s" % ctx["task_id"], {"userIds": [ctx["worker_id"]]},
                            token=ctx["admin_access"])
    expect(status, 200, body)
    if not on_service():
        raise AssertionError("editing the task did not assign the worker to the service")
    return "on the service by creating and by editing"


@step("an assigned worker reads the service")
def _(api, ctx):
    need(ctx, "worker_access", "service_id")
    status, body = api.call("GET", "/api/service/self/%s" % ctx["service_id"], token=ctx["worker_access"])
    expect(status, 200, body)
    if body.get("id") != ctx["service_id"]:
        raise AssertionError("expected the service, got %r" % (body,))
    return "got %s-%s" % (body.get("bundleSerial"), body.get("serialNumber"))


@step("a worker searches their open services by client and bundle")
def _(api, ctx):
    need(ctx, "worker_access", "service_id")
    status, service = api.call("GET", "/api/service/self/%s" % ctx["service_id"], token=ctx["worker_access"])
    expect(status, 200, service)
    client = service.get("clientName")
    if not client:
        raise AssertionError("the test service should have a client name by now")

    for q in (client.upper(), str(service["bundleSerial"])):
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

    return "found by client and bundle"


@step("assign the worker to a task and filter by them")
def _(api, ctx):
    need(ctx, "admin_access", "task_id", "worker_id", "admin_id", "service_id")

    def listed(query):
        status, body = api.call("GET", "/api/task?" + query, token=ctx["admin_access"])
        expect(status, 200, body)
        return has_id(body, ctx["task_id"])

    status, body = api.call("POST", "/api/task/update/%s" % ctx["task_id"], {"userIds": [ctx["worker_id"]]},
                            token=ctx["admin_access"])
    expect(status, 200, body)
    if [user.get("id") for user in body.get("assignees", [])] != [ctx["worker_id"]]:
        raise AssertionError("worker not assigned: %r" % (body,))
    if body.get("description") != "first task, edited" or not body["expectedStart"].startswith("2030-01-15T08:00"):
        raise AssertionError("fields that were not sent changed: %r" % (body,))
    if not listed("userId=%s" % ctx["worker_id"]) or not listed("serviceId=%s&userId=%s" % (ctx["service_id"], ctx["worker_id"])):
        raise AssertionError("the filter by user did not find the task")
    if listed("serviceId=%s&userId=%s" % (ctx["service_id"], ctx["admin_id"])):
        raise AssertionError("the task was listed for someone not assigned to it")
    return "assigned and filtered"


@step("a worker's agenda: own pending tasks, nearest start first, with a day of grace")
def _(api, ctx):
    need(ctx, "admin_access", "worker_access", "worker_id", "service_id")
    now = datetime.now(timezone(timedelta(hours=-3))).replace(tzinfo=None, second=0, microsecond=0)
    created = {}
    try:
        for hours in (-720, 216, -30, 1, -20, 48):
            start = now + timedelta(hours=hours)
            status, body = new_task(api, ctx, "agenda", expectedStart=start.isoformat(),
                                    expectedEnd=(start + timedelta(hours=1)).isoformat(), userIds=[ctx["worker_id"]])
            expect(status, 200, body)
            created[body["id"]] = hours
        status, other = new_task(api, ctx, "someone else's")
        expect(status, 200, other)
        created[other["id"]] = None
        status, body = api.call("GET", "/api/task/self?done=false&serviceClosed=false", token=ctx["worker_access"])
        expect(status, 200, body)
        order = [created[row["id"]] for row in body if row["id"] in created]
        if order != [-20, 1, 48, 216, -30, -720]:
            raise AssertionError("unexpected order: %r" % (order,))
        status, body = api.call("GET", "/api/task/self?serviceId=%s" % ctx["service_id"], token=ctx["worker_access"])
        expect(status, 200, body)
        if not has_id(body, other["id"]):
            raise AssertionError("the service should show every task to its workers")
    finally:
        for task_id in created:
            api.call("DELETE", "/api/task/%s" % task_id, token=ctx["admin_access"])
    return "last 24 hours, future, then older; the whole service with serviceId"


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
    if not isinstance(body, dict) or not body.get("id") or body.get("serviceClientName") != ctx["client_name"]:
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


@step("only an assigned worker completes a task, and only while the service is open")
def _(api, ctx):
    need(ctx, "admin_access", "worker_access", "task_id", "shift_id", "service_id", "worker_id")
    status, other = new_task(api, ctx, "not mine")
    expect(status, 200, other)
    path = "/api/task/self/%s/done" % other["id"]
    try:
        status, body = api.call("POST", path, token=ctx["worker_access"])
        expect_error(status, body, 403, "TASK_NOT_ASSIGNED")
        status, body = api.call("POST", "/api/task/self/done", {"taskIds": [ctx["task_id"], other["id"]]},
                                token=ctx["worker_access"])
        expect_error(status, body, 403, "TASK_NOT_ASSIGNED")
        status, body = api.call("POST", "/api/task/update/%s" % other["id"], {"userIds": [ctx["worker_id"]]},
                                token=ctx["admin_access"])
        expect(status, 200, body)
        status, body = api.call("POST", "/api/service/close/%s" % ctx["service_id"], token=ctx["admin_access"])
        expect(status, 200, body)
        try:
            status, body = api.call("POST", path, token=ctx["worker_access"])
            expect_error(status, body, 409, "SERVICE_CLOSED")
        finally:
            api.call("POST", "/api/service/reopen/%s" % ctx["service_id"], token=ctx["admin_access"])
        status, body = api.call("POST", path, token=ctx["worker_access"])
        expect(status, 200, body)
    finally:
        api.call("DELETE", "/api/task/%s" % other["id"], token=ctx["admin_access"])
    return "refused when not assigned or closed"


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
    if body.get("userName") != ctx["worker_user"] or body.get("serviceClientName") != ctx["client_name"]:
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


@step("the owner can send up to 16 photos")
def _(api, ctx):
    need(ctx, "worker_access", "admin_access", "shift_id")
    png = bytes.fromhex("89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c489"
                        "0000000d49444154789c6360f8cfc0000003010100c9fe92ef0000000049454e44ae426082")

    def send(token):
        return api.upload("/api/shift/self/%s/photo" % ctx["shift_id"], "file", "shift.png", "image/png", png, token)

    status, body = send(ctx["worker_access"])
    if status == 503:
        expect_error(status, body, 503, "PHOTO_STORAGE_UNAVAILABLE")
        raise Skip("photo storage is not configured on this server")
    expect(status, 200, body)
    status, body = send(ctx["admin_access"])
    expect_error(status, body, 403, "SHIFT_NOT_OWNED")

    statuses = []
    threads = [threading.Thread(target=lambda: statuses.append(send(ctx["worker_access"])[0])) for _ in range(18)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    if sorted(statuses) != [200] * 15 + [409] * 3:
        raise AssertionError("expected 15 accepted and 3 refused, got %r" % (sorted(statuses),))
    status, body = send(ctx["worker_access"])
    refused = expect_error(status, body, 409, "PHOTO_LIMIT_REACHED")

    status, body = api.call("GET", "/api/shift/%s" % ctx["shift_id"], token=ctx["admin_access"])
    expect(status, 200, body)
    if body.get("photoCount") != 16:
        raise AssertionError("expected photoCount 16, got %r" % (body.get("photoCount"),))
    ctx["photo_sent"] = True
    return "16 sent; one more: " + refused


@step("a supervisor can list and delete the photos")
def _(api, ctx):
    need(ctx, "admin_access", "worker_access", "shift_id")
    path = "/api/shift/%s/photo" % ctx["shift_id"]
    status, body = api.call("GET", path, token=ctx["worker_access"])
    denied(status, body)
    status, body = api.call("GET", path, token=ctx["admin_access"])
    expect(status, 200, body)
    if not ctx.get("photo_sent"):
        if body != []:
            raise AssertionError("expected no photos, got %r" % (body,))
        status, body = api.call("DELETE", path + "/99999999", token=ctx["admin_access"])
        return "no photo: " + expect_error(status, body, 404, "PHOTO_NOT_FOUND")
    if len(body) != 16 or len({photo["url"] for photo in body}) != 16 or not all(p.get("id") for p in body):
        raise AssertionError("expected 16 different links, got %r" % (body,))
    first = body[0]["id"]
    status, body = api.call("DELETE", path + "/%s" % first, token=ctx["admin_access"])
    expect(status, 204, body)
    status, body = api.call("DELETE", path + "/%s" % first, token=ctx["admin_access"])
    again = expect_error(status, body, 404, "PHOTO_NOT_FOUND")
    status, body = api.call("GET", path, token=ctx["admin_access"])
    expect(status, 200, body)
    if len(body) != 15 or has_id(body, first):
        raise AssertionError("expected 15 photos left, got %r" % (body,))
    return "one deleted, 15 left; again: " + again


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


@step("an admin can search and total the shifts of a service")
def _(api, ctx):
    need(ctx, "admin_access", "service_id", "worker_id", "worker_access")
    status, worker = api.call("GET", "/api/user/%s" % ctx["worker_id"], token=ctx["admin_access"])
    expect(status, 200, worker)
    name = urllib.parse.quote(worker["userName"][2:].upper())
    base = "?all=true&size=100&serviceId=%s" % ctx["service_id"]
    status, body = api.call("GET", "/api/shift" + base, token=ctx["admin_access"])
    expect(status, 200, body)
    rows = items(body)
    if not rows:
        raise AssertionError("no shifts to search")
    day = rows[0]["openDate"]
    checks = {
        "": rows,
        "&userName=" + name: [r for r in rows if r["userId"] == ctx["worker_id"]],
        "&userName=nobody-has-this": [],
        "&closed=true": [r for r in rows if r["closed"]],
        "&start=%s&end=%s" % (day, day): [r for r in rows if r["openDate"] == day],
        "&start=2099-01-01": [],
        "&bundleSerial=%s" % ctx["bundle_serial"]: rows,
        "&bundleId=%s" % ctx["bundle_id"]: rows,
        "&bundleSerial=0": [],
        "&clientName=" + urllib.parse.quote((rows[0]["serviceClientName"] or "")[1:].upper()): rows,
        "&clientName=nobody-has-this": [],
    }
    moment = lambda r: r["openDate"] + "T" + (r["openTime"] + ":00")[:8]
    for time in ("00:00:00", rows[0]["openTime"][:5] + ":00", "23:59:59"):
        checks["&start=%s&startTime=%s" % (day, time)] = [r for r in rows if moment(r) >= day + "T" + time]
        checks["&end=%s&endTime=%s&start=2000-01-01" % (day, time)] = [r for r in rows if moment(r) <= day + "T" + time]
    for query, wanted in checks.items():
        status, body = api.call("GET", "/api/shift" + base + query, token=ctx["admin_access"])
        expect(status, 200, body)
        if {r["id"] for r in items(body)} != {r["id"] for r in wanted}:
            raise AssertionError("wrong shifts for %r" % query)
        status, total = api.call("GET", "/api/shift/total" + base + query, token=ctx["admin_access"])
        expect(status, 200, total)
        if total != sum(r["totalMinutes"] or 0 for r in wanted):
            raise AssertionError("wrong total for %r: %r" % (query, total))
    denied(*api.call("GET", "/api/shift/total" + base, token=ctx["worker_access"]))
    return "by name, status and day; totals match"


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
    expect_error(status, body, 404, "SERVICE_NOT_FOUND")
    status, tasks = api.call("GET", "/api/task?serviceId=%s&done=false&userId=%s" % (ctx["service_id"], ctx["worker_id"]),
                             token=ctx["admin_access"])
    expect(status, 200, tasks)
    if tasks:
        raise AssertionError("pending tasks still list the unassigned worker: %r" % (tasks,))
    return "unassigned, also from pending tasks"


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
    expect_error(status, body, 404, "SHIFT_NOT_FOUND")
    status, body = api.call("DELETE", "/api/service-bundle/%s" % ctx["bundle_id"], token=ctx["admin_access"])
    expect(status, 204, body)
    status, body = api.call("DELETE", "/api/client/%s" % ctx["client_id"], token=ctx["admin_access"])
    expect(status, 204, body)
    return "service and its shifts gone, then its bundle and client"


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
        "client_name": "test_client_" + suffix,
        "bundle_serial": 1 + int(suffix) % 99990,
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
