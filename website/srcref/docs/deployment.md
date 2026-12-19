---
icon: lucide/server
---

# Deployment

srcref can be used via the public service at [www.srcref.com](https://www.srcref.com)
or self-hosted for private repositories and custom configurations.

## Public Service

The easiest option — just use [www.srcref.com](https://www.srcref.com). No setup required.
Works with any public GitHub repository.

## Environment Variables

All deployment methods support these environment variables:

```
--8<-- "srcref-server/src/test/kotlin/website/DeploymentExamples.txt:env-vars"
```

| Variable                        | Default                 | Description                                                                   |
|---------------------------------|-------------------------|-------------------------------------------------------------------------------|
| `PORT`                          | `8080`                  | HTTP server port                                                              |
| `PREFIX`                        | `http://localhost:8080` | URL prefix for generated links; set it to your public URL to deploy           |
| `DEFAULT_BRANCH`                | `master`                | Default branch when not specified                                             |
| `MAX_CACHE_SIZE`                | `2048`                  | Maximum cached file entries                                                   |
| `MAX_LENGTH`                    | `5242880` (5MB)         | Maximum file size to process                                                  |
| `PROMETHEUS_PROXY`              | _(unset)_               | Prometheus Proxy agent endpoint (`host[:port]`, default `50051`); off unset   |
| `PROMETHEUS_AGENT_TOKEN`        | _(unset)_               | Authentication token presented to Prometheus Proxy                            |
| `PROMETHEUS_PROXY_CERT`         | _(unset)_               | CA/server certificate (PEM or base64) to trust the proxy over TLS             |
| `PROMETHEUS_PROXY_AUTHORITY`    | `prometheus-proxy`      | Expected TLS certificate authority/hostname (used with `PROMETHEUS_PROXY_CERT`) |
| `PROMETHEUS_METRICS_PATH`       | `srcref_metrics`        | Proxy path serving srcref, Ktor HTTP, and JVM metrics                         |
| `PROMETHEUS_AGENT_METRICS_PATH` | `srcref_agent_metrics`  | Proxy path serving the embedded agent's own metrics                           |

## Local Development

```bash
--8<-- "srcref-server/src/test/kotlin/website/DeploymentExamples.txt:local-dev"
```

## Fat JAR

Build a self-contained JAR that includes all dependencies:

```bash
--8<-- "srcref-server/src/test/kotlin/website/DeploymentExamples.txt:fat-jar"
```

## Docker

### Running with Docker

```bash
--8<-- "srcref-server/src/test/kotlin/website/DeploymentExamples.txt:docker-run"
```

### Docker Compose

```yaml
--8<-- "srcref-server/src/test/kotlin/website/DeploymentExamples.txt:docker-compose"
```

### Building the Docker Image

The published `pambrose/srcref` images are multi-architecture (amd64/arm64),
built on Alpine Linux with the Eclipse Temurin 25 JRE. To build a local image for
your own platform, tagged `pambrose/srcref:<version>`:

```bash
make build-docker
```

## Endpoints Reference

Once deployed, these endpoints are available:

| Path           | Purpose                               |
|----------------|---------------------------------------|
| `/edit`        | Main web form UI                      |
| `/github`      | Redirect to computed GitHub permalink |
| `/github?edit` | Edit an existing srcref URL           |
| `/problem`     | Error display with message            |
| `/ping`         | Health check (returns `pong`)                |
| `/health/agent` | Prometheus Proxy agent connection status     |
| `/what`         | About srcref                                 |
| `/cache`       | Cache status table                    |
| `/version`     | Version and build info                |
| `/threaddump`  | JVM thread dump                       |

### Health Checks

Use `/ping` for health checks — it returns `pong` with a `text/plain`
content type. This endpoint is excluded from request logging to avoid
noise.

### Cache Monitoring

The `/cache` endpoint displays a table of all cached file entries with:

- URL of the cached file
- ETag value
- Content length
- Age since first cached
- Time since last referenced
- Number of hits

### Prometheus Proxy Metrics

srcref embeds the [Prometheus Proxy](https://prometheus-proxy.com/) Ktor plugin (`prometheus-proxy-ktor`) alongside
Ktor's Micrometer metrics plugin. When `PROMETHEUS_PROXY` is set, the embedded agent connects outbound over gRPC to your
proxy and serves the Micrometer Prometheus registry in-process — srcref never opens a public `/metrics` route or
scraping port. When `PROMETHEUS_PROXY` is unset (such as in local development), the agent stays off.

- **App metrics** are served at `/srcref_metrics` (overridable via `PROMETHEUS_METRICS_PATH`).
- **Agent metrics** are served at `/srcref_agent_metrics` (overridable via `PROMETHEUS_AGENT_METRICS_PATH`) for
  Grafana's Prometheus Agents dashboard.
- **Agent status** is reported at `/health/agent` (`off`, `connecting`, or `connected to <endpoint>`), always returning
  HTTP 200 so a disconnected proxy never marks srcref unhealthy in a load balancer.

Custom srcref metrics exported alongside Ktor HTTP (`ktor_http_server_requests_seconds`) and JVM (`jvm_*`) metrics:

| Metric                                 | Type      | Description                                                                   |
|----------------------------------------|-----------|-------------------------------------------------------------------------------|
| `srcref_resolutions_total`             | Counter   | `/github` permalink redirects by `outcome` (`success`, `error`); `/edit` previews aren't counted |
| `srcref_resolution_duration_seconds`   | Histogram | End-to-end `/github` permalink resolution duration by `outcome`               |
| `srcref_regex_duration_seconds`        | Histogram | Duration of individual regex line-number searches                             |
| `srcref_github_fetches_total`          | Counter   | GitHub raw file fetches by `outcome` (`cache_hit`, `cache_miss`, `not_found`, `rejected`, `error`) |
| `srcref_github_fetch_duration_seconds` | Histogram | Duration of upstream GitHub raw file HTTP fetches by `outcome`                |
| `srcref_cache_entries`                 | Gauge     | Current number of cached file entries                                         |
| `srcref_cache_bytes`                   | Gauge     | Total cached file content length in bytes                                     |
| `srcref_cache_evictions_total`         | Counter   | Total entries evicted from the cache by LRU cleanup                           |

A resolution or fetch cut short because the client disconnected is not recorded.

Example Prometheus scrape config pointing at your proxy:

```yaml
scrape_configs:
  - job_name: 'srcref'
    metrics_path: '/srcref_metrics'
    static_configs:
      - targets: ['prometheus-proxy:8080']
  - job_name: 'srcref-agent'
    metrics_path: '/srcref_agent_metrics'
    static_configs:
      - targets: ['prometheus-proxy:8080']
```

## Architecture Overview

```mermaid
graph TD
    A[Client Browser] -->|srcref URL| B[Ktor CIO Server]
    B --> C{Route Handler}
    C -->|/edit| D[Web Form UI]
    C -->|/github| E[URL Resolution]
    E --> F[ContentCache]
    F -->|Cache Miss| G[GitHub Raw Content]
    F -->|Cache Hit + ETag| G
    G -->|200 OK| F
    G -->|304 Not Modified| F
    F --> H[Regex Line Matching]
    H --> I[302 Redirect to GitHub]
    C -->|/problem| J[Error Display]
```

The server uses:

- **Ktor CIO** — non-blocking coroutine-based HTTP server
- **ContentCache** — in-memory LRU cache with ETag-based revalidation
- **Background daemon** — evicts stale cache entries every 5 minutes
- **Compression** — gzip and deflate response compression
- **CallLogging** — request logging (excludes health checks and bot probes)
