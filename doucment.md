# Fieldwork system design and interview guide

Fieldwork is a workspace-goods storefront backed by a distributed order-processing system. This guide covers what the code does, why the main components exist, where to verify each claim, and how to rebuild the design. Use the [project README](README.md) for the short setup and feature overview.

## How to study this guide

1. Run one successful checkout and one declined checkout. Watch the order status, stock, inbox, Kafka offsets, and Grafana as the workflow progresses.
2. Draw the architecture and checkout flow from memory. Explain where each durable write happens and what happens if the next step fails.
3. Read the implementation in the suggested order. Use the dependency map to identify which framework supplies each behavior.
4. Practice the interview questions aloud. Start with the design, explain the failure mode it addresses, and give one test or measurement as evidence.

- [Project in one minute](#project-in-one-minute)
- [Architecture and data flow](#architecture-and-data-flow)
- [Workflows by service](#workflows-by-service)
- [Run and access the platform](#run-and-access-the-platform)
- [Gateway and service communication](#gateway-and-service-communication)
- [Security flow](#security-flow)
- [Checkout and order state](#checkout-and-order-state)
- [Kafka and the transactional outbox](#kafka-and-the-transactional-outbox)
  - [Kafka topic reference](#kafka-topic-reference)
- [PostgreSQL and Redis](#postgresql-and-redis)
  - [PostgreSQL schema reference](#postgresql-schema-reference)
  - [Redis database and key reference](#redis-database-and-key-reference)
- [Backend and frontend implementation](#backend-and-frontend-implementation)
- [Dependencies and toolchain](#dependencies-and-toolchain)
- [Testing and observability](#testing-and-observability)
- [Problems encountered and solutions](#problems-encountered-and-solutions)
- [Build a system like this from scratch](#build-a-system-like-this-from-scratch)
- [Interview questions and answers](#interview-questions-and-answers)
- [Production design follow-ups](#production-design-follow-ups)

## Project in one minute

> I built Fieldwork, a React storefront and admin workspace behind a Spring Cloud Gateway. The six backend services divide routing, authentication, inventory, orders, payments, and notifications. The five stateful services own separate logical PostgreSQL databases. Redis caches product details, while checkout reads current prices and stock from inventory. Placing an order persists a price snapshot and an outbox event together. Kafka drives stock reservation, the simulated payment outcome, and the inbox notification. Database constraints and idempotent consumers protect against retries, duplicate events, and concurrent orders for the last unit. Prometheus and Grafana give visibility into request latency, workflow activity, lag, retries, and cache behavior.

**What the system demonstrates.** A customer can browse 18 demo products, save items, review a live quote, place an order, simulate payment, and read the outcome. An administrator can edit product descriptions and prices, publish or hide products, and adjust available stock with a stale-count check. The test suite includes concurrent order placement, actual Kafka event replay, and a browser test that loses the HTTP response after the order has committed. [Storefront demo](http://localhost:3000/) · [Integration tests](backend/integration-tests/src/test/java/dev/orderflow/integration)

**Three ideas to remember.** PostgreSQL owns durable state. Kafka carries workflow facts across service boundaries. Redis speeds up catalog reads that can tolerate brief staleness.

## Architecture and data flow

```mermaid
flowchart LR
    B["Browser<br/>React routes, cart, saved list"] -->|"HTML, assets and /api"| F["Nginx<br/>host port 3000"]
    F -->|"Same-origin API proxy"| G["Spring Cloud Gateway<br/>host port 8080"]

    G -->|"/api/auth and /api/users"| A["Auth"]
    G -->|"/api/products and /api/admin/products"| I["Catalog and inventory"]
    G -->|"/api/orders"| O["Orders"]
    G -->|"/api/payments"| P["Payment"]
    G -->|"/api/notifications"| N["Notification"]

    O -->|"REST batch quote with buyer JWT"| I
    P -->|"REST order and amount lookup with buyer JWT"| O
    I <-->|"Cache product details by ID or SKU"| C[("Redis")]

    subgraph DB["One PostgreSQL instance with five logical databases"]
      DA[("platform_auth")]
      DI[("platform_inventory")]
      DO[("platform_order")]
      DP[("platform_payment")]
      DN[("platform_notification")]
    end
    A <--> DA
    I <--> DI
    O <--> DO
    P <--> DP
    N <--> DN

    DI -->|"Inventory outbox relay"| K[("Kafka order.workflow.v1")]
    DO -->|"Order outbox relay"| K
    DP -->|"Payment outbox relay"| K
    K -->|"Consume placement and cancellation"| I
    K -->|"Consume inventory and payment outcomes"| O
    K -->|"Consume terminal order outcomes"| N
    K -.->|"Listener recovery publishes failed record"| D[("Dead-letter topic")]

    M["Prometheus"] -.->|"Scrapes Actuator on all six services"| G
    M -.->|"Scrapes infrastructure exporters"| E["PostgreSQL and Redis exporters"]
    V["Grafana"] -->|"Queries metrics"| M
```

The solid service arrows represent customer requests, internal HTTP calls, database access, or event delivery. Prometheus scrapes the Spring services on their internal management port and reads PostgreSQL and Redis metrics from exporters. Each outbox relay runs inside the same service that owns its database. [Compose topology](compose.yaml) · [Prometheus configuration](backend/infra/prometheus/prometheus.yml)

| Component | Responsibility | Durable state or output |
| --- | --- | --- |
| React and Nginx | Browser routes, assets, cart and saved UX, and same-origin forwarding | Cart and saved products in browser local storage. The access token is in session storage. |
| Gateway | Route matching, JWT authentication, forwarding, and route metrics | Service configuration in YAML |
| Auth | Account registration, BCrypt verification, admin bootstrap, and JWT issuance | `accounts` |
| Inventory | Catalog and product details, stock checks, admin edits, reservation, and release | `products`, `inventory_reservations`, `inventory_reservation_items` |
| Order | Live checkout quotes, idempotent placement, buyer-scoped order history, and order state transitions | `customer_orders`, `order_items`, outbox and event claims |
| Payment | Check that a buyer's order is payable, simulate one payment outcome, and publish the result | `payments`, outbox |
| Notification | Build the customer's inbox from terminal order events and store read state | `notifications`, event claims |
| Kafka | Store and distribute workflow records to independent consumer groups | Topic log, offsets, and dead-letter records |
| Redis | Reuse frequently read product metadata | Expiring cache entries |
| Prometheus and Grafana | Scrape, store, query, and visualize operational metrics | Local monitoring volumes and provisioned dashboard files |

**Deployment boundary.** `common` is a shared Java library, and `integration-tests` is a Maven test module. The six backend services are separate runnable applications. PostgreSQL runs as one local server and hosts the five service databases plus the bootstrap database named `platform`. There are no cross-service foreign keys. UUIDs link entities across API and event contracts. [Maven modules](backend/pom.xml) · [PostgreSQL database initialization](backend/infra/postgres/init.sql)

## Workflows by service

### API Gateway · `gateway-service`

**Owns the API entry point.** The gateway handles routing, authentication at the edge, request timeouts, and route metrics.

1. Receive an API request from Nginx or from a client calling the gateway directly.
2. Allow public catalog reads and the public registration and login endpoints. Verify JWTs for protected API requests.
3. Match the path to the Auth, Inventory, Order, Payment, or Notification route and forward the request with its bearer header.
4. Return the downstream response and record gateway metrics such as route traffic, latency, and server errors. Downstream services enforce their own roles and ownership rules.

[Gateway configuration](backend/gateway-service/src/main/resources/application.yaml) · [Reactive security filter](backend/gateway-service/src/main/java/dev/orderflow/gateway/GatewaySecurity.java)

### Auth Service · `auth-service`

**Owns accounts and credentials in `platform_auth`.** It issues the access token that Gateway and the backend services verify.

1. On startup, insert the configured administrator account when its email is absent.
2. On `POST /api/auth/register`, validate the request, normalize the email, hash the password with BCrypt, and create a `CUSTOMER` account. The database's unique email constraint guards concurrent registrations.
3. On `POST /api/auth/login`, check the password and issue an HS256 JWT containing the account UUID and role.
4. On `GET /api/users/me`, use the token subject to look up and return the signed-in account's public profile.

[Auth controller](backend/auth-service/src/main/java/dev/orderflow/auth/AuthController.java) · [Auth service](backend/auth-service/src/main/java/dev/orderflow/auth/AuthService.java)

### Catalog and Inventory Service · `inventory-service`

**Owns the product catalog, available stock, and reservations in `platform_inventory`.** It also manages the Redis product-details cache.

1. **Browse and quote.** Public listings, stock inquiries, and batched saved-item lookups read PostgreSQL. Individual product detail reads use Redis by UUID or SKU. The Order service calls the internal quote endpoint for current prices and available quantities from PostgreSQL.
2. **Admin mutation.** Validate the admin role, then create or update products and adjust stock. Stock corrections lock the product and compare the current available count with the admin's expected count. Catalog edits evict the relevant detail keys after commit.
3. **Reserve.** Consume `ORDER_PLACED`, claim the event ID, lock product rows in a stable order, and validate every line. Commit all decrements and reservation rows together, or record a rejection. Write `INVENTORY_RESERVED` or `INVENTORY_REJECTED` to the outbox in that same transaction.
4. **Release.** Consume `ORDER_CANCELLED`. A matching `RESERVED` reservation transitions to `RELEASED` in the same transaction that restores the original quantities. Rejected or previously released reservations leave available stock unchanged.

[Catalog controller](backend/inventory-service/src/main/java/dev/orderflow/inventory/CatalogController.java) · [Catalog service](backend/inventory-service/src/main/java/dev/orderflow/inventory/CatalogService.java) · [Inventory Kafka workflow](backend/inventory-service/src/main/java/dev/orderflow/inventory/InventoryWorkflow.java)

### Order Service · `order-service`

**Owns checkout, order state, and historical price snapshots in `platform_order`.**

1. **Quote.** Validate the cart and ask Inventory for active products, current prices, and stock. Return per-line availability and a total for the priced items. This read leaves stock available for competing shoppers.
2. **Place.** Check for a replay using the buyer UUID and idempotency key. For a new request, verify that the products still exist and any reviewed unit prices still match. Commit `customer_orders`, the snapshotted `order_items`, and the `ORDER_PLACED` outbox row together. Return `202` with `PENDING_INVENTORY`.
3. **Apply outcomes.** Consume inventory and payment outcomes. Claim the event ID and lock the current order before applying a valid transition. Write a terminal outcome to the outbox when the order becomes `CONFIRMED` or `CANCELLED`.
4. **Serve reads.** Scope history, order detail, and recovery by checkout key to the authenticated buyer. Recovery by key can return an accepted order after its initial HTTP response was lost.

[Order controller](backend/order-service/src/main/java/dev/orderflow/order/OrderController.java) · [Order service and state transitions](backend/order-service/src/main/java/dev/orderflow/order/OrderService.java)

### Payment Service · `payment-service`

**Owns one simulated payment outcome per order in `platform_payment`.**

1. On `POST /api/payments`, look for a payment already stored for this buyer and order. Return it on replay.
2. If this is a new attempt, call Order with the buyer's token. Verify ownership and `AWAITING_PAYMENT` and obtain the amount and currency from the stored order.
3. Record the simulated `SUCCEEDED` or `FAILED` outcome. The primary key on `order_id` resolves overlapping attempts. Only creation of the payment record adds its outcome to the outbox.
4. Return the stored payment. The outbox relay publishes `PAYMENT_SUCCEEDED` or `PAYMENT_FAILED`. Order consumes that result and updates its own state.

[Payment controller](backend/payment-service/src/main/java/dev/orderflow/payment/PaymentController.java) · [Payment transaction](backend/payment-service/src/main/java/dev/orderflow/payment/PaymentService.java)

### Notification Service · `notification-service`

**Owns the buyer's inbox and read state in `platform_notification`.**

1. Consume `ORDER_CONFIRMED` or `ORDER_CANCELLED` and choose the corresponding message.
2. Claim the event UUID and insert the notification in one local transaction. The unique `order_id` guards the one-terminal-message rule.
3. Return paginated inbox results and individual messages using the authenticated buyer UUID.
4. When a buyer marks a message read, update `read_at` only if it is still null. A repeated request preserves the first read timestamp.

[Notification controller](backend/notification-service/src/main/java/dev/orderflow/notification/NotificationController.java) · [Notification service](backend/notification-service/src/main/java/dev/orderflow/notification/NotificationService.java)

### Frontend and supporting Compose services

| Compose service | Workflow |
| --- | --- |
| `frontend` | Nginx serves the React and Vite build, falls back to `index.html` for browser routes, and forwards `/api/` to Gateway. React polls order state and displays checkout, history, notifications, and admin views. |
| `postgres` | Initialize the logical databases on first startup. Each stateful app connects to its own database and applies its Flyway migrations. PostgreSQL commits domain writes, outbox rows, and deduplication claims. |
| `kafka` | Run the local KRaft broker and controller, write keyed records into partitions, and manage consumer-group offsets. |
| `redis` | Store expiring product-detail keys. Inventory reads, populates, or evicts the entries. |
| `postgres-exporter` and `redis-exporter` | Query the respective datastore and expose metrics for Prometheus to scrape. |
| `prometheus` | Scrape Actuator and exporter endpoints, store time series, and evaluate alert rules. |
| `grafana` | Query Prometheus and display the provisioned order platform dashboard. |
| `k6` | Run the optional catalog and checkout stress workload and write a result report. |

[Frontend proxy](frontend/nginx.conf) · [Compose services](compose.yaml) · [Monitoring targets](backend/infra/prometheus/prometheus.yml)

## Run and access the platform

### Start the stack

Run from the repository root. Start Docker Desktop with Linux containers on Windows or a Docker Engine with Compose v2 on macOS or Linux.

```powershell
# Windows
powershell -NoProfile -ExecutionPolicy Bypass -File .\backend\scripts\setup.ps1
docker compose up --build -d --wait
docker compose ps
```

```bash
# macOS or Linux
sh ./backend/scripts/setup.sh
docker compose up --build -d --wait
docker compose ps
```

If Windows uses a different Docker context, use `docker --context desktop-linux compose` in the same commands. Setup generates local credentials in `.env` and reuses an existing file. `docker compose down` stops the stack while retaining the named data volumes. On first Postgres initialization, the mounted SQL creates the service databases. Flyway owns later table and column changes. [Environment variable template](.env.example) · [Startup dependency behavior](https://docs.docker.com/compose/how-tos/startup-order/)

Keep your generated `.env` with the local database volumes. Auth uses `ADMIN_PASSWORD` to create the configured administrator when the account is absent. An existing account keeps the password hash already stored in PostgreSQL.

### Access map

| Surface | Address or command | Credentials and purpose |
| --- | --- | --- |
| Home and catalog | [Storefront](http://localhost:3000/) · [Catalog](http://localhost:3000/shop) | Public |
| Product detail | [Canopy Monitor Riser](http://localhost:3000/products/fw-riser) | Public deep link |
| Saved, checkout, orders, and inbox | [Saved](http://localhost:3000/saved) · [Checkout](http://localhost:3000/checkout) · [Orders](http://localhost:3000/orders) · [Inbox](http://localhost:3000/inbox) | Saved is browser-local. The remaining pages use customer sign-in. |
| Admin workspace | [Inventory administration](http://localhost:3000/admin) | `ADMIN_EMAIL` and `ADMIN_PASSWORD` from `.env` |
| API gateway | [Public product listing](http://localhost:8080/api/products) | Public catalog reads, customer JWT for private actions |
| Grafana | [Fieldwork order platform dashboard](http://localhost:3001/d/order-platform) | User `admin` and `GRAFANA_PASSWORD` from `.env`. These credentials are separate from the storefront account. |
| Prometheus | [Homepage](http://localhost:9090/) · [Scrape targets](http://localhost:9090/targets) · [Rule state](http://localhost:9090/alerts) | Local monitoring UI |
| PostgreSQL | `localhost:5432` from the host, `postgres:5432` inside Compose | User `order_app` and `DB_PASSWORD`. Select the service database you want to inspect. |
| Kafka | `localhost:19092` from the host, `kafka:29092` inside Compose | Use the CLI in the Kafka container for topics and offsets |
| Redis | `redis:6379` inside Compose | Use `docker compose exec redis redis-cli` |
| Spring Actuator | `http://<service-name>:9090/actuator/health` and `/actuator/prometheus` inside Compose | Inspect with `docker compose exec`. Host port 9090 serves Prometheus. |
| Postman | [Import the collection](backend/postman/Distributed-Orders.postman_collection.json) | Use gateway base URL and set `adminPassword` from `.env` for admin requests. |
| k6 | `docker compose run --rm k6` | Uses the optional Compose load test and writes a JSON report under `backend/performance/results/`. |

Use these commands to follow a transaction across the infrastructure. On Windows, use `curl.exe` for standalone curl commands if PowerShell resolves `curl` to an alias.

```bash
docker compose logs -f gateway-service order-service inventory-service payment-service notification-service
docker compose exec -T postgres psql -U order_app -d platform_order -c "\dt"
docker compose exec -T postgres psql -U order_app -d platform_order -c "SELECT id, status, total_cents FROM customer_orders ORDER BY created_at DESC LIMIT 5;"
docker compose exec -T redis redis-cli --scan --pattern "catalogProducts::v3::*"
docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --list
docker compose exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:29092 --describe --group order-service
docker compose exec -T order-service curl -fsS http://localhost:9090/actuator/health
```

**Repeatable demo.** Open a product, add it to the bag, register a customer, open checkout, and approve the simulated payment after the order reaches `AWAITING_PAYMENT`. Repeat with a decline and check that the previously reserved units become available again. Inspect the inbox and look for workflow metrics in Grafana. Try the sold-out Beam Task Lamp for the unavailable purchase state. [Product example](http://localhost:3000/products/fw-task-lamp) · [Order platform dashboard](http://localhost:3001/d/order-platform)

To inspect raw API data, open `http://localhost:8080/api/products/by-sku/fw-riser` or send the following requests. In Postman, take `accessToken` from the login response and use it as the bearer token for the second request.

```http
GET http://localhost:8080/api/products/by-sku/fw-riser

GET http://localhost:8080/api/orders?page=0&size=10
Authorization: Bearer <accessToken>
```

## Gateway and service communication

### The HTTP request path

1. The browser sends a relative request such as `GET /api/products`. The production Nginx configuration proxies `/api/` to `gateway-service:8080`, using Docker DNS. It serves React's `index.html` for browser routes so refreshing `/products/fw-riser` still loads the application.
2. Spring Security applies the gateway's reactive filter chain. Spring Cloud Gateway selects a route using a path predicate and forwards the request to a Compose service URL. The route configuration keeps the original API path. A bearer token sent by the browser travels as the `Authorization` header.
3. The target service validates the token again on protected routes. Its controller validates input and calls a domain service or repository. Its response returns through the gateway and Nginx.
4. Vite supplies the same frontend request shape in development by proxying `/api` to `127.0.0.1:8080`. Vite uses port 3000 with strict port selection. Stop the Compose frontend before running Vite on that port. [Nginx proxy and fallback](frontend/nginx.conf) · [Gateway routes](backend/gateway-service/src/main/resources/application.yaml) · [Vite configuration](frontend/vite.config.js)

| Gateway route ID | Path predicate | Destination |
| --- | --- | --- |
| `auth` | `/api/auth/**`, `/api/users/**` | `auth-service:8080` |
| `inventory` | `/api/products/**`, `/api/admin/products/**` | `inventory-service:8080` |
| `orders` | `/api/orders/**` | `order-service:8080` |
| `payments` | `/api/payments/**` | `payment-service:8080` |
| `notifications` | `/api/notifications/**` | `notification-service:8080` |

**WebFlux and MVC.** The gateway uses Spring Cloud Gateway Server WebFlux with Reactor Netty. Its job is to manage many in-flight forwarding operations with reactive I/O. The five downstream services use Spring MVC and the embedded servlet stack for request handling, including blocking JDBC and JPA work. Keeping the gateway free of business persistence and blocking database calls keeps its responsibility clear. [Gateway Security documentation](https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webflux/spring-security.html) · [Gateway POM](backend/gateway-service/pom.xml)

### When to use HTTP and when to use events

| Interaction | Transport | Why it fits |
| --- | --- | --- |
| Order asks Inventory for prices and availability | Synchronous REST to `POST /internal/catalog/quote` with the current buyer token | Order needs a current answer for checkout and batches all product IDs in one request. |
| Payment checks the payable order | Synchronous REST to `GET /api/orders/{id}` with the current buyer token | Order confirms ownership and supplies the stored amount and state. |
| Inventory, order, and payment report completed facts | Kafka events | Each service can consume independently, retry, and recover its progress through offsets. |
| Notification creates an inbox entry | Kafka consumer | Order completion proceeds independently of inbox processing. |
| Browser displays status | Polling through the gateway | The customer sees eventual workflow results using ordinary HTTP. Order detail polls every 1.5 seconds. |

Internal REST calls go directly to the owning service by Compose hostname, with roughly a two-second connection timeout and a three-second read timeout in the Java clients. The gateway uses a 2.5-second connection timeout and a 10-second response timeout. Downstream-client failures surface as service-unavailable responses where handled by the clients. The inventory quote's internal path has no public gateway route. [Order inventory client](backend/order-service/src/main/java/dev/orderflow/order/InventoryClient.java) · [Payment order client](backend/payment-service/src/main/java/dev/orderflow/payment/PayableOrders.java)

## Security flow

```mermaid
sequenceDiagram
    participant B as Browser
    participant G as Gateway
    participant A as Auth service
    participant D as Protected service
    participant S as Service database
    B->>G: Register or log in
    G->>A: Forward public auth request
    A->>S: Store BCrypt hash or load the account
    A-->>G: Signed JWT after successful login
    G-->>B: Return access token
    B->>G: Authorization Bearer token
    G->>G: Verify signature, issuer, audience and time claims
    G->>D: Forward the bearer header and request
    D->>D: Verify JWT and enforce role or owner rule
    D->>S: Query using authenticated user UUID where applicable
    D-->>B: Authorized API response through gateway
```

- **Registration and login.** Auth normalizes email and stores a salted BCrypt password hash. Registration creates a customer account. Admin bootstrap inserts the configured admin on startup when absent. Registration enforces a 12-character minimum and BCrypt input is limited to 72 UTF-8 bytes. Duplicate emails conflict at the PostgreSQL unique constraint. Login uses a generic invalid-credentials message and performs a dummy BCrypt check for absent accounts. [Auth service](backend/auth-service/src/main/java/dev/orderflow/auth/AuthService.java) · [Account migration](backend/auth-service/src/main/resources/db/migration/V001__accounts.sql)
- **Signing and claims.** Auth signs HS256 tokens through Nimbus. `sub` holds the account UUID, `roles` holds the account role, and the audience is `order-platform-api`. The configured issuer defaults to `order-platform`. The access token is issued with a 30-minute lifetime. Each backend service is configured with the same Base64-encoded HMAC secret. JWT claims are readable by a client holding the token, so the claims carry identity and role information. [JWT encoder and validators](backend/common/src/main/java/dev/orderflow/common/security/JwtSettings.java)
- **Authentication and authorization.** The gateway's reactive filter admits public catalog GETs and the two public auth POSTs. Other API paths require authentication. Downstream servlet services verify JWTs and map the `roles` claim to `ROLE_*` authorities. Catalog mutations use `@PreAuthorize("hasRole('ADMIN')")`. Orders, payments, and notifications query by the UUID in the validated token. A request for another buyer's resource returns `404` through these owner-scoped queries. A signed-in customer making an admin mutation gets `403`. Unauthenticated access to a protected route gets `401`. [Gateway filter](backend/gateway-service/src/main/java/dev/orderflow/gateway/GatewaySecurity.java) · [Servlet filter and role mapping](backend/common/src/main/java/dev/orderflow/common/security/ServletSecurity.java)
- **Browser behavior.** React stores the token in `sessionStorage`, fetches `/api/users/me` to restore the user, and adds the bearer header in its API helper. It clears an expired session on an authenticated `401` and prompts the customer to sign in. Route guards control what the UI shows. The backend role and ownership rules enforce access to the actual records. [React session and route guards](frontend/src/App.jsx) · [Fetch helper](frontend/src/api.js)
- **Trust boundaries.** The demo uses stateless bearer authentication, so the Spring filter chains disable CSRF protection for these header-authenticated APIs. Downstream services and Actuator management ports stay inside the Compose network. Host port mappings bind to loopback. An internal Java client forwards the buyer token for downstream authorization. A production rollout would use HTTPS, explicit service identities, managed key rotation, narrowly scoped database accounts, and an intentional browser session design. [Compose mappings](compose.yaml) · [Spring Security JWT resource server](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)


## Checkout and order state

### Follow one order end to end

```mermaid
sequenceDiagram
    participant U as Storefront via gateway
    participant O as Order service
    participant I as Inventory service
    participant K as Kafka
    participant P as Payment service
    participant N as Notification service

    U->>O: GET order by buyer-scoped checkout key
    alt Existing committed order
        O-->>U: Existing order and current state
    else New checkout
        U->>O: POST quote with product IDs and quantities
        O->>I: Read active products, prices and available stock
        I-->>O: Live batch quote
        O-->>U: Per-line availability, total and canCheckout
        U->>O: POST order with same key and reviewed prices
        O->>I: Recheck active products and prices
        alt Price changed
            O-->>U: 409 and refresh the quote
        else Order accepted
            O->>O: Commit order, price snapshot and outbox row
            O-->>U: 202 PENDING_INVENTORY
            O->>K: ORDER_PLACED
            K->>I: Reserve all product rows in one transaction
            I->>K: INVENTORY_RESERVED or INVENTORY_REJECTED
            K->>O: Apply inventory outcome
            opt Reservation succeeded
                U->>P: Simulate approval or decline
                P->>O: Verify owner, status and stored amount
                P->>P: Save one payment and its outbox row
                P->>K: PAYMENT_SUCCEEDED or PAYMENT_FAILED
                K->>O: Apply payment outcome
            end
            O->>K: ORDER_CONFIRMED or ORDER_CANCELLED
            K->>N: Insert one inbox notification
            opt Cancelled order had a reservation
                K->>I: Release the reserved units once
            end
        end
    end
```

| Current order state | Event or action | Result |
| --- | --- | --- |
| New | Order placement commits | `PENDING_INVENTORY` and an `ORDER_PLACED` outbox row |
| `PENDING_INVENTORY` | `INVENTORY_RESERVED` | `AWAITING_PAYMENT` |
| `PENDING_INVENTORY` | `INVENTORY_REJECTED` | `CANCELLED` with `INSUFFICIENT_STOCK`. The order emits `ORDER_CANCELLED`. |
| `AWAITING_PAYMENT` | `PAYMENT_SUCCEEDED` | `CONFIRMED` and `ORDER_CONFIRMED` |
| `AWAITING_PAYMENT` | `PAYMENT_FAILED` | `CANCELLED` with `PAYMENT_DECLINED` and `ORDER_CANCELLED` |
| Terminal | Duplicate or incompatible transition | The order stays terminal. The consumer uses event claiming and a state check. |

Order reads lock the aggregate when applying workflow events. Only transitions from the expected source state are applied. The final workflow events drive inventory release and notification creation in independent database transactions. As a result, the order can display a terminal state before the inbox entry or stock compensation is visible. [Order controller](backend/order-service/src/main/java/dev/orderflow/order/OrderController.java) · [Order state transitions](backend/order-service/src/main/java/dev/orderflow/order/OrderService.java)

### A quote and a reservation solve different problems

- `POST /api/orders/quote` validates 1–20 unique product IDs and quantities from 1 to 1,000. The result preserves the user's line order and labels each line `AVAILABLE`, `INSUFFICIENT_STOCK`, or `UNAVAILABLE`. It includes current product names and unit prices when available. Unknown or inactive products have no price and are excluded from the quote subtotal.
- The browser compares quoted prices with cart snapshots. When submitting, it sends each reviewed amount as `expectedUnitPriceCents`. The server gets current prices again and returns `409` for a mismatch. API clients that omit this optional field accept the current price sampled by Order. A product that disappears before placement returns `422` for a new order.
- Price acceptance and the stored snapshot happen before an asynchronous reservation. A successful quote indicates the products were available when Inventory read them. The reservation transaction decides which competing order receives the stock.
- A completed order's snapshot includes product identity, name, price in integer USD cents, and quantity. Payment reads the stored amount through the order API. Product edits therefore affect new checkout prices while existing order totals stay tied to their snapshot. [Checkout API and quote rules](backend/order-service/src/main/java/dev/orderflow/order/OrderController.java) · [Order entity](backend/order-service/src/main/java/dev/orderflow/order/CustomerOrder.java)

### Three layers of idempotency

Idempotency means retrying a logical operation produces one intended business effect. A handler may run several times.

| Operation | Key and guard | Replay behavior |
| --- | --- | --- |
| Create order | Unique `(user_id, request_key)`. The browser generates a UUID and persists it with the cart. The controller canonicalizes product IDs and quantities. | Identical lines return the original order's current state. Changed lines with that key return `409`. The database resolves simultaneous creates. |
| Record payment | Primary key `payments.order_id` and a buyer-scoped query. | First stored result wins. Later attempts return it, even when the order is already terminal. |
| Handle event | One event UUID in the receiving service's `processed_events`, inserted in the same transaction as the side effect. | The same event ID becomes a no-op after the first committed application. Retried transactions may claim it again if the prior transaction rolled back. |

The browser changes the cart key only when it changes the logical cart. Before getting a new quote, it asks `GET /api/orders/by-key/{key}` whether an order already committed for that buyer. For example, if a POST succeeds just before the tab loses its response, the reservation may have already consumed the last unit by the time the tab reloads. The lookup finds the accepted order before a fresh stock quote could block a replay. [Checkout logic](frontend/src/Checkout.jsx) · [Order replay tests](backend/order-service/src/test/java/dev/orderflow/order/OrderReplayTest.java) · [Live checkout tests](backend/integration-tests/src/test/java/dev/orderflow/integration/CheckoutIT.java)

### How stock races are resolved

Suppose two orders request the last unit of the same product. The first Inventory transaction locks the product row, sees one available, decrements it, and commits. The second transaction waits for the row, then observes the committed zero and rejects the order. For a multi-line order, Inventory locks products in a stable UUID order, checks every item, and then performs the decrements. One unavailable item causes the whole reservation to fail before any stock is decremented. Stable lock order reduces the chance of circular waits across competing multi-item orders. PostgreSQL's `CHECK (available >= 0)` provides a final invariant. [Inventory workflow](backend/inventory-service/src/main/java/dev/orderflow/inventory/InventoryWorkflow.java) · [PostgreSQL row-level locking](https://www.postgresql.org/docs/17/explicit-locking.html)

Payment failure triggers a **compensating transaction**. Inventory changes a reservation from `RESERVED` to `RELEASED` and adds the original quantities back within one transaction. A replay finds that the reservation was already released. The notification database uses a unique `order_id` as an additional guard against a second terminal inbox entry. Together these steps form an **event-driven saga**, a multi-service workflow that commits locally at each step and compensates when needed. [Payment persistence](backend/payment-service/src/main/java/dev/orderflow/payment/PaymentService.java) · [Notification persistence](backend/notification-service/src/main/java/dev/orderflow/notification/NotificationService.java)

## Kafka and the transactional outbox

### Why Kafka is in the design

Kafka is a persistent, partitioned event log. A topic holds a stream, each partition has an ordered sequence of records, and an offset identifies a record position within a partition. Consumers in the same group share partition work. Separate groups each read the topic independently. This allows Orders, Inventory, and Notification to react to the same order timeline and maintain their own progress. Retention enables replay for events still present in the log. [Apache Kafka design](https://kafka.apache.org/43/design/design/)

| Setting or contract | Fieldwork value and implication |
| --- | --- |
| Workflow topic | `order.workflow.v1`, three partitions, one replica in local Compose |
| Dead-letter topic | `order.workflow.v1.dlt`, matching partition count |
| Kafka record key | Order UUID. Records for that key normally map to one partition while the partitioning scheme stays stable. Ordering is per partition. |
| Event JSON | Event UUID, type, order UUID, user UUID, optional failure reason, and item IDs and quantities for placement |
| Consumer groups | `inventory-service`, `order-service`, and `notification-service`. Each listener handles the event types it owns. Payment publishes results. |
| Producer durability | `acks=all` and producer idempotence. With one replica, the local broker acknowledges for its one in-sync copy. |
| Offset handling | Record acknowledgment mode, auto-commit disabled, and `earliest` for a group without a usable offset |
| Listener failures | Retryable errors use three 1-second retry intervals. Malformed events expressed as `IllegalArgumentException` skip retry. The recoverer publishes to the matching dead-letter partition. |
| Broker networking | Single KRaft broker/controller. Internal clients use `kafka:29092`, and host clients receive the advertised `localhost:19092` endpoint by default. |

Overall event delivery is **at least once**. A broker-level producer retry and an application publishing the same outbox record again are different mechanisms. The second can occur after a process restart. The consumer's database guards are what make business effects idempotent. [Kafka settings](backend/common/src/main/resources/platform-events.yaml) · [Topics and listener recovery](backend/common/src/main/java/dev/orderflow/common/event/EventConfiguration.java) · [Event contract](backend/common/src/main/java/dev/orderflow/common/event/WorkflowEvent.java)

### Kafka topic reference

| Topic | Partitions and replication | Writers | Readers and purpose |
| --- | --- | --- | --- |
| `order.workflow.v1` | Three partitions, replication factor one in the local stack | The Order, Inventory, and Payment outbox relays | `inventory-service`, `order-service`, and `notification-service` each read through their own group. Each service acts on the event types it owns. |
| `order.workflow.v1.dlt` | Three partitions, replication factor one in the local stack | The Spring Kafka listener recoverer after permanent failure or exhausted retries | Operator inspection. The application defines no automatic listener for this topic. The recoverer targets the original partition number. |
| `__consumer_offsets` | Broker-managed internal topic | Kafka's group coordinator | Stores consumer-group progress. Application workflow events belong in the workflow topic. |

| Event type in `order.workflow.v1` | Origin | Service that acts on it |
| --- | --- | --- |
| `ORDER_PLACED` | Order commits a new order | Inventory reserves or rejects stock |
| `INVENTORY_RESERVED` | Inventory commits the reservation | Order advances to `AWAITING_PAYMENT` |
| `INVENTORY_REJECTED` | Inventory records that it cannot reserve all lines | Order cancels and emits `ORDER_CANCELLED` |
| `PAYMENT_SUCCEEDED` | Payment records an approval | Order confirms and emits `ORDER_CONFIRMED` |
| `PAYMENT_FAILED` | Payment records a decline | Order cancels and emits `ORDER_CANCELLED` |
| `ORDER_CONFIRMED` | Order applies the successful payment outcome | Notification creates the terminal inbox entry |
| `ORDER_CANCELLED` | Order applies stock rejection or payment failure | Inventory releases any matching active reservation. Notification creates the terminal inbox entry. |

The producer uses the order UUID as the Kafka record key. The JSON payload carries a separate event UUID used for deduplication. The order UUID identifies the business workflow, while the event UUID identifies one fact within it. `items` contains product UUIDs and quantities for `ORDER_PLACED`. Outcome events use an empty list and include a reason when applicable.

```json
{
  "id": "7e87c780-b0a3-4681-bb99-272dba52c789",
  "type": "ORDER_PLACED",
  "orderId": "159fe6a0-0a25-47bb-aef0-086f48ee2cc5",
  "userId": "feb1d6a3-f28b-4364-a0ae-6c40be6e2a02",
  "items": [
    {"productId": "29c16eb0-5140-490f-af72-bb6147e85f03", "quantity": 1}
  ],
  "reason": null
}
```

Inspect the local topics and committed consumer offsets from the repository root.

```bash
docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --describe --topic order.workflow.v1
docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --describe --topic order.workflow.v1.dlt
docker compose exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:29092 --describe --group order-service
```

[Topic configuration](backend/common/src/main/java/dev/orderflow/common/event/EventConfiguration.java) · [Broker listeners and volumes](compose.yaml) · [Event contract](backend/common/src/main/java/dev/orderflow/common/event/WorkflowEvent.java)

### Why the outbox exists

A database write and a Kafka send use separate systems. If a service writes an order and then crashes before sending the event, the order can be left waiting forever. Sending first creates a different failure window in which Inventory can see an event for an order that never committed. The transactional outbox persists the business write and a row describing the event in the **same PostgreSQL transaction**. The polling relay publishes later. [Transactional outbox pattern](https://microservices.io/patterns/data/transactional-outbox.html)

1. `EventStore.append` requires an existing Spring transaction. It writes the event to `outbox_events` alongside the order, inventory, or payment change. A rollback removes both parts of the attempted write.
2. `OutboxPublisher` polls every 500 ms by default and handles up to 25 ready records per scheduled run. It takes the next ready row with `FOR UPDATE SKIP LOCKED`. Each selected row is processed in its own transaction. Lock skipping lets parallel relays pick different rows. [PostgreSQL SELECT locking clauses](https://www.postgresql.org/docs/17/sql-select.html)
3. The relay sends the event with the order UUID as key, waits for the Kafka result, and deletes the outbox row after acknowledgment. A send failure increments the attempts count and postpones the row with backoff capped at 60 seconds.
4. If a relay crashes after the broker accepts the record but before the database commits the delete, a later relay can send the same event ID again. The receiver's `processed_events` insert and side effect are committed together. If a consumer crashes after the database commits but before it commits the Kafka offset, replay is also safe. [Event store](backend/common/src/main/java/dev/orderflow/common/event/EventStore.java) · [Outbox publisher](backend/common/src/main/java/dev/orderflow/common/event/OutboxPublisher.java) · [Outbox and event claim schema](backend/common/src/main/resources/db/shared/V001__event_delivery.sql)

**Trade-offs to explain.** The polling relay is simple to run and inspect. The poll interval adds latency, and a selected database row stays locked while the producer waits. Dead-lettered events require inspection and a deliberate recovery process. The Kafka replay test republishes the original records and checks that all three consumer groups progressed while the stock, order state, and notification count kept their expected values. [Live replay test](backend/integration-tests/src/test/java/dev/orderflow/integration/KafkaReplayIT.java)

## PostgreSQL and Redis

### PostgreSQL owns durable business data

The service databases use SQL transactions, constraints, indexes, foreign keys inside each domain, and Flyway's recorded migration history. Spring Data JPA supplies repository patterns and query mapping. Hibernate implements JPA, maps entities, and tracks changes within transactions. `JdbcTemplate` handles SQL that needs explicit behavior, such as `INSERT ... ON CONFLICT`, outbox claiming, and conditional updates. Both use the service datasource and its transaction manager. HikariCP supplies a connection pool with a configured maximum of eight connections per stateful service instance. [Shared database configuration](backend/common/src/main/resources/platform-db.yaml)

| Database design choice | What it protects or optimizes |
| --- | --- |
| Unique normalized account email | Concurrent registration of the same email results in a single account |
| Unique product SKU | Stable public product URLs, even when the product name changes |
| Product quantity and price checks | Available stock stays nonnegative and prices stay positive |
| Partial product indexes for active rows, category, and availability | Give PostgreSQL access paths for common catalog queries. Actual use depends on the query and planner. |
| Product `highlights` and `specifications` in JSONB | Stores structured data that varies by product without requiring one column per possible specification |
| `inventory_reservations.order_id` primary key and reservation items | Preserve exactly which units to release for an order |
| Orders indexed on buyer and newest creation time, with UUID tie-breaking | Support scoped history with deterministic sorting |
| Order item snapshots | Preserve quoted names and prices for historical orders |
| A single payment row per order and a unique inbox order ID | Add database-level backstops for repeated effects |
| Outbox index on ready time and ordering fields | Supports finding eligible unpublished rows efficiently |

The catalog uses bounded offset pagination. A large catalog could benefit from keyset pagination for deep pages and a dedicated indexing strategy for substring search. The current name and SKU search uses case-insensitive matching, and the read path can return lightweight catalog rows or richer details by SKU. Flyway migrations own schema evolution while Hibernate validates the schema at startup. [Inventory migrations](backend/inventory-service/src/main/resources/db/migration) · [Order migration](backend/order-service/src/main/resources/db/migration/V010__orders.sql) · [Inbox migration](backend/notification-service/src/main/resources/db/migration/V010__notifications.sql)

The entity manager stays closed during response rendering because `open-in-view` is disabled. Service methods prepare DTOs while the needed database state is available. That boundary helps make extra reads and lazy-loading dependencies explicit. Demo insertion uses `ON CONFLICT (sku) DO NOTHING` so existing entries keep admin edits across restarts. [Demo catalog seed](backend/inventory-service/src/main/resources/demo/expanded-catalog.sql)

### PostgreSQL schema reference

The service separation is at the **database** level. For example, `platform_order` is a logical database, `public` is a schema within that database, and `public.customer_orders` is one of its tables. Each app connects to its own database on the same local PostgreSQL server. The bootstrap database `platform` is the local default database and exporter connection target. [Database creation SQL](backend/infra/postgres/init.sql) · [PostgreSQL schema namespaces](https://www.postgresql.org/docs/17/ddl-schemas.html)

| Database | Domain tables in `public` | Shared workflow tables in `public` |
| --- | --- | --- |
| `platform_auth` | `accounts` | — |
| `platform_inventory` | `products`, `inventory_reservations`, `inventory_reservation_items` | `outbox_events`, `processed_events` |
| `platform_order` | `customer_orders`, `order_items` | `outbox_events`, `processed_events` |
| `platform_payment` | `payments` | `outbox_events`, `processed_events` |
| `platform_notification` | `notifications` | `outbox_events`, `processed_events` |
| `platform` | — | — |

Each of the five service databases has its own Flyway-managed `flyway_schema_history` table. The four event-enabled apps apply the shared workflow migration independently, so each listed `outbox_events` and `processed_events` belongs to that service's database. Inventory and Order use both tables in their workflows. Payment writes outbox records. Notification claims incoming events. [Database configuration](backend/common/src/main/resources/platform-db.yaml) · [Event database configuration](backend/common/src/main/resources/platform-events.yaml)

#### Auth tables

| Table | Columns | Keys and checks |
| --- | --- | --- |
| `accounts` | `id UUID`, `email VARCHAR(254)`, `name VARCHAR(100)`, `password_hash VARCHAR(60)`, `role VARCHAR(16)`, `created_at TIMESTAMPTZ` | Primary key `id`. Unique `email`. Role allows `CUSTOMER` or `ADMIN`. |

[Accounts migration](backend/auth-service/src/main/resources/db/migration/V001__accounts.sql)

#### Catalog and inventory tables

| Column in `products` | Type | Constraint or meaning |
| --- | --- | --- |
| `id` | `UUID` | Primary key |
| `sku` | `VARCHAR(60)` | Unique public product identifier |
| `name` | `VARCHAR(160)` | Product name |
| `description` | `VARCHAR(1000)` | Product detail copy |
| `unit_price_cents` | `BIGINT` | Positive unit price in integer USD cents |
| `available` | `BIGINT` | Available units, zero or greater |
| `active` | `BOOLEAN` | Public catalog visibility |
| `category` | `VARCHAR(24)` | Defaults to `OTHER`. Allowed values are `DESK`, `TECH`, `STATIONERY`, `LIGHTING`, and `OTHER`. |
| `image_key` | `VARCHAR(24)` | Defaults to `NONE`. The image-key check in migration V013 lists permitted assets. |
| `highlights` | `JSONB` | Array of feature text. Defaults to an empty JSON array. |
| `specifications` | `JSONB` | Array of label and value objects. Defaults to an empty JSON array. |

| Reservation table | Columns | Keys and checks |
| --- | --- | --- |
| `inventory_reservations` | `order_id UUID`, `status VARCHAR(16)` | Primary key `order_id`. Status allows `RESERVED`, `REJECTED`, or `RELEASED`. |
| `inventory_reservation_items` | `order_id UUID`, `product_id UUID`, `quantity INTEGER` | Composite primary key `(order_id, product_id)`. Foreign keys to the local reservation and product tables. Quantity must be positive. |

The catalog has partial indexes `products_active_name_idx` on `(name, id)` for active products, `products_active_category_name_idx` on `(category, name, id)` for active products, and `products_in_stock_category_name_idx` on `(category, name, id)` for active products with available stock. [Initial inventory migration](backend/inventory-service/src/main/resources/db/migration/V010__catalog_and_inventory.sql) · [Category and asset migration](backend/inventory-service/src/main/resources/db/migration/V011__catalog_presentation.sql) · [Detail fields migration](backend/inventory-service/src/main/resources/db/migration/V012__rich_catalog_details.sql) · [Valid image keys](backend/inventory-service/src/main/resources/db/migration/V013__expand_product_images.sql)

#### Order, payment, and notification tables

| Database and table | Columns | Keys and checks |
| --- | --- | --- |
| `platform_order.public.customer_orders` | `id UUID`, `user_id UUID`, `request_key UUID`, `total_cents BIGINT`, `status VARCHAR(24)`, nullable `reason VARCHAR(40)`, `created_at TIMESTAMPTZ`, `updated_at TIMESTAMPTZ` | Primary key `id`. Unique `(user_id, request_key)`. Positive total. Status allows `PENDING_INVENTORY`, `AWAITING_PAYMENT`, `CONFIRMED`, and `CANCELLED`. |
| `platform_order.public.order_items` | `order_id UUID`, `line_number INTEGER`, `product_id UUID`, `name VARCHAR(160)`, `unit_price_cents BIGINT`, `quantity INTEGER` | Composite primary key `(order_id, line_number)`. Foreign key to the local `customer_orders` table. Positive price and quantity. |
| `platform_payment.public.payments` | `order_id UUID`, `user_id UUID`, `amount_cents BIGINT`, `currency VARCHAR(3)`, `status VARCHAR(16)`, `created_at TIMESTAMPTZ` | Primary key `order_id`. Positive amount. Status allows `SUCCEEDED` or `FAILED`. |
| `platform_notification.public.notifications` | `id UUID`, `user_id UUID`, `order_id UUID`, `type VARCHAR(24)`, `message VARCHAR(200)`, `created_at TIMESTAMPTZ`, nullable `read_at TIMESTAMPTZ` | Primary key `id`. Unique `order_id`. Type allows `ORDER_CONFIRMED` or `ORDER_CANCELLED`. |

The order history index `customer_orders_history_idx` and inbox index `notifications_inbox_idx` both use `(user_id, created_at DESC, id DESC)` for buyer-scoped queries. [Order schema](backend/order-service/src/main/resources/db/migration/V010__orders.sql) · [Payment schema](backend/payment-service/src/main/resources/db/migration/V010__payments.sql) · [Notification schema](backend/notification-service/src/main/resources/db/migration/V010__notifications.sql)

#### Shared event tables

| Table | Columns | Keys and purpose |
| --- | --- | --- |
| `outbox_events` | `id UUID`, `aggregate_id UUID`, `event_type VARCHAR(40)`, `payload TEXT`, `created_at TIMESTAMPTZ DEFAULT now()`, `available_at TIMESTAMPTZ DEFAULT now()`, `attempts INTEGER DEFAULT 0` | Primary key is the event `id`. `aggregate_id` holds the order UUID. `payload` holds the serialized event JSON. `outbox_ready_idx` indexes `(available_at, created_at, id)`. |
| `processed_events` | `id UUID`, `processed_at TIMESTAMPTZ DEFAULT now()` | Primary key is the consumed event `id`. The unique claim and business mutation commit in the same transaction. |

All listed domain and event columns are required except `customer_orders.reason` and `notifications.read_at`. [Shared event schema](backend/common/src/main/resources/db/shared/V001__event_delivery.sql)

#### Physical foreign keys

```mermaid
erDiagram
    INVENTORY_PRODUCTS ||--o{ INVENTORY_RESERVATION_ITEMS : product_id
    INVENTORY_RESERVATIONS ||--o{ INVENTORY_RESERVATION_ITEMS : order_id
    ORDER_CUSTOMER_ORDERS ||--o{ ORDER_ITEMS : order_id
```

The product and reservation relationships live inside `platform_inventory`. The order-to-lines relationship lives inside `platform_order`. Cross-service UUIDs such as payment `order_id`, order item `product_id`, and order `user_id` are application references validated through API or event contracts.

Inspect the deployed schema without selecting customer records. The same commands work for the other service databases by changing `-d`.

```bash
docker compose exec -T postgres psql -U order_app -d platform_inventory -c "\dt public.*"
docker compose exec -T postgres psql -U order_app -d platform_inventory -c "\d+ public.products"
docker compose exec -T postgres psql -U order_app -d platform_order -c "\d+ public.customer_orders"
```

### Redis speeds up a specific read path

```mermaid
flowchart LR
    R["GET product by UUID or SKU"] --> L["Look up Redis key"]
    L -->|"Hit"| H["Return cached metadata"]
    L -->|"Miss or cache read fails"| P["Read active product from PostgreSQL"]
    P -->|"Populate for two minutes when possible"| L2["Redis"]
    P --> U["Return product metadata"]
    W["Admin update commits"] --> X["Evict UUID and SKU cache keys"]
    S["Live stock and checkout quote"] --> Q["Read PostgreSQL"]
```

- **Cache-aside.** Spring Cache's `@Cacheable` wraps the product details read. Spring Data Redis manages keys, with Lettuce providing the client connection. Jackson stores the typed product view as JSON. The `catalogProducts::v3::` prefix isolates the serialized shape after catalog changes. Reads through UUID and SKU have distinct keys. [Catalog cache configuration](backend/inventory-service/src/main/java/dev/orderflow/inventory/CatalogCache.java)
- **Freshness policy.** Entries expire two minutes after creation or write. Admin writes publish a catalog change that evicts both cache keys after the database commit. A failed cache operation is logged and catalog reads can continue from PostgreSQL. A failed eviction can leave a stale detail until expiry. Product listings, stock, quote calculations, and reservation decisions read current database state. [Post-commit eviction](backend/inventory-service/src/main/java/dev/orderflow/inventory/CatalogInvalidation.java) · [Spring Data Redis cache semantics](https://docs.spring.io/spring-data/redis/reference/redis/redis-cache.html)
- **Reason for the boundary.** Catalog metadata is read often and changes occasionally. Stock changes every time the saga reserves or releases units. Database locks, constraints, and transactions make stock correctness predictable. Redis improves read latency and reduces repeated database reads for the cacheable metadata.

### Redis database and key reference

The local Redis server exposes 16 logical database indexes, `0` through `15`. Inventory uses **database index 0**, the default for a new Redis connection. Compose gives Inventory the host `redis` and port `6379` without selecting an alternate database. The application assigns no workload to indexes `1` through `15`. The Spring cache name `catalogProducts` is a key namespace inside Redis database 0. [Inventory Redis configuration](backend/inventory-service/src/main/resources/application.yaml) · [Redis logical database selection](https://redis.io/docs/latest/commands/select/)

| Redis detail | Fieldwork value |
| --- | --- |
| Compose connection | `redis:6379`, available within the Compose network |
| Client and cache owner | Inventory uses Spring Data Redis and Lettuce. The Redis exporter queries Redis for metrics. |
| Cache name and prefix | `catalogProducts` with prefix `catalogProducts::v3::` |
| UUID key | `catalogProducts::v3::<product-uuid>` |
| SKU key | `catalogProducts::v3::sku:<UPPERCASE-SKU>` |
| Value type | A Redis string containing the JSON-serialized `ProductView` |
| Value fields | `id`, `sku`, `name`, `description`, `unitPriceCents`, `active`, `category`, `imageKey`, `highlights`, and `specifications` |
| TTL and invalidation | Two minutes from a cache write. Catalog updates evict the UUID and SKU entries after commit. |
| Live business data | PostgreSQL stores available stock, reservations, accounts, orders, payments, and notifications. The browser stores the shopping bag, saved items, and access token. |

For example, reading the Arc Wireless Mouse by SKU can populate `catalogProducts::v3::sku:FW-MOUSE`. Reading the same product by UUID can populate `catalogProducts::v3::29c16eb0-5140-490f-af72-bb6147e85f03`. Fetch the detail first, then inspect the entries before they expire.

```bash
docker compose exec -T redis redis-cli CONFIG GET databases
docker compose exec -T redis redis-cli INFO keyspace
docker compose exec -T redis redis-cli -n 0 --scan --pattern "catalogProducts::v3::*"
docker compose exec -T redis redis-cli -n 0 TYPE "catalogProducts::v3::sku:FW-MOUSE"
docker compose exec -T redis redis-cli -n 0 TTL "catalogProducts::v3::sku:FW-MOUSE"
docker compose exec -T redis redis-cli -n 0 GET "catalogProducts::v3::sku:FW-MOUSE"
```

[Cache serialization and TTL](backend/inventory-service/src/main/java/dev/orderflow/inventory/CatalogCache.java) · [Cache lookup methods](backend/inventory-service/src/main/java/dev/orderflow/inventory/CatalogService.java) · [Post-commit eviction](backend/inventory-service/src/main/java/dev/orderflow/inventory/CatalogInvalidation.java)

### Terms worth explaining in an interview

| Term | What it means here |
| --- | --- |
| ACID | A PostgreSQL transaction commits its local writes together, keeps its constraints valid, isolates concurrent effects according to its isolation level, and makes committed data durable. |
| Eventual consistency | The browser can encounter an older state while asynchronous work progresses. Polling makes the completed state visible. |
| Pessimistic locking | Inventory locks product rows before deciding whether its transaction can reserve stock. |
| Optimistic precondition | The admin submits the available count they saw. If it has changed, the conditional business operation returns a conflict and the UI refreshes. |
| Materialized view of a workflow | The inbox table is a stored, buyer-queryable representation of terminal order events. |
| Source of truth | Each service's PostgreSQL database owns its state. Application cache entries and Kafka messages serve different access and communication needs. |


## Backend and frontend implementation

### Backend reading order

1. Read the gateway routes and JWT filters to see how a request enters the system.
2. Read `CatalogController` and `CatalogService` to see request DTOs, list filters, typed views, transaction boundaries, and cache eviction.
3. Read `OrderController` and `OrderService` together. The controller validates the cart and gets the quote. The service performs the database transaction, snapshots the lines, and handles state changes.
4. Read `InventoryWorkflow`, `PaymentController`, and `NotificationService` alongside the event contract. Track where each published event came from and which conditions allow a next state.
5. Read `EventStore` and `OutboxPublisher`. Locate the transaction around each event claim and domain change.
6. Read the integration tests to see which assumptions are exercised against real PostgreSQL, Redis, Kafka, and HTTP services. [Integration test module](backend/integration-tests)

The Java services use constructor injection, controllers for REST, services for domain decisions, repositories for data access, and DTOs for external API shapes. Bean Validation rejects malformed fields, quantities, or query parameters. Spring's `ProblemDetail` support and shared controller advice provide structured errors for domain failures and request validation. Configuration comes from environment variables and common YAML imports. [Structured API errors](backend/common/src/main/java/dev/orderflow/common/http/RestErrors.java) · [Shared configuration](backend/common/src/main/resources)

| Response | Typical cause |
| --- | --- |
| `201 Created` | New account or catalog product |
| `202 Accepted` | Order placement accepted for asynchronous reservation or a recorded payment awaiting downstream order handling |
| `400 Bad Request` | Invalid UUID, duplicate cart lines, out-of-range quantity, or malformed changes |
| `401 Unauthorized` | Missing or invalid credentials or invalid login |
| `403 Forbidden` | Authenticated account lacks the admin role, or a gateway policy denies the route |
| `404 Not Found` | Missing product, unpublished product, or no resource owned by the current buyer for that ID or key |
| `409 Conflict` | Stale price or stock precondition, conflicting idempotency key, or payment in an ineligible order state |
| `422 Unprocessable Entity` | A product disappeared before a new order could be placed |
| `503 Service Unavailable` | A required synchronous quote or order service could not provide a usable response |

### Frontend design to explain

| Area | Implementation | Why it matters |
| --- | --- | --- |
| Routing | React Router maps home, shop, `/products/:sku`, saved, checkout, orders, inbox, and admin | The URL can be opened directly, copied, and restored after refresh |
| Shareable filters | Catalog search, category, sorting, stock filter, and page are encoded in query parameters. Malformed values normalize to safe defaults. | Browser history and shared links restore the same catalog view |
| Product details | SKU-based fetch for metadata, a separate live stock request, and same-category recommendations | Stable URLs and current availability use separate read lifecycles |
| State ownership | Component state for forms and dialogs, browser local storage for cart and saved products, session storage for access tokens, and the backend for checkout and order state | Choose the storage lifetime according to the data |
| Remote state | `useRemote` binds results to the requested path and token, aborts obsolete requests, and cleans up polling | A slow older response should not replace the current view |
| API boundary | Browser Fetch wrapper attaches JSON headers, bearer token, and checkout key. It maps structured API errors and authenticated `401` responses into UI behavior. | A common request path makes error handling consistent |
| Checkout | Recover by key, quote, highlight changed prices or stock shortages, and submit the same key with reviewed prices | A network interruption or stale cart can be resolved in the UI |
| Admin forms | Form data becomes typed JSON, prices become integer cents, and stock changes require the displayed count | The UI and API share explicit validation and concurrency rules |
| Assets and layout | Vite builds static files. CSS grid and media queries adapt pages, and JPEG atlases supply catalog photography. Nginx serves assets and SPA routes. | Faster asset delivery, usable phone layouts, and working nested links |
| Accessibility | Labeled controls, named buttons, native dialogs, focus styles, status announcements, and responsive checks | Important shopping and admin actions are discoverable by keyboard and assistive tools |

The remote hook starts dependent requests through effects and aborts requests on change or unmount. It polls order lists every five seconds, detail every 1.5 seconds, inbox every eight seconds, and product stock every 15 seconds on the relevant views. Polling keeps the web tier simple. At higher browser traffic, backoff, visibility-aware refresh, or server-sent events are candidates for reducing repeated status requests. [Remote hook](frontend/src/useRemote.js) · [Order and inbox pages](frontend/src/Orders.jsx) · [React effect lifecycle](https://react.dev/reference/react/useEffect)

Saved products are reconciled in a single bounded lookup by SKU. The browser keeps a snapshot so an item that becomes inactive can still be identified and removed. The checkout path revalidates data from PostgreSQL and preserves the idempotency key across a reload. The frontend uses `AbortController` for requests and uses the confirmed server response to move to the order detail page. [Catalog filters](frontend/src/catalog.js) · [Product page](frontend/src/ProductPage.jsx) · [Saved products](frontend/src/Saved.jsx) · [Checkout](frontend/src/Checkout.jsx) · [Admin workspace](frontend/src/Admin.jsx)

## Dependencies and toolchain

### Maven dependency map for every module

The parent POM selects Java 21 and Spring Boot `3.5.15`. It imports the Spring Cloud `2025.0.3` BOM, a dependency-management list that coordinates compatible Spring Cloud versions. Maven Wrapper uses `3.9.11`. The service modules use `spring-boot-maven-plugin` to repackage their runnable JARs. The common library is a regular JAR. [Parent POM](backend/pom.xml) · [Maven Wrapper configuration](backend/.mvn/wrapper/maven-wrapper.properties)

The two shared groups below make the exact per-service dependency list easier to read.

| Group | Direct Maven dependencies |
| --- | --- |
| **Service foundation** | `dev.orderflow:common`, `spring-boot-starter-actuator`, `micrometer-registry-prometheus`, `spring-boot-starter-test` in test scope |
| **Servlet and database** | `spring-boot-starter-web`, `spring-boot-starter-validation`, `spring-boot-starter-oauth2-resource-server`, `spring-boot-starter-data-jpa`, `flyway-core`, `flyway-database-postgresql`, `postgresql` in runtime scope |

| Module | Direct dependencies and their use here |
| --- | --- |
| [Gateway](backend/gateway-service/pom.xml) | Service foundation plus `spring-cloud-starter-gateway-server-webflux` for routing and `spring-boot-starter-oauth2-resource-server` for reactive JWT verification |
| [Auth](backend/auth-service/pom.xml) | Service foundation plus Servlet and database. Uses security and persistence for BCrypt hashes, registration, login, admin bootstrap, and tokens. |
| [Inventory](backend/inventory-service/pom.xml) | Service foundation plus Servlet and database, `spring-kafka` for order events and publishing inventory results, `spring-boot-starter-data-redis` for Redis access, and `spring-boot-starter-cache` for the cache abstraction |
| [Order](backend/order-service/pom.xml) | Service foundation plus Servlet and database and `spring-kafka` for the outbox and order state consumer |
| [Payment](backend/payment-service/pom.xml) | Service foundation plus Servlet and database and `spring-kafka` for publishing payment outcomes |
| [Notification](backend/notification-service/pom.xml) | Service foundation plus Servlet and database and `spring-kafka` for consuming terminal order events |
| [Common](backend/common/pom.xml) | `spring-data-commons`, `spring-boot-starter-web`, `spring-boot-starter-validation`, `spring-boot-starter-oauth2-resource-server`, `spring-boot-starter-jdbc`, `spring-boot-starter-actuator`, and `spring-kafka`, all in provided scope. Shared code uses these APIs and consuming applications supply the runtime dependencies they need. |
| [Integration tests](backend/integration-tests/pom.xml) | Test-scoped `spring-boot-starter-test`, `jackson-databind`, and `kafka-clients`. `maven-failsafe-plugin` runs the live integration suite under the `integration` profile. |

### What each Spring dependency contributes

| Dependency | Know this for an interview |
| --- | --- |
| `spring-boot-starter-web` | Spring MVC, JSON HTTP handling, embedded Tomcat, and the `RestClient` used by internal Java HTTP adapters |
| `spring-cloud-starter-gateway-server-webflux` | Reactive gateway routes, path predicates, Reactor Netty forwarding, and gateway observations |
| `spring-boot-starter-validation` | Jakarta Validation annotations and Hibernate Validator for request bodies, list constraints, and method inputs |
| `spring-boot-starter-oauth2-resource-server` | Bearer authentication filters and JWT support. Spring Security supplies authorization and BCrypt. Nimbus supplies token encoding and decoding. |
| `spring-boot-starter-data-jpa` | Spring Data repositories, JPA access through Hibernate, transactions, and the JDBC datasource stack |
| `spring-data-commons` | Shared types such as `Page`, used by the common pagination response |
| `spring-boot-starter-jdbc` | `JdbcTemplate`, datasource integration, and pooled SQL access. JPA brings a JDBC stack into the stateful applications. |
| `flyway-core` and `flyway-database-postgresql` | Versioned schema migrations and PostgreSQL-specific support |
| `org.postgresql:postgresql` | JDBC driver that translates Java database calls into the PostgreSQL protocol |
| `spring-kafka` | Kafka listeners, producer template, topic administration, consumer group integration, retry and dead-letter handling |
| `spring-boot-starter-data-redis` | Spring Data Redis and Lettuce for the catalog cache infrastructure |
| `spring-boot-starter-cache` | Cache abstraction and annotations such as `@Cacheable` and `@CacheEvict` |
| `spring-boot-starter-actuator` | Health endpoints and auto-configured JVM, HTTP, datasource, and other observations |
| `micrometer-registry-prometheus` | Exposes Micrometer series in the Prometheus scrape format |
| `spring-boot-starter-test` | JUnit Jupiter, AssertJ, Mockito, Spring test utilities, and Awaitility for eventual assertions |
| `jackson-databind` | Java-to-JSON conversion for REST, workflow payloads, caches, and integration assertions. It is an explicit test dependency in the integration module. |
| `kafka-clients` | Kafka network client. The integration suite uses it explicitly to replay records and inspect group offsets. |

Selected resolved versions from the gateway and inventory JARs give a practical picture of what the starters brought in.

| Library | Resolved version | Role |
| --- | --- | --- |
| Spring Cloud Gateway Server | `4.3.5` | Routing and proxying |
| Spring Security | `6.5.11` | Web and method security |
| Hibernate ORM | `6.6.53.Final` | JPA implementation and JSONB mapping |
| HikariCP | `6.3.3` | JDBC connection pooling |
| PostgreSQL JDBC | `42.7.11` | SQL wire client |
| Flyway Core | `11.7.2` | Schema migration engine |
| Spring Kafka and Kafka Java client | `3.3.16` and `3.9.2` | Spring integration and broker wire client |
| Lettuce | `6.6.0.RELEASE` | Redis client |
| Jackson Databind | `2.21.4` | JSON serialization and parsing |
| Nimbus JOSE + JWT | `9.37.4` | JWT signing and validation primitives |
| Micrometer | `1.15.12` | Metrics instrumentation |
| Reactor Netty HTTP and embedded Tomcat | `1.2.18` and `10.1.55` | Gateway networking and the downstream servlet runtime |

### Frontend npm dependencies

The following versions are the resolved versions in the lockfile. The package manifest describes the allowed ranges. Node 24 is the Docker build runtime. The production container serves the build through Nginx. [Frontend package manifest](frontend/package.json) · [Frontend lockfile](frontend/package-lock.json) · [Frontend Dockerfile](frontend/Dockerfile)

| Package | Resolved version | Purpose |
| --- | --- | --- |
| `react` and `react-dom` | `19.3.1` | Components, effects, state, and browser rendering |
| `react-router-dom` | `7.18.6` | Routes, navigation, product parameters, and catalog search parameters |
| `lucide-react` | `0.562.0` | Interface icons |
| `@fontsource-variable/dm-sans` | `5.3.0` | Bundled UI typeface |
| `@fontsource-variable/manrope` | `5.3.0` | Bundled heading typeface |
| `vite` | `7.3.8` | Development server, API proxy, and static production build |
| `@vitejs/plugin-react` | `5.2.0` | React transform and development refresh |
| `@playwright/test` | `1.58.2` | Browser tests for customer, admin, and responsive workflows |
| `node:test` | Built into Node | Catalog, cart, money, and API-helper unit tests |

Native browser APIs supply Fetch, URL query parsing, storage, request cancellation, and dialogs. React state and a small data-fetching hook keep the client state model local to this project.

### Infrastructure and other tools

| Technology | Project use |
| --- | --- |
| Java 21, Maven, Eclipse Temurin | Compile the Spring services, run the tests, and package each executable service image |
| PostgreSQL `17-alpine` | Durable data, concurrent stock reservation, unique idempotency keys, and transactional outboxes |
| Apache Kafka `4.3.0` | Workflow topic and dead letters. The Compose Kafka broker version is separate from the application client version. |
| Redis `7.4-alpine` | Expiring product metadata cache |
| Docker and Compose | Build and run applications, resolve service names, check health, load configuration, and persist named volumes |
| Nginx `1.28-alpine` | Serve the Vite output, load nested SPA routes, and proxy API requests |
| Prometheus `v3.5.0` | Scrape service and infrastructure metrics, query time series, and evaluate alert rules |
| Grafana `12.1.1` | Visualize the provisioned Prometheus dashboard |
| PostgreSQL exporter `v0.17.1` and Redis exporter `v1.76.0` | Convert infrastructure status and runtime statistics into Prometheus metrics |
| k6 `1.0.0` | Repeatable mixed catalog and checkout load test with thresholds |
| Postman and Newman | Manual collection and command-line API workflow checks |
| GitHub Actions | Run the repository's verification workflow against the Compose stack |

The Dockerfiles use separate build and runtime stages. The backend image copies only the selected service JAR into a Java runtime and runs under an unprivileged user. The frontend image copies the built static assets into Nginx. See the source for the complete image references and build settings. [Compose images](compose.yaml) · [Backend Dockerfile](backend/Dockerfile) · [Verification workflow](.github/workflows/verify.yml)

To inspect every resolved transitive dependency, run these from the relevant directory. The install step puts the shared Maven module into your local Maven repository so individual-module inspection can resolve it.

```bash
# From backend
sh ./mvnw -DskipTests install
sh ./mvnw -Pintegration dependency:tree
sh ./mvnw -pl inventory-service help:effective-pom

# From frontend
npm ci
npm ls --all
```

On Windows use `.\mvnw.cmd` in place of `sh ./mvnw`. Use the module POMs for direct declarations and the dependency tree for libraries pulled in through starters.


## Testing and observability

### Test strategy and evidence

| Level | What it proves | Current verified suite |
| --- | --- | --- |
| Java unit tests | Business rules and isolated dependencies, including workflow transitions, security checks, inventory decisions, and idempotence | 23 tests |
| Live Java integration | HTTP routing, real database constraints, stock races, live quotes, access control, and Kafka replay | 14 tests across the running Compose services |
| JavaScript unit tests | Cents conversion, URL filter normalization, safe cart restoration, and idempotency-key behavior | 6 tests |
| Playwright | Product deep links, saved state, stock handling, changed price, lost response, admin edits, and mobile layout | 7 tests |
| Postman/Newman | Repeatable API workflow through token handling, payment, inbox, and stock correction | Verified against the gateway |
| PowerShell smoke | Basic readiness, business flow, live metrics, and Grafana provisioning | Verified on the integrated Compose stack |
| k6 | Mixed read traffic and complete asynchronous checkouts under a configured ramp | All thresholds passed in the recorded local run |

Command order while working on a change matters. Use unit tests for fast business feedback. Then run the local Compose integration tests, browser tests, and a bounded performance workload for the paths you changed. The expanded catalog and checkout tests were written first and initially failed against the old stack on missing routes, stock filtering, and acceptance of stale prices. [Backend integration tests](backend/integration-tests) · [Frontend unit tests](frontend/test) · [Browser tests](frontend/e2e) · [CI workflow](.github/workflows/verify.yml)

```powershell
# From backend on Windows
.\mvnw.cmd verify
.\mvnw.cmd -Pintegration -pl integration-tests verify
.\mvnw.cmd -Pintegration -pl integration-tests "-Dit.test=KafkaReplayIT" verify
```

```bash
# From backend on macOS or Linux
sh ./mvnw verify
sh ./mvnw -Pintegration -pl integration-tests verify

# From frontend with Node 24 and the Compose stack running
npm ci
npm test
npm run build
npx playwright install chromium
npm run test:e2e
```

From the repository root, run `powershell -NoProfile -ExecutionPolicy Bypass -File .\backend\scripts\smoke.ps1 -CheckMonitoring` on Windows and `pwsh -NoProfile -File ./backend/scripts/smoke.ps1 -CheckMonitoring` on macOS or Linux. Run integration and browser tests against the local seeded stack. Tests exercise actual writes with isolated fixtures. [Smoke script](backend/scripts/smoke.ps1) · [Testing overview](README.md#testing-and-observability)

### Read the dashboard like an engineer

**Instrumentation path.** Spring Boot Actuator exposes health and Prometheus metrics on container port 9090. Micrometer records HTTP observations, JVM and datasource metrics, and custom workflow meters. Prometheus scrapes every 10 seconds by default. Grafana reads Prometheus through a provisioned datasource and dashboard. The nine scrape targets cover six Java applications, PostgreSQL and Redis exporters, and Prometheus itself. [Spring Boot Actuator metrics](https://docs.spring.io/spring-boot/3.5/reference/actuator/metrics.html) · [Scrape configuration](backend/infra/prometheus/prometheus.yml) · [Dashboard JSON](backend/infra/grafana/dashboards/order-platform.json)

| Signal | How to interpret it |
| --- | --- |
| `up` | Last scrape success for each configured target. Use `pg_up` and `redis_up` for the exporter's upstream connection state. |
| Gateway request rate and errors | Traffic and server-error rate by gateway route |
| API p95 latency | The approximate latency below which 95% of measured requests fall in the selected time window |
| `workflow_outbox_pending` | Current unpublished rows. A rising value can point to broker delays or an underprovisioned relay. |
| `workflow_outbox_retries_total` | Failed publish attempts counted by the relay |
| `workflow_events_published_total` | Published outbox events by type |
| `workflow_events_deadlettered_total` | Listener records sent to the dead-letter topic |
| Kafka consumer lag panel | Application-reported fetch lag on assigned partitions. Use the Kafka group CLI for committed offsets and consumer-group lag. |
| Redis cache hits and misses | Whether product detail reads are benefiting from the cache |
| JVM heap and HikariCP usage | Signals of application memory pressure and competition for database connections |

The alert rules flag scrape failure, an unavailable PostgreSQL or Redis target, recent dead letters, and an outbox backlog. Open Prometheus **Alerts** to see rule state. The supplied stack evaluates alerts locally. An external notification route would require an additional alert delivery configuration. [Prometheus alert rules](backend/infra/prometheus/alerts.yml)

Paste one query at a time into the Prometheus expression browser.

```promql
up

workflow_outbox_pending{application="order-service"}

sum by (event_type) (increase(workflow_events_published_total[5m]))

sum by (application) (increase(workflow_events_deadlettered_total[10m]))

sum by (routeId) (rate(spring_cloud_gateway_requests_seconds_count[2m]))

histogram_quantile(
  0.95,
  sum by (le, application) (
    rate(http_server_requests_seconds_bucket{uri=~"/api/.*"}[2m])
  )
)
```

A counter rises as operations happen. `rate` estimates activity per second and handles counter resets. A gauge can move in either direction, which suits the current backlog. A histogram provides bucket counts from which Prometheus can estimate percentiles. Use metrics to see the system pattern, logs to inspect specific errors, and the order ID or event ID to correlate application records. Distributed tracing would add a timeline per cross-service request. [Prometheus query functions](https://prometheus.io/docs/prometheus/latest/querying/functions/)

### Local load-test result

Run `docker compose run --rm k6` from the root. The script ramps for 75 seconds toward 300 catalog reads per second and 10 checkout attempts per second. Checkout includes the key lookup, live quote, placement, polling to reservation, simulated payment, and polling to confirmation. A `404` for a fresh checkout key is an expected lookup result and the script marks it accordingly. [Workload and thresholds](backend/performance/mixed-stress.js) · [k6 threshold semantics](https://grafana.com/docs/k6/latest/using-k6/thresholds/)

| Measure | Recorded local result |
| --- | ---: |
| HTTP requests | 14,587 |
| Confirmed checkouts | 389 |
| Failed HTTP requests and dropped iterations | 0 |
| p95 catalog HTTP latency | 8.13 ms |
| p95 checkout HTTP request latency | 25.83 ms |
| p95 end-to-end checkout time | 1.63 s |

Keep request latency and workflow latency separate when presenting this result. An individual HTTP call can complete quickly while the customer waits for several calls, outbox polling, Kafka delivery, and state refreshes. The numbers describe a specific workload on the single-machine Docker Desktop setup. Rerun the script to generate your own machine-readable report at `backend/performance/results/mixed-stress.json`. [Benchmark summary](README.md#local-benchmark)

## Problems encountered and solutions

The first set describes problems observed while building and testing the project. The last set explains failures that drove the design and how the tests exercise them.

### Backend and infrastructure problems observed

| Symptom | Cause | Fix and evidence |
| --- | --- | --- |
| The first common-module build failed on `Page` and JWT validation. | The shared library needed a direct compile-time declaration for Spring Data's `Page` type, and `OAuth2TokenValidator` exposes no `.and()` method in the resolved API. | Added `spring-data-commons` in provided scope and used `DelegatingOAuth2TokenValidator` to combine default issuer validation with an audience validator. Maven verification and JWT tests passed. |
| Docker commands initially found the CLI while the engine connection failed. | Docker Desktop's engine had yet to start. The project uses Linux containers on the Desktop Linux context. | Started Docker Desktop and verified `docker --context desktop-linux compose ps` and the Compose health checks before running API tests. |
| The Grafana Kafka lag panel was empty while consumers were processing events. | The panel filtered a different Kafka metric and topic-label shape from the series actually exposed by Micrometer. | Queried live metric names and labels, switched the panel to assigned-partition `records_lag` with topic label `order_workflow_v1`, and verified one series for each consumer application. |
| The earlier API accepted a POST with a stale checkout price. | Order used a fresh catalog read without checking what the customer had just reviewed. | Added per-line `expectedUnitPriceCents` and a conflict response, then made React fetch a new quote. The red integration and browser cases passed after the change. |
| Product details now had two lookup keys and could become stale after an admin edit. | UUID and SKU detail entries are cached independently, and the richer product view changed the cached JSON shape. | Added post-commit eviction for both keys and bumped the cache namespace. Integration tests read a cached product, edit it, and observe the new detail immediately in the normal connected case. |

Sources for the fixes include the [common POM](backend/common/pom.xml), [JWT tests](backend/auth-service/src/test/java/dev/orderflow/auth/JwtSettingsTest.java), [Grafana dashboard configuration](backend/infra/grafana/dashboards/order-platform.json), [checkout integration tests](backend/integration-tests/src/test/java/dev/orderflow/integration/CheckoutIT.java), and [catalog detail integration tests](backend/integration-tests/src/test/java/dev/orderflow/integration/CatalogDetailsIT.java).

### Frontend problems observed

| Symptom | Cause | Fix and evidence |
| --- | --- | --- |
| The storefront was served on port 3001 when the intended browser URL was port 3000. | Grafana initially occupied host port 3000. | Swapped the host mappings and aligned Compose, strict Vite port selection, Playwright, and the smoke script. Verified the shop and admin on 3000 and Grafana on 3001. |
| Product information fell below the fold on narrow screens. | The square photo appeared above the product title after the layout collapsed to one column. | Reordered the responsive grid areas so title, price, and description lead on small screens. Playwright checks the title's position and the viewport width. |
| Refreshing or sharing a product required a detail route with actual URL state. | The earlier catalog displayed details in a dialog. | Added SKU-based React routes and the matching public API. Nginx serves the SPA entry point on nested browser URLs. Browser tests reload a product URL and follow related-product links. |
| Catalog images were large for the number of products being added. | The original hero and catalog assets were PNGs. | Encoded the photographic assets as JPEGs and reused CSS-positioned atlases. All four JPEG assets total about 1.17 MB. The prior two PNGs together exceeded 5 MB. |

See [responsive and checkout browser tests](frontend/e2e/storefront.spec.js), [product route tests](frontend/e2e/product-detail.spec.js), and [asset and proxy documentation](frontend/README.md).

### Distributed failures tested by design

| Failure scenario | Mechanism and proof |
| --- | --- |
| Two requests create the same order at once | The same buyer and request key hit a database unique constraint. Live tests send simultaneous requests and check one order and one reservation. |
| Two different orders compete for the last unit | PostgreSQL row locks and a single inventory transaction serialize claims on the same product. The integration test expects a reservation and a rejection. |
| A browser loses the accepted response | Playwright lets the POST complete on the server, drops the response, and reloads checkout. The buyer-scoped lookup finds the original order. |
| Kafka delivers the same workflow records again | The integration suite republishes the original events and waits for consumer offsets to move. Separate state checks confirm stock and inbox counters. |
| A payment is declined | The order emits a cancellation event. Inventory releases the matching reservation once and the inbox records the terminal outcome. |

A strong interview example is the lost HTTP response. Explain that the transport error gives the browser an unknown outcome. The order may have committed and used the final unit. The stable checkout key ties subsequent attempts to the same logical operation, and the read-by-key endpoint gives the UI a recovery path even after a refresh.

## Build a system like this from scratch

### Learn the pieces in this order

| Foundation | What to be able to implement |
| --- | --- |
| HTTP and JSON | Method, path, body, headers, response codes, timeouts, and structured validation errors |
| Java and Spring | Constructor injection, controllers, service classes, DTOs, profiles, test contexts, and transaction boundaries |
| SQL and PostgreSQL | Primary and foreign keys, unique constraints, migrations, index plans, transactions, row locks, and atomic conflict handling |
| Browser application | Component state, effects and cleanup, routes, forms, Fetch, responsive layout, and browser storage lifetimes |
| Authentication | Password hashing, token signing, verification, expiration, role checks, and record ownership |
| Messaging | Topics, partitions, keys, consumer groups, offsets, retry, dead letters, and idempotence |
| Operations | Containers, volumes, service DNS, health, instrumentation, alerting, and a repeatable traffic model |

### Build one working path at a time

| Step | Build | Proof you can move on |
| --- | --- | --- |
| 1. Specify the workflow | List actors, states, invariants, and failure cases. Decide what a confirmed, failed, and repeated request means. | You can describe the state transitions and acceptance criteria without framework terms. |
| 2. Make the project runnable | Create a Maven parent with Java and Spring versions. Add a Spring Boot module, a PostgreSQL container, a health endpoint, and environment settings. | One reproducible command starts the first API, and its health can be checked. |
| 3. Add database migrations | Define tables and constraints with Flyway. Use UUIDs, positive prices in cents, and stable lookup keys. | Fresh and existing databases reach the same expected schema. |
| 4. Add authentication and ownership | Implement registration, BCrypt, login, JWT validation, and admin/customer separation. | Tests cover unauthorized, forbidden, buyer-owned, and cross-account requests. |
| 5. Implement catalog and stock | Build admin writes, public reads, pagination, and a safe stock adjustment operation. | Test stock bounds, deactivated products, stale admin changes, and duplicate SKU handling. |
| 6. Build a checkout contract | Give the frontend a quote, enforce reviewed prices, and persist price snapshots and idempotency keys. | Retries return the same order. A stale price yields a conflict with no new order. |
| 7. Add an outbox and Kafka | Write domain data with the outbox row. Include a stable event ID, partition key, and dead-letter strategy. | A duplicate event leaves the expected committed business state unchanged. |
| 8. Implement the reservation saga | Reserve all items in one locked transaction. Publish inventory and payment results, update order state, and compensate on decline. | Two distinct orders for one remaining unit produce one reservation. A decline restores that reservation. |
| 9. Add notification and history views | Store terminal messages and owner-scoped order summaries with stable sorting. | The customer sees one terminal message per order and an accurate snapshot after price edits. |
| 10. Add the gateway and shop | Configure routes and same-origin proxying. Build browse, product, cart, checkout, and admin paths with loading, empty, and failure states. | A browser reloads an order or product deep link and recovers from an interrupted checkout. |
| 11. Add a read cache | Cache stable metadata after the correct database path works. Choose TTL, key shape, serialization, and invalidation. | Edits become visible after commit and the stateful workflow uses live database data. |
| 12. Verify and operate it | Add unit, integration, browser, and load tests. Instrument the business workflow and document local access. | You can name one measured bottleneck, explain a failure, and show how to diagnose it. |

Define the required guarantees before selecting tools. A small initial implementation can use modules and one process to teach the business model. Fieldwork separates the services to practice ownership, cross-process failure recovery, and asynchronous workflows. Its heap sizes, connection pool settings, Kafka partition count, and benchmark are concrete local choices that should be revisited with production traffic and failure targets.


## Interview questions and answers

### Architecture and choices

| Question | Answer to practice |
| --- | --- |
| Why split these domains? | Authentication, catalog and stock, orders, payments, and notifications have different rules and update patterns. Each owns its data and can change independently through API or event contracts. The cost is network dependencies, asynchronous consistency, deployment coordination, and recovery work. |
| Why use a gateway with Nginx already present? | Nginx serves the SPA and provides one browser origin for APIs. Spring Cloud Gateway is the API routing and authentication layer and exposes route-level metrics. Spring services enforce their own roles and record ownership. |
| Does the gateway discover services? | The local gateway uses configured URLs with Docker Compose service DNS. Compose translates names such as `order-service` to addresses on its network. Endpoint configuration can change across environments. |
| Why does it use WebFlux? | Gateway routing is I/O-heavy and uses reactive forwarding. Downstream services use Spring MVC with blocking persistence and internal HTTP clients. The gateway's thin role makes the two models easy to separate. |
| What data moves over REST? | A caller uses REST when it needs an immediate answer. The order service requests current product data, and payment verifies order ownership, payable state, and the stored amount. |
| What data moves over Kafka? | Events carry already committed workflow facts such as an order placement or a payment outcome. Interested groups update their own database after reading the record. |
| Why use Kafka for these events? | Kafka gives the system durable event logs, partition ordering, independent consumer groups, retained offsets, and replay. It fits a workflow with several services reacting to the same order history. |
| Why use Redis? | A cache hit serves frequently requested catalog metadata without another PostgreSQL read. TTL and explicit eviction manage freshness. Live quantities and purchase decisions use the database. |
| Why use PostgreSQL for inventory? | Row locks, constraints, atomic writes, and consistent local commits support all-or-none reservations and durable order history. |
| Is there a shared database? | The demo shares the PostgreSQL server and local account. Each stateful service connects to its own logical database and owns its tables and migrations. Cross-domain references are passed through contracts. |

### Consistency, recovery, and concurrency

| Question | Answer to practice |
| --- | --- |
| Why return `202` when placing an order? | The order and its outbox row are durable, and stock reservation continues asynchronously. The client can poll the order's current state. |
| Does a live quote hold inventory? | The quote reads current availability. The inventory transaction reserves stock later. Two customers can see one unit available, and the row lock decides which order gets it. |
| Why store prices in cents and on order items? | Integer cents avoid fractional floating-point arithmetic. The order snapshot links payment and history to the unit prices accepted at placement even when the catalog changes later. |
| Why check the unit price on every line? | A total can match when one line goes up and another goes down. Per-line checks preserve what the customer reviewed for each product. |
| What happens when the client retries after a timeout? | The client can keep the same checkout key and query the order by that buyer-scoped key. A submitted retry with the same items returns the committed order. |
| How does a simultaneous duplicate order get caught? | A pre-read gives a fast replay path. The unique constraint on buyer and checkout key resolves the race inside PostgreSQL. |
| What makes Kafka delivery at least once? | A process can lose an acknowledgment or restart before its offset or local bookkeeping commits. A previously handled event can then be delivered or republished. |
| Why use a transactional outbox? | It closes the window between committing a business write and recording that an event must be sent. The event can be published when the broker is available. |
| Why do you still need event deduplication with an idempotent producer? | The producer option handles certain retries at the producer level. An outbox replay can submit the same event as a fresh send. A database event ID claim controls the business effect. |
| When does a Kafka offset become safe to advance? | The service commits the relevant database work and returns successfully from its transactional record handler. Advancing the group offset before that commit can lose a change after a crash. |
| How does the saga undo work? | A payment decline publishes a cancellation fact. Inventory releases the original reservation in a new committed transaction, and Notification writes the outcome. |
| How is a stock adjustment protected against a concurrent reservation? | The admin sends the observed available count. Inventory locks the row and validates that precondition before changing it. The UI refreshes on conflict. |
| What happens if Redis is unreachable? | The catalog cache error handler can continue with database reads. Latency and database load may rise. Inventory correctness remains guarded by the database transaction. |
| What happens if Kafka is unavailable while the stack is already running? | Outbox rows can accumulate in PostgreSQL. The relay retries eligible records and processes the backlog when connectivity is restored. The order can stay pending while the reservation event waits. |
| When would you open the dead-letter topic? | Investigate repeated or permanent message failures there. Identify the event, fix the cause, and plan any replay using the original identity and state checks. |

### Security, performance, and delivery

| Question | Answer to practice |
| --- | --- |
| Authentication versus authorization? | Authentication establishes identity by validating the bearer token. Authorization checks the role for admin operations and the token's account UUID for private records. |
| Why hash passwords with BCrypt? | BCrypt stores a salted, deliberately expensive password hash, making offline password guessing more expensive. A successful login creates a separate signed token. |
| Is logging in with Spring Security the same as using an identity provider? | Fieldwork's Auth service issues its own local HS256 tokens. Spring Security resource-server filters verify bearer tokens. A production identity provider could manage issuer metadata, JWKS, rotation, and refresh flows. |
| Why verify JWTs in each downstream service? | It keeps the trust rule with the protected resource. Services authenticate internal calls and enforce their own data ownership. |
| Why do cross-account reads often use `404`? | Owner-scoped queries keep the API response identical for an unknown record and one that belongs to another buyer. |
| What are the risks of browser token storage? | A script running in the same origin can read session storage. A production design should assess XSS risk, lifetime, CSP, and refresh-token handling. Cookie-based sessions introduce separate CSRF considerations. |
| Why choose UTC timestamps and UUIDs? | UTC instants compare consistently across services. UUIDs let domains generate IDs independently and pass stable identifiers through URLs and events. |
| How do you add fields safely across services? | Apply additive migrations, use tolerant contracts where appropriate, roll out readers and writers in a compatible order, and test old and new combinations. Persisted Redis formats can use a new key namespace. |
| What do p95 and a throughput number tell you? | p95 is a distribution percentile for a specific metric and window. Throughput is work per unit of time. Quote both with workload, duration, error rate, and environment. |
| How would you estimate work in progress? | Little's Law relates average work in progress to average arrival rate and mean time in the system. As an illustrative example, 10 checkout attempts per second with a 1.2-second mean workflow yields about 12 in flight. Use a mean for this estimate and track p95 separately. |
| How would you find a performance bottleneck? | Separate HTTP time from workflow time. Check gateway latency, database pool saturation and locks, outbox backlog and retries, Kafka offsets, and consumer throughput. Change one variable and rerun the workload. |
| Why use live integration tests as well as mocks? | Unit tests isolate decisions quickly. Live integration tests verify PostgreSQL constraints and locks, real HTTP authentication, topic delivery, event replay, and service wiring. |
| What would you improve first for production? | Prioritize failure guarantees and user impact. Define reservation expiry and real payment semantics, add TLS and managed identities, strengthen durability and recovery, and measure service-level objectives under representative traffic. |

## Production design follow-ups

These are discussion topics for scaling or hardening the application beyond the local demo.

| Topic | Design work to consider |
| --- | --- |
| Real payment | Introduce provider-backed payment intent state, provider idempotency keys, verified webhooks, reconciliation, and refund workflows. Define how a late success and a cancellation compete. |
| Abandoned carts and reserved stock | Add an expiry policy for unpaid reservations with a durable transition. Use versioned state or serialized commands to ensure expiry and payment cannot both win. |
| Availability and recovery | Configure replicated Kafka and highly available PostgreSQL, define backup and restore objectives, test recovery from lost nodes, and decide how to deal with lagging replicas. |
| Outbox scaling | Measure the poller's lock duration and backlog. Compare batching or a change-data-capture relay when throughput justifies the added infrastructure. Preserve causal ordering and event IDs. |
| Stream compatibility | Define event schema compatibility, consumer upgrades, data retention, and an operator-owned replay procedure. Treat changes to partitioning as a migration that can affect ordering. |
| Catalog growth | Use query plans and production traffic to choose cursor pagination, full-text or trigram search, and read scaling. Add cache stampede protection only where metrics show a concurrent miss problem. |
| Identity and boundary enforcement | Use TLS, service identity, controlled JWT verification keys, scoped database accounts, network policies, and a deliberate browser session and rate-limit strategy. |
| Monitoring and health | Add end-to-end business SLOs, tracing across HTTP and Kafka, alert routing, and an explicit runbook for a stuck order, outbox backlog, or dead-letter record. |
| Retention and privacy | Define deletion and replay windows for operational data. Establish how long to retain processed-event IDs while preserving replay guarantees. |
| Scale of deployment | Keep the actual business boundaries clear. Scale gateway, inventory, and consumers according to observed traffic and contention. Kafka group parallelism depends on the number of partitions. |

The current demo uses simulated payments and in-app notifications. Carts and saved products are scoped to the current browser. An unpaid order retains its reservation until the workflow receives a payment outcome. Compose runs a single Kafka broker and PostgreSQL instance, so the local benchmark describes a functional workload and its measured latencies.

## Practice exercises

1. Draw the architecture with two colors. Use one for synchronous request paths and another for Kafka delivery. Identify all locations where a visit can fail after a committed write.
2. Create two test orders for a product with one available unit. Explain which lock prevents an oversell and why the quote still allowed both shoppers to proceed.
3. Run only `KafkaReplayIT`. Explain what the stable event ID, consumer offset, and database constraints each prove.
4. Read the same product twice, edit it as admin, and read by both UUID and SKU. Explain the cache key shapes, who evicts them, and why eviction happens after commit.
5. Reproduce the lost-response case in Playwright. Describe what the browser knows, what the order database knows, and how the checkout key reconciles those two views.
6. Open Grafana while running k6. Explain the difference between request duration and time until an order becomes `CONFIRMED`. Then describe which signals would help investigate an outbox backlog.
7. Sketch how you would add reservation expiry. Name the new state, its source of time, the race with payment, the event it emits, and the tests you would write before changing code.

Read the [project README](README.md) for the runnable project overview, [frontend guide](frontend/README.md) for assets and development, and [Compose configuration](compose.yaml) for the actual network and deployment settings.
