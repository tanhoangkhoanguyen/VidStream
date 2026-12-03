# gRPC job protocol for workers

Goal: workers take jobs over gRPC (#166): one server-streaming `Claim` that pushes jobs, unary calls for the rest. Checked 2026-11-28 with Spring Boot **4.1.2**, Java 25, Caddy 2.10.2 and Traefik 3.5.6 (local Docker); a throwaway service, generated data only.

## Stack

| Piece | Finding |
|---|---|
| Versions | Boot 4.1 manages gRPC itself: `spring-boot-starter-grpc-server` / `-client` (spring-grpc 1.1.2, grpc-java 1.84.1, protobuf 4.36.2). No extra BOM. |
| Server | Netty on its own port, `spring.grpc.server.port` (default 9090); Tomcat keeps `server.port`. Every `BindableService` bean is served. |
| Codegen | A small `generateProto` task runs `protoc` and `protoc-gen-grpc-java` (Maven, by OS classifier), not the protobuf Gradle plugin (pitfalls). The gRPC plugin's version comes from the Boot BOM; `protoc` is pinned to Boot's `protobuf-java`. |
| Auth | A `@GlobalServerInterceptor` bean reads `authorization` from the metadata; a bad token closes the call `UNAUTHENTICATED` (unary and stream alike). |
| Also served by default | `grpc.health.v1.Health` and server reflection. |

## Results

| Test | Result |
|---|---|
| Push on the stream, direct | 1–2 ms from send to receive |
| Through Caddy (`reverse_proxy h2c://…`, TLS) and Traefik (`h2c://` service, TLS) | 4–7 ms |
| Stream idle 7+ min, no keepalive, through either proxy | Still open; the next job arrives in 5 ms |
| Worker killed, direct or through either proxy | Server's cancel handler runs 5–55 ms later |
| Server killed, through either proxy | Worker gets **`INTERNAL`** (`RST_STREAM`), not `UNAVAILABLE` |
| Bad token | `UNAUTHENTICATED`, for `Heartbeat` and `Claim` |

## Pitfalls

| Pitfall | Effect | Fix |
|---|---|---|
| Protobuf Gradle plugin, 0.9.6 and 0.10.1, on Gradle 9.9 | `generateProto` holds a `Project`: the configuration cache fails. 0.10.x also leaves `protoc` and the gRPC plugin without versions (Boot 4.1.2 aligns them for 0.9.6 only) | Our own `generateProto` task |
| `import "google/protobuf/empty.proto"` | Needs the well-known types on the proto path | A `Done` message of our own |
| Server keepalive default `2h` | A worker gone without a TCP close (network loss) holds its stream for hours | `spring.grpc.server.keepalive.time` ~1m. Behind a proxy, pings stop at the proxy (HTTP/2 PING is per hop): the lease timeout stays the backstop. |
| `keepalive.permit.time` default `5m` | A client pinging the server more often is cut off (`GOAWAY too_many_pings`) | Match it to the worker's keepalive |
| Crash seen as `INTERNAL` through a proxy | Retrying only on `UNAVAILABLE` would stop the worker | Reconnect with backoff on any status but `UNAUTHENTICATED` / `PERMISSION_DENIED` |
| Reflection on by default | Lists the services to anyone who reaches the port | `spring.grpc.server.reflection.enabled=false` |
| No SNI for `localhost` | Caddy fails the handshake (`TLSV1_ALERT_INTERNAL_ERROR`) | Test only; a real host name sends SNI |

## Consequences for #166

- Proto: `Claim(ClaimRequest) returns (stream Job)`; unary `Heartbeat`, `Uploads`, `Complete`, `Fail`, `Release`, each with the job ID and lease version (fencing unchanged).
- A job pushed on a stream whose worker is already gone is claimed for no one, as with a lost long-poll response today: its lease expires and it is claimed again.
- The worker keeps one stream open, sends keepalives, and reconnects with backoff on any end of it.
- The ingress serves gRPC on the VidStream host (h2c to `web:9090`); the gate and `/internal/*` stay HTTP.
