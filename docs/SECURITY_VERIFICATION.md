# Security verification

## Historical exposure

The eleven original observations were repeated records of the same OrderFlow bootstrap password. Further analysis identified the Order and Payment service-client credentials and eight additional synthetic fixture identities. The original database and three retained fixtures were checked independently. The bootstrap password was changed through Auth in each database, with a successful replacement login, a rejected old password, and invalidation of the old access session.

Both old service-client secrets received HTTP 401. Their replacements retained the authorized Inventory and Payment orchestration scopes. All logged fixture password values also received HTTP 401. To cover partial DEBUG representations, a scoped reset changed the credentials for ten matching accounts in the retained fixtures and one in the isolated Phase 10 clone. It updated the password hashes, revoked refresh sessions, advanced Redis access-token cutoffs, and inserted one audit entry per changed account. The replacement credential for the cloned identity successfully authenticated in live Auth. The reset targeted fixture accounts only. Credentials remain in ignored local files.

Sanitation replaced 32 records across eight historical log files. Timestamps, correlation IDs, event types, and unaffected log lines were preserved. A follow-up searched the same log set for the extracted credential values and found zero remaining matches. A separate exact-value scan of 177 ignored log files found zero matches for current application, fixture, and monitoring credentials.

The two historic Gitleaks matches are values supplied as `idempotencyKey` in the Order and Payment API examples. The order service uses those values to find a prior request, and the payment service uses them to find a prior operation within its idempotency scope. Neither value is consumed as a password, OAuth credential, authorization header, or infrastructure secret. Retained Git history still contains the examples.

The staged Gitleaks scan reported zero findings. The repository secret check found zero tracked environment files containing local credentials and zero matching secret patterns.

## Regression protections

- Order and Payment service clients use the same explicit Auth wire contract. Request and response types redact their log representation. Failed HTTP responses and parse errors expose a generic operational message instead of upstream content.
- Validation errors retain fields and messages while omitting the rejected values. Auth HTTP tests run at DEBUG and verify that passwords, access JWTs, and refresh cookies stay out of captured logs.
- RabbitMQ event validation rejects credential fields, including access and refresh tokens, and recognizes bare JWTs. Rejection diagnostics omit the payload.
- Gateway tests exercise the Admin-only Monitoring route across all five roles. The dedicated scrape key cannot access business routes or be supplied more than once. Existing user JWT authorization remains active.

## Dependency review

The review used the resolved Gateway and Auth runtime artifacts and the npm lockfile. Patch releases address flagged Spring Framework, Gateway, Tomcat, Netty, Jackson and Nimbus versions. The Spring Security update stays within 6.x to pick up a maintained fix line. Developer Docker ports remain loopback-bound and monitoring query endpoints remain on the private network.

| Dependency family | Previous | Verified packaged version |
| --- | --- | --- |
| Spring Framework | 6.2.6 | 6.2.19 |
| Spring Cloud Gateway | 4.2.1 | 4.2.7 |
| Spring Security | 6.4.5 | 6.5.11 |
| Jackson | 2.18.3 | 2.18.12 |
| Embedded Tomcat | 10.1.40 | 10.1.62 |
| Netty | 4.1.119.Final | 4.1.141.Final |
| Nimbus JOSE + JWT | 9.37.3 | 9.37.4 |

The npm audit returned zero advisories. This was a targeted review and covers the nine queried Java coordinates and the npm dependency graph.

The targeted OSV rescan found three remaining version matches. The affected features were absent from the inspected deployment paths.

| Advisory | Checked applicability |
| --- | --- |
| CVE-2026-40973 | Requires persistent servlet sessions. OrderFlow uses stateless JWT authorization and does not enable servlet session persistence. [Spring Boot advisory](https://spring.io/security/cve-2026-40973/) |
| CVE-2026-47890 | Applies to MVC Server-Sent Event view fragments. The service routes return JSON responses and have no SSE fragment renderers. [Spring Framework advisory](https://spring.io/security/cve-2026-47890/) |
| CVE-2026-47884 | Applies to the MVC XSLT view path. The services do not configure an `XsltView`. [Spring Framework advisory](https://spring.io/security/cve-2026-47884/) |

The read-only PostgreSQL grant check confirmed all five intended database connections and all 20 cross-service denials. This check observed the existing grants and made no database changes.

## Phase 11 release review

| Advisory | Vendor ranges covering the locked release | Deployment applicability |
| --- | --- | --- |
| CVE-2026-40973 | Spring Boot 3.4.0 through 3.4.15 and 3.5.0 through 3.5.13, among older lines. Fixed in OSS 3.5.14. | Spring Boot 3.5.16 includes the fix. The deployment keeps persistent servlet sessions disabled. [Vendor advisory](https://spring.io/security/cve-2026-40973/) |
| CVE-2026-47890 | Spring Framework 6.2.0 through 6.2.19. Fixed in enterprise 6.2.20 and OSS 7.0.9. | The API returns JSON or operational metrics and has no server-sent view fragments. Applies to both MVC and WebFlux when those fragments are streamed. [Vendor advisory](https://spring.io/security/cve-2026-47890/) |
| CVE-2026-47884 | Spring Framework 6.2.0 through 6.2.19. Fixed in enterprise 6.2.20 and OSS 7.0.9. | The MVC services have no XSLT view resolver or wildcard view-rendering route. [Vendor advisory](https://spring.io/security/cve-2026-47884/) |
| CVE-2026-59281 | Spring Framework 6.2.0 through 6.2.19. Fixed in enterprise 6.2.20 and OSS 7.0.9. | Validation errors are serialized as JSON. The application does not render HTML-escaped binding errors in views. [Vendor advisory](https://spring.io/security/cve-2026-59281/) |
| CVE-2026-47892 | Spring Framework 6.2.0 through 6.2.19. Fixed in enterprise 6.2.20 and OSS 7.0.9. | Gateway runs WebFlux on Reactor Netty and uses Spring Cloud Gateway routes, without a DispatcherServlet hosting WebFlux functional routes. [Vendor advisory](https://spring.io/security/cve-2026-47892/) |

The release dependency gate records a temporary disposition through February 1, 2027 for the exact package, version, and advisory combinations on the current deployment. Reassess the disposition when enabling a listed feature or changing Spring versions. A major Spring upgrade requires a separate compatibility and migration review.

The full runtime review expanded beyond Phase 10's targeted coordinates. Spring Boot 3.5.16 and Spring Cloud 2025.0.3 align with Gateway 4.3.5. This change picks up the Actuator and Artemis auto-configuration fixes along with patched Micrometer, Reactor Netty, Spring AMQP, and Spring Data. The release also selects patched Spring Retry, RabbitMQ Java client, PostgreSQL JDBC, Bouncy Castle, Logback, Log4j API, and Commons Lang versions. See the [Phase 11 report](PHASE_11_REPORT.md) for measured dependency results. Spring Boot 3.5.16 is the last public patch of its line. Track commercial support or a separately tested major upgrade for long-lived deployments. [Spring Boot release](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/) · [Spring Cloud release](https://spring.io/blog/2026/06/11/spring-cloud-2025-0-3-aka-northfields-has-been-released/)
