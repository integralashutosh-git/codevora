# Codevora

An AI-powered React application builder. Users describe an app in natural language, receive generated source code as a streamed response, have the generated files persisted per project, and launch the project as a live Vite preview running in a Kubernetes pod.

The backend is a set of Spring Boot services (API gateway, account, workspace, intelligence) connected by OpenFeign and Kafka. LLM access goes through Spring AI.

> **Project status:** a learning and portfolio project. It has no benchmarks, minimal automated tests, and known authorization and sandbox-hardening gaps (see [Known Limitations](#known-limitations)). It is not production-ready.

## Overview

What the code implements:

- **Prompt-to-code generation:** a prompt is sent to an OpenAI-compatible LLM through Spring AI, and the response is streamed to the browser over Server-Sent Events.
- **Codebase awareness:** the model receives the project's file tree in its system prompt and can read file contents through a `read_files` tool.
- **File persistence:** generated `<file path="...">` blocks are parsed by the backend and saved through a Kafka request/reply workflow into MinIO (file bodies) and PostgreSQL (metadata).
- **Live previews:** a deploy request claims a pre-warmed Kubernetes runner pod, syncs the project from MinIO, starts Vite, and exposes it at `project-<id>.<preview-domain>` through a Redis-backed Node reverse proxy.
- **Projects and members:** project CRUD (soft delete), a starter template copied from MinIO, and OWNER / EDITOR / VIEWER membership.
- **Subscriptions:** Stripe Checkout, customer portal, and signature-verified webhooks that maintain subscription state and plan limits.

What it is not: an autonomous agent, a RAG system, or a hardened code-execution sandbox. See [AI Code Generation Flow](#ai-code-generation-flow).

## Key Features

| Area | Implementation |
|---|---|
| LLM integration | Spring AI `ChatClient` (OpenAI-compatible starter), streaming |
| Context for the model | File-tree injection via a custom `StreamAdvisor`, plus a `read_files` tool |
| Streaming | `Flux<ServerSentEvent<StreamResponse>>` from the backend, consumed with `fetch` + `ReadableStream` in the frontend |
| Persistence | Kafka request/reply workflow, MinIO + PostgreSQL |
| Previews | Pooled runner pods, label-based claiming, `mc mirror` sync, Vite dev server |
| Auth | BCrypt, HS256 JWT validated at the gateway and again in each service |
| Authorization | Project roles mapped to permissions, enforced with Spring method security on most project/member operations |
| Billing | Stripe Checkout + webhooks, plan-based project limit |

## Architecture

The services below exist in this repository. There is **no separate Chat Service or Execution Service**: chat and generation live in `intelligence-service`, and preview execution lives in `workspace-service`.

| Component | Responsibility |
|---|---|
| `api-gateway` | Spring Cloud Gateway (WebFlux). A global filter validates the JWT signature on non-public routes. Routes and public routes come from the config repo. |
| `account-service` | Signup/login, JWT issuing, plans, subscriptions, Stripe Checkout/portal/webhooks, internal user/plan lookups. |
| `workspace-service` | Projects, members/roles, file tree and content (MinIO + PostgreSQL), template initialization, Kafka file consumer, **Kubernetes preview deployer**, Redis route registration. |
| `intelligence-service` | Spring AI generation, SSE endpoint, chat history, token-usage logging, Kafka producer and response consumer. |
| `config-service` | Spring Cloud Config Server backed by a separate Git repository. |
| `discovery-service` | Eureka server, used in local development only (see below). |
| `common-lib` | Shared DTOs, Kafka event records, enums, exception handling, JWT filter, `AuthUtil`, and a Feign interceptor that forwards the bearer token. Delivered as a Spring Boot auto-configuration. |
| `project-companion` | React 18 / TypeScript / Vite frontend (code panel with Monaco, chat panel, preview panel). |
| `k8s/proxy` | Node.js reverse proxy (`http-proxy` + `ioredis`) that maps preview hostnames to runner pod IPs. |
| Runner pool | `runner-pool` Deployment in the `codevora-previews` namespace. Each pod has a `runner` container (Node 20) and a `syncer` container (MinIO `mc`) sharing an `emptyDir`. |

**Service discovery and configuration**

- Every service imports its configuration from the Config Server (`configserver:${CONFIG_SERVER_URL}`). The Config Server reads a separate Git repository (`codevora-config-server`) that is **not part of this repository**. Gateway routes, datasource, Kafka, Redis, MinIO, Spring AI and Eureka settings live there.
- **Local development:** `discovery-service` runs a Eureka server and services register with it.
- **Kubernetes:** the manifests deploy no Eureka server, and the `config-service` `k8s` profile disables Eureka. Feign clients accept a URL override (`ACCOUNT_SERVICE_URI`, `WORKSPACE_SERVICE_URI`), which in-cluster resolves through Kubernetes Service DNS. Where those values are set is defined in the config repo.
- **Database-per-service:** `account_db`, `workspace_db`, `intelligence_db`, each with its own PostgreSQL user, on a single PostgreSQL StatefulSet. There are no cross-database foreign keys. Services refer to each other's data by ID.
- **Synchronous calls:** OpenFeign (`intelligence → workspace`, `intelligence → account`, `workspace → account`).
- **Asynchronous calls:** Kafka, for file persistence only.

## Architecture Diagram

```mermaid
flowchart LR
  FE["React frontend<br/>(project-companion)"] -->|"REST + SSE, JWT"| GW["API Gateway"]
  GW --> ACC["Account Service"]
  GW --> WS["Workspace Service"]
  GW --> INT["Intelligence Service"]
  CFG["Config Service"] -. "config at startup" .-> GW
  CFG -.-> ACC
  CFG -.-> WS
  CFG -.-> INT
  CFG --> CFGREPO[("Git config repo")]

  INT -->|"Feign: permission check, file tree, file content"| WS
  INT -->|"Feign: plan"| ACC
  WS -->|"Feign: plan, user lookup"| ACC
  INT -->|"Spring AI"| LLM[("LLM provider<br/>OpenAI-compatible API")]

  INT -->|"file-storage-request-event"| K{{"Kafka"}}
  K --> WS
  WS -->|"file-store-responses"| K
  K --> INT

  ACC --> ADB[("account_db")]
  WS --> WDB[("workspace_db")]
  INT --> IDB[("intelligence_db")]
  WS --> MINIO[("MinIO")]
  ACC <-->|"Checkout, webhooks"| STRIPE[("Stripe")]

  WS -->|"fabric8: claim pod, exec"| RUN["Kubernetes preview runners"]
  RUN -->|"mc mirror"| MINIO
  WS -->|"route:host to podIP:5173"| REDIS[("Redis")]
  FE -->|"preview iframe"| PROXY["Node preview proxy"]
  PROXY --> REDIS
  PROXY -->|"HTTP + WebSocket"| RUN
```

## AI Code Generation Flow

This is a **tool-augmented LLM code-generation pipeline**. It is not an autonomous agent: there is one tool, no planning loop, and no self-directed multi-step execution beyond Spring AI's standard tool-call round trip.

```mermaid
sequenceDiagram
  participant C as Client
  participant G as Gateway
  participant I as Intelligence Service
  participant W as Workspace Service
  participant L as LLM
  participant K as Kafka

  C->>G: POST /chat/stream (JWT)
  G->>I: forward
  I->>W: Feign checkPermission(EDIT)
  I->>W: Feign getFileTree (via FileTreeContextAdvisor)
  I->>L: system prompt + file tree + user message, tool read_files
  L-->>I: tool call read_files(paths)
  I->>W: Feign getFileContent per path
  L-->>I: streamed text containing message/tool/file tags
  I-->>C: SSE chunks (StreamResponse)
  Note over I: on stream completion
  I->>I: save messages, parse tags into ChatEvents
  I->>K: one file-storage-request-event per file tag
```

1. **Endpoint and authorization:** `ChatController.streamChat` (`POST /chat/stream`) calls `AiGenerationServiceImpl.streamResponse`, which is guarded by `@PreAuthorize("@security.canEditProject(#projectId)")`. The check calls Workspace Service over Feign.
2. **Prompt construction:** `chatClient.prompt().system(PromptUtils.CODE_GENERATION_SYSTEM_PROMPT).user(userMessage).tools(new CodeGenerationTools(projectId, workspaceClient))`, with `FileTreeContextAdvisor` added as an advisor.
3. **File-tree context:** `FileTreeContextAdvisor` (a `StreamAdvisor`) fetches the project's file tree from Workspace Service and appends it to the system message as `---- FILE_TREE ----`. The tree contains file paths only.
4. **`read_files` tool:** `CodeGenerationTools.readFiles(List<String> paths)` is the only tool. It fetches each file's content from Workspace Service and returns it wrapped in `--- START OF FILE ---` markers. The model can read files that appear in the tree. It cannot write, delete, or execute anything through tools.
5. **Output protocol:** the system prompt instructs the model to emit `<message>`, `<tool>` and `<file path="...">` tags. File writes are plain text in the response, not tool calls.
6. **Streaming:** `.stream().chatResponse()` returns a Reactor `Flux`. Each chunk is mapped to a `StreamResponse(text)` and emitted as a `ServerSentEvent`.
7. **Completion handling:** in `doOnComplete`, work is scheduled on `Schedulers.boundedElastic()` (`finalizeChats`): record token usage from response metadata, save the user and assistant `ChatMessage`s, parse tags with `LlmResponseParser` into `ChatEvent`s (`MESSAGE`, `FILE_EDIT`, `TOOL_LOG`, plus a `THOUGHT` event), and publish one Kafka event per `FILE_EDIT`.

**Conversation memory:** previous messages are persisted for display (`GET /chat/projects/{projectId}`), but they are **not sent back to the model**. Each request contains the system prompt, the file tree, and the current user message only. Continuity comes from the file tree and files the model chooses to read.

**RAG is not implemented.** There is no chunking, embedding model, vector store, similarity search, or retrieved-context injection. The mechanism is *project file-tree context + tool-based file reads*.

## SSE / Streaming

- **Why SSE:** generation is one-directional (server to client) and long-running, so the user sees output as it is produced.
- **Endpoint:** `POST /chat/stream` produces `text/event-stream`. Each event's data is a JSON `StreamResponse` with a `text` field.
- **Client:** `project-companion` uses `fetch` with a `ReadableStream` reader (not `EventSource`), parses `data:` lines, and accumulates text. A client-side parser (`use-stream-parser.ts`) renders `<message>`, `<tool>` and `<file>` tags while streaming. The returned cleanup function aborts the request with an `AbortController`.
- **Failure behavior:** LLM or stream errors are logged (`doOnError`) and the stream terminates with an error. Persistence is registered on stream *completion*, so a request that errors out does not save messages or publish file events. A client disconnect cancels the subscription and, by Reactor semantics, should also skip the completion handler. This was not tested.
- **Truncated output:** a `<file>` block without its closing tag is not matched by the parser and is silently dropped.

## File Persistence Architecture

An asynchronous Kafka request/reply workflow moves generated files from Intelligence Service to Workspace Service and reports the outcome back. It is **not** a full Saga: there are no compensating actions and no orchestrator.

| Topic | Producer | Consumer (group) | Payload | Key |
|---|---|---|---|---|
| `file-storage-request-event` | `AiGenerationServiceImpl.finalizeChats` | `FileStorageConsumer` (`workspace-group`) | `FileStoreRequestEvent(projectId, sagaId, filePath, content, userId)` | `project-<projectId>` |
| `file-store-responses` | `FileStorageConsumer.sendResponse` | `IntelligenceSagaResponseHandler` (`intelligence-group`) | `FileStoreResponseEvent(sagaId, success, errorMessage, projectId)` | none |

```mermaid
sequenceDiagram
  participant I as Intelligence Service
  participant K as Kafka
  participant W as Workspace Service
  participant S as MinIO + PostgreSQL
  I->>I: ChatEvent(FILE_EDIT, status=PENDING, sagaId)
  I->>K: file-storage-request-event (key project-id)
  K->>W: FileStorageConsumer
  W->>W: processed_events contains sagaId?
  W->>S: put object to MinIO, upsert project_files row
  W->>W: save processed_events(sagaId)
  W->>K: file-store-responses(success / failure)
  K->>I: IntelligenceSagaResponseHandler
  I->>I: status PENDING to CONFIRMED or FAILED
```

- **Ordering:** events for one project share a Kafka key, so they land on one partition and are consumed in order. Partition count is not defined in this repository.
- **Deduplication:** `FileStorageConsumer` checks the `processed_events` table by `sagaId`. A duplicate request is acknowledged again without saving. The response handler skips events whose status is no longer `PENDING`.
- **Event states:** `ChatEvent.status` is `PENDING` → `CONFIRMED` or `FAILED`.
- **Storage:** file bodies go to MinIO (`<projectId>/<path>`), metadata to `project_files`.

**Reliability limitations** (see also [Known Limitations](#known-limitations)):

- The producer does not wait for or handle the send result, and the consumer swallows exceptions and replies with `success=false`. There is no retry, dead-letter topic, or outbox in the code.
- `finalizeChats` saves pending events before sending their Kafka requests. A crash between those steps can leave an event pending.
- A lost message leaves an event in `PENDING` indefinitely; there is no timeout or reconciliation job.
- MinIO and PostgreSQL writes are not atomic with each other.
- Delivery guarantees depend on Kafka client settings in the config repo, which this repository does not show. Exactly-once or guaranteed delivery is not claimed.

## Live Preview Architecture

`POST /projects/{id}/deploy` → `ProjectController.deployProject` → `KubernetesDeploymentServiceImpl.deploy`:

```mermaid
sequenceDiagram
  participant C as Client
  participant W as Workspace Service
  participant KA as Kubernetes API
  participant P as Runner pod
  participant M as MinIO
  participant R as Redis
  participant X as Node proxy
  C->>W: POST /projects/{id}/deploy
  W->>KA: find busy pod labeled project-id (reuse if Running)
  W->>KA: else list idle pods, take first, relabel to busy + project-id
  W->>P: exec in syncer: rm -rf /app/* && mc mirror from MinIO
  P->>M: pull projects/{id}/
  W->>P: exec in syncer: mc mirror --watch (background)
  W->>P: exec in runner: npm install, then npm run dev on 5173
  W->>P: poll wget http://127.0.0.1:5173 (up to 30 s)
  W->>R: SET route:project-id.domain = podIP:5173, TTL 6 h
  W-->>C: http://project-id.preview-domain
  C->>X: request to project-id.preview-domain
  X->>R: GET route:host
  X->>P: proxy HTTP and WebSocket
```

- **Runner pool:** the `runner-pool` Deployment keeps idle pods (`status=idle`, 2 replicas in the manifest) so a deploy does not have to wait for a pod to be created.
- **Claiming:** a pod is claimed by editing its labels to `status=busy` and `project-id=<id>`. Because the Deployment selector includes `status: idle`, the relabeled pod is released from the ReplicaSet and the controller creates a replacement idle pod.
- **File sync:** the `syncer` container uses the MinIO `mc` client to mirror `projects/<id>/` into a shared `emptyDir`. A background `--watch` mirror keeps later changes flowing in, and Vite's dev server handles HMR.
- **Routing:** Workspace Service writes `route:<hostname>` → `<podIP>:5173` to Redis with a 6-hour TTL. The Node proxy reads the Host header, looks up the route, and forwards HTTP and WebSocket upgrades. Redis here is a **routing table**, not a general-purpose cache.
- **Ingress:** the nginx Ingress sends `*.previews.<domain>` to the proxy service.
- **Failure behavior:** if any step fails during a new claim, the pod is deleted and the request fails.

### Preview security and isolation

The runners are **namespace-segmented, network-restricted, resource-limited Kubernetes preview runners**. They are not a hardened sandbox.

Controls present in the manifests:

- Separate namespace (`codevora-previews`).
- A namespaced `Role`/`RoleBinding` that limits Workspace Service's service account to pods, `pods/exec`, `pods/log`, `pods/status` in the preview namespace.
- `NetworkPolicy` `strict-preview-sandbox`:
  - Ingress only from the `codevora-me-proxy` pod on port 5173.
  - Egress to DNS in `kube-system`, to MinIO port 9000 in `codevora-core`, and to the public internet except 10.0.0.0/8, 172.16.0.0/12 and 192.168.0.0/16.
- `codevora-core` NetworkPolicy limits ingress to that namespace, plus an explicit allowance for MinIO:9000 from the preview namespace.
- CPU/memory requests and limits on both containers.
- Claimed pods are not returned to the pool, so a project's filesystem is not reused by another project.
- The runner container's environment contains no application secrets.

Limitations:

- Pods have no `securityContext` (default root user, no seccomp profile, no dropped capabilities, writable root filesystem) and no sandbox runtime (such as gVisor or Kata).
- `npm install` runs LLM-generated `package.json` content, including lifecycle scripts, with outbound internet access.
- The egress exception list does not cover link-local ranges (such as `169.254.0.0/16`).
- The `syncer` container receives MinIO **root** credentials from the `app-secrets` Secret, in the same pod as untrusted code.
- No cleanup: claimed pods are only deleted when a deploy fails, and the 6-hour Redis TTL only removes the route.
- Pod claiming is not atomic, so two concurrent deploys could claim the same idle pod.
- No per-user limit on preview pods.
- Exec exit codes are not checked, and the 30-second readiness window may be shorter than a first `npm install`.
- Preview URLs are unauthenticated and follow a predictable `project-<id>` pattern.
- NetworkPolicy enforcement requires a CNI that supports it.

## Authentication & RBAC

- **Signup/login:** `AuthController` (`/auth/signup`, `/auth/login`). Passwords are hashed with BCrypt.
- **JWT:** HS256 via JJWT, with claims `sub` (username), `userId`, `name`, `iat`, and `exp` (100 minutes). There is no refresh token, no revocation, and no roles in the token. All services share one signing secret.
- **Validation:** the gateway verifies the signature on non-public routes. Each backend service validates the token again with `JwtAuthFilter` from `common-lib`, and requires authentication on all routes except `/actuator/**` (and `/auth/**`, `/webhooks/**`, `/internal/**` in Account Service).
- **Identity propagation:** a Feign `RequestInterceptor` in `common-lib` forwards the caller's bearer token on service-to-service calls.
- **Frontend:** the token is kept in `localStorage`.

**Project roles** (`ProjectRole` → `ProjectPermission`):

| Role | VIEW | EDIT | DELETE | VIEW_MEMBERS | MANAGE_MEMBERS |
|---|---|---|---|---|---|
| OWNER | ✓ | ✓ | ✓ | ✓ | ✓ |
| EDITOR | ✓ | ✓ | ✓ | ✓ | |
| VIEWER | ✓ | | | ✓ | |

**Where authorization is enforced** (`@PreAuthorize("@security.canXxx(#projectId)")`):

- `ProjectServiceImpl`: get, update, delete.
- `ProjectMemberServiceImpl`: list, invite, update role, remove.
- File tree, file content, ZIP download and chat history require VIEW. Deploying a preview requires EDIT.
- `AiGenerationServiceImpl.streamResponse`: edit permission, checked through Feign against Workspace Service.

**Where it is not enforced (known gap):**

- The `/internal/v1/**` endpoints in Workspace Service and Account Service are protected only by the general JWT requirement (Account Service marks `/internal/**` as `permitAll`).

### Multi-tenancy

There is **no tenant ID** and no tenant-level isolation. The implemented model is project-level authorization: a project has members with roles, and most project and member operations check the caller's role. All data shares one schema per service. Because of the gaps above, the platform should not be described as multi-tenant isolated. Project queries, membership permission checks and the project-limit count exclude soft-deleted projects.

## Subscription Management

Implemented in `account-service` with the Stripe Java SDK:

- `POST /api/payments/checkout` creates a Stripe Checkout session (subscription mode) for a plan's `stripePriceId`, with `user_id` and `plan_id` in the metadata.
- `POST /api/payments/portal` opens the Stripe customer portal.
- `POST /webhooks/payment` verifies the `Stripe-Signature` header (`Webhook.constructEvent`) and handles `checkout.session.completed`, `customer.subscription.updated`, `customer.subscription.deleted`, `invoice.paid` and `invoice.payment_failed`.
- Subscription states: `INCOMPLETE`, `ACTIVE`, `TRIALING`, `PAST_DUE`, `CANCELED`. Activation is idempotent on the Stripe subscription ID.
- `GET /api/me/subscription` returns the current plan and status.
- **Enforced:** `maxProjects` is checked when a project is created.
- **Recorded but not enforced:** daily token usage is logged per user (`usage_logs`), but the check that would reject over-limit requests is commented out. `maxPreviews` exists on `Plan` and is unused.
- A new user has no subscription row, so there is no default free plan unless one is assigned or seeded.

This is Stripe-hosted checkout plus lifecycle webhooks, not a complete billing system (no invoicing UI, proration handling, or dunning logic).

## Technology Stack

| Category | Technologies (as found in the repository) |
|---|---|
| Language / runtime | Java 21 |
| Backend | Spring Boot 4.0.3, Spring Cloud 2025.1.0 (Gateway, Config, Eureka, OpenFeign), Spring Security, Spring Data JPA, MapStruct, Lombok |
| AI | Spring AI 2.0.0-M2 (`spring-ai-starter-model-openai`) |
| Messaging | Apache Kafka (`spring-boot-starter-kafka`) |
| Data | PostgreSQL (`pgvector/pgvector:pg16` image, used as plain PostgreSQL), Redis 7, MinIO (Java client 8.6.0) |
| Auth | JJWT 0.12.6, BCrypt |
| Payments | Stripe Java SDK 31.1.0 |
| Kubernetes | Fabric8 Kubernetes client 7.3.1, nginx Ingress, NetworkPolicies, RBAC |
| Preview proxy | Node.js 20, `http-proxy`, `ioredis` |
| Frontend | React 18, TypeScript 5, Vite 5, Tailwind CSS 3, Monaco editor, TanStack Query, shadcn/ui components |
| Build / delivery | Maven (wrapper per module), Jib, Docker Hub, GitHub Actions |

## Project Structure

```text
.
├── api-gateway/            Spring Cloud Gateway, JWT filter, CORS
├── account-service/        auth, plans, subscriptions, Stripe
├── workspace-service/      projects, members, files, Kafka consumer, K8s preview deployer
├── intelligence-service/   Spring AI generation, SSE, chat history, usage logs
├── config-service/         Spring Cloud Config Server (Git backend)
├── discovery-service/      Eureka server (local development)
├── common-lib/             shared DTOs, events, security auto-configuration
├── project-companion/      React/Vite frontend
├── k8s/
│   ├── infra/              namespaces, ingress, NetworkPolicies, runner pool
│   ├── services/           service Deployments/Services, workspace RBAC
│   ├── stateful/           Postgres, Kafka, Redis, MinIO StatefulSets
│   └── proxy/              Node preview proxy (source + Deployment)
└── .github/workflows/      image build workflows (account, gateway, config)
```

## Getting Started

### Prerequisites

- JDK 21, Node.js 20+
- PostgreSQL, Kafka, Redis, MinIO
- A Git repository for the Config Server (see below)
- An OpenAI-compatible LLM endpoint and API key
- A Kubernetes cluster **only** if you want live previews
- A Stripe test account **only** if you want billing

### Important: external configuration repository

The default Config Server profile reads a private repository (`https://github.com/Muzzu321/codevora-config-server`) using `GIT_USERNAME` / `GIT_PASSWORD`. For local development you can use the bundled `native` profile described below. To use your own Git-backed configuration, create a repository with `<service-name>.yaml` / `<service-name>-k8s.yaml` files and set the Config Server Git URI.

### Required properties

These are read by the code and must be supplied through the config repo or environment:

| Property | Used by |
|---|---|
| `jwt.secret-key` (`jwt.secretKey` in the gateway) | gateway, account, workspace, intelligence |
| `app.security.public-routes` | gateway |
| Gateway routes | gateway |
| `minio.url`, `minio.access-key`, `minio.secret-key`, `minio.project-bucket` | workspace |
| `app.preview.namespace`, `app.preview.domain`, `app.preview.proxy-port` | workspace |
| `stripe.api.secret`, `stripe.webhook.secret`, `app.frontend.url` | account |
| Spring AI OpenAI properties (API key, base URL, model) | intelligence |
| Datasource, Kafka bootstrap, Redis | the respective services |
| `ACCOUNT_SERVICE_URI`, `WORKSPACE_SERVICE_URI` (optional) | Feign clients; when unset they resolve by service name |

### Seed data

- Create the MinIO buckets `projects` and `starter-projects`. Nothing in the code creates them.
- Upload a Vite + React starter under the prefix `react-vite-tailwind-daisyui-starter/` in `starter-projects`. The template itself is not in this repository.
- Create the three databases and users (see `k8s/stateful/pgvector.yaml` for the init script). The schema is created by Hibernate. No migration tool is included.

## Running Locally

To run just the account service with a temporary database and no Config Server, use its [standalone launch instructions](account-service/README.md).

### Bundled local configuration

The native profile uses in-memory H2 databases and direct service URLs on loopback. It supports signup, login, project management, and starter files with an S3-compatible server listening on `127.0.0.1:9000`. Use `local-storage` as its access key and set `LOCAL_STORAGE_SECRET` to the corresponding secret. Create both buckets and upload the starter files as described above.

With JDK 21 or newer selected in `JAVA_HOME`, run these PowerShell commands from the repository root.

```powershell
.\common-lib\mvnw.cmd -f common-lib/pom.xml -DskipTests install
foreach ($module in 'config-service', 'account-service', 'workspace-service', 'intelligence-service', 'api-gateway') {
    & ".\$module\mvnw.cmd" -f "$module/pom.xml" -Pstandalone -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw "Build failed for $module" }
}

# Each process must inherit the same JWT_SECRET and LOCAL_STORAGE_SECRET.
$env:JWT_SECRET = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
$env:CONFIG_SERVER_URL = 'http://127.0.0.1:8888'
& "$env:JAVA_HOME/bin/java.exe" -jar config-service/target/config-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=native
```

Once the Config Server is ready, start each remaining service JAR with the same environment and no Spring profile argument. The Maven `standalone` profile adds H2 to the builds that need it. The Spring `standalone` profile is for running the account service by itself. Start the frontend from `project-companion` with `npm ci` followed by `npm run dev -- --host 127.0.0.1`, then open http://127.0.0.1:5173.

AI generation requires `OPENAI_API_KEY`. To persist generated files, run Kafka and set `LOCAL_KAFKA_ENABLED=true` before starting the services. The local broker defaults to `127.0.0.1:9092` and can be overridden with `LOCAL_KAFKA_BOOTSTRAP_SERVERS`. Live previews require Kubernetes and Redis. The H2 data is reset when the backend services restart.

### Git-backed configuration

```bash
# 1. Build the shared library
cd common-lib && ./mvnw clean install && cd ..

# 2. Start infrastructure (Postgres, Kafka, Redis, MinIO) by your own means,
#    then start the services (config-service first)
cd config-service       && ./mvnw spring-boot:run   # :8888
cd discovery-service    && ./mvnw spring-boot:run   # :8761 (local only)
cd account-service      && ./mvnw spring-boot:run
cd workspace-service    && ./mvnw spring-boot:run
cd intelligence-service && ./mvnw spring-boot:run
cd api-gateway          && ./mvnw spring-boot:run   # :8080

# 3. Frontend
cd project-companion
npm install
VITE_API_URL=http://localhost:8080 npm run dev
```

Notes:

- Previews call the Kubernetes API through the Fabric8 client's default configuration (your kubeconfig, or in-cluster), so deploys need a reachable cluster with the manifests below applied.
- The gateway's CORS configuration allows only `localhost` origins (ports 3000, 5173, 8081 and bare `localhost`/`127.0.0.1`).

## Kubernetes Deployment

The manifests live in `k8s/`. They were written for the author's environment and need adjustment.

1. Install `ingress-nginx` and a CNI that enforces NetworkPolicies.
2. Apply `k8s/infra/namespaces.yaml` (namespaces `codevora-core`, `codevora-previews`, and the shared ConfigMap).
3. Create the `app-secrets` Secret. The manifests expect keys such as `JWT_SECRET`, `AI_API_KEY`, `MINIO_ROOT_USER`, `MINIO_ROOT_PASSWORD` and the database passwords. The key names are listed in `k8s/stateful/.env`; do not commit real values. The runner pool references `app-secrets` too, so it must exist in **both** namespaces.
4. Apply `k8s/stateful/` (PostgreSQL, Kafka, Redis, MinIO), then `k8s/services/`, `k8s/proxy/` and the remaining `k8s/infra/` files.
5. Replace the hard-coded values: Ingress and ConfigMap hostnames (`codingshuttle.in`, `*.previews.codingshuttle.in`) and image names (`ashu/codevora-*`). Provide wildcard DNS for the preview domain.
6. Build and push the `codevora-me-proxy` image from `k8s/proxy/Dockerfile`; no workflow builds it.

Current deployment shape: one replica per service (two idle runner pods), requests/limits on all workloads, readiness probes (plus startup probes on some), `:latest` images with `imagePullPolicy: Always`, no HPA, PodDisruptionBudgets or ResourceQuotas, and a single Kafka broker with replication factor 1.

## API / Service Overview

Context paths are `/account`, `/workspace`, `/intelligence`. External gateway prefixes are defined in the config repo (the frontend calls `/api/...`).

| Service | Endpoints |
|---|---|
| Account | `POST /auth/signup`, `POST /auth/login`, `GET /api/me/subscription`, `POST /api/payments/checkout`, `POST /api/payments/portal`, `POST /webhooks/payment` |
| Account (internal) | `GET /internal/v1/users/{id}`, `/users/by-email`, `/billing/current-plan` |
| Workspace | `GET/POST /projects`, `GET/PATCH/DELETE /projects/{id}`, `POST /projects/{id}/deploy`, `GET /projects/{id}/files`, `GET /projects/{id}/files/content?path=`, `GET /projects/{id}/files/download-zip`, `GET/POST /projects/{id}/members`, `PATCH/DELETE /projects/{id}/members/{memberId}` |
| Workspace (internal) | `GET /internal/v1/projects/{id}/files/tree`, `/files/content`, `/permissions/check` |
| Intelligence | `POST /chat/stream` (SSE), `GET /chat/projects/{projectId}` |

## CI/CD and Testing

- **GitHub Actions:** workflows exist for `account-service`, `api-gateway` and `config-service`. Each builds the image with Jib (`jib:build`) and pushes it to Docker Hub tagged with the commit SHA and `latest`. There is no deployment step, and no workflow for `workspace-service`, `intelligence-service`, the frontend or the proxy. Tests are skipped when building `common-lib`.
- **Tests:** the services have Spring startup checks. Account tests exercise credential validation through MockMvc. The frontend suite covers project-specific preview restoration and iframe refresh. End-to-end coverage and measured coverage are still missing.

## Known Limitations

**AI**
- No RAG or vector retrieval, and no embeddings.
- Chat history is not provided to the model.
- Writes depend on prompt-enforced tags parsed with a regex. Malformed or truncated output can be dropped, and Workspace rejects invalid file paths before storage.
- Daily token quota is recorded but not enforced.

**Authorization and security**
- Internal endpoints lack service-to-service authentication.
- `EDITOR` includes the `DELETE` permission.
- A single shared HS256 secret, no refresh or revocation, JWT stored in `localStorage`.
- Preview runner hardening gaps listed [above](#preview-security-and-isolation).

**Reliability**
- Kafka workflow has no retry, dead-letter topic, outbox or reconciliation.
- Single replica per service, single Kafka broker, no HPA, no sandbox runtime.
- No benchmarks or load tests exist, so no performance or scalability claims are made.

**Operations**
- Observability is limited to Spring Actuator health endpoints. There is no Prometheus, Grafana, Zipkin or tracing configuration.
- No schema migration tool, and no pagination on chat history or file lists.
- No default free plan is created at signup.

## Future Improvements

*(Not implemented; direction only.)*

- Service-to-service authentication for `/internal`, and tenant-aware data isolation.
- Retrieval over project files using a vector store (pgvector is already provisioned), and model-output evaluation.
- Runner hardening: `securityContext`, seccomp, dropped capabilities, a sandboxed runtime class, scoped MinIO credentials, a pod reaper, per-user limits, and atomic claiming.
- Kafka retry/dead-letter handling, an outbox, and reconciliation of stuck `PENDING` events.
- Enforce the token quota, add a default plan, and add migrations.
- Metrics and tracing with Micrometer/OpenTelemetry, HPA/PDBs, and automated integration tests.
- CI that runs tests and covers every service.

## Engineering Highlights

- **Pooled preview runners:** claiming a pod by relabeling it out of its Deployment's selector, so the pool refills itself.
- **Hostname-based preview routing:** a Redis route table with TTL consumed by a small Node proxy with WebSocket support (Vite HMR).
- **Spring AI integration:** a custom `StreamAdvisor` for project context, a `@Tool` for file reads, and a tag protocol parsed into typed chat events.
- **Idempotent Kafka consumer:** a `processed_events` table keyed by `sagaId`, project-keyed ordering, and status tracking on the producing side.
- **Shared security starter:** a Spring Boot auto-configuration in `common-lib` provides JWT validation, `AuthUtil`, and Feign token propagation to every service.
- **Least-privilege Kubernetes access for previews:** a namespaced Role restricted to pods in the preview namespace.
