"""Forward a private MCP endpoint to one connected Legado phone."""

import asyncio
import hmac
import json
import os
import re
import uuid

from aiohttp import WSMsgType, web


REQUEST_BYTES = 64 * 1024
RESPONSE_BYTES = 2 * 1024 * 1024
MAX_PENDING = 4
PROTOCOL_VERSIONS = {"2025-06-18", "2025-11-25"}
TOKEN = re.compile(r"[A-Za-z0-9_-]{32,128}")


def authorize(request, token):
    if "Origin" in request.headers:
        raise web.HTTPForbidden()
    expected = f"Bearer {token}".encode()
    supplied = request.headers.get("Authorization", "").encode()
    if not hmac.compare_digest(expected, supplied):
        raise web.HTTPUnauthorized(headers={"WWW-Authenticate": "Bearer"})


class Phone:
    def __init__(self, socket):
        self.socket = socket
        self.ready = False
        self.pending = {}

    def receive(self, text):
        try:
            reply = json.loads(text)
        except (ValueError, RecursionError):
            return
        if not isinstance(reply, dict):
            return
        request_id = reply.get("id")
        if not isinstance(request_id, str) or "body" not in reply:
            return
        body = reply["body"]
        if body is not None and not isinstance(body, str):
            return
        future = self.pending.get(request_id)
        if future is not None and not future.done():
            future.set_result(body)

    def disconnect(self):
        self.ready = False
        for future in self.pending.values():
            if not future.done():
                future.set_result(False)


class Relay:
    def __init__(self, phone_token, mcp_token):
        self.phone_token = phone_token
        self.mcp_token = mcp_token
        self.phone = None

    async def connect(self, request):
        authorize(request, self.phone_token)
        if self.phone is not None:
            raise web.HTTPConflict(text="A Legado device is already connected")
        socket = web.WebSocketResponse(heartbeat=25, max_msg_size=RESPONSE_BYTES)
        phone = Phone(socket)
        self.phone = phone
        try:
            await socket.prepare(request)
            phone.ready = True
            async for message in socket:
                if message.type == WSMsgType.TEXT:
                    phone.receive(message.data)
        finally:
            self.phone = None
            phone.disconnect()
        return socket

    async def mcp(self, request):
        authorize(request, self.mcp_token)
        version = request.headers.get("MCP-Protocol-Version")
        if version is not None and version not in PROTOCOL_VERSIONS:
            raise web.HTTPBadRequest(text="Unsupported MCP protocol version")
        if request.content_type != "application/json":
            raise web.HTTPUnsupportedMediaType()
        payload = await request.read()
        if not payload:
            raise web.HTTPBadRequest()
        try:
            body = payload.decode("utf-8")
        except UnicodeDecodeError:
            raise web.HTTPBadRequest(text="Expected UTF-8 JSON") from None
        phone = self.phone
        if phone is None or not phone.ready:
            raise web.HTTPServiceUnavailable(text="Legado device is offline")
        if len(phone.pending) >= MAX_PENDING:
            raise web.HTTPTooManyRequests(text="Legado is busy")
        request_id = uuid.uuid4().hex
        future = asyncio.get_running_loop().create_future()
        phone.pending[request_id] = future
        try:
            async with asyncio.timeout(65):
                await phone.socket.send_json({"id": request_id, "body": body}, dumps=dump)
                result = await future
        except TimeoutError:
            raise web.HTTPGatewayTimeout(text="Legado did not reply in time") from None
        except (ConnectionError, RuntimeError):
            raise web.HTTPServiceUnavailable(text="Legado device disconnected") from None
        finally:
            phone.pending.pop(request_id, None)
        if result is False:
            raise web.HTTPServiceUnavailable(text="Legado device disconnected")
        headers = {"Cache-Control": "no-store"}
        if result is None:
            return web.Response(status=202, headers=headers)
        return web.Response(text=result, content_type="application/json", headers=headers)

    async def shutdown(self, _app):
        if self.phone is not None:
            self.phone.disconnect()
            await self.phone.socket.close(code=1001)


def dump(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


RELAY_KEY = web.AppKey("relay", Relay)


def create_app(phone_token, mcp_token):
    if phone_token == mcp_token or not all(TOKEN.fullmatch(t) for t in (phone_token, mcp_token)):
        raise ValueError("Use two different 32–128 character base64url tokens")
    relay = Relay(phone_token, mcp_token)
    app = web.Application(client_max_size=REQUEST_BYTES)
    app[RELAY_KEY] = relay
    app.router.add_get("/connect", relay.connect, allow_head=False)
    app.router.add_post("/mcp", relay.mcp)
    app.on_shutdown.append(relay.shutdown)
    return app


if __name__ == "__main__":
    try:
        app = create_app(os.environ["LEGADO_PHONE_TOKEN"], os.environ["LEGADO_MCP_TOKEN"])
    except KeyError as error:
        raise SystemExit(f"Missing environment variable {error.args[0]}") from None
    except ValueError as error:
        raise SystemExit(str(error)) from None
    web.run_app(app, host="127.0.0.1", port=1125, access_log=None, handler_cancellation=True)
