package net.kigawa.recl.storage.fortis.remote

import kotlinx.coroutines.runBlocking
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import net.kigawa.fortis.raft.kv.KvNodeResolver
import net.kigawa.fortis.raft.kv.NettyQuicKvClient
import net.kigawa.fortis.raft.transport.RaftPeerAddress
import net.kigawa.recl.core.OpenedStorage
import net.kigawa.recl.core.StorageProvider
import net.kigawa.recl.storage.fortis.FortisContextStorage

/**
 * リモートの Fortis KV API に接続する [StorageProvider]（id: `fortis-remote`）。
 *
 * 必須設定:
 * - `nodes`: `nodeId=host:port,nodeId=host:port` 形式のノード一覧
 * - `ca`: Fortis サーバのルート CA（PEM）
 * - `cert`: クライアント証明書（PEM、`fortis://client/<principal>` SAN 付き）
 * - `key`: PKCS#8 秘密鍵（PEM）
 *
 * 任意: `nodeId`（最初に繋ぐノード。省略時は `nodes` の先頭）、`connectTimeoutMs`（既定 5000）、
 * `requestTimeoutMs`（既定 10000）。
 *
 * このモードでも**サーバ側は単一 Raft Group を前提**とする。複数 Group のルーティングは Fortis 側の未完成要素。
 */
class FortisRemoteStorageProvider : StorageProvider {
    override val id: String = "fortis-remote"

    override fun open(settings: Map<String, String>): OpenedStorage {
        val nodes = parseNodes(settings["nodes"] ?: throw IllegalArgumentException("nodes is required"))
        val nodeId = settings["nodeId"]?.takeIf { it.isNotBlank() } ?: nodes.keys.first()
        require(nodeId in nodes) { "nodeId $nodeId is not listed in nodes" }

        val tls = FortisRemoteTls.tlsConfig(
            caPath = settings["ca"] ?: throw IllegalArgumentException("ca is required"),
            certificatePath = settings["cert"] ?: throw IllegalArgumentException("cert is required"),
            privateKeyPath = settings["key"] ?: throw IllegalArgumentException("key is required"),
        )
        val connectTimeout = settings.duration("connectTimeoutMs", 5_000.milliseconds)
        val requestTimeout = settings.duration("requestTimeoutMs", 10_000.milliseconds)

        val client = NettyQuicKvClient(
            KvNodeResolver { id -> nodes[id] ?: throw IllegalArgumentException("unknown Fortis node: $id") },
            tls,
            connectTimeout = connectTimeout,
            requestTimeout = requestTimeout,
        )
        val port = FortisRemoteKvPort(client, nodeId, requestTimeout)
        return OpenedStorage(
            storage = FortisContextStorage(port),
            mode = "fortis-remote (network, single-group)",
            onClose = { runBlocking { client.close() } },
        )
    }

    private fun parseNodes(spec: String): Map<String, RaftPeerAddress> {
        val nodes = spec.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .associate { entry ->
                val parts = entry.split('=', limit = 2)
                require(parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                    "nodes must be nodeId=host:port pairs separated by commas: $entry"
                }
                val address = parts[1]
                val separator = address.lastIndexOf(':')
                require(separator > 0 && separator < address.length - 1) {
                    "node address must be host:port: $address"
                }
                val port = address.substring(separator + 1).toIntOrNull()
                require(port != null && port in 1..65535) { "invalid port in node address: $address" }
                parts[0] to RaftPeerAddress(address.substring(0, separator), port)
            }
        require(nodes.isNotEmpty()) { "nodes must list at least one node" }
        require(nodes.values.map { it.host to it.port }.distinct().size == nodes.size) {
            "nodes must not contain duplicate addresses"
        }
        return nodes
    }

    private fun Map<String, String>.duration(key: String, default: Duration): Duration {
        val raw = this[key] ?: return default
        val millis = raw.toLongOrNull()?.takeIf { it > 0 }
            ?: throw IllegalArgumentException("$key must be a positive integer (milliseconds): $raw")
        return millis.milliseconds
    }
}
