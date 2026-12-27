package net.kigawa.recl.app

import com.sun.net.httpserver.HttpExchange
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Dedicated browser page for the recl MCP OAuth sign-in (OpenCode).
 *
 * - `GET /connect`: explains the browser flow and shows the OpenCode configuration.
 * - `GET /connect/callback`: the redirect URI registered on the `recl-opencode` client. After the
 *   Keycloak login the browser lands here instead of on an unreachable loopback port, and the page
 *   shows the full redirect URL with a copy button so the user can paste it into the OpenCode
 *   sign-in prompt ("paste the URL it was redirected to below").
 *
 * The page itself performs no privilege: it only echoes the query parameters back to the user
 * (HTML-escaped) with `Cache-Control: no-store` and `Referrer-Policy: no-referrer`.
 */
internal class ConnectPage(
    private val publicUrl: String? = null,
) {
    fun handle(exchange: HttpExchange) {
        exchange.use {
            val path = exchange.requestURI.path
            if (path != "/connect" && path != "/connect/" && path != "/connect/callback") {
                sendJson(exchange, 404, "{\"error\":\"not_found\"}")
                return
            }
            if (exchange.requestMethod != "GET" && exchange.requestMethod != "HEAD") {
                exchange.responseHeaders.set("Allow", "GET, HEAD")
                sendJson(exchange, 405, "{\"error\":\"method_not_allowed\"}")
                return
            }
            val head = exchange.requestMethod == "HEAD"
            if (path == "/connect/callback") callback(exchange, head) else guide(exchange, head)
        }
    }

    private fun guide(exchange: HttpExchange, head: Boolean) {
        val config = """
            {
              "${'$'}schema": "https://opencode.ai/config.json",
              "mcp": {
                "servers": {
                  "recl": {
                    "type": "remote",
                    "url": "https://recl.kigawa.net/mcp",
                    "oauth": {
                      "client_id": "recl-opencode",
                      "callback_port": 19876,
                      "redirect_uri": "${escapeHtml(callbackBase(exchange))}/connect/callback",
                      "auth_server_metadata_url": "https://user.kigawa.net/realms/kigawa-net/.well-known/openid-configuration",
                      "scope": "openid"
                    }
                  }
                }
              }
            }
        """.trimIndent()
        sendHtml(
            exchange,
            head,
            200,
            page(
                title = "recl MCP 接続",
                body = """
                    <section class="hero">
                      <h1>recl MCP に接続する（ブラウザ）</h1>
                      <p>OpenCode などの AI クライアントを recl MCP に接続するための専用ページです。サインインから接続完了までをブラウザで進められます。</p>
                    </section>
                    <section>
                      <h2>手順</h2>
                      <ol>
                        <li>OpenCode でサインインを開始します。<br>
                          Web UI: <strong>設定 → Extensions → MCP → recl → Sign in</strong><br>
                          TUI: <code>/mcps</code> → recl → <strong>Sign in</strong></li>
                        <li>ブラウザが Keycloak (<code>user.kigawa.net</code>) にリダイレクトされるので、<code>kigawa-net</code> レルムのアカウントでログインします。</li>
                        <li>ログイン後、このページの <code>/connect/callback</code> に戻ります。表示される URL を「URL をコピー」でコピーし、OpenCode のサインイン画面の入力欄（paste the URL it was redirected to below）に貼り付けて Continue を押します。</li>
                        <li>OpenCode の recl サーバーが Connected になれば完了です。以降は <code>tools.recl.*</code> が使えます。</li>
                      </ol>
                      <p class="note">OpenCode が別マシン（コンテナ / SSH 先）で動いていて、ブラウザから <code>http://127.0.0.1:19876/callback</code> に到達できない場合の公式手順（paste the URL）を使います。コールバック先をこのページにしてあるため、ログイン後に接続拒否のエラーページではなくコピーボタン付きのページが表示されます。</p>
                    </section>
                    <section>
                      <h2>OpenCode の設定例</h2>
                      <pre><code class="copyable">${escapeHtml(config)}</code></pre>
                      <p class="note">事前登録の公開クライアント <code>recl-opencode</code>（PKCE S256 強制）を使います。設定ファイルは <code>~/.config/opencode/opencode.json</code> です。コールバック先は <code>${escapeHtml(callbackBase(exchange))}/connect/callback</code> です。</p>
                      <p class="note">その他のクライアント（Claude Code / claude.ai / ChatGPT）の接続方法は <a href="/">セットアップガイド</a> を参照してください。</p>
                    </section>
                """.trimIndent(),
            ),
        )
    }

    private fun callback(exchange: HttpExchange, head: Boolean) {
        val params = parseQuery(exchange.requestURI.rawQuery)
        val error = params["error"]
        val code = params["code"]
        val state = params["state"]
        val errorDescription = params["error_description"]
        if (error != null) {
            sendHtml(
                exchange,
                head,
                400,
                page(
                    title = "recl MCP 接続 — 認可に失敗しました",
                    body = """
                        <section class="hero">
                          <h1>認可に失敗しました</h1>
                          <p>OpenCode のサインイン画面に戻り、もう一度 Sign in からやり直してください。</p>
                        </section>
                        <section>
                          <h2>詳細</h2>
                          <dl class="endpoint">
                            <dt>error</dt><dd><code>${escapeHtml(error)}</code></dd>
                            ${if (!errorDescription.isNullOrBlank()) "<dt>error_description</dt><dd><code>${escapeHtml(errorDescription)}</code></dd>" else ""}
                          </dl>
                          <p class="note"><a href="/connect">接続手順を確認する</a></p>
                        </section>
                    """.trimIndent(),
                ),
            )
            return
        }
        if (code.isNullOrBlank()) {
            sendHtml(
                exchange,
                head,
                400,
                page(
                    title = "recl MCP 接続 — 認可コードがありません",
                    body = """
                        <section class="hero">
                          <h1>認可コードがありません</h1>
                          <p>OpenCode のサインイン画面からもう一度開始してください。</p>
                        </section>
                        <section>
                          <p class="note"><a href="/connect">接続手順を確認する</a></p>
                        </section>
                    """.trimIndent(),
                ),
            )
            return
        }
        val base = callbackBase(exchange)
        val rawQuery = exchange.requestURI.rawQuery ?: ""
        val callbackUrl = "$base/connect/callback?$rawQuery"
        val stateHtml = if (state.isNullOrBlank()) "" else """
            <dt>state</dt><dd><code>${escapeHtml(state)}</code></dd>
        """.trimIndent()
        sendHtml(
            exchange,
            head,
            200,
            page(
                title = "recl MCP 接続 — 認可完了",
                body = """
                    <section class="hero">
                      <h1>認可が完了しました</h1>
                      <p>以下の URL をコピーして、OpenCode のサインイン画面の入力欄に貼り付けてください。</p>
                    </section>
                    <section>
                      <h2>OpenCode に貼り付ける URL</h2>
                      <label for="cb-url">リダイレクト URL（クリックで全選択）</label>
                      <textarea id="cb-url" readonly rows="3" spellcheck="false" autocomplete="off">${escapeHtml(callbackUrl)}</textarea>
                      <div class="actions"><button id="copy" type="button">URL をコピー</button></div>
                      <p class="note">OpenCode のサインイン画面（Web UI は「Sign in to recl」ダイアログ、TUI は <code>/mcps</code> の貼り付け欄）に貼り付けて Continue を押します。この URL は一度だけ有効です。画面を閉じる前に貼り付けてください。</p>
                      <details>
                        <summary>パラメータ（code / state）</summary>
                        <dl class="endpoint">
                          <dt>code</dt><dd><code>${escapeHtml(code)}</code></dd>
                          $stateHtml
                        </dl>
                      </details>
                    </section>
                    <script>
                      (function () {
                        var button = document.getElementById('copy');
                        var field = document.getElementById('cb-url');
                        if (!button || !field) return;
                        var label = button.textContent;
                        var done = function (text) {
                          button.textContent = text;
                          setTimeout(function () { button.textContent = label; }, 1800);
                        };
                        var fallback = function () {
                          field.select();
                          try {
                            document.execCommand('copy') ? done('コピーしました') : done('手動でコピーしてください');
                          } catch (e) {
                            done('手動でコピーしてください');
                          }
                        };
                        field.addEventListener('focus', function () { field.select(); });
                        button.addEventListener('click', function () {
                          if (navigator.clipboard && navigator.clipboard.writeText) {
                            navigator.clipboard.writeText(field.value).then(
                              function () { done('コピーしました'); },
                              fallback
                            );
                          } else {
                            fallback();
                          }
                        });
                      })();
                    </script>
                """.trimIndent(),
            ),
        )
    }

    private fun callbackBase(exchange: HttpExchange): String {
        val configured = publicUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() }
        if (configured != null) return configured
        val host = exchange.requestHeaders.getFirst("Host")?.trim()?.takeIf { it.isNotBlank() } ?: "recl.kigawa.net"
        val scheme = if (host.startsWith("127.0.0.1") || host.startsWith("localhost") || host.startsWith("[::1]")) "http" else "https"
        return "$scheme://$host"
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val index = pair.indexOf('=')
            val rawKey = if (index < 0) pair else pair.substring(0, index)
            val rawValue = if (index < 0) "" else pair.substring(index + 1)
            val key = decode(rawKey)
            if (!result.containsKey(key)) result[key] = decode(rawValue)
        }
        return result
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8) }.getOrDefault(value)

    private fun page(title: String, body: String): String = """
        <!doctype html>
        <html lang="ja">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <meta name="robots" content="noindex">
          <title>${escapeHtml(title)}</title>
          <style>
            * { box-sizing: border-box; }
            body { font-family: system-ui, sans-serif; max-width: 920px; margin: 0 auto; padding: 16px 20px 40px; background: #f5f7fa; color: #172033; font-size: 15px; line-height: 1.6; }
            header { display: flex; justify-content: space-between; align-items: baseline; flex-wrap: wrap; gap: 4px 16px; }
            .brand { font-size: 1.25rem; font-weight: 700; margin: 0; letter-spacing: .5px; }
            nav a { color: #155bb5; margin-left: 12px; }
            main section { background: white; border-radius: 8px; padding: 18px 20px; margin: 12px 0 16px; }
            .hero { background: linear-gradient(135deg, #172033, #233a5e); color: #f5f7fa; }
            .hero h1 { margin: 0 0 8px; font-size: 1.5rem; line-height: 1.35; }
            .hero p { margin: 0; color: #c9d4e5; }
            section h2 { font-size: 1.15rem; margin: 0 0 12px; border-bottom: 1px solid #e3e9f2; padding-bottom: 8px; }
            code { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; background: #eef2f8; border-radius: 4px; padding: 1px 5px; font-size: .88em; overflow-wrap: anywhere; }
            pre { position: relative; background: #172033; color: #dbe4f2; border-radius: 8px; padding: 14px 16px; overflow-x: auto; font-size: .85rem; line-height: 1.5; margin: 8px 0; }
            pre code { background: none; padding: 0; color: inherit; }
            pre button { position: absolute; top: 8px; right: 8px; font-size: .75rem; padding: 4px 10px; border-radius: 6px; border: none; background: #2c3e5d; color: #dbe4f2; cursor: pointer; }
            textarea { width: 100%; font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: .85rem; padding: 8px 10px; border: 1px solid #b8c4d6; border-radius: 6px; resize: vertical; background: #f5f7fa; color: #172033; }
            label { display: block; font-weight: 600; margin-bottom: 4px; }
            .actions { margin-top: 8px; }
            .actions button { padding: 9px 18px; border-radius: 8px; border: none; background: #155bb5; color: white; font-weight: 600; font-size: .95rem; cursor: pointer; }
            dl.endpoint { display: grid; grid-template-columns: minmax(120px, 160px) 1fr; gap: 6px 12px; margin: 8px 0 0; }
            dl.endpoint dt { font-weight: 600; }
            dl.endpoint dd { margin: 0; overflow-wrap: anywhere; }
            .note { color: #526078; font-size: .88rem; margin: 10px 0 0; }
            a { color: #155bb5; }
            details { margin-top: 12px; }
            summary { cursor: pointer; color: #526078; }
            footer { text-align: center; color: #526078; font-size: .85rem; margin-top: 8px; }
            @media (max-width: 620px) {
              body { padding: 12px 12px 32px; }
              .hero { padding: 22px 18px; }
              dl.endpoint { grid-template-columns: 1fr; gap: 2px; }
              dl.endpoint dt { margin-top: 8px; }
            }
          </style>
        </head>
        <body>
          <header>
            <p class="brand">recl</p>
            <nav><a href="/">セットアップガイド</a><a href="/connect">接続</a><a href="/dashboard">ダッシュボード</a></nav>
          </header>
          <main>
          $body
          </main>
          <footer>
            <a href="/">セットアップガイド</a> · <a href="/connect">接続</a> · <a href="https://github.com/kigawa-net/recl/blob/main/docs/mcp-http.md">MCP ドキュメント</a>
          </footer>
          <script>
            document.querySelectorAll('pre').forEach(function (pre) {
              const code = pre.querySelector('code.copyable');
              if (!code) return;
              const button = document.createElement('button');
              button.type = 'button';
              button.textContent = 'コピー';
              button.addEventListener('click', function () {
                navigator.clipboard.writeText(code.textContent).then(function () {
                  button.textContent = 'コピーしました';
                  setTimeout(function () { button.textContent = 'コピー'; }, 1500);
                });
              });
              pre.append(button);
            });
          </script>
        </body>
        </html>
    """.trimIndent()

    private fun escapeHtml(value: String): String = value.replace("&", "&amp;")
        .replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private fun sendJson(exchange: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        exchange.responseHeaders.set("X-Content-Type-Options", "nosniff")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun sendHtml(exchange: HttpExchange, head: Boolean, status: Int, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "text/html; charset=utf-8")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        exchange.responseHeaders.set("Referrer-Policy", "no-referrer")
        exchange.responseHeaders.set("X-Content-Type-Options", "nosniff")
        exchange.responseHeaders.set(
            "Content-Security-Policy",
            "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; base-uri 'none'; form-action 'self'",
        )
        exchange.sendResponseHeaders(status, if (head) -1 else bytes.size.toLong())
        if (!head) exchange.responseBody.use { it.write(bytes) }
    }
}
