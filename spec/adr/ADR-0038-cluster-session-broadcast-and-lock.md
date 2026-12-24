# ADR-0038 · 多实例会话广播（Redis Pub/Sub）与分布式会话锁

- 状态：Accepted
- 日期：2026-12-24
- 相关：[团队协作会话](ADR-0034-team-collaboration-sessions.md)、[总体架构](../architecture/overview.md)、[安全与配置](../operations/security-and-config.md)

## 背景

`SessionEventHub` 与 ChatService 的 `synchronized (sessionLock)` 均为 JVM 内存态，ADR-0034 以单后端实例为部署前提；原「明确不纳入 rc.3」的多实例 Redis Pub/Sub 会话广播现纳入 rc.3。

## 决策

1. **集群事件总线**：`plugento.cluster.redis-url`（`PLUGENTO_CLUSTER_REDIS_URL`，空=单实例关闭）非空时启用 `ClusterEventBus`：基于 Lettuce Redis Pub/Sub，单频道 `plugento.cluster.channel`（默认 `plugento:session-events`）承载 `ClusterEnvelope`（`nodeId, sessionId, kind, event/update`）。本节点产生的会话事件与事件更新在投递本地订阅者后再发布到频道；节点忽略自己发出的消息，收到其他节点消息后投递本地订阅者（`SessionEventHub.deliverLocal` / `Subscriber.enqueueEventUpdate`）。
2. **分布式会话锁**：`ClusterLock.acquire(sessionId)` 用 Redis `SET NX PX` + 唯一 token，Lua 脚本按 token 校验释放；同线程重入计数；未启用集群时为无操作租赁，保留原有 JVM `synchronized` 作为进程内互斥。ChatService 的 3 处会话级临界区（发起 Run/排队推进、rewind/上下文变更等）以 `try (ClusterLock.Lease ignored = clusterLock.acquire(sessionId))` 包裹，锁值与续期/释放异常只记日志不吞业务错误。
3. **在场仍为节点内状态**：`presence.updated` 只在当前节点连接范围内统计；多实例下在场数为本节点视角，跨节点在线汇总不在本期范围。

## 后果（正面 / 代价 / 约束）

- 正面：多后端实例部署时同一会话的 Chat 消息/编辑撤回事件可跨节点实时到达，单写者队列跨节点串行。
- 代价：需要 Redis 高可用；Redis 故障期间跨节点广播丢失（本地仍正常），锁获取失败按无锁降级需运维告警；锁 TTL 30s、获取等待上限 10s，未做自动续期（临界区为短事务/异步启动）。
- 约束：`PLUGENTO_CLUSTER_REDIS_URL` 只写环境变量名与占位，不写入仓库；单实例默认保持零依赖。

## 备选方案与否决原因

- 直接依赖 Redis 做全部会话锁（去掉 JVM synchronized）：保留双层锁便于单实例零依赖与本地快速失败，Redis 故障不阻塞单机。
- 数据库行锁：会与现有 MySQL 连接和重试策略耦合，且事件广播仍需消息通道。

## 参考

- `backend/plugento-kernel/.../cluster/ClusterEventBus.java`、`ClusterLock.java`
