# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build & Test Commands

```bash
# Build all modules
mvn clean install

# Build all modules, skip tests
mvn clean install -DskipTests

# Build a single module (with dependencies)
mvn clean install -pl bootcamp-framework-microservice -am
mvn clean install -pl bootcamp-framework-ai -am

# Run all tests
mvn test

# Run a single test class
mvn test -Dtest=GatewayApplicationContextTest -pl bootcamp-framework-gateway

# Run integration tests
mvn verify
```

All modules compile with `maven.compiler.release=25`. No preview features are used, so no `--enable-preview` flag is needed anywhere — do not reintroduce it without an actual preview API to justify it.

Each service module has a `*ApplicationContextTest` that refreshes the full Spring context with Nacos and RocketMQ switched off or mocked, and Kafka listeners not started (`spring.kafka.listener.auto-startup=false`, bootstrap pointed at a dead port). These are the regression guard for framework upgrades — a moved autoconfiguration class or an ambiguous bean surfaces here rather than at deploy time. Keep them passing.

## Running Services Locally

Infrastructure prerequisites: **Nacos** (`:8848` — in `doc/docker/nacos/`: `cp .env.example .env`, set the token, `docker compose up -d && ./init-nacos.sh`; its MySQL lives inside that stack, no service has a datasource of its own), **RocketMQ** (`:9876` — `docker compose up -d && ./init-rocketmq.sh` in `doc/docker/rocketmq/`), **OTLP collector** (`:4318`).

Start the auth server first — other services validate JWT against it:

```bash
mvn spring-boot:run -pl bootcamp-framework-auth
mvn spring-boot:run -pl bootcamp-framework-microservice
mvn spring-boot:run -pl bootcamp-framework-producer
mvn spring-boot:run -pl bootcamp-framework-gateway
OPENAI_API_KEY=<your-key> mvn spring-boot:run -pl bootcamp-framework-ai
```

## Architecture Overview

This is a **Spring Boot 4.2.0 / Spring Cloud 2026.0.0 / Java 25** multi-module Maven project.

Spring Cloud and Boot versions are coupled: Spring Cloud's compatibility verifier is on by default and fails startup on a mismatch. Spring Cloud 2026.0.x accepts only Boot 4.2.x (2025.1.x accepts only 4.1.x), so the two move together. Spring Cloud Alibaba 2025.1.0.0 predates Boot 4.2 but loads cleanly against it; re-check when SCA ships a release built on 4.2. Keep `spring-cloud-dependencies` imported ahead of `spring-cloud-alibaba-dependencies` so `spring-cloud-commons` resolves from the newer train rather than SCA's older parent.

### Modules

| Module | Role | Port |
|--------|------|------|
| `bootcamp-framework-gateway` | API Gateway (WebFlux/non-blocking) — JWT validation, circuit breaker | 8080 |
| `bootcamp-framework-microservice` | Core service — REST APIs, RocketMQ and Kafka consumers | 20000 (from its Nacos config) |
| `bootcamp-framework-producer` | Message producer service (RocketMQ and Kafka), Feign client to microservice | 8081 (from its Nacos config; Boot's 8080 default would collide with the gateway) |
| `bootcamp-framework-ai` | Spring AI service — Chat, Embedding | 8082 |
| `bootcamp-framework-auth` | OAuth2 Authorization Server — issues JWT tokens for all services | 9000 |
| `bootcamp-framework-toolkit` | Shared utility library | — |
| `bootcamp-framework-dto` | Shared DTOs (no framework dependencies) | — |

### Key Technology Choices

- **Service Discovery & Config:** Alibaba Nacos (`:8848`) — services register here; dynamic config (feature toggles) is pushed from Nacos rather than stored in local `application.yml`. All five services share the `bootcamp-dev` namespace and the `BOOTCAMP` group: Nacos discovery is namespace-scoped, so the gateway's `lb://` routes and the microservice→producer Feign call only resolve when every service registers in the same namespace. Config stays per service through the `<app-name>.yml` dataId; `doc/docker/nacos/seed/` holds what each service expects to find there.
- **Security:** Spring Authorization Server (`bootcamp-framework-auth`) issues JWTs. All downstream services are OAuth2 Resource Servers that validate tokens against the auth server's JWKS endpoint (`http://localhost:9000/oauth2/jwks`). The Gateway forwards tokens downstream via `TokenRelay` filter.
- **Messaging:** Apache RocketMQ (`:9876`) and Kafka (`:9092`) side by side — the producer publishes the same JSON `MessageEvent` to either (`POST /message/rocketmq-send`, `POST /message/kafka-send`), and the microservice's `BootcampFrameworkConsumer` / `KafkaMessageConsumer` both hand it to `MessageEventHandler`. Listeners must rethrow: a swallowed exception counts as consumed on both brokers. Retries and dead letters differ per broker — see "When a record cannot be handled" in `doc/docker/kafka/kafka.md`. RocketMQ's `maxReconsumeTimes` is set to 3 (the -1 default means 16 redeliveries over hours, or unlimited in orderly mode). Kafka uses `KafkaErrorHandlingConfiguration` (3 × 5 s in place, then `<topic>-dlt`; unparseable values go there at once); `bootcamp.kafka.listener=retry-topic` switches to non-blocking `@RetryableTopic`. The `lab` profile adds failure injection and a load generator (`lab` packages) for comparing the two; it is off unless `spring.profiles.active=lab`.
- **AI:** Spring AI 2.1.0 with OpenAI backend (`OPENAI_API_KEY` env var required). Chat, streaming and embedding endpoints in `AiServiceImpl`.
- **Inter-service calls:** Spring Cloud OpenFeign with Nacos load balancing.
- **Circuit breaking:** Resilience4j through Spring Cloud CircuitBreaker (Sentinel was removed: it enforced no rules and its dashboard was never deployed). The Gateway uses reactor-resilience4j; its breakers time out after `bootcamp.gateway.circuit-breaker.timeout` (default 5s, set in `GatewayCircuitBreakerConfig`); without it Resilience4j's 1s default silently sends slower healthy calls to `/fallback`. The microservice's Feign clients use servlet Resilience4j (`spring.cloud.openfeign.circuitbreaker.enabled`), so `ProducerCaller` falls back to `ProducerCallerFallback`; Resilience4j's 1s TimeLimiter is disabled there (`spring.cloud.circuitbreaker.resilience4j.disable-time-limiter`) so Feign's own timeouts govern. `MicroserviceApplicationContextTest` asserts both. `@EnableFeignClients` names its package explicitly — bare, it would only scan `config/`. There is no rate limiting today; if it is needed, add Resilience4j `RateLimiter` (`resilience4j-spring-boot4`) or the gateway's `RequestRateLimiter`. AspectJ (`spring-boot-starter-aspectj`) is declared in each module that has an `ObservedAspect`; it used to arrive with the Sentinel starter.
- **Virtual threads:** `spring.threads.virtual.enabled: true` in all services.
- **Observability:** Micrometer + OTel tracing (OTLP export to `:4318`), Prometheus metrics at `/actuator/prometheus`.
- **Gateway routing:** Defined as Java `@Bean RouteLocator` in `BootcampFrameworkGatewayApplication`, not in YAML.

### Gateway Route Map

| Path pattern | Downstream service | Notes |
|---|---|---|
| `/api/v1/**` (excl. `/api/v1/ai/**`) | `bootcamp-framework-microservice` | TokenRelay, circuit breaker |
| `/api/v1/ai/**` | `bootcamp-framework-ai` | TokenRelay |
| `/oauth2/**`, `/.well-known/**` | `bootcamp-framework-auth` | No auth required |
| `/message/**`, `/user/**` | `bootcamp-framework-producer` | TokenRelay |

### Data Flow

```
Client → Gateway (WebFlux, JWT validation) → downstream services
           ├── /api/v1/**   → Microservice (RocketMQ + Kafka consumers, Feign→Producer)
           ├── /api/v1/ai/** → AI service (OpenAI chat, embedding)
           ├── /oauth2/**   → Auth server (JWT issuance)
           └── /message/**  → Producer (RocketMQ + Kafka publisher)
```

### Auth Flow

`bootcamp-framework-auth` uses Spring Authorization Server with an in-memory `RegisteredClient` (`bootcamp-client` / `bootcamp-secret`). RSA key pair is generated in memory on startup — **JWKs are not persisted**, so tokens issued before a restart become invalid. Supported flows: `client_credentials`, `authorization_code`, `refresh_token`.

Both security filter chains live in `auth/config/SecurityConfig`: `@Order(1)` for the protocol endpoints, `@Order(2)` for form login. Boot's own authorization server chain backs off as soon as any `SecurityFilterChain` bean exists, so the `@Order(1)` chain must stay — without it `/oauth2/token`, `/oauth2/jwks` and `/.well-known/openid-configuration` all redirect to `/login` while the context still loads cleanly. `AuthApplicationContextTest` calls those endpoints over HTTP to guard this.

### Actuator

Every service permits only `/actuator/health/**`, `/actuator/info` and `/actuator/prometheus` anonymously; everything else under `/actuator` needs a token (or a login, on auth). `shutdown` is not exposed anywhere. The resource servers and the gateway run with CSRF disabled, so do not widen the anonymous matcher back to `/actuator/**` — with `shutdown` exposed that let a single anonymous POST stop the service. Each `*ApplicationContextTest` asserts this over HTTP.

## Docker Deployment

- Microservice `Dockerfile` uses `azul/zulu-openjdk-alpine:25-jre`, exposes port 8080, JVM heap fixed at 256MB. The base image must stay on the same major as `maven.compiler.release`, and the image copies the repackaged jar, so `mvn package` has to have run the `repackage` goal (bound in the root pom).
- Local Nacos: `doc/docker/nacos/docker-compose.yml` runs Nacos 3.1.1 (pinned to the nacos-client that `spring-cloud-alibaba-dependencies` resolves — bump both together) with its own MySQL 8.4; `init-nacos.sh` bootstraps the admin user, namespace and `seed/*.yml` configs (git-ignored `seed-local/` overrides carry real values; existing configs are only overwritten with `FORCE=1`). Console at `http://localhost:8880` (8080 on the host belongs to the gateway). `.env` and `seed-local/` are git-ignored — never commit a token or the microservice app-key/secret. `doc/docker/mysql/` is a standalone MySQL recipe unrelated to Nacos.
- Local RocketMQ: `doc/docker/rocketmq/docker-compose.yml` runs RocketMQ 5.5.0 (same minor as the services' rocketmq-client 5.5.1, which the root pom pins over Spring Cloud Alibaba's 5.3.1; see the comment there for the exclusions) as nameserver + single broker + dashboard at `http://localhost:8890`; `init-rocketmq.sh` creates `bootcamp-framework-topic` and `bootcamp-producer`. The broker advertises `127.0.0.1:10911`, so only host-side clients can use it, and the dashboard shares the broker's network namespace for that reason. `BootcampFrameworkConsumer` consumes `bootcamp-framework-topic` as JSON `MessageEvent` (has an `Instant`, so the Jackson 2 `ObjectMapper` bean in `JacksonConfiguration` must keep its `findAndRegisterModules()` — without the jsr310 module every event fails to parse and, now that failures are rethrown, ends up in `%DLQ%bootcamp-framework-consumer` after three redeliveries).
- Local Kafka: `doc/docker/kafka/docker-compose.yml` runs Kafka 4.3.1 in KRaft mode as one broker+controller node plus kafka-ui at `http://localhost:8895`; `docker-compose.cluster.yml` is a three-node variant for replication experiments (same host ports, run one at a time); `init-kafka.sh` creates `bootcamp-framework-kafka` and its dead-letter topic `bootcamp-framework-kafka-dlt` (Boot manages spring-kafka 4.2.0 → kafka-clients 4.4.0). Client settings live in Nacos (`spring.kafka.*` in the producer and microservice seeds) and need a service restart to change. Host-side clients bootstrap on `127.0.0.1:9092`; containers use `kafka:19092` — two advertised listeners, see `doc/docker/kafka/kafka.md`.
- OpenAI API key: configured via Nacos / environment variables, not hardcoded.
