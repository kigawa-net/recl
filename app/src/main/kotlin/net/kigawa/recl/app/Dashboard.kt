package net.kigawa.recl.app

import com.sun.net.httpserver.HttpExchange
import net.kigawa.recl.core.ContextStorage
import net.kigawa.recl.core.EnumerationResult
import net.kigawa.recl.core.ContextAggregate
import net.kigawa.recl.core.ReadResult
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicLong

/** Read-only MVP dashboard. Module states describe launcher wiring, not dependency health checks. */
internal class Dashboard(
    private val mcpEnabled: Boolean = false,
    private val mcpStorageMode: String? = null,
    private val storage: ContextStorage? = null,
    private val tenantId: String = "default",
) {
    private val createdAt = System.nanoTime()
    private val requestCount = AtomicLong()

    fun recordRequest() {
        requestCount.incrementAndGet()
    }

    fun page(exchange: HttpExchange) = handle(exchange, "/dashboard", "text/html") { Response(html()) }

    fun metrics(exchange: HttpExchange) = handle(exchange, "/dashboard/api/metrics", "application/json") { Response(json()) }

    fun contextDetailJson(exchange: HttpExchange) {
        val prefix = "/dashboard/api/contexts/"
        val path = exchange.requestURI.path
        handle(exchange, if (path.startsWith(prefix)) path else prefix, "application/json") {
            val contextId = path.removePrefix(prefix)
            if (contextId.isEmpty() || '/' in contextId) {
                return@handle Response("{\"error\":\"not_found\"}", 404)
            }
            val result = try {
                storage?.get(tenantId, contextId)
            } catch (_: UnsupportedOperationException) {
                ReadResult.NotFound
            }
            when (result) {
                is ReadResult.Found -> Response(contextJson(result.stored.value, includeDetail = true))
                ReadResult.Unavailable -> Response("{\"error\":\"storage_unavailable\"}", 503)
                ReadResult.NotFound, null -> Response("{\"error\":\"not_found\"}", 404)
            }
        }
    }

    fun contexts(exchange: HttpExchange) = handle(exchange, "/dashboard/contexts", "application/json") {
        val query = exchange.requestURI.rawQuery.orEmpty().split('&').associate { part ->
            val pair = part.split('=', limit = 2)
            URLDecoder.decode(pair[0], Charsets.UTF_8) to
                URLDecoder.decode(pair.getOrElse(1) { "" }, Charsets.UTF_8)
        }
        val search = query["search"].orEmpty()
        val status = query["status"].orEmpty()
        val contexts = when (val result = storage?.enumerateTenant(tenantId, 10_000)) {
            is EnumerationResult.Complete -> result.contexts.map { it.value }
            null, EnumerationResult.Unsupported -> emptyList()
            EnumerationResult.Unavailable -> return@handle Response("{\"error\":\"storage_unavailable\"}", 503)
            EnumerationResult.TooLarge -> return@handle Response("{\"error\":\"too_many_contexts\"}", 503)
        }
        Response(contexts.filter { context ->
            (status.isEmpty() || context.status.name == status) &&
                (search.isEmpty() || listOf(context.id, context.title, context.summary, context.content, context.ownerId)
                    .any { it.contains(search, ignoreCase = true) })
        }.joinToString(prefix = "[", postfix = "]") { contextJson(it) })
    }

    fun contextDetail(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        handle(exchange, if (path.startsWith("/dashboard/contexts/")) path else "/dashboard/contexts/", "text/html") {
            val contextId = path.removePrefix("/dashboard/contexts/")
            when (val result = storage?.get(tenantId, contextId)) {
                is ReadResult.Found -> Response(detailHtml(result.stored.value))
                ReadResult.Unavailable -> Response(detailPage("取得失敗", "<p>ストレージを利用できません。</p>"), 503)
                else -> Response(detailPage("Context が見つかりません", "<p>指定された Context は存在しません。</p>"), 404)
            }
        }
    }

    private data class Response(val body: String, val status: Int = 200)

    private fun handle(exchange: HttpExchange, path: String, contentType: String, body: () -> Response) {
        exchange.use {
            val status: Int
            val response: String
            val type: String
            if (exchange.requestURI.path != path) {
                status = 404
                response = "{\"error\":\"not_found\"}"
                type = "application/json"
            } else if (exchange.requestMethod != "GET" && exchange.requestMethod != "HEAD") {
                status = 405
                response = "{\"error\":\"method_not_allowed\"}"
                type = "application/json"
                exchange.responseHeaders.set("Allow", "GET, HEAD")
            } else {
                val result = body()
                status = result.status
                response = result.body
                type = contentType
            }
            val bytes = response.toByteArray(Charsets.UTF_8)
            val head = exchange.requestMethod == "HEAD"
            exchange.responseHeaders.set("Content-Type", "$type; charset=utf-8")
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.sendResponseHeaders(status, if (head) -1 else bytes.size.toLong())
            if (!head) exchange.responseBody.use { it.write(bytes) }
        }
    }

    private fun contextJson(context: ContextAggregate, includeDetail: Boolean = false): String = with(context) {
        val detail = if (includeDetail) {
            val scopesJson = scopes.joinToString(prefix = "[", postfix = "]", transform = ::quote)
            ""","content":${quote(content)},"scopes":$scopesJson"""
        } else {
            ""
        }
        """{"id":${quote(id)},"kind":${quote(kind.name)},"status":${quote(status.name)},"title":${quote(title)},"summary":${quote(summary)},"ownerId":${quote(ownerId)},"sensitivity":${quote(sensitivity.name)},"validFromEpochMillis":$validFromEpochMillis,"validUntilEpochMillis":$validUntilEpochMillis,"contentRevision":$contentRevision,"pinned":$pinned$detail}"""
    }

    private fun escapeHtml(value: String): String = value.replace("&", "&amp;")
        .replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private fun detailPage(title: String, body: String): String = """
        <!doctype html>
        <html lang="ja">
        <head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
        <title>${escapeHtml(title)} - recl</title>
        <style>body { font-family: system-ui, sans-serif; max-width: 1040px; margin: auto; padding: 20px; }
        dd { margin-bottom: 12px; white-space: pre-wrap; overflow-wrap: anywhere; }</style></head>
        <body><nav><a href="/dashboard">ダッシュボードに戻る</a></nav>
        <h1>${escapeHtml(title)}</h1>$body</body></html>
    """.trimIndent()

    private fun detailHtml(context: ContextAggregate): String = with(context) {
        val fields = listOf(
            "ID" to id, "種別" to kind.name, "ステータス" to status.name, "所有者" to ownerId,
            "サマリー" to summary, "内容" to content, "スコープ" to scopes.joinToString(", "),
            "機密度" to sensitivity.name, "有効開始日時 (Unix ミリ秒)" to (validFromEpochMillis?.toString() ?: "指定なし"),
            "有効終了日時 (Unix ミリ秒)" to (validUntilEpochMillis?.toString() ?: "指定なし"),
            "リビジョン" to contentRevision.toString(), "固定" to pinned.toString(),
        )
        detailPage(title, fields.joinToString(prefix = "<dl>", postfix = "</dl>", separator = "") { (label, value) ->
            "<dt>${escapeHtml(label)}</dt><dd>${escapeHtml(value)}</dd>"
        })
    }

    private fun recordCount(): Int? = when (val result = storage?.enumerateTenant(tenantId, 10_000)) {
        is EnumerationResult.Complete -> result.contexts.size
        else -> null
    }

    private fun json(): String = """
        {
          "status": "ok",
          "uptimeSeconds": ${(System.nanoTime() - createdAt) / 1_000_000_000},
          "requestCount": ${requestCount.get()},
          "recordCount": ${recordCount()?.toString() ?: "null"},
          "system": {
            "javaVersion": ${quote(System.getProperty("java.version"))},
            "osName": ${quote(System.getProperty("os.name"))},
            "availableProcessors": ${Runtime.getRuntime().availableProcessors()}
          },
          "modules": {
            "http": "running",
            "contextApi": "disabled",
            "fortis": "not_configured",
            "qdrant": "not_configured",
            "mcp": "${if (mcpEnabled) "running" else "not_configured"}",
            "mcpStorage": ${quote(if (mcpEnabled) mcpStorageMode ?: "not_configured" else "not_configured")}
          }
        }
    """.trimIndent()

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                in '\u0000'..'\u001f' -> append("\\u" + char.code.toString(16).padStart(4, '0'))
                else -> append(char)
            }
        }
        append('"')
    }

    private fun html(): String = """
        <!doctype html>
        <html lang="ja">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <title>recl 管理ダッシュボード</title>
          <style>
            * { box-sizing: border-box; }
            body { font-family: system-ui, sans-serif; max-width: 1040px; margin: 0 auto; padding: 16px 20px; background: #f5f7fa; color: #172033; font-size: 14px; }
            header { display: flex; align-items: baseline; flex-wrap: wrap; gap: 4px 16px; margin-bottom: 12px; }
            h1 { font-size: 1.5rem; margin: 0; }
            header p { margin: 0; color: #526078; }
            nav { margin-bottom: 12px; }
            .dashboard { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
            section { background: white; padding: 14px 16px; border-radius: 8px; min-width: 0; }
            section h2 { font-size: 1.05rem; margin: 0 0 10px; }
            .service { grid-column: 1 / -1; }
            .stats { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
            .stat { padding: 8px 12px; background: #f5f7fa; border-radius: 6px; }
            .stat-label { color: #526078; }
            .stat-value { display: block; font-size: 1.25rem; font-weight: 650; }
            dl { display: grid; grid-template-columns: minmax(100px, 0.8fr) minmax(0, 1.2fr); gap: 5px 10px; margin: 0; }
            dt { font-weight: 600; }
            dd { margin: 0; overflow-wrap: anywhere; }
            .note { margin: 10px 0 0; color: #526078; font-size: .85rem; }
            #status { margin: 0 0 8px; }
            a { color: #155bb5; }
            button { margin-top: 12px; padding: 6px 12px; cursor: pointer; }
            @media (max-width: 620px) {
              body { padding: 12px; }
              .dashboard { grid-template-columns: 1fr; }
              .service { grid-column: auto; }
              .stats { gap: 8px; }
              section { padding: 12px; }
            }
          </style>
        </head>
        <body>
          <header><h1>recl 管理ダッシュボード</h1><p>開発用 MVP・読み取り専用（認証なし、プロダクション非対応）</p></header>
          <nav><a href="/">MCP 設定ガイド</a> · <a href="/health">ヘルスチェック</a> · <a href="/dashboard/api/metrics">JSON メトリクス</a></nav>
          <main class="dashboard">
          <section class="service">
            <h2>サービスステータス</h2>
            <p id="status" role="status">取得中…</p>
            <div class="stats">
              <div class="stat"><span class="stat-label">稼働時間</span><strong class="stat-value" id="uptime">—</strong></div>
              <div class="stat"><span class="stat-label">HTTP リクエスト数</span><strong class="stat-value" id="requests">—</strong></div>
            </div>
            <p class="note">リクエスト数は全パス・全メソッドを含み、この画面からの取得も加算します。</p>
          </section>
          <section><h2>システム情報</h2><dl id="system"></dl></section>
          <section class="service">
            <h2>記録されたコンテキスト</h2>
            <div class="stat"><span class="stat-label">レコード件数</span><strong class="stat-value" id="recordCount">—</strong></div>
            <form id="contextFilters">
              <label>検索 <input name="search" type="search"></label>
              <label>ステータス <select name="status">
                <option value="">すべて</option><option>PROPOSED</option><option>CONFIRMED</option><option>ARCHIVED</option>
              </select></label>
              <button type="submit">絞り込み</button>
            </form>
            <p id="contextStatus" role="status"></p>
            <ul id="contexts"></ul>
          </section>
          <section>
            <h2>モジュール状態</h2>
            <p class="note">起動構成の表示です（外部サービスのヘルスチェックなし）。</p>
            <dl id="modules"></dl>
          </section>
          </main>
          <button id="refresh" type="button">更新</button>
          <script>
            async function refreshContexts() {
              const list = document.getElementById('contexts');
              const status = document.getElementById('contextStatus');
              status.textContent = '取得中…';
              list.replaceChildren();
              try {
                const query = new URLSearchParams(new FormData(document.getElementById('contextFilters')));
                const response = await fetch('/dashboard/contexts?' + query, { cache: 'no-store' });
                if (!response.ok) throw new Error('HTTP ' + response.status);
                const contexts = await response.json();
                for (const context of contexts) {
                  const item = document.createElement('li');
                  const link = document.createElement('a');
                  link.href = '/dashboard/contexts/' + encodeURIComponent(context.id);
                  link.textContent = context.title || context.id;
                  item.append(link, ' (' + context.kind + ' / ' + context.status + ') ' + context.summary);
                  list.append(item);
                }
                status.textContent = contexts.length ? contexts.length + ' 件を表示' : '該当する Context はありません。';
              } catch (error) {
                status.textContent = '一覧取得失敗: ' + error.message;
              }
            }
            document.getElementById('contextFilters').addEventListener('submit', event => {
              event.preventDefault();
              refreshContexts();
            });
            function renderDetails(id, values) {
              const list = document.getElementById(id);
              list.replaceChildren();
              for (const [key, value] of Object.entries(values)) {
                const term = document.createElement('dt');
                const detail = document.createElement('dd');
                term.textContent = key;
                detail.textContent = value;
                list.append(term, detail);
              }
            }
            async function refresh() {
              const button = document.getElementById('refresh');
              button.disabled = true;
              try {
                const response = await fetch('/dashboard/api/metrics', { cache: 'no-store' });
                if (!response.ok) throw new Error('HTTP ' + response.status);
                const metrics = await response.json();
                document.getElementById('uptime').textContent = metrics.uptimeSeconds + ' 秒';
                document.getElementById('requests').textContent = metrics.requestCount;
                document.getElementById('recordCount').textContent = metrics.recordCount == null ? '—' : metrics.recordCount;
                renderDetails('system', metrics.system);
                renderDetails('modules', metrics.modules);
                document.getElementById('status').textContent = 'HTTP サービス稼働中 (' + metrics.status + ')';
              } catch (error) {
                document.getElementById('status').textContent = 'メトリクス取得失敗: ' + error.message;
              } finally {
                button.disabled = false;
              }
              await refreshContexts();
            }
            document.getElementById('refresh').addEventListener('click', refresh);
            refresh();
          </script>
        </body>
        </html>
    """.trimIndent()
}
