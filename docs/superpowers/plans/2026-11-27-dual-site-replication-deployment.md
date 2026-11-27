# Dual-Site MySQL/Redis Replication Deployment Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Keep `13.222.19.112` online while deploying the same application on `16.56.64.155`, adding a read-only MySQL replica, a read-only Redis replica, encrypted access to primary services, and explicit safe local-read routing.

**Architecture:** The existing node remains the only writer. A restricted SSH tunnel from the Bogotá Local Zone node exposes the primary MySQL, Redis, and ClickHouse only on target-loopback ports. MySQL uses file/position replication because the source currently has GTID disabled; Redis uses standard asynchronous replication. The application defaults to the primary datasource and opts reviewed read-only methods into the local replica with dynamic-datasource `@DS("replica")`.

**Tech Stack:** Ubuntu 26.04, Docker Engine/Compose, MySQL 8.0.46, Redis 7.2.17, OpenSSH/systemd, Spring Boot 4, dynamic-datasource 4.5.0, Maven, Python 3.

## Global Constraints

- `13.222.19.112` application, MySQL, Redis, and ClickHouse containers must not be stopped, restarted, or recreated.
- The source remains the only writable MySQL and Redis node.
- All cross-location database, Redis, and ClickHouse traffic must use the restricted SSH tunnel.
- Target MySQL must keep `read_only=ON` and `super_read_only=ON` after initialization.
- Target Redis must keep `replica-read-only yes` and `replica-serve-stale-data no`.
- Writes, transactions, login/session/security reads, and write-after-read flows use the primary.
- Only explicitly reviewed methods may use datasource `replica`.
- No production DNS change is included.
- No automatic promotion is included; failover remains a fenced manual operation.
- Secrets must not be printed, committed, or passed in process arguments visible to other users.

---

### Task 1: Add Replica Deployment Contract Tests

**Files:**
- Create: `deploy/aws-replica/test_validate.py`
- Create: `deploy/aws-replica/validate.py`

**Interfaces:**
- Consumes: repository files under `deploy/aws-replica/`.
- Produces: `python3 deploy/aws-replica/validate.py` with exit code `0` only when tunnel, middleware, and application templates preserve the safety contract.

- [ ] **Step 1: Write the failing validation tests**

Create `test_validate.py` using `unittest`. Tests must assert:

```python
import pathlib
import unittest

ROOT = pathlib.Path(__file__).resolve().parent

class ReplicaDeploymentContractTest(unittest.TestCase):
    def text(self, name):
        return (ROOT / name).read_text(encoding="utf-8")

    def test_mysql_is_read_only_and_has_unique_server_id(self):
        text = self.text("mysql-replica.cnf")
        self.assertIn("server-id=2", text)
        self.assertIn("read_only=ON", text)
        self.assertIn("super_read_only=ON", text)
        self.assertIn("relay_log_recovery=ON", text)
        self.assertIn("replicate-wild-do-table=jeecg-boot.%", text)

    def test_redis_is_read_only_and_refuses_stale_reads(self):
        text = self.text("redis-replica.conf")
        self.assertIn("replicaof 127.0.0.1 16379", text)
        self.assertIn("replica-read-only yes", text)
        self.assertIn("replica-serve-stale-data no", text)

    def test_ports_are_loopback_only(self):
        text = self.text("middleware.compose.yaml")
        self.assertNotIn("0.0.0.0:3306", text)
        self.assertNotIn("0.0.0.0:6379", text)
        self.assertIn("network_mode: host", text)

    def test_application_defaults_to_primary(self):
        text = self.text("application-server.yml")
        self.assertIn("primary: master", text)
        self.assertIn("127.0.0.1:13306", text)
        self.assertIn("127.0.0.1:3306", text)
        self.assertIn("127.0.0.1:16379", text)
        self.assertIn("127.0.0.1:18123", text)

if __name__ == "__main__":
    unittest.main()
```

- [ ] **Step 2: Run the tests and verify they fail**

Run: `python deploy/aws-replica/test_validate.py`

Expected: `FileNotFoundError` for `mysql-replica.cnf`.

- [ ] **Step 3: Implement the validation entry point**

Create `validate.py` to load the same files, reject CRLF, reject unresolved `${...:?}` required variables after a supplied environment is loaded, and invoke the unit tests with `unittest.defaultTestLoader`.

- [ ] **Step 4: Commit the red test and validator**

```bash
git add deploy/aws-replica/test_validate.py deploy/aws-replica/validate.py
git commit -m "test(deploy): define replica safety contract"
```

### Task 2: Add Encrypted Tunnel and Replica Middleware Templates

**Files:**
- Create: `deploy/aws-replica/jeecg-primary-tunnel.service`
- Create: `deploy/aws-replica/middleware.compose.yaml`
- Create: `deploy/aws-replica/mysql-replica.cnf`
- Create: `deploy/aws-replica/redis-replica.conf`
- Create: `deploy/aws-replica/redis-users.acl.example`
- Create: `deploy/aws-replica/.env.example`

**Interfaces:**
- Consumes: target-local private key `/etc/jeecg-tunnel/id_ed25519` and source host `172.31.4.88`.
- Produces: target-loopback primary endpoints `13306`, `16379`, `18123`; target-local replica endpoints `3306`, `6379`.

- [ ] **Step 1: Add the tunnel systemd unit**

The service must run as `jeecg-tunnel`, use `ExitOnForwardFailure=yes`, `ServerAliveInterval=15`, `ServerAliveCountMax=3`, bind only `127.0.0.1`, and declare all three `-L` forwards. Use `Restart=always`, `RestartSec=5`, `NoNewPrivileges=true`, `PrivateTmp=true`, and `ProtectSystem=strict` with read access to `/etc/jeecg-tunnel`.

- [ ] **Step 2: Add the MySQL replica configuration**

Use:

```ini
[mysqld]
server-id=2
bind-address=127.0.0.1
port=3306
read_only=ON
super_read_only=ON
relay_log=relay-bin
relay_log_recovery=ON
log_bin=mysql-bin
log_replica_updates=ON
binlog_format=ROW
binlog_expire_logs_seconds=604800
replicate-wild-do-table=jeecg-boot.%
skip_replica_start=ON
lower_case_table_names=1
character_set_server=utf8mb4
collation_server=utf8mb4_unicode_ci
```

- [ ] **Step 3: Add the Redis replica configuration**

Use loopback bind, protected mode, ACL file, AOF every second, `replicaof 127.0.0.1 16379`, `masteruser default`, `masterauth` injected at install time into a root-readable generated config, `replica-read-only yes`, and `replica-serve-stale-data no`.

- [ ] **Step 4: Add the middleware Compose project**

Pin the exact images already running on the source: `mysql@sha256:7dcddc01f13bab2f15cde676d44d01f61fc9f99fe7785e86196dfc07d358ae2b` and `redis@sha256:5b816bb37d9707a70f10ef5002ecf8ee431750d397010fc4314c93dca887962f`. Run both services with host networking so the replica processes can reach tunnel loopback ports. Mount `/opt/middleware-replica/data/mysql`, `/opt/middleware-replica/data/redis`, generated configs, and Docker secrets. Health checks must authenticate without printing passwords.

- [ ] **Step 5: Run the contract test**

Run: `python deploy/aws-replica/test_validate.py`

Expected: all template contract tests pass.

- [ ] **Step 6: Commit middleware artifacts**

```bash
git add deploy/aws-replica
git commit -m "feat(deploy): add encrypted replica middleware"
```

### Task 3: Add Safe Application Read Routing

**Files:**
- Create: `deploy/aws-replica/application-server.yml`
- Create: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-base-core/src/main/java/org/jeecg/config/datasource/ReplicaRead.java`
- Create: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-base-core/src/main/java/org/jeecg/config/datasource/ReplicaHealthMonitor.java`
- Create: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-base-core/src/main/java/org/jeecg/config/datasource/ReplicaReadAspect.java`
- Create: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-base-core/src/main/java/org/jeecg/config/datasource/ReplicaRoutingConfiguration.java`
- Modify: `upstream/JeecgBoot/jeecg-boot/jeecg-module-system/jeecg-system-biz/src/main/java/org/jeecg/modules/siteplatform/ResourceService.java`
- Modify: `upstream/JeecgBoot/jeecg-boot/jeecg-module-system/jeecg-system-biz/src/main/java/org/jeecg/modules/siteplatform/RoutingService.java`
- Create: `upstream/JeecgBoot/jeecg-boot/jeecg-module-system/jeecg-system-biz/src/test/java/org/jeecg/modules/siteplatform/ReplicaReadRoutingTest.java`
- Create: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-base-core/src/test/java/org/jeecg/config/datasource/ReplicaReadAspectTest.java`

**Interfaces:**
- Consumes: dynamic datasources named `master` and `replica`, plus a five-second replica health/lag sample.
- Produces: primary-by-default routing with only audited site-platform read methods using `@ReplicaRead`; unhealthy or lagging replica requests route to `master`.

- [ ] **Step 1: Write the failing reflection test**

The test must verify that `ResourceService.sites`, `targets`, `domains`, `challenge`, `members`, and `audit` have `@ReplicaRead`; `RoutingService.view` and `simulate` have both `@ReplicaRead` and `@Transactional(readOnly=true)`; and write methods plus `RoutingNodeController.snapshots` do not have `@ReplicaRead`.

`ReplicaReadAspectTest` must use a stub `ReplicaHealthMonitor` and assert that the aspect pushes `replica` when healthy, pushes `master` when unhealthy, and always clears `DynamicDataSourceContextHolder` after success or exception.

- [ ] **Step 2: Run the focused test and verify failure**

Run from `upstream/JeecgBoot/jeecg-boot`:

```bash
mvn -pl jeecg-module-system/jeecg-system-biz -am -Dtest=ReplicaReadRoutingTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Expected: assertion failure because the read methods are not annotated.

- [ ] **Step 3: Implement replica health-gated routing**

Create `@ReplicaRead` with runtime retention and method target. Create `ReplicaRoutingConfiguration` with `@Configuration`, `@EnableScheduling`, and `@ConditionalOnProperty(name="jeecg.replica-routing.enabled", havingValue="true")`. Implement `ReplicaHealthMonitor` as a scheduled component under the same property. Every five seconds it must push datasource key `replica`, obtain a JDBC connection, run `SHOW REPLICA STATUS`, and mark healthy only when both replication threads are `Yes`, both last-error fields are empty, and `Seconds_Behind_Source`/`Seconds_Behind_Master` is non-null and no greater than `${jeecg.replica-routing.max-lag-seconds:10}`. Any exception marks it unhealthy. It must clear the datasource context in `finally` and expose only `boolean healthy()` plus non-secret status fields.

Implement `ReplicaReadAspect` with `@Order(Ordered.HIGHEST_PRECEDENCE)`. Around `@ReplicaRead`, push `replica` only when the monitor is healthy; otherwise push `master`; always call `poll()` in `finally`. This order must precede Spring's transaction interceptor so read-only transactions acquire the selected datasource connection.

- [ ] **Step 4: Annotate only audited read methods**

Add `@ReplicaRead` to the six `ResourceService` read methods. Change `RoutingService.view` and `simulate` to:

```java
@ReplicaRead
@Transactional(readOnly = true)
```

Do not annotate node snapshots, login, permission, write, publish, or rollback flows.

- [ ] **Step 5: Add the target application configuration**

Configure `spring.datasource.dynamic.primary: master`, strict mode, `master` at `jdbc:mysql://127.0.0.1:13306/jeecg-boot`, and `replica` at `jdbc:mysql://127.0.0.1:3306/jeecg-boot`. Both use `jeecg_app` and `${JEECG_DB_PASSWORD}`. Enable `jeecg.replica-routing` with `max-lag-seconds: 10`. Configure Spring Redis and Redisson at `127.0.0.1:16379`; configure ClickHouse at `127.0.0.1:18123`. Preserve the existing production firewall, upload, Flyway-disabled, and loopback backend settings.

- [ ] **Step 6: Run focused and existing site-platform tests**

```bash
mvn -pl jeecg-boot-base-core -Dtest=ReplicaReadAspectTest test
mvn -pl jeecg-module-system/jeecg-system-biz -am -Dtest=ReplicaReadRoutingTest,ResourceServiceTest,RoutingServiceTest,RoutingControllerTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Expected: all selected tests pass.

- [ ] **Step 7: Commit application routing**

```bash
git add deploy/aws-replica/application-server.yml upstream/JeecgBoot/jeecg-boot/jeecg-boot-base-core/src/main upstream/JeecgBoot/jeecg-boot/jeecg-boot-base-core/src/test upstream/JeecgBoot/jeecg-boot/jeecg-module-system/jeecg-system-biz/src/main upstream/JeecgBoot/jeecg-boot/jeecg-module-system/jeecg-system-biz/src/test
git commit -m "feat(database): route audited reads to replica"
```

### Task 4: Add Idempotent Provisioning and Verification Scripts

**Files:**
- Create: `deploy/aws-replica/install-target.sh`
- Create: `deploy/aws-replica/prepare-source.sh`
- Create: `deploy/aws-replica/seed-mysql-replica.sh`
- Create: `deploy/aws-replica/verify-replica.py`
- Create: `deploy/aws-replica/README.md`

**Interfaces:**
- Consumes: existing source secrets in `/opt/middleware/secrets` and application environment in `/opt/unifiedAdminSystem` without emitting their contents.
- Produces: repeatable source preparation, target installation, online seed, and machine-readable verification.

- [ ] **Step 1: Write failing script contract tests**

Extend `test_validate.py` to assert scripts use `set -euo pipefail`, refuse the wrong hostname/private IP, never contain `docker compose down`, never recreate source containers, use `umask 077`, and require an explicit confirmation environment value `JEECG_REPLICA_CHANGE_ID=2026-11-27-dual-site`.

- [ ] **Step 2: Implement `prepare-source.sh`**

The script must:

1. Verify source private IP is `172.31.4.88`.
2. Capture `docker inspect` start timestamps and container IDs for the four existing source services.
3. Create `jeecg-tunnel` if absent.
4. Install the target-generated public key with forced `sleep infinity`, `restrict`, `port-forwarding`, and three exact `permitopen` options.
5. Create or rotate a dedicated MySQL replication user through the running container using a password file with mode `0600`.
6. Never restart or recreate a source container.
7. Re-check container IDs/start timestamps and fail if any changed.

- [ ] **Step 3: Implement `install-target.sh`**

The script must verify target private IP `172.31.106.17`, install Docker from the Ubuntu repository, create service accounts/directories with restrictive permissions, install the tunnel unit and replica Compose files, generate target-only secrets, and stop before starting replication if tunnel health fails.

- [ ] **Step 4: Implement `seed-mysql-replica.sh`**

The script must:

1. Verify source and target preflight health.
2. Create an online `--single-transaction --source-data=2 --routines --events --triggers --hex-blob` dump of only `jeecg-boot` without printing credentials.
3. Validate the dump is non-empty and contains replication coordinates.
4. Import it into the empty target database.
5. Create target-local `jeecg_app@127.0.0.1` with `SELECT` on `jeecg-boot` plus global `REPLICATION CLIENT` while replication is stopped and super-read-only is temporarily disabled. The latter is required only for the non-secret `SHOW REPLICA STATUS` health gate.
6. Configure `CHANGE REPLICATION SOURCE TO` with `SOURCE_HOST='127.0.0.1'`, `SOURCE_PORT=13306`, source log file/position, SSL disabled only because SSH already encrypts the entire TCP stream, and reconnect interval 10 seconds.
7. Start replication, restore read-only settings, and securely erase the transient dump only after a verified import; retain its SHA-256 in the change log.
8. Remove `skip_replica_start`, recreate only the target MySQL container, and verify replication automatically resumes.

- [ ] **Step 5: Implement `verify-replica.py`**

Report only non-secret facts: tunnel listeners, container health, MySQL source/replica versions, IO/SQL thread state, replication errors, lag, read-only variables, Redis roles/link state/offset gap, ClickHouse ping, application health, and source container IDs/start timestamps. Exit nonzero on any failed invariant.

- [ ] **Step 6: Run local validation and shell syntax checks**

```bash
python deploy/aws-replica/test_validate.py
python deploy/aws-replica/validate.py
bash -n deploy/aws-replica/install-target.sh
bash -n deploy/aws-replica/prepare-source.sh
bash -n deploy/aws-replica/seed-mysql-replica.sh
```

Expected: zero failures and exit code `0` for every command.

- [ ] **Step 7: Commit provisioning artifacts**

```bash
git add deploy/aws-replica
git commit -m "feat(deploy): automate replica provisioning and checks"
```

### Task 5: Build and Package the Target Release

**Files:**
- Modify only if required by build: `deploy/aws-replica/README.md`
- Generated, not committed: backend JAR, frontend dist, `SHA256SUMS`.

**Interfaces:**
- Consumes: reviewed source commit and existing production frontend configuration.
- Produces: one immutable target release directory with checksum manifest.

- [ ] **Step 1: Run the full relevant backend test set**

```bash
cd upstream/JeecgBoot/jeecg-boot
mvn -B -pl jeecg-module-system/jeecg-system-start -am test
```

Expected: Maven `BUILD SUCCESS` with zero test failures.

- [ ] **Step 2: Build backend and frontend**

Use the repository's pinned container build from `deploy/aws-single/build.sh`; do not pull a different branch. Record `git rev-parse HEAD` before and after and require equality.

- [ ] **Step 3: Package immutable release**

Compute the release id as UTC timestamp plus the 12-character Git revision, copy `jeecg.jar`, full frontend `dist`, and site-router source, then generate and verify `SHA256SUMS`.

- [ ] **Step 4: Verify production URLs and forbidden values**

Reject frontend artifacts containing `localhost:3100`, `127.0.0.1:8080`, Docker service names, or the target's internal database ports.

### Task 6: Provision the Secure Transport Without Source Downtime

**Files:**
- Remote source: `/home/jeecg-tunnel/.ssh/authorized_keys`, root-owned replication secret.
- Remote target: `/etc/jeecg-tunnel/id_ed25519`, `/etc/systemd/system/jeecg-primary-tunnel.service`.

**Interfaces:**
- Consumes: administrative SSH access already verified for both hosts.
- Produces: healthy target listeners `127.0.0.1:{13306,16379,18123}`.

- [ ] **Step 1: Capture the source no-restart baseline**

Run `verify-replica.py --mode source-baseline` and archive its non-secret JSON output locally under the change record.

- [ ] **Step 2: Install Docker and generate the target tunnel key**

Run `install-target.sh` only on `16.56.64.155`. Confirm the private key mode is `0600` and the public key fingerprint is recorded.

- [ ] **Step 3: Prepare the source online**

Transfer only the public key fingerprint/key to the source and run `prepare-source.sh` on `13.222.19.112`. Immediately compare source container IDs/start timestamps with the baseline.

- [ ] **Step 4: Start and verify the tunnel**

Enable the target unit, confirm three loopback listeners, run authenticated MySQL/Redis checks without outputting credentials, and verify ClickHouse `/ping` returns `Ok.`.

- [ ] **Step 5: Stop on any source service change**

If a source container ID or start timestamp changes, stop execution, preserve logs, and report the violated no-restart constraint. Do not proceed to seeding.

### Task 7: Initialize MySQL and Redis Replication Online

**Files:**
- Remote target: `/opt/middleware-replica/*` and `/opt/middleware-replica/data/*`.
- Change record: snapshot hash and non-secret replication coordinates.

**Interfaces:**
- Consumes: healthy tunnel and exact source versions.
- Produces: MySQL IO/SQL threads running; Redis `master_link_status:up`.

- [ ] **Step 1: Start empty target MySQL and Redis containers**

Require target data directories to be empty or previously marked as this exact change. Never overwrite an unknown data directory.

- [ ] **Step 2: Run the online MySQL seed**

Execute `seed-mysql-replica.sh`. During the short coordinate lock, watch source application latency and abort the dump if the configured lock-wait threshold is exceeded.

- [ ] **Step 3: Start Redis replication**

Install the master authentication in the generated root-readable Redis config, start the target replica, and require a full or partial sync to complete with `master_link_status:up`.

- [ ] **Step 4: Verify read-only enforcement**

Attempt a transaction with a dedicated verification table/key: source writes must succeed, target reads must observe the values, and direct target writes must fail with MySQL read-only and Redis `READONLY` errors. Remove verification data through the source only.

- [ ] **Step 5: Re-run the source no-restart check**

Compare source container IDs/start timestamps to the Task 6 baseline and run the existing source application verifier.

### Task 8: Deploy and Verify the Target Application

**Files:**
- Remote target: `/opt/unifiedAdminSystem/releases/$release_id` where Task 5 computes `release_id`, plus `/opt/unifiedAdminSystem/current`, application environment/configuration, and Nginx configuration.

**Interfaces:**
- Consumes: healthy replicas and immutable release.
- Produces: target frontend/backend healthy without production DNS traffic.

- [ ] **Step 1: Transfer and checksum the release**

Copy the release over SSH, run `sha256sum -c SHA256SUMS`, set root ownership/read-only release permissions, and atomically create `current`.

- [ ] **Step 2: Install the target application environment**

Transfer the existing production secrets through SSH without printing them. Set datasource master to `13306`, datasource replica to `3306`, Redis/Redisson to `16379`, and ClickHouse to `18123`. Keep backend bound to `127.0.0.1:18080`.

- [ ] **Step 3: Start backend and frontend**

Run Compose on the target only. Wait for backend health before starting/accepting frontend requests.

- [ ] **Step 4: Verify routing and consistency**

Use authenticated test requests to exercise the annotated site-platform reads and prove their MySQL connection ID appears on the replica. Exercise create/update plus immediate fetch and prove the write and read-back connection IDs appear on the primary. Confirm login, token, captcha, and Redisson flows use primary Redis.

- [ ] **Step 5: Verify failure fallback**

Temporarily stop only the target MySQL replica container, confirm annotated reads fall back to primary according to the implemented health gate, restart it, and confirm replication catches up. Temporarily interrupt only Redis replication, confirm stale reads are refused and security/session flows continue against primary.

- [ ] **Step 6: Run final verification**

```bash
python3 /opt/src/unifiedAdminSystem/deploy/aws-replica/verify-replica.py --mode full
```

Expected: every invariant is `PASS`; source container IDs/start timestamps equal the original baseline; no production DNS change is detected.

### Task 9: Document Operations, Rollback, and Manual Promotion

**Files:**
- Create: `docs/deployment/dual-site-replication-runbook.md`
- Modify: `deploy/aws-replica/README.md`

**Interfaces:**
- Consumes: verified deployed topology.
- Produces: operator commands for health checks, safe rollback, re-seeding, and fenced manual promotion.

- [ ] **Step 1: Document daily health checks and alerts**

Include exact commands for tunnel state, `SHOW REPLICA STATUS`, read-only variables, Redis replication info, offset gap, disk usage, and source binlog retention. State alert thresholds and that secrets must never appear in alerts.

- [ ] **Step 2: Document rollback before DNS cutover**

Stop the target application, target replicas, and tunnel; remove the source replication user and restricted key only after confirming no consumer remains. Preserve target data for audit and never recursively delete it automatically.

- [ ] **Step 3: Document fenced manual promotion**

Require evidence that the old primary is isolated before `STOP REPLICA`, `RESET REPLICA ALL`, clearing MySQL read-only, and `REPLICAOF NO ONE`. Record RPO at promotion and prohibit bringing the old primary back as writable.

- [ ] **Step 4: Verify the runbook against a non-production rehearsal**

Rehearse target-only restart, tunnel restart, replication reconnect, and rollback. Do not rehearse promotion against the live primary.

- [ ] **Step 5: Commit documentation**

```bash
git add docs/deployment/dual-site-replication-runbook.md deploy/aws-replica/README.md
git commit -m "docs: add dual-site replication runbook"
```

## Final Verification Gate

Before declaring completion, run fresh:

```bash
python deploy/aws-replica/test_validate.py
python deploy/aws-replica/validate.py
cd upstream/JeecgBoot/jeecg-boot
mvn -B -pl jeecg-module-system/jeecg-system-start -am test
```

Then run `verify-replica.py --mode full` on the target and the existing `/opt/src/unifiedAdminSystem/deploy/aws-single/verify.py` on the source. Completion requires all commands to exit `0`, MySQL and Redis replication healthy, the target application healthy, and unchanged source container IDs/start timestamps.
