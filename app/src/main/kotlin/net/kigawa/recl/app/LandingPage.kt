package net.kigawa.recl.app

import com.sun.net.httpserver.HttpExchange

/**
 * Landing page served at "/" with the MCP endpoint and client setup guide.
 * The content is static documentation; only the MCP enabled badge reflects runtime state.
 */
internal class LandingPage(
    private val mcpEnabled: Boolean = false,
    private val mcpStorageMode: String? = null,
) {
    fun page(exchange: HttpExchange) {
        exchange.use {
            val status: Int
            val body: String
            val contentType: String
            if (exchange.requestURI.path != "/") {
                status = 404
                body = "{\"error\":\"not_found\"}"
                contentType = "application/json"
            } else if (exchange.requestMethod != "GET" && exchange.requestMethod != "HEAD") {
                status = 405
                body = "{\"error\":\"method_not_allowed\"}"
                contentType = "application/json"
                exchange.responseHeaders.set("Allow", "GET, HEAD")
            } else {
                status = 200
                body = html()
                contentType = "text/html"
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            val head = exchange.requestMethod == "HEAD"
            exchange.responseHeaders.set("Content-Type", "$contentType; charset=utf-8")
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.sendResponseHeaders(status, if (head) -1 else bytes.size.toLong())
            if (!head) exchange.responseBody.use { it.write(bytes) }
        }
    }

    private fun escapeHtml(value: String): String = value.replace("&", "&amp;")
        .replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private fun badge(): String = if (mcpEnabled) {
        """<span class="badge on">このインスタンス: MCP 有効(ストレージ: ${escapeHtml(mcpStorageMode ?: "不明")})</span>"""
    } else {
        """<span class="badge off">このインスタンス: MCP 無効(起動時に RECL_MCP_ENABLED=1 が必要)</span>"""
    }

    private val startServer = """
        ./gradlew :app:installDist   # JDK 21 でビルド

        export RECL_MCP_ENABLED=1
        export RECL_MCP_AUTH=token
        export RECL_MCP_TOKEN="${'$'}(openssl rand -hex 32)"
        export RECL_MCP_TENANT_ID=example-tenant
        export RECL_MCP_OWNER_ID=example-owner
        export RECL_MCP_ALLOW_EPHEMERAL=1   # メモリ格納の承認(再起動で消失)
        PORT=8080 app/build/install/app/bin/app
    """.trimIndent()

    private val curlCheck = """
        export RECL_MCP_URL=http://127.0.0.1:8080/mcp

        curl "${'$'}RECL_MCP_URL" \
          -H "Authorization: Bearer ${'$'}RECL_MCP_TOKEN" \
          -H 'Content-Type: application/json' \
          -H 'Accept: application/json, text/event-stream' \
          --data '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'

        curl "${'$'}RECL_MCP_URL" \
          -H "Authorization: Bearer ${'$'}RECL_MCP_TOKEN" \
          -H 'Content-Type: application/json' \
          -H 'Accept: application/json, text/event-stream' \
          --data '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'
    """.trimIndent()

    private val opencodeRemote = """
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
                  "redirect_uri": "https://recl.kigawa.net/connect/callback",
                  "auth_server_metadata_url": "https://user.kigawa.net/realms/kigawa-net/.well-known/openid-configuration",
                  "scope": "openid"
                }
              }
            }
          }
        }
    """.trimIndent()

    private val opencodeLocal = """
        {
          "type": "remote",
          "url": "http://127.0.0.1:8080/mcp",
          "headers": { "Authorization": "Bearer {env:RECL_MCP_TOKEN}" },
          "oauth": false
        }
    """.trimIndent()

    private val claudeStdio = """
        {
          "mcpServers": {
            "recl-dev": {
              "command": "/absolute/path/to/recl/dev-mcp/build/install/dev-mcp/bin/dev-mcp",
              "env": {
                "RECL_DEV_MCP_ALLOW_EPHEMERAL": "1",
                "RECL_DEV_MCP_TOKEN": "change-me-0123456789",
                "RECL_DEV_MCP_TENANT_ID": "tenant-dev",
                "RECL_DEV_MCP_OWNER_ID": "owner-dev"
              }
            }
          }
        }
    """.trimIndent()

    private val claudeRemote = """
        claude mcp add --transport http recl https://recl.kigawa.net/mcp

        # 接続確認
        claude mcp list    # ✔ Connected を表示すれば成功
    """.trimIndent()

    private fun html(): String = """
        <!doctype html>
        <html lang="ja">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <meta name="description" content="recl MCP サーバーの設定ガイド。OpenCode・Claude Code からの接続方法を解説します。">
          <title>recl MCP セットアップガイド</title>
          <style>
            * { box-sizing: border-box; }
            body { font-family: system-ui, sans-serif; max-width: 920px; margin: 0 auto; padding: 16px 20px 40px; background: #f5f7fa; color: #172033; font-size: 15px; line-height: 1.6; }
            header { display: flex; justify-content: space-between; align-items: baseline; flex-wrap: wrap; gap: 4px 16px; }
            .brand { font-size: 1.25rem; font-weight: 700; margin: 0; letter-spacing: .5px; }
            nav a { color: #155bb5; margin-left: 12px; }
            .hero { background: linear-gradient(135deg, #172033, #233a5e); color: #f5f7fa; border-radius: 12px; padding: 32px 28px; margin: 12px 0 16px; }
            .hero h1 { margin: 0 0 8px; font-size: 1.7rem; line-height: 1.3; }
            .hero p { margin: 0 0 10px; color: #c9d4e5; }
            .badge { display: inline-block; padding: 4px 12px; border-radius: 999px; font-size: .85rem; font-weight: 600; }
            .badge.on { background: #d9f2e3; color: #0a5c33; }
            .badge.off { background: #e3e9f2; color: #526078; }
            .cta { margin-top: 6px; }
            .cta a { display: inline-block; margin: 10px 12px 0 0; padding: 10px 18px; border-radius: 8px; background: #155bb5; color: white; text-decoration: none; font-weight: 600; }
            .cta a.ghost { background: transparent; border: 1px solid #6d82a4; color: #dbe4f2; }
            main section { background: white; border-radius: 8px; padding: 18px 20px; margin-bottom: 16px; }
            section h2 { font-size: 1.15rem; margin: 0 0 12px; border-bottom: 1px solid #e3e9f2; padding-bottom: 8px; }
            section h3 { font-size: 1rem; margin: 18px 0 8px; }
            section h3:first-of-type { margin-top: 4px; }
            table { border-collapse: collapse; width: 100%; font-size: .9rem; }
            th, td { border: 1px solid #e3e9f2; padding: 6px 10px; text-align: left; vertical-align: top; }
            th { background: #f5f7fa; white-space: nowrap; }
            code { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; background: #eef2f8; border-radius: 4px; padding: 1px 5px; font-size: .88em; overflow-wrap: anywhere; }
            pre { position: relative; background: #172033; color: #dbe4f2; border-radius: 8px; padding: 14px 16px; overflow-x: auto; font-size: .85rem; line-height: 1.5; margin: 8px 0; }
            pre code { background: none; padding: 0; color: inherit; }
            pre button { position: absolute; top: 8px; right: 8px; font-size: .75rem; padding: 4px 10px; border-radius: 6px; border: none; background: #2c3e5d; color: #dbe4f2; cursor: pointer; }
            dl.endpoint { display: grid; grid-template-columns: minmax(120px, 160px) 1fr; gap: 6px 12px; margin: 0; }
            dl.endpoint dt { font-weight: 600; }
            dl.endpoint dd { margin: 0; overflow-wrap: anywhere; }
            ul, ol { padding-left: 20px; margin: 8px 0; }
            .note { color: #526078; font-size: .88rem; margin: 8px 0 0; }
            footer { text-align: center; color: #526078; font-size: .85rem; margin-top: 8px; }
            a { color: #155bb5; }
            @media (max-width: 620px) {
              body { padding: 12px 12px 32px; }
              .hero { padding: 24px 18px; }
              dl.endpoint { grid-template-columns: 1fr; gap: 2px; }
              dl.endpoint dt { margin-top: 8px; }
            }
          </style>
        </head>
        <body>
          <header>
            <p class="brand">recl</p>
            <nav><a href="/connect">接続</a><a href="/dashboard">ダッシュボード</a><a href="/health">ヘルスチェック</a><a href="https://github.com/kigawa-net/recl">GitHub</a></nav>
          </header>
          <main>
          <section class="hero">
            <h1>MCP で coding agent に開発記憶を与える</h1>
            <p>recl は Claude Code や OpenCode などの coding agent 向けの開発コンテキストリポジトリです。設計決定・アーキテクチャ・制約・調査結果を Context として保存し、MCP 経由でセッションをまたいで取得できます。</p>
            ${badge()}
            <div class="cta"><a href="#clients">クライアント設定を見る</a><a class="ghost" href="/connect">ブラウザで接続</a><a class="ghost" href="/dashboard">ダッシュボードを開く</a></div>
          </section>
          <section id="endpoint">
            <h2>1. エンドポイント</h2>
            <dl class="endpoint">
              <dt>URL</dt><dd><code>POST https://recl.kigawa.net/mcp</code>(ローカル開発は <code>http://127.0.0.1:8080/mcp</code>)</dd>
              <dt>トランスポート</dt><dd>Streamable HTTP(ステートレス・JSON 応答、セッション/SSE なし)</dd>
              <dt>認証</dt><dd>Bearer トークン、または OAuth 2.0(OIDC JWT 検証)</dd>
              <dt>その他</dt><dd>GET/DELETE は 405、1 MiB 超の本文は 413、応答は <code>Cache-Control: no-store</code></dd>
            </dl>
            <p class="note">MCP は既定で無効です。サーバー側で <code>RECL_MCP_ENABLED=1</code> を設定するまで <code>/mcp</code> は 404 を返します。URL が異なるインスタンスでは適宜読み替えてください。</p>
          </section>
          <section id="server">
            <h2>2. サーバーを起動する(トークンモード)</h2>
            <table>
              <tr><th>環境変数</th><th>値と説明</th></tr>
              <tr><td><code>RECL_MCP_ENABLED</code></td><td><code>1</code> で有効化。未設定のままでは <code>/mcp</code> が 404 を返します</td></tr>
              <tr><td><code>RECL_MCP_AUTH</code></td><td><code>token</code>(既定)または <code>oidc</code></td></tr>
              <tr><td><code>RECL_MCP_TOKEN</code></td><td>token モードのみ。32 文字以上・空白なしのランダム ASCII トークン</td></tr>
              <tr><td><code>RECL_MCP_TENANT_ID</code></td><td>テナント ID(空白不可。Fortis は小文字の正規 ID が必要)</td></tr>
              <tr><td><code>RECL_MCP_OWNER_ID</code></td><td>token モードのみ。オーナー ID(空白不可)</td></tr>
              <tr><td><code>RECL_MCP_ALLOW_EPHEMERAL</code></td><td>メモリ格納モードで必須の <code>1</code>(再起動で Context が消失することの承認)</td></tr>
              <tr><td><code>RECL_STORAGE</code></td><td><code>memory</code>(既定)/ <code>fortis</code>(組み込み単ノード・永続化)/ <code>fortis-remote</code>(QUIC + mTLS)</td></tr>
            </table>
            <p class="note">OIDC モードでは <code>RECL_OIDC_ISSUER</code>(必須)のほか <code>RECL_OIDC_AUDIENCE</code>・<code>RECL_OIDC_REQUIRED_SCOPE</code>・<code>RECL_PUBLIC_URL</code> を追加で設定します。トークンはシークレット管理で供給し、ソースコードにコミットしないでください。詳細は <a href="https://github.com/kigawa-net/recl/blob/main/docs/mcp-http.md">docs/mcp-http.md</a> を参照。</p>
            <pre><code>${escapeHtml(startServer)}</code></pre>
          </section>
          <section id="clients">
            <h2>3. クライアントを接続する</h2>
            <h3>OpenCode — 事前登録クライアント(PKCE)</h3>
            <p class="note">DCR(自動クライアント登録)はループバック系リダイレクトに限り利用可能です。確実に接続するには事前登録クライアント <code>recl-opencode</code>(PKCE S256 強制、コールバックは <code>/connect/callback</code>)のクライアント ID を指定してください。</p>
            <pre><code>${escapeHtml(opencodeRemote)}</code></pre>
            <p class="note">設定後、OpenCode の <strong>設定 → Extensions → MCP → recl → Sign in</strong>（TUI では <code>/mcps</code> → recl → Sign in）でサインインします。ブラウザで Keycloak にログインすると <code>https://recl.kigawa.net/connect/callback</code> に戻り、認可コード付き URL が表示されます。それを OpenCode のサインイン画面の入力欄に貼り付けます。<a href="/connect">専用の接続ページ(/connect)</a> に手順とコピー用ボタンがあります。</p>
            <p class="note">専用スコープを要求する場合は <code>"scope": "openid recl:access"</code> のように指定します。旧バージョンの OpenCode では <code>mcp.recl</code> レイアウトを使用してください。</p>
            <h3>OpenCode — ローカル Bearer トークン</h3>
            <pre><code>${escapeHtml(opencodeLocal)}</code></pre>
            <p class="note">クライアントの環境に <code>RECL_MCP_TOKEN</code> を設定した状態で起動してください。</p>
            <h3>Claude Code — リモート HTTP(OAuth・推奨)</h3>
            <p class="note">Claude Code はリモート MCP を OAuth で自動接続します。初回接続時に DCR(動的クライアント登録)でループバック先を登録し、ブラウザで Keycloak(<code>user.kigawa.net</code> の <code>kigawa-net</code> レルム)にサインインします。DCR のループバック登録はこのレルムで許可済みです。</p>
            <pre><code>${escapeHtml(claudeRemote)}</code></pre>
            <p class="note"><code>/mcp</code> パネルから再認証・切断もできます。<code>claude mcp remove recl</code> で登録とトークンを削除します。</p>
            <h3>Claude Code — ローカル stdio(開発用ランチャー)</h3>
            <p class="note">先に <code>./gradlew :dev-mcp:installDist</code> でビルドします。プロジェクトルートの <code>.mcp.json</code> に以下を追加。開発専用でストレージはエフェメラル(終了時に消失)です。トークンは実値をコミットしないでください。</p>
            <pre><code>${escapeHtml(claudeStdio)}</code></pre>
            <h3>claude.ai — カスタムコネクタ</h3>
            <p class="note">claude.ai の「設定 → コネクタ → <strong>カスタムコネクタを追加</strong>」に <code>https://recl.kigawa.net/mcp</code> を入力して接続します。claude.ai は公開クライアントメタデータ(<code>https://claude.ai/oauth/mcp-oauth-client-metadata</code>)をクライアント ID として使いますが、この URL 形式のクライアントは Keycloak に<strong>事前登録済み</strong>です(2026-12-19 に認可リクエスト→ログイン→コールバックまで curl で実機確認)。あとはブラウザで kigawa-net レルムにサインインするだけです。</p>
            <h3>ChatGPT — カスタムコネクタ</h3>
            <p class="note">ChatGPT の「設定 → コネクタ → 詳細設定 → カスタムコネクタを追加」に <code>https://recl.kigawa.net/mcp</code> を入力します。ChatGPT は CIMD(Client ID Metadata Documents)で <code>chatgpt.com</code> 系のメタデータ URL をクライアント ID に使いますが、Keycloak 26.8.3-cimd1 が信頼ドメインとして検証します(<code>chatgpt.com</code> / <code>openai.com</code> / <code>oaistatic.com</code> 追加済み。2026-12-19 に ChatGPT 側の認可リクエスト到達まで実機確認)。</p>
            <p class="note">どのクライアントでも発行されるアクセストークンは <code>aud=recl</code> を持ち、recl の検証を通過します(realm デフォルトの <code>recl:audience</code> スコープ)。初回はブラウザで kigawa-net レルムのサインインが必要です。</p>
          </section>
          <section id="verify">
            <h2>4. 動作確認(curl)</h2>
            <pre><code>${escapeHtml(curlCheck)}</code></pre>
            <p class="note">JSON 応答が HTTP 200 で返り、<code>tools/list</code> でツール一覧が取得できれば接続完了です。</p>
          </section>
          <section id="tools">
            <h2>5. 提供ツール</h2>
            <table>
              <tr><th>ツール</th><th>説明</th></tr>
              <tr><td><code>save_context</code></td><td>決定・アーキテクチャ・制約・調査結果を Context として保存</td></tr>
              <tr><td><code>get_context</code></td><td>UUIDv7 の正確な ID で Context を取得</td></tr>
              <tr><td><code>get_pinned_contexts</code></td><td>pinned 指定された恒久ルールの Context を取得</td></tr>
              <tr><td><code>update_context</code></td><td>expectedContentRevision でガードした部分更新(古い Context は上書きで修正)</td></tr>
              <tr><td><code>search_context</code></td><td>未対応(Qdrant 未統合。<code>SEARCH_UNSUPPORTED</code> を返します)</td></tr>
            </table>
            <h3>プロンプト(ワンストロークで使わせる)</h3>
            <p class="note">クライアントは <code>prompts/list</code> で3つのプロンプトを取得し、Claude Code では <code>/recl:&lt;名前&gt;</code> のスラッシュコマンドとして表示されます。モデルに「どのツールをいつ呼ぶか」を確実に伝えるための誘導で、接続した AI が recl を積極的に使うようにします。</p>
            <table>
              <tr><th>プロンプト</th><th>効果</th></tr>
              <tr><td><code>recall-context</code></td><td>変更を提案する前に <code>get_pinned_contexts</code> を読み、pinned と衝突したら無視せず提示するよう指示</td></tr>
              <tr><td><code>record-decision</code></td><td>セッションで出た永続的な事実を <code>save_context</code> で1事実1 Context として保存するよう指示</td></tr>
              <tr><td><code>correct-context</code></td><td><code>get_context</code> → <code>update_context</code> の順で既存 Context を修正し、重複保存しないよう指示</td></tr>
            </table>
            <p class="note"><code>initialize</code> の <code>instructions</code> とツール説明にも同じ誘導(作業開始時に読み、決定が出たら書く)が入っているため、プロンプトをサポートしないクライアントでもモデルは使い方を知ります。</p>
          </section>
          <section id="limits">
            <h2>6. 制限事項</h2>
            <ul>
              <li>メモリモードでは再起動で Context と重複排除レコードが消失します。単ノードの永続化には <code>RECL_STORAGE=fortis</code>(組み込み Fortis)を使用します。</li>
              <li>token モードは共有トークンに対して単一の固定 Principal(テナント・オーナー)を付与します。テナントやオーナーはリクエスト引数で選択できません。</li>
              <li>OIDC JWT 検証は実装済みですが、本番の Keycloak/OpenCode 相互運用とレルムの audience/scope 設計は検証中です。</li>
              <li>pinned 予算は <code>title + summary + content</code> の文字数ヒューリスティックであり、モデルのトークナイザではありません。</li>
            </ul>
          </section>
          </main>
          <footer>
            <a href="/dashboard">ダッシュボード</a> · <a href="/health">ヘルスチェック</a> · <a href="https://github.com/kigawa-net/recl/blob/main/docs/mcp-http.md">MCP ドキュメント</a> · <a href="https://dev.opencode.ai/v2/docs/mcp-servers/">OpenCode MCP 設定</a> · <a href="https://www.keycloak.org/securing-apps/client-registration">Keycloak クライアント登録</a>
            <p>開発用 MVP。このページ自体は認証なしで配信されます。</p>
          </footer>
          <script>
            document.querySelectorAll('pre').forEach(function (pre) {
              const button = document.createElement('button');
              button.type = 'button';
              button.textContent = 'コピー';
              button.addEventListener('click', function () {
                navigator.clipboard.writeText(pre.querySelector('code').textContent).then(function () {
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
}
