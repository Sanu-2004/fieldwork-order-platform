# Fieldwork · Distributed Order Processing Platform

Fieldwork is a React storefront and admin workspace backed by six Java 21 and Spring Boot services. It demonstrates a full order lifecycle from browsing and live checkout quotes to Kafka-based stock reservation, simulated payment, and an in-app order notification.

[Storefront](http://localhost:3000/) · [Catalog](http://localhost:3000/shop) · [Product demo](http://localhost:3000/products/fw-riser) · [Admin](http://localhost:3000/admin) · [Grafana](http://localhost:3001/d/order-platform)

![Fieldwork product page showing a walnut monitor riser, live stock, quantity, and product specifications](docs/fieldwork-product.jpg)

## Run locally

Start Docker Desktop with Linux containers or a Docker Engine with Compose v2. Run the commands from the repository root.

### Windows

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\backend\scripts\setup.ps1
docker compose up --build -d --wait
```

If your Docker CLI uses another context, prefix Compose commands with `docker --context desktop-linux compose`.

### macOS or Linux

```bash
sh ./backend/scripts/setup.sh
docker compose up --build -d --wait
```

The setup script generates local credentials in `.env` and reuses an existing file. [.env.example](.env.example) lists the available port overrides and demo data switch.

| Component | Local address |
| --- | --- |
| Storefront and admin | [Shop](http://localhost:3000/) and [inventory workspace](http://localhost:3000/admin) |
| API gateway | `http://localhost:8080` |
| Grafana | [Order platform dashboard](http://localhost:3001/d/order-platform), user `admin`, password `GRAFANA_PASSWORD` |
| Prometheus | [Scrape targets](http://localhost:9090/targets) and [alerts](http://localhost:9090/alerts) |
| PostgreSQL | `localhost:5432`, user `order_app`, password `DB_PASSWORD` |
| Kafka | `localhost:19092` from the host, `kafka:29092` in Compose |
| Redis | `redis:6379` in Compose |

Use `docker compose down` to stop the stack while retaining its named volumes. For frontend development with Vite on port 3000, see the [frontend guide](frontend/README.md).

## Try the application

1. Explore the [catalog](http://localhost:3000/shop). Search by product name or SKU, use a category or in-stock filter, and copy the URL to share those settings.
2. Open a [product page](http://localhost:3000/products/fw-riser) for photos, stock, specifications, and related products. Save it with the heart button and open [Saved](http://localhost:3000/saved) to see it again.
3. Add an available item to your bag. Register from the storefront, then review current prices and availability at checkout.
4. Place the order. Wait for stock reservation, then choose a simulated approval or decline. Open [Orders](http://localhost:3000/orders) and [Inbox](http://localhost:3000/inbox) to follow the result.
5. Sign in at [Admin](http://localhost:3000/admin) with `ADMIN_EMAIL` and `ADMIN_PASSWORD` from `.env`. Update a product's price, description, highlights, specifications, visibility, or available stock.

Compose seeds 18 products across five categories, including two sold-out examples. A normal restart preserves existing catalog edits and inventory counts. Set `DEMO_DATA_ENABLED=false` to skip seed insertion.

| Browser route | Experience |
| --- | --- |
| `/` and `/shop` | Storefront and searchable, sortable catalog |
| `/products/:sku` | Shareable product page keyed by the immutable SKU |
| `/saved` | Browser-local saved products with refreshed pricing and stock status |
| `/checkout` | Signed-in checkout with a live quote and retry recovery |
| `/orders` and `/orders/:id` | Order history and order status with simulated payment actions |
| `/inbox` | Private order notifications and read state |
| `/admin` | Role-protected catalog and inventory management |

## Architecture

```mermaid
flowchart LR
    Browser["Browser"] --> Web["React + Nginx"]
    Web -->|"/api"| Gateway["Spring Cloud Gateway"]
    Gateway --> Auth["Auth"]
    Gateway --> Catalog["Catalog + inventory"]
    Gateway --> Orders["Orders"]
    Gateway --> Payments["Payment"]
    Gateway --> Inbox["Notification"]
    Orders -->|"Batch price and stock quote"| Catalog
    Payments -->|"Read payable order"| Orders
    Catalog --> Redis[("Redis")]
    Auth & Catalog & Orders & Payments & Inbox --- DB[("Five PostgreSQL databases")]
    Catalog & Orders & Payments -->|"Transactional outboxes"| Kafka[("Kafka workflow topic")]
    Kafka -->|"Per-service consumer groups"| Catalog & Orders & Inbox
    Prometheus["Prometheus"] -->|"Actuator and exporters"| Gateway & DB & Redis
    Grafana["Grafana"] --> Prometheus
```

The Compose stack runs six independent backend containers. Each stateful service uses a separate PostgreSQL database with Flyway migrations. Nginx serves the React app and proxies API requests to the gateway on the same origin. The gateway and downstream APIs validate JWTs, then enforce roles and ownership on protected actions. Java code, infrastructure definitions, and tests live in [backend/](backend/). React code and browser tests live in [frontend/](frontend/).

### Checkout and order lifecycle

```mermaid
sequenceDiagram
    participant UI as Storefront
    participant O as Orders
    participant I as Inventory
    participant K as Kafka
    participant P as Payment
    participant N as Notification
    UI->>O: Look up the checkout key
    alt Order already accepted
        O-->>UI: Return the existing order
    else New checkout
        UI->>O: Request a quote
        O->>I: Read live prices and stock
        O-->>UI: Per-item availability and totals
        UI->>O: Place order with key and reviewed prices
        O->>O: Commit order and outbox event
        O-->>UI: 202 Pending inventory
        O->>K: ORDER_PLACED
        K->>I: Reserve all items under row locks
        I->>K: Inventory outcome
        K->>O: Await payment or cancel
        opt Stock reserved
            UI->>P: Submit simulated payment
            P->>K: Payment outcome
            K->>O: Confirm or cancel
        end
        O->>K: Terminal order outcome
        K->>N: Create inbox notification
        K->>I: Release stock for cancelled orders
    end
```

| Scenario | Behavior |
| --- | --- |
| Price changes after review | New order creation compares each submitted price with the current catalog. A mismatch returns `409`, and the UI fetches a fresh quote for review. |
| Product unavailable during checkout | The quote identifies each inactive, missing, or short-stock item. The customer can remove the item or accept the available quantity. |
| Last unit requested concurrently | Inventory locks affected products in a consistent order and reserves every line in one transaction. The losing order is cancelled. |
| Order accepted and HTTP response lost | A buyer-scoped idempotency key prevents a second order. The checkout page can retrieve the original order by that key, including after a reload. |
| Payment declined or retried | A decline cancels the order and releases reserved inventory. Each order has one stored payment outcome, which subsequent attempts return. |
| Kafka delivery retries | Domain changes and outbox inserts share a PostgreSQL transaction. The poller retries failed publishes. Consumers claim event IDs in the same transaction as their state changes. Persistent listener failures go to the dead-letter topic. |
| Catalog edits and Redis errors | Product details use a two-minute Redis TTL with invalidation by UUID and SKU after catalog updates commit. Live stock and checkout read PostgreSQL. Catalog cache read failures fall back to the database. |
| Admin works from a stale stock count | Stock corrections compare the submitted count with the locked current value. A conflict reloads the displayed inventory for another review. |

Amounts use integer USD cents. Orders keep a price snapshot, accept up to 20 different products, and limit quantities to 1,000 units per line. Kafka uses `order.workflow.v1` with order UUIDs as partition keys and `order.workflow.v1.dlt` for dead letters.

## API reference

Send `Authorization: Bearer <accessToken>` for protected requests. List endpoints use zero-based pagination. The [Postman collection](backend/postman/Distributed-Orders.postman_collection.json) runs an end-to-end workflow through the gateway. Set its `adminPassword` variable from `.env`.

| Capability | Endpoint | Inputs and behavior |
| --- | --- | --- |
| Account | `POST /api/auth/register`, `POST /api/auth/login`, `GET /api/users/me` | Register a customer, get a JWT, or read the signed-in profile |
| Catalog | `GET /api/products` | Optional `q`, `category`, `sort`, `inStock`, `page`, and `size`. Sort values are `NAME`, `PRICE_LOW`, and `PRICE_HIGH` |
| Product | `GET /api/products/{id}`, `GET /api/products/by-sku/{sku}` | Public product details, highlights, and specifications |
| Saved items | `GET /api/products/by-skus?sku=FW-MOUSE,FW-RISER` | Resolve up to 30 public products in one request |
| Stock | `GET /api/products/{id}/stock` | Current available quantity from PostgreSQL |
| Inventory management | `GET /api/admin/products`, `POST /api/products`, `PUT /api/products/{id}` | Admin list, creation, and catalog edits |
| Stock management | `POST /api/products/{id}/stock`, `PATCH /api/products/{id}/stock` | Admin addition or signed correction using `delta` and `expectedAvailable` |
| Checkout quote | `POST /api/orders/quote` | Check live price and availability for each item without creating an order |
| Place and recover | `POST /api/orders`, `GET /api/orders/by-key/{key}` | Submit a UUID `Idempotency-Key` and optional per-item `expectedUnitPriceCents`. Recover by key as the buyer |
| Order history | `GET /api/orders`, `GET /api/orders/{id}` | Read the user's orders and immutable price snapshots |
| Payment | `POST /api/payments`, `GET /api/payments/{orderId}` | `APPROVE` or `DECLINE` a payable order and read the recorded attempt |
| Inbox | `GET /api/notifications`, `GET /api/notifications/{id}`, `PATCH /api/notifications/{id}/read` | List, read, or mark a private notification as read |

## Testing and observability

The new behavior was tested against the earlier stack first. Regression tests cover product deep links, invalid URL filters, sold-out items, saved products, changed prices, and recovery when the browser loses an accepted order response.

| Suite | Run | Verified |
| --- | --- | --- |
| Java unit tests | From `backend/`, `.\mvnw.cmd verify` on Windows or `sh ./mvnw verify` | 23 tests across six services |
| Live backend integration | Add `-Pintegration` to the Maven verify command after starting Compose | 14 tests including price changes, stock races, ownership, and Kafka replay |
| Frontend unit and build | From `frontend/`, `npm ci`, `npm test`, then `npm run build` | 6 tests and production build |
| Browser workflows | From `frontend/`, `npx playwright install chromium` then `npm run test:e2e` with the seeded stack running | 7 tests across catalog, product, checkout, admin, and mobile flows |
| System smoke | From the repository root, `pwsh -NoProfile -File ./backend/scripts/smoke.ps1 -CheckMonitoring` | Order flow, database and cache metrics, Kafka lag, and Grafana provisioning |

[GitHub Actions](.github/workflows/verify.yml) runs the suites against the Compose stack. Prometheus scrapes nine targets, and the pre-provisioned Grafana dashboard tracks HTTP latency and traffic, workflow events, consumer lag, Redis cache activity, database connections, JVM memory, outbox retries, and dead letters.

### Local benchmark

Run `docker compose run --rm k6` from the root. The [workload](backend/performance/mixed-stress.js) ramps over 75 seconds toward 300 catalog requests per second and 10 complete checkouts per second. Each checkout includes a key lookup, live quote, reservation, and simulated payment.

| Metric | Verified Docker Desktop run |
| --- | ---: |
| HTTP requests | 14,587 |
| Confirmed checkouts | 389 |
| Failed requests and dropped iterations | 0 |
| Catalog HTTP latency at p95 | 8.13 ms |
| Checkout HTTP latency at p95 | 25.83 ms |
| End-to-end checkout at p95 | 1.63 s |

Every configured threshold passed for this workload. k6 writes the machine-readable report to `backend/performance/results/mixed-stress.json`.

## Demo scope

Fieldwork uses simulated payments and in-app notifications. Saved products and carts are stored in the current browser. Stock reserved for an unpaid order remains held until a payment outcome arrives. Compose runs a single Kafka broker and one PostgreSQL instance with five service databases.

The [frontend guide](frontend/README.md) includes the product image assets and ImageGen prompts.
