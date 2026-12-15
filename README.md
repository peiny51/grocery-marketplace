# Grocery Marketplace

A single-store grocery platform built with Java 21, Spring Boot, PostgreSQL, and Vue 3. Shoppers can browse products, build a guest cart, schedule delivery or pickup, and pay through a simulator or Stripe test mode. Staff manage the catalog and fulfill orders from role-specific dashboards.

## Engineering highlights

- **Checkout and inventory** use PostgreSQL transactions to reserve stock and delivery slots. Retry-safe checkout and payment handling prevent duplicate orders and repeated payment processing.
- **Search and activity** use Elasticsearch for product search and autocomplete, and Redis for bestseller and trending lists and checkout rate limiting.
- **Asynchronous orders** use RabbitMQ for flash sale requests and expired orders. An outbox stores expiry events alongside order changes.
- **Web and Android** share the Vue storefront. Nginx serves the web app and proxies API requests, and Capacitor packages the Android app.

## Run locally

Install Java 21, Node.js 22.12 or later, and PostgreSQL 16. With PostgreSQL running locally on port 5432, use a database administrator account to run:

```bash
createuser -h 127.0.0.1 -P marketplace
createdb -h 127.0.0.1 -O marketplace marketplace
```

From the repository root, prepare the backend configuration and start the API. After copying the [template](backend/config/local.properties.example), set `local.dev.password` to the database role's password and choose a `marketplace.admin.password` before starting. Flyway initializes the schema.

```bash
cd backend
cp config/local.properties.example config/local.properties
# Edit config/local.properties before starting.
CHECKOUT_RABBITMQ_ENABLED=false ./mvnw spring-boot:run
```

In another terminal, run from the repository root:

```bash
cd frontend
npm ci
npm run dev
```

Open the [storefront](http://127.0.0.1:5173/), [staff sign-in](http://127.0.0.1:5173/admin/login), or [Swagger UI](http://127.0.0.1:8080/swagger-ui.html). To add a product, sign in as `admin`, create a category and subcategory, then create a product with a description, price, and stock. Upload its main image and publish it.

Run Elasticsearch for search and category listings, Redis for rankings and rate limiting, and RabbitMQ with Redis for flash sales. Start RabbitMQ and omit `CHECKOUT_RABBITMQ_ENABLED=false` to use broker-backed order expiry. The PostgreSQL-only startup command uses scheduled database checks for expiry.

## Nginx and Android

With Nginx installed and the API running, build and serve the frontend:

```bash
npm ci --prefix frontend
VITE_API_BASE_URL=/api npm run build --prefix frontend
./deploy/nginx/manage.sh start
```

The [local Nginx entry point](http://127.0.0.1:8088/) serves the built storefront. See the [Android debug setup](mobile/README.md) to run it on a phone or emulator.

## Tests

Create a separate PostgreSQL role and database both named `marketplace_test`, set `local.test.password` in the local config, and run `./mvnw verify` from `backend/`. The Vue type check and production build run with `npm run build` from `frontend/`.
