# Remote Fortis storage

`:storage-fortis-remote` は Fortis の**公開 KV API**（Fortis `docs/kv-api-protocol.md`、
[kigawa-net/fortis#83](https://github.com/kigawa-net/fortis/pull/83)）に QUIC + mTLS で接続する
[StorageProvider](../core/src/main/kotlin/net/kigawa/recl/core/StorageProvider.kt)（id: `fortis-remote`）です。
recl と Fortis を**別プロセス / 別 Pod** に分離でき、Fortis を複数レプリカで動かす土台になります。

in-process 版は [fortis-inproc.md](fortis-inproc.md) を参照してください。

## 現状（2026-12-10。HA＋専用 namespace で稼働中）

| 項目 | 状態 |
| --- | --- |
| クライアント側（本モジュール） | ✅ 実装・契約テスト済み |
| プロトコル（Fortis 側） | ✅ `docs/kv-api-protocol.md` で確定 |
| **Fortis サーバのエントリポイント / デプロイ** | ✅ デプロイ済み（[fortis#84](https://github.com/kigawa-net/fortis/pull/84) の `:server` モジュール。kigawa-net-k8s の `fortis/` に StatefulSet × 3 / Service / PVC / ClusterIssuer 方式の内部 CA＋証明書。専用 namespace `kigawa-net-fortis`） |
| 本番の切り替え（`RECL_STORAGE=fortis-remote`）とデータ移行 | ✅ 完了（単一ノード → HA → 専用 namespace と2回移行。いずれも backup/restore で件数照合済み） |
| 認可 | サーバ側 allow-list のみ。namespace RBAC・証明書ローテーションは Fortis #34 |
| マルチレンジ / 複数 Group | ❌ 未対応（単一 Group 前提） |
| HA（複数 voters） | ✅ 3 voter で選出・複製を確認済み（[fortis#86](https://github.com/kigawa-net/fortis/pull/86)）。recl 側はノード一覧を複数指定 |

recl は本番で `RECL_STORAGE=fortis-remote` として別 namespace の Fortis に接続している。
残りは証明書ローテーションと namespace RBAC（Fortis #34）。

## 設定

| 環境変数 | 値 |
| --- | --- |
| `RECL_STORAGE` | `fortis-remote` |
| `RECL_FORTIS_NODES` | 必須。`nodeId=host:port,nodeId=host:port`（最初に繋ぐノードを `RECL_FORTIS_NODE_ID` で指定可、省略時は先頭） |
| `RECL_FORTIS_CA` | 必須。Fortis サーバのルート CA（PEM） |
| `RECL_FORTIS_CLIENT_CERT` | 必須。クライアント証明書（PEM、下記の SAN 必須） |
| `RECL_FORTIS_CLIENT_KEY` | 必須。**PKCS#8** の秘密鍵（PEM。暗号化鍵は未対応） |
| `RECL_FORTIS_NODE_ID` | 任意。最初に接続する nodeId |
| `RECL_FORTIS_CONNECT_TIMEOUT_MS` | 任意（既定 5000） |
| `RECL_FORTIS_REQUEST_TIMEOUT_MS` | 任意（既定 10000） |

`RECL_MCP_ALLOW_EPHEMERAL` は memory 専用なので、`fortis-remote` では不要です。

### 証明書の要件

- クライアント証明書は **SAN に `fortis://client/<principal>` を 1 つ**持つこと。
  サーバはこの principal を導出します（リクエストに載せた principal は無視します）。
  Raft peer 用の `fortis://raft/<nodeId>` SAN は KV クライアントとして使えません。
- クライアントはサーバ証明書を同じ CA で検証し、**接続先 nodeId と一致すること**を確認します。
  `NOT_LEADER` のリダイレクト先もこの照合を通ったノードだけを追います。
- `fortis-remote` の allow-list に載っていない principal は `PERMISSION_DENIED` になります。

## 挙動（recl の契約を壊さないための写像）

| リモートの結果 | `FortisKvPort` の結果 |
| --- | --- |
| 読み取り・scan・lookup が確定できない | `Unavailable` |
| 書き込みが `OutcomeUnknown`、接続・タイムアウト失敗 | `OutcomeUnknown`（同じ requestId で再送、または `lookup` で照合） |
| サーバが「まだ提案していない」と断言（NOT_LEADER / INVALID_ARGUMENT / PERMISSION_DENIED / UNAUTHENTICATED / VERSION） | `Unavailable` |
| `DigestMismatch` / `ReceiptExpiredOrUnknown` | そのまま（結果であってエラーではない） |

principal は証明書で固定されるため、port は **requestId に principal を前置**して
`(principal, requestId)` の受付記録がテナント跨ぎで衝突しないようにします（submit と lookup が
同じ変換）。長い requestId は SHA-256 で固定長に折りたたみます。

## バックアップ・運用

- データの正本は Fortis 側です。recl 側に永続状態はありません（再起動しても消えないのは Fortis の方）。
- 本番の Fortis は毎日 03:00 JST に CronJob（`fortis-backup-cj`）がダンプを取り、
  別 PVC（`fortis-backup-pvc`）に直近 7 世代を保存します。手順とダンプ形式は
  Fortis の [docs/backup.md](https://github.com/kigawa-net/fortis/blob/main/docs/backup.md) を参照。
  リストア試験は手動実行の `fortis-restore-test-cj` で行います（マニフェストは kigawa-net-k8s の `fortis/`。専用 namespace `kigawa-net-fortis` で稼働）。
- Fortis を単一ノードで動かす場合は [fortis-inproc.md](fortis-inproc.md) のバックアップ手順を参照。
