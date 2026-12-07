# Phase 11 verification report

Phase 11 resumed from the saved Dockerfiles, wrapper checksum pins, and Linux build log after Phase 10 checkpoint `3f5b11ca8f91791681b09a7b577e1224441d0878`. The first Linux build failed because Windows had materialized the wrapper properties with CRLF. The checkout now enforces LF for Linux entry points and wrapper properties, tracks `mvnw` as `100755`, and checks the mode and line endings before CI runs Maven. Maven Central's Wrapper JAR matched the pinned SHA-256. The clean container bootstrap downloaded and ran Maven 3.9.11 using its pinned distribution checksum.

The deployment adds seven non-root application images, a loopback reverse proxy, private application and data networks, and an optional monitoring overlay. The release project creates independent volumes and never takes ownership of the development volumes. The reverse proxy retains SPA and API routing and rejects direct management, downstream, documentation, and service-token paths. Compose waits for backing infrastructure and health checks. Configuration and JWT signing material enter at runtime through explicit service environment variables and key mounts.

The GitHub Actions workflow builds only after tests, dependency checks, and the history secret scan pass. It prepares immutable local release inputs and uploads test and coverage evidence. Hosted GitHub Actions execution remains pending; local Linux checks validate the workflow's inputs and commands. Public release and deployment remain subject to the post-Phase-12 approval.

## Verified build and security gates

- Windows and Linux started Maven Wrapper 3.9.11 successfully. The local Linux runner connected to the Docker Desktop engine through its Unix socket and used Ryuk. Actionlint passed. Docker Compose validated the development, release, and monitoring configurations. The runtime validator accepted the generated fixture and rejected the checked-in placeholder environment.
- The final Linux reactor with Spring Boot 3.5.16 and Spring Cloud Gateway 4.3.5 passed **94 tests** in **11 minutes 5 seconds**, with zero failures, errors, and skips. The module counts were Common Contract 12, Common Web 9, Gateway 15, Auth 14, Order 18, Inventory 12, Payment 9, and Notification 5. Linux produced all eight JaCoCo reports and the aggregate CycloneDX SBOM. JaCoCo measured **69.36% line coverage** (7,229/10,422) and **42.41% branch coverage** (1,559/3,676).
- The Linux frontend passed **13 tests** with zero failures or skips. TypeScript, ESLint, and the production build passed. Vite built in **8.46 seconds** and reported 233.20 kB of entry JavaScript, 76.55 kB gzip. The exercised frontend logic measured 97.46% line and 100% branch coverage. npm audit reported zero vulnerabilities.
- The Java dependency gate scanned **172 exact runtime coordinates** and found zero unreviewed matches. Five component matches represent four residual Spring Framework advisories whose affected features are absent. The original Spring Boot session finding is fixed in the upgraded release. The broader scan also led to patching the JDBC driver, Spring Data, Spring AMQP, Spring Retry, Reactor Netty, Micrometer, the RabbitMQ Java client, Bouncy Castle, Logback, Log4j API, and Commons Lang. See [security verification](SECURITY_VERIFICATION.md) for the affected ranges, checks, and expiry.
- The generated monitoring configuration passed `promtool` validation with all **11 rules**, and all **22 firing and recovery cases** passed. Gitleaks scanned 11 historical commits and returned zero unresolved findings. The two exact historical fingerprints are documented request idempotency examples. The final staged scan and repository secret hygiene check each found zero leaks.

All seven Linux application images built from the release Compose configuration. The six Java images share a Temurin runtime and use UID/GID `10001:10001`. The Nginx image uses UID/GID `101:101`. Docker reported Java image sizes from 401 to 443 MB and a frontend image size of 82 MB before accounting for shared layers. The local release archive was **496.19 MiB**. Both the archive and image manifest passed SHA-256 verification after the final proxy rebuild. The CI report sanitizer produced 38 JUnit XML files covering all 94 Java tests. A local check found no environment properties, captured application output, or exception bodies in those copies.

## Live deployment

The isolated release stack reached healthy state with PostgreSQL 16.16, Redis 7.4.12, RabbitMQ 4.4.1, and four scoped broker application accounts. The proxy served SPA navigation and assets, rejected management and internal routes, returned HTTP 401 for anonymous orders, and routed authenticated traffic. The workflow created a warehouse and two products, committed both stock receipts, verified order idempotency, reserved both lines through RabbitMQ, captured a simulated payment, and observed the fulfillment notification. The console reported monitoring as unreachable before the monitoring services started.

Live startup exposed a Compose temporary filesystem quoting error and a Gateway memory restart at the reduced 215 MiB fixture limit. Both were corrected. Gateway reserves 320 MiB with bounded direct memory in the release profile. The successful business run used the 22-second outbound response and 24-second circuit-breaker settings for this laptop. The Compose defaults are 12 and 14 seconds, within the proxy's 30-second read deadline.

Prometheus collected all **seven live targets**, covering six Java services and RabbitMQ. The Gateway metrics endpoint and the Prometheus query API each returned HTTP 401 to an anonymous probe. All seven application runtimes were healthy and non-root during the scrape stage. Exact fixture credential checks returned zero matches in image build histories, application logs, packaged Java classes and resources, and frontend assets. All six Java services reported graceful shutdown completion.

Grafana provisioned **seven dashboards**, passed the authenticated Prometheus data-source probe, and queried all seven persisted scrape series. The console's authenticated monitoring endpoint returned `AVAILABLE` with the configured public dashboard URL after Gateway received HTTP 200 from Grafana on the monitoring ingress bridge. Gateway published no host port.

The laptop's Docker VM had about 1.9 GiB of RAM. The combined cold-start attempt under that memory limit caused a Notification OOM. Verification collected all targets first and then used the retained Prometheus data for Grafana. The original PostgreSQL, Redis, and RabbitMQ containers were healthy after verification. Windows reported 878 MiB of available RAM, with 15.39 GiB free on C: and 7.03 GiB on D:.

## Backup and restore

The backup captured all five quiesced PostgreSQL fixture databases and verified the SHA-256 manifest. The restore used a separate Compose project. Source and restored counts matched for the sampled business tables and successful Flyway migrations.

| Database | Sampled rows | Successful migrations |
| --- | ---: | ---: |
| Auth | 1 | 3 |
| Order | 1 | 5 |
| Inventory | 2 | 5 |
| Payment | 1 | 3 |
| Notification | 1 | 2 |

A second restore into the populated target was refused during preflight. The drill kept the original development databases and volumes intact.

See the [deployment guide](DEPLOYMENT_GUIDE.md), [CI/CD architecture](CI_CD_ARCHITECTURE.md), [backup and restore procedure](BACKUP_RESTORE.md), [operations runbook](OPERATIONS_RUNBOOK.md), and [security verification](SECURITY_VERIFICATION.md).
