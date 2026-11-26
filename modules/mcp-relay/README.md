# Legado MCP 云端中继

在运行 Hermes 的主机上运行中继。Legado 主动通过加密的 WebSocket 连接云端。Hermes 按 MCP Streamable HTTP 调用同一台服务器上的中继，手机执行阅读工具并返回结果。每个中继接受一台开启共享的手机，正文按调用读取，中继进程不写入书籍内容。

## 部署

在云端复制本目录，使用 Python 3.11 或更高版本安装依赖。

```sh
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
python3 -c 'import secrets; print(secrets.token_urlsafe(32)); print(secrets.token_urlsafe(32))'
```

将生成的两条不同令牌提供给中继进程。第一条用于手机连接，第二条用于 Hermes 调用。常驻部署时可将环境变量放在权限为 `0600` 的 systemd `EnvironmentFile`，以 `.venv/bin/python relay.py` 为服务启动命令。

```sh
export LEGADO_PHONE_TOKEN='<第一条令牌>'
export LEGADO_MCP_TOKEN='<第二条令牌>'
.venv/bin/python relay.py
```

中继监听云主机的 `127.0.0.1:1125`。在现有的 Nginx HTTPS 站点中只代理手机用的 WebSocket 路径。外部域名必须有 Android 信任的 TLS 证书。 [Nginx WebSocket 文档](https://nginx.org/en/docs/http/websocket.html)

```nginx
location = /legado/connect {
    proxy_pass http://127.0.0.1:1125/connect;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_set_header Authorization $http_authorization;
    proxy_read_timeout 75s;
}
```

在 Legado 中打开 **AI → ⋮ → MCP 工具服务 → 云端中继**，填入 `wss://你的域名/legado/connect` 和第一条令牌，点击 **保存并连接**。出现「云端中继已连接」后，将以下条目合并到 Hermes 当前 profile 的配置。若 Hermes 在 Linux 容器内运行，它需要与中继共享网络命名空间，例如使用 host 网络，才能使用这里的环回地址。 [Hermes MCP 文档](https://hermes-agent.nousresearch.com/docs/user-guide/features/mcp)

```yaml
mcp_servers:
  legado:
    url: "http://127.0.0.1:1125/mcp"
    headers:
      Authorization: "Bearer <第二条令牌>"
    timeout: 70
```

运行 `hermes mcp test legado` 验证，再在 App 切换到相应的 Hermes 会话，询问书架上某本书的章节。手机换网后会自动重连。若首次发现工具时手机离线，等 App 显示已连接后再测试并重载 Hermes 的 MCP 配置。可以在 App 或通知栏停止共享。 [Hermes 测试指南](https://hermes-agent.nousresearch.com/docs/guides/use-mcp-with-hermes)

## 回归测试

```sh
python -B -m unittest discover -s modules/mcp-relay -v
```

设备用例 `McpRelayFeatureTest` 通过 ADB reverse 连接本机测试中继。在测试目录中用 OpenSSL 生成一个 SAN 包含 `IP:127.0.0.1` 的临时自签名证书，并将 PEM 证书和私钥分别传给 `python -B modules/mcp-relay/test_relay.py --device-fixture --cert test.pem --key test-key.pem`。执行 `adb reverse tcp:1125 tcp:1125` 后运行 AndroidJUnitRunner，传入 `-e mcpRelayTestUrl https://127.0.0.1:1125` 和 `-e mcpRelayTestCert <Base64 编码的 DER 证书>`。用例验证读取测试章节以及断开后重连。
