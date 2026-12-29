"""Exercise both callbacks on an isolated synthetic channel. Never follow the redirect."""
import argparse
import base64
import hashlib
import json
import secrets
import urllib.error
import urllib.parse
import urllib.request

from result import NoRedirect

BASE = "https://midi.xxxxxxxl.ru:8443"
SERVER = BASE
RESOURCE = SERVER + "/teacher/mcp"
CLIENT = "miditrainer-chatgpt"
ACCESS = "/api/teacher-access"


def call(path, body=None, bearer=None, expected=200, form=False):
    headers = {"Accept": "application/json, text/event-stream"}
    if bearer:
        headers["Authorization"] = "Bearer " + bearer
    data = None
    if form:
        headers["Content-Type"] = "application/x-www-form-urlencoded"
        if path == "/oauth/authorize":
            headers["Origin"] = BASE
        data = urllib.parse.urlencode(body).encode()
    elif body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()
    target = BASE if path == ACCESS or path == "/api/lesson-control" or path.startswith("/oauth/authorize") else SERVER
    request = urllib.request.Request(target + path, data=data, headers=headers)
    try:
        response = urllib.request.build_opener(NoRedirect()).open(request, timeout=15)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        if response.status != expected:
            raise RuntimeError(f"{path.partition('?')[0]} HTTP {response.status}")
        if expected == 303:
            return response.headers["Location"]
        if expected in (401, 204) or path.startswith("/oauth/authorize?"):
            return None
        return json.load(response)


def require(ok, stage):
    if not ok:
        raise RuntimeError(stage)


def check(callback):
    owner = secrets.token_hex(32)
    key = hashlib.sha256(owner.encode()).hexdigest()
    beat = dict(tab=secrets.token_hex(16), protocol=1, task="pulse", bpm=65,
                window=secrets.token_hex(16), sharing=True, source="screen", running=False)
    call("/api/lesson-control", beat, key)
    try:
        pair = call(ACCESS, dict(action="pair", scope="lesson.read"), owner, 201)["pair"]
        verifier = secrets.token_urlsafe(32)
        challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
        common = dict(client_id=CLIENT, resource=RESOURCE, redirect_uri=callback)
        params = dict(common, scope="lesson.read", response_type="code", state=secrets.token_hex(16),
                      code_challenge=challenge, code_challenge_method="S256")
        call("/oauth/authorize?" + urllib.parse.urlencode(params))
        location = call("/oauth/authorize", dict(params, pair=pair, accept="yes"), expected=303, form=True)
        query = urllib.parse.parse_qs(urllib.parse.urlsplit(location).query)
        require(location.partition("?")[0] == callback and query.get("iss") == [SERVER]
                and query.get("state") == [params["state"]], "callback, issuer or state")
        token = call("/oauth/token", dict(common, code=query["code"][0], grant_type="authorization_code",
                                         code_verifier=verifier), form=True)
        require(token["scope"] == "lesson.read", "scope")
        def rpc(method, params):
            reply = call("/teacher/mcp", dict(jsonrpc="2.0", id=1, method=method, params=params),
                         token["access_token"])
            require("result" in reply and not reply["result"].get("isError"), method)
            return reply["result"]
        rpc("initialize", dict(protocolVersion="2025-06-18", capabilities={},
                               clientInfo=dict(name="synthetic-check", version="1")))
        require(len(rpc("tools/list", {})["tools"]) == 6, "tools/list")
        rpc("tools/call", dict(name="get_lesson_status", arguments={}))
        refreshed = call("/oauth/token", dict(client_id=CLIENT, resource=RESOURCE, grant_type="refresh_token",
                                             refresh_token=token["refresh_token"]), form=True)
        call("/teacher/mcp", {}, token["access_token"], 401)
        token = refreshed
        rpc("tools/list", {})
        print("OK consent, iss, state, PKCE, MCP, read, refresh", callback.split("/")[-1])
    finally:
        call(ACCESS, dict(action="revoke"), owner, 204)
    call("/teacher/mcp", {}, token["access_token"], 401)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--standard", action="store_true", help="Проверить серверные маршруты на 443")
    if parser.parse_args().standard:
        SERVER = "https://midi.xxxxxxxl.ru"
        RESOURCE = SERVER + "/teacher/mcp"
    meta = call("/.well-known/oauth-authorization-server")
    protected = call("/.well-known/oauth-protected-resource/teacher/mcp")
    require(meta["issuer"] == SERVER and protected["authorization_servers"] == [SERVER]
            and protected["resource"] == RESOURCE and meta["token_endpoint"] == SERVER + "/oauth/token"
            and meta["authorization_endpoint"] == BASE + "/oauth/authorize", "metadata")
    for redirect in ("https://chatgpt.com/connector/oauth/ZGLgkkUgQ4fv",
                     "https://chatgpt.com/connector_platform_oauth_redirect"):
        check(redirect)
