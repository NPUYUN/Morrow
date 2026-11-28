# Morrow local backend

This setup runs the Mall4Cloud backend on the Windows host and its infrastructure in Docker Desktop. Docker ports and Java services bind to `127.0.0.1`, and Nacos advertises loopback addresses for same-host Feign calls. Docker Compose here is for local integration and does not define the production deployment method. It uses MySQL 8.0.35 with row/full binlogs, Redis 7.0, Nacos 2.3.2, Elasticsearch 7.17.21 plus the repository's matching IK plugin, RocketMQ 5.2.0, Canal 1.1.7, Seata 2.0.0 with local file storage, and MinIO RELEASE.2024-04-18 from the upstream mirror images.

## Prerequisites

- Docker Desktop using the Linux engine, Docker Compose v2 or later
- JDK 17 or newer and Maven 3.9+ (the backend compiles for Java 17)
- Python 3.10+ for BCrypt seed-password generation
- Ports 13306, 6379, 8000, 8091, 8848, 9000–9001, 9100–9108, 9200, 9876, 10909, 10911–10912, and 11111 free (`MORROW_MYSQL_PORT` can be changed if needed)

## First start

From the repository root in PowerShell:

```powershell
Copy-Item .env.example .env
python -m pip install -r infra/local/requirements.txt
```

Replace every `replace-me` value in `.env` with local-only credentials, then run:

```powershell
./infra/local/scripts/start-backend.ps1
./infra/local/scripts/verify-local.ps1
```

`start-backend.ps1` creates the ignored `infra/local/.runtime` directory, imports the repository and middleware SQL on a new MySQL volume, applies local database grants, fixes RocketMQ volume ownership for its non-root container user, starts middleware, publishes Nacos configs, and creates the product index mapping. It then clean-builds the eight backend services and starts them in dependency order. After Search is listening, it renders and imports the synthetic demo records so Canal events are consumed by the running search service. A per-JVM hosts file maps `host.docker.internal` to loopback for Windows services so they can reach the locally published RocketMQ broker; Docker containers keep their normal host-gateway resolution. Repeat the same command to reuse named volumes and reapply the demo seed. The fixed demo IDs, guarded inserts, explicit `spu_extension` de-duplication, and targeted demo-cache eviction make repeated runs restore the demo state.

To have PowerShell generate a fresh ignored `.env` instead, leave `.env` absent and run `./infra/local/scripts/new-env.ps1`; it writes independent random local credentials and a valid Nacos signing key.

The consumer PC already has a Vite `/api` proxy that removes `/api` and preserves the `/mall4cloud_*` service prefix. Its default target is `http://127.0.0.1:8000`. Start it separately with `cd frontend/morrow-web; npm run dev -- --host 127.0.0.1`.

Stop processes and containers while retaining local database/index volumes:

```powershell
./infra/local/scripts/stop-backend.ps1
```

Logs and process IDs stay under ignored `infra/local/.runtime`. The script does not delete Docker volumes.

## Synthetic accounts and fixtures

- The consumer logs in with `MORROW_DEMO_PHONE` as `auth_account.username` and `MORROW_DEMO_PASSWORD`. The seed stores the BCrypt hash and creates a synthetic address. The synthetic seller username is `morrow_demo_shop` (system type 1).
- Four demo SPUs cover two platform secondary categories and three tertiary categories, with three on-sale products and one off-shelf product. The demo SKU stock values include positive and zero stock. A merchant taxonomy, platform hot search, and platform banner also seed API-02 through API-05.
- `MORROW_DEMO_SPU_ID`, `MORROW_DEMO_SKU_ID`, and taxonomy IDs are defined in `.env.example` and `database/seed/morrow-demo.sql.template`; do not reuse them outside this disposable local environment.
- Credentials live only in ignored `.env`; generated Canal and MySQL runtime files are under ignored `.runtime`.

## Service URLs

| Service | Local endpoint |
| --- | --- |
| Gateway | `http://127.0.0.1:8000` |
| Nacos console | `http://127.0.0.1:8848/nacos` |
| Elasticsearch | `http://127.0.0.1:9200` |
| MinIO console | `http://127.0.0.1:9001` |
| MySQL | `127.0.0.1:13306` (`MORROW_MYSQL_PORT`) |
| Redis | `127.0.0.1:6379` |
| Canal | `127.0.0.1:11111` |

`verify-local.ps1` calls API-01 through API-11 through the gateway, checks primary/secondary/tertiary descendants, sibling isolation, on-sale filtering, cent-precision price, stock, sort, and pagination, then uses the seller status action to turn a fixture off/on sale and waits for consumer search to reflect each binlog-to-index transition. It uses the synthetic consumer's phone login for the cart requests. The loopback Nacos config allows HTTP for local tests. Auth requires HTTPS by default.
