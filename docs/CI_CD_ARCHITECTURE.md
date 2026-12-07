# CI/CD architecture

The workflow runs on Ubuntu 24.04 for pull requests, pushes to the primary development branches, version tags, and manual dispatch. Jobs use read-only repository permissions and the checked-out code receives no persisted Git credential. Action references and container bases are pinned. Branch concurrency cancels superseded runs and preserves tag builds.

| Gate | Verification and outputs |
| --- | --- |
| Backend | Validates the tracked executable bit and LF wrapper files, runs the complete Maven reactor on Java 21, and requires real PostgreSQL and RabbitMQ through Testcontainers. Produces JaCoCo XML/HTML, redacted JUnit outcomes, and a CycloneDX runtime SBOM. |
| Frontend | Runs npm lockfile installation, tests with Node V8 coverage, project TypeScript review, ESLint, and the production build. Uploads test and coverage output. |
| Git secret scan | Gitleaks scans Git history with redaction. The suppression file contains the two historical idempotency fingerprints independently verified in Phase 10. |
| Dependency scan | The full Maven runtime BOM is checked against OSV using exact coordinates. npm audit covers the frontend lockfile. Unexpected findings and scanner failures fail the gates. |
| Container and release | Validates all three Compose configurations and builds seven images after the other gates pass. Branch, tag, and manual runs prepare a checksummed image archive and image manifest in GitHub Actions artifacts. |

Backend and frontend dependencies use action-managed Maven and npm caches. The backend image matrix shares a reactor build stage and a BuildKit repository cache. The frontend dependency layer is keyed by the lockfile. Each runtime image contains the runnable application only. Test report sanitization drops Surefire environment properties, application stdout and stderr, and exception text from uploaded JUnit XML. The artifact upload uses explicit paths. Generated keys, environment files, temporary backups, logs, and local workspaces are excluded from image contexts.

The Wrapper downloads the pinned Maven distribution and checks SHA-256. Linux also checks the downloaded Wrapper JAR and runs the executable tracked script. The Windows Docker Desktop provider setting is machine-local. Hosted Linux runners use their native Unix socket. A local Linux runner nested in Docker Desktop uses the mounted socket and `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal` for dynamically published ports. Ryuk stays enabled and test failures block release preparation.

The workflow produces release inputs within Actions. Registry, GitHub Release, and deployment publication require the separate post-Phase-12 approval.
