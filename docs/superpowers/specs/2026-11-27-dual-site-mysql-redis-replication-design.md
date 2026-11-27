# 双节点 MySQL/Redis 主从与异地应用部署设计

**日期：** 2026-11-27

**状态：** 已确认，待实施计划

**生产主节点：** `13.222.19.112`（私网 `172.31.4.88`，`us-east-1a`）

**异地节点：** `16.56.64.155`（私网 `172.31.106.17`，`us-east-1-bog-1a`）

## 1. 目标

在不停止、不重启 `13.222.19.112` 现有应用、MySQL、Redis 和 ClickHouse 服务的前提下，在 `16.56.64.155` 部署同版本应用、MySQL 只读副本和 Redis 只读副本。

部署后只有 `13.222.19.112` 接受数据库与 Redis 写入。异地应用的普通只读数据库查询可使用本地副本；写入、事务内查询和写后回读必须访问主节点。Redis 登录状态、验证码、会话、缓存写入和分布式锁访问主节点，仅明确允许短暂延迟的缓存读取可使用本地副本。异地应用暂时通过加密通道访问主节点 ClickHouse。

## 2. 非目标

- 不配置 MySQL 双主或环形复制。
- 不允许 Redis 副本接受写入。
- 不在本次部署中自动切换主从角色。
- 不修改现有生产域名流量。
- 不在异地节点部署 ClickHouse 副本。
- 不把 MySQL/Redis 复制当作文件上传或附件同步方案。
- 不把数据库副本当作备份；备份与恢复演练仍需独立建设。

## 3. 已确认现状

### 3.1 主节点

- Ubuntu 26.04.1 LTS，8 vCPU，约 16 GB 内存，96 GB 根盘。
- Docker 29.9.3、Docker Compose 5.7.0。
- 当前应用发布：`20261126T103520Z-6f4bb1d21801`。
- MySQL 8.0.46：`server_id=1`、`log_bin=ON`、`binlog_format=ROW`、`gtid_mode=OFF`。
- 业务库 `jeecg-boot`：198 张表，约 61.1 MB。
- Redis 7.2.17：主节点、AOF 开启、63 个键，当前无副本。
- MySQL 与 Redis 仅绑定主机回环地址；ClickHouse HTTP 当前发布在宿主机 `18123`。

### 3.2 异地节点

- Ubuntu 26.04.1 LTS，8 vCPU，约 16 GB 内存，96 GB 根盘。
- 尚未安装 Docker、Java 或 Nginx，业务目录为空。
- 能连接主节点 SSH；MySQL/Redis 因主节点仅绑定回环地址而不能直接连接。
- 两台实例属于同一个 AWS Region，但异地节点位于波哥大 Local Zone，链路按跨地域链路处理。

## 4. 拓扑

```text
用户
 ├─ 当前生产域名 ───────────────> 13.222.19.112 应用
 │                                  ├─ 127.0.0.1:3306  MySQL 主库
 │                                  ├─ 127.0.0.1:6379  Redis 主节点
 │                                  └─ 127.0.0.1:18123 ClickHouse
 │
 └─ 异地验收入口（暂不接生产域名）> 16.56.64.155 应用
                                    ├─ 127.0.0.1:3306  MySQL 只读副本
                                    ├─ 127.0.0.1:6379  Redis 只读副本
                                    ├─ 127.0.0.1:13306 SSH 隧道 → 主 MySQL
                                    ├─ 127.0.0.1:16379 SSH 隧道 → 主 Redis
                                    └─ 127.0.0.1:18123 SSH 隧道 → 主 ClickHouse
```

复制方向固定为：

```text
13.222.19.112 MySQL  ──binlog──> 16.56.64.155 MySQL
13.222.19.112 Redis  ──异步流──> 16.56.64.155 Redis
```

## 5. 加密传输设计

### 5.1 专用隧道身份

异地节点生成独立 Ed25519 隧道密钥。不得把当前运维 RSA 私钥复制到服务器。主节点为隧道创建独立低权限账号，并在 `authorized_keys` 中限制该密钥：

- 仅允许 TCP 端口转发。
- 仅允许目标 `127.0.0.1:3306`、`127.0.0.1:6379` 和 `127.0.0.1:18123`。
- 禁止 PTY、X11、Agent 转发、用户启动脚本和任意交互式命令。
- 隧道密钥文件仅所属系统账号可读。

### 5.2 本地端口

异地节点通过 systemd 常驻 SSH 连接：

- `127.0.0.1:13306` 转发至主节点 `127.0.0.1:3306`。
- `127.0.0.1:16379` 转发至主节点 `127.0.0.1:6379`。
- `127.0.0.1:18123` 转发至主节点 `127.0.0.1:18123`。

systemd 配置必须启用连接失败即退出、服务自动重启、ServerAlive 检测和启动顺序约束。隧道端口只绑定回环地址，不通过安全组或公网暴露。

该设计不改变主节点现有 Docker 端口映射，因此不需要重建或重启主节点容器。

## 6. MySQL 复制设计

### 6.1 复制模式

保持主节点当前 `gtid_mode=OFF`，使用 MySQL 8.0 文件/位点异步复制，避免为了启用 GTID 重启现有主库。

主节点新增专用复制账号，来源表现为 SSH 服务在主机回环地址发起的连接。复制账号仅获得复制所需权限，不复用应用账号或 root。

异地 MySQL 固定使用与主节点相同的 `8.0.46` 版本，并设置：

```text
server-id=2
read-only=ON
super-read-only=ON
relay-log-recovery=ON
skip-replica-start=ON（仅初始化期间）
```

首次同步与验收通过后必须移除 `skip-replica-start` 或明确设置为 `OFF`，随后重启异地 MySQL 容器验证复制线程能够自动恢复。该重启只发生在尚未接入生产流量的异地节点，不影响主节点。

异地 MySQL 只监听 `127.0.0.1:3306`。应用和运维均不得从公网直接访问该端口。

### 6.2 不停机初始化

1. 记录主节点应用、MySQL 和 Redis 的部署前健康基线。
2. 在主库创建复制账号，不修改主库启动参数。
3. 使用 `mysqldump --single-transaction --source-data=2` 导出 `jeecg-boot`，包含例程、事件、触发器和二进制字段。
4. 在低流量时段执行快照；不停止应用或 MySQL。若获取初始坐标出现不可接受的锁等待，立即取消导出，不影响现有服务，再调整时间窗口。
5. 通过加密通道把快照导入异地 MySQL。
6. 从快照取得主库 binlog 文件与位置，配置 `CHANGE REPLICATION SOURCE TO`，源地址为 `127.0.0.1:13306`。
7. 启动复制线程，确认 IO/SQL 线程正常且无错误。
8. 保持 `read_only` 和 `super_read_only`，并验证异地节点直接写入被拒绝。
9. 取消 `skip-replica-start`，重启异地 MySQL 容器并确认复制线程自动恢复。

主节点 binlog 当前保留七天。复制中断必须告警；若所需 binlog 已被清理，重新创建一致性快照，不跳过丢失事务强行续接。

### 6.3 数据库读写路由

异地应用配置两个数据源：

```text
master  = jdbc:mysql://127.0.0.1:13306/jeecg-boot
replica = jdbc:mysql://127.0.0.1:3306/jeecg-boot
```

路由采用“主库默认、只读显式”的安全模型：

- 未明确标记的方法使用 `master`。
- INSERT、UPDATE、DELETE、DDL 使用 `master`。
- 事务内所有查询使用 `master`。
- 写入后的回读使用 `master`。
- 登录、权限、编号生成和其他强一致查询使用 `master`。
- 仅经过审查且明确标记为只读的方法使用 `replica`。
- 复制线程异常、延迟超过阈值或隧道状态异常时，副本读取关闭并回退到 `master`。

现有项目的动态数据源依赖本身不会按 SQL 类型自动切换。实施需要新增受控的只读路由机制，并对纳入本地读取的服务方法进行显式标记；不使用按 SQL 文本猜测读写的透明代理。

## 7. Redis 复制设计

### 7.1 副本配置

异地 Redis 使用与主节点相同的 `7.2.17` 版本，监听 `127.0.0.1:6379`，通过 `127.0.0.1:16379` 复制主 Redis：

```text
replicaof 127.0.0.1 16379
masterauth <通过受保护配置注入，不写入仓库>
replica-read-only yes
replica-serve-stale-data no
appendonly yes
```

副本使用与应用读取身份兼容的 ACL，但复制凭证、应用凭证和运维凭证按最小权限分别保存。凭证不进入 Git、日志或命令输出。

不在主 Redis 设置会因异地副本离线而停止主节点写入的强制最小副本条件，避免异地链路故障影响当前生产写可用性。

### 7.2 Redis 访问路由

由于 Redis 复制是异步的，默认 RedisTemplate、登录令牌、验证码、会话、缓存写入、缓存失效和 Redisson 分布式锁均访问主 Redis：

```text
primary Redis = 127.0.0.1:16379
```

另建只读 Redis 客户端连接本地副本：

```text
replica Redis = 127.0.0.1:6379
```

只读客户端仅用于明确允许短暂延迟且不会触发缓存回填的查询。写后回读和所有安全状态读取继续使用主 Redis。若复制链路断开，本地副本因 `replica-serve-stale-data no` 拒绝提供陈旧数据，应用回退主 Redis。

## 8. ClickHouse

异地节点不部署 ClickHouse。应用使用：

```text
http://127.0.0.1:18123
```

该端口由 SSH 隧道转发至主节点现有 ClickHouse。ClickHouse 账号继续使用现有最小权限账号，凭证通过异地应用的受保护环境文件注入。

## 9. 异地应用部署

异地节点安装 Docker Engine 和 Compose 插件，复用当前生产 Docker 化部署结构：

- `/opt/src/unifiedAdminSystem`：与主节点当前发布对应的源码。
- `/opt/unifiedAdminSystem`：应用 Compose、配置、发布目录和数据目录。
- `/opt/middleware`：MySQL/Redis 副本 Compose、配置和数据目录。

异地应用发布版本必须与主节点当前生产发布 `20261126T103520Z-6f4bb1d21801` 对应。读写路由属于异地部署所需的受控增量；构建产物需记录源码提交、校验和、构建时间和配置版本。

前端、后端和 Nginx 均启动并通过 IP 或临时验收入口验证，但不修改当前生产域名。公网只开放业务入口所需端口和受限 SSH；MySQL、Redis、ClickHouse、Java 后端端口均只监听回环地址。

## 10. 验收

### 10.1 主节点零中断

- 实施前后现有公网首页、验证码和后端健康检查连续成功。
- 主节点应用、MySQL、Redis 和 ClickHouse 容器没有重启或重新创建。
- 主节点现有应用继续使用本机 MySQL/Redis，不改连接路径。

### 10.2 MySQL

- `Replica_IO_Running=Yes`。
- `Replica_SQL_Running=Yes`。
- `Last_IO_Error` 与 `Last_SQL_Error` 为空。
- 主库写入带唯一标识的验收记录后，从库在允许延迟内读到相同记录。
- 从库直接写入被 `super_read_only` 拒绝。
- 异地应用的显式只读查询能够证明确实由副本执行。
- 写请求、事务查询和写后回读能够证明确实由主库执行。

### 10.3 Redis

- 主节点 `connected_slaves=1`。
- 异地节点 `role:slave` 且 `master_link_status:up`。
- 主节点写入唯一验收键后，异地副本能够读取相同值和 TTL。
- 异地副本执行写命令返回 `READONLY`。
- 登录、验证码、令牌、缓存写入和 Redisson 锁在异地应用上正常，并可证明访问主 Redis。
- 人工中断复制链路时，本地副本不继续提供陈旧数据，应用回退主 Redis。

### 10.4 ClickHouse 和应用

- 异地后端通过隧道完成 ClickHouse健康与受限查询。
- 前端静态资源、深层路由、验证码、登录、菜单、读查询、写操作和写后回读通过。
- 未认证接口、注册入口和生产禁用入口保持现有安全行为。

## 11. 监控与告警

至少监控：

- SSH 隧道 systemd 状态和三个本地转发端口。
- MySQL IO/SQL 线程、复制错误、延迟和主库 binlog 磁盘占用。
- Redis 主从链路、复制 offset 差、全量/部分同步次数和持久化状态。
- 两台机器 CPU、内存、磁盘、容器健康和时间同步。
- 异地应用主库回退次数、只读副本调用失败率和业务错误率。

告警不得包含数据库、Redis、ClickHouse 或 SSH 凭证。

## 12. 故障处理与人工提升

两数据节点不具备安全多数派，不执行自动主从提升。

只有在确认原主节点已被隔离、无法继续接受写入后，才允许人工提升异地节点：

1. 停止向原主节点分配新业务流量并实施写隔离。
2. 检查并尽量等待 MySQL relay log 应用完成，记录可能的数据损失窗口。
3. 停止 MySQL 复制、清理复制关系并解除 `super_read_only/read_only`。
4. Redis 执行 `REPLICAOF NO ONE`，确认角色变为主节点。
5. 将异地应用的主连接切换至本机 MySQL/Redis。
6. 完成登录、写入、权限、缓存、锁和统计验收后，再切换域名流量。
7. 原主节点恢复后不得直接开放写入；必须作为新副本重新初始化或按已审核的数据合并方案处理。

该流程优先避免脑裂。若未来要求自动故障转移，需要至少增加一个独立仲裁节点，并分别设计 Redis Sentinel 和 MySQL 故障转移控制面。

## 13. 回退

域名流量尚未切换时，异地部署回退不影响当前生产：

1. 停止异地前后端入口。
2. 停止异地 MySQL/Redis 复制线程和 SSH 隧道。
3. 删除主节点专用复制账号并移除受限隧道公钥。
4. 保留异地数据目录和实施日志供审计，不自动递归删除。
5. 再次验证主节点公网入口和全部现有容器健康。

主节点不需要回滚 Compose 或应用发布，因为本设计不修改其现有容器配置和发布版本。

## 14. 后续域名调度前置条件

在把生产域名流量调度到两个节点前，还必须完成：

- 异地节点有效 TLS 证书及续期。
- 带健康检查的地理 DNS 或负载均衡策略。
- 文件上传迁移到对象存储或建立明确的跨节点文件同步方案。
- 用户跨节点访问时的登录状态、写后读一致性和故障回退演练。
- 明确的 RPO、RTO、人工提升负责人和操作审计。

未完成这些前置条件时，异地节点只作为已部署并持续同步的验收/备用节点，不承接生产域名流量。

## 15. 官方依据

- MySQL 8.0 Replication：<https://dev.mysql.com/doc/refman/8.0/en/replication.html>
- MySQL 设置副本：<https://dev.mysql.com/doc/refman/8.0/en/replication-setup-replicas.html>
- MySQL mysqldump：<https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html>
- MySQL 双向复制限制：<https://dev.mysql.com/doc/refman/8.0/en/faqs-replication.html>
- Redis Replication：<https://redis.io/docs/latest/manual/replication/>
- Redis READONLY：<https://redis.io/docs/latest/develop/reference/errors/common/readonly/>
- Redis Sentinel：<https://redis.io/docs/latest/management/sentinel/>
