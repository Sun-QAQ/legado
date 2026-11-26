import argparse
import asyncio
import json
import ssl
import sys
import unittest

from aiohttp import WSServerHandshakeError, web
from aiohttp.test_utils import TestClient, TestServer

from relay import RELAY_KEY, REQUEST_BYTES, create_app


PHONE_TOKEN = "phone_" + "a" * 32
MCP_TOKEN = "mcp_" + "b" * 32


def auth(token):
    return {"Authorization": f"Bearer {token}"}


class RelayTest(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.client = TestClient(TestServer(create_app(PHONE_TOKEN, MCP_TOKEN)))
        await self.client.start_server()
        self.addAsyncCleanup(self.client.close)

    async def post(self, method="ping", **params):
        body = {"jsonrpc": "2.0", "method": method, **params}
        return await self.client.post("/mcp", json=body, headers=auth(MCP_TOKEN))

    async def test_separate_credentials_and_limits(self):
        self.assertEqual((await self.client.post("/mcp", json={})).status, 401)
        self.assertEqual((await self.client.post("/mcp", json={}, headers=auth(PHONE_TOKEN))).status, 401)
        self.assertEqual((await self.client.get("/mcp")).status, 405)
        with self.assertRaises(WSServerHandshakeError) as rejected:
            await self.client.ws_connect("/connect", headers=auth(MCP_TOKEN))
        self.assertEqual(rejected.exception.status, 401)
        self.assertEqual(
            (await self.client.post("/mcp", json={}, headers={**auth(MCP_TOKEN), "Origin": "https://example.test"})).status,
            403,
        )
        self.assertEqual(
            (await self.client.post("/mcp", json={}, headers={**auth(MCP_TOKEN), "MCP-Protocol-Version": "0"})).status,
            400,
        )
        self.assertEqual(
            (await self.client.post("/mcp", data=b"a" * (REQUEST_BYTES + 1),
                                    headers={**auth(MCP_TOKEN), "Content-Type": "application/json"})).status,
            413,
        )
        with self.assertRaises(ValueError):
            create_app(MCP_TOKEN, MCP_TOKEN)

    async def test_correlates_calls_and_notifications(self):
        async with self.client.ws_connect("/connect", headers=auth(PHONE_TOKEN)) as phone:
            with self.assertRaises(WSServerHandshakeError) as duplicate:
                await self.client.ws_connect("/connect", headers=auth(PHONE_TOKEN))
            self.assertEqual(duplicate.exception.status, 409)
            requests = [asyncio.create_task(self.post(id=i)) for i in range(4)]
            forwarded = [await phone.receive_json(timeout=2) for _ in requests]
            self.assertEqual((await self.post(id=99)).status, 429)
            for item in reversed(forwarded):
                payload = json.loads(item["body"])
                await phone.send_json({"id": item["id"], "body": json.dumps({"id": payload["id"], "result": "正文"})})
            for i, task in enumerate(requests):
                response = await task
                self.assertEqual(await response.json(), {"id": i, "result": "正文"})
                self.assertEqual(response.headers["Cache-Control"], "no-store")

            notification = asyncio.create_task(self.post("notifications/initialized"))
            forwarded = await phone.receive_json(timeout=2)
            self.assertEqual(json.loads(forwarded["body"])["method"], "notifications/initialized")
            await phone.send_json({"id": forwarded["id"], "body": None})
            self.assertEqual((await notification).status, 202)

    async def test_pending_call_fails_on_disconnect_and_next_phone_can_reconnect(self):
        self.assertEqual((await self.post(id=0)).status, 503)
        async with self.client.ws_connect("/connect", headers=auth(PHONE_TOKEN)) as phone:
            pending = asyncio.create_task(self.post(id=1))
            await phone.receive_json(timeout=2)
        self.assertEqual((await asyncio.wait_for(pending, timeout=2)).status, 503)

        async with self.client.ws_connect("/connect", headers=auth(PHONE_TOKEN)) as phone:
            pending = asyncio.create_task(self.post(id=2))
            forwarded = await phone.receive_json(timeout=2)
            await phone.send_json({"id": forwarded["id"], "body": '{"jsonrpc":"2.0","id":2,"result":{}}'})
            self.assertEqual((await pending).status, 200)


def serve_device_fixture(args):
    parser = argparse.ArgumentParser()
    parser.add_argument("--cert", required=True)
    parser.add_argument("--key", required=True)
    parser.add_argument("--port", type=int, default=1125)
    options = parser.parse_args(args)
    app = create_app(PHONE_TOKEN, MCP_TOKEN)

    async def drop_phone(request):
        phone = request.app[RELAY_KEY].phone
        if phone is not None:
            await phone.socket.close(code=1001)
        return web.Response(status=204)

    app.router.add_post("/test/drop", drop_phone)
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(options.cert, options.key)
    web.run_app(app, host="127.0.0.1", port=options.port, ssl_context=tls, access_log=None)


if __name__ == "__main__":
    if sys.argv[1:2] == ["--device-fixture"]:
        serve_device_fixture(sys.argv[2:])
    else:
        unittest.main()
