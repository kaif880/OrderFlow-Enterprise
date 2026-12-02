# Local Setup Guide (Windows PowerShell)

## 1. Prerequisites

| Tool | Required Version | Notes |
| --- | --- | --- |
| Java JDK | Java 21 | Verified on OpenJDK `21.0.2` (`C:\OpenJDK-21`) |
| Maven | Wrapper included (`mvnw.cmd`) | Uses Apache Maven `3.8.4` via `.mvn/wrapper` |
| Node.js & npm | Node 20+ / npm 10+ | Verified on Node `v22.19.0` / npm `10.9.3` |
| Docker Desktop | Docker Engine + Compose v2+ | Required only when running containers (`dev` profile) |
| Git | Git 2.x+ | Verified on `2.51.0.windows.1` |

## 2. Coexistence With NexusRAG

OrderFlow Enterprise is configured so it never collides with `NexusRAG-Enterprise` (`5173`, `8000`, `5432`, `55432`, `11434`):

- Frontend runs on `http://127.0.0.1:5174`
- Gateway runs on `http://127.0.0.1:8080`
- Services run on `8081`–`8085`
- PostgreSQL runs on `127.0.0.1:5434`
- Redis runs on `127.0.0.1:6380`
- RabbitMQ runs on `127.0.0.1:5673` (AMQP) and `http://127.0.0.1:15673` (Management UI)

## 3. Environment Configuration

Generate your gitignored `.env` file with randomized local credentials:

```powershell
pwsh ./scripts/init-env.ps1
```

## 4. Running Backend Builds & Tests

Set `JAVA_HOME` in your PowerShell session if it is not already configured globally:

```powershell
$env:JAVA_HOME = "C:\OpenJDK-21"
.\mvnw.cmd -B test
```

## 5. Starting Infrastructure (When Docker Desktop Is Running)

Ensure Docker Desktop (Linux engine) is started, then run:

```powershell
pwsh ./scripts/start-infra.ps1
```

To verify Compose syntax offline without starting containers:

```powershell
docker compose --env-file .env.example config -q
```

## 6. Running Microservices

### Option A: `standalone` profile (without Docker infrastructure)

Useful in Phase 1 to verify Spring Boot service startup, Actuator health, OpenAPI specs, Gateway routing, and the live frontend console while Docker is offline:

```powershell
$env:JAVA_HOME = "C:\OpenJDK-21"
Start-Process pwsh -ArgumentList "-NoExit", "-Command", "`$env:JAVA_HOME='C:\OpenJDK-21'; .\mvnw.cmd -pl gateway spring-boot:run `"-Dspring-boot.run.profiles=standalone`""
Start-Process pwsh -ArgumentList "-NoExit", "-Command", "`$env:JAVA_HOME='C:\OpenJDK-21'; .\mvnw.cmd -pl services/auth-service spring-boot:run `"-Dspring-boot.run.profiles=standalone`""
Start-Process pwsh -ArgumentList "-NoExit", "-Command", "`$env:JAVA_HOME='C:\OpenJDK-21'; .\mvnw.cmd -pl services/order-service spring-boot:run `"-Dspring-boot.run.profiles=standalone`""
Start-Process pwsh -ArgumentList "-NoExit", "-Command", "`$env:JAVA_HOME='C:\OpenJDK-21'; .\mvnw.cmd -pl services/inventory-service spring-boot:run `"-Dspring-boot.run.profiles=standalone`""
Start-Process pwsh -ArgumentList "-NoExit", "-Command", "`$env:JAVA_HOME='C:\OpenJDK-21'; .\mvnw.cmd -pl services/payment-service spring-boot:run `"-Dspring-boot.run.profiles=standalone`""
Start-Process pwsh -ArgumentList "-NoExit", "-Command", "`$env:JAVA_HOME='C:\OpenJDK-21'; .\mvnw.cmd -pl services/notification-service spring-boot:run `"-Dspring-boot.run.profiles=standalone`""
```

### Option B: `dev` profile (with Docker PostgreSQL, Redis, RabbitMQ)

Load `.env` variables into your PowerShell session and start with `-Dspring-boot.run.profiles=dev`:

```powershell
Get-Content .env | Where-Object { $_ -match '^[^#].*=' } | ForEach-Object {
    $name, $value = $_ -split '=', 2
    [Environment]::SetEnvironmentVariable($name.Trim(), $value.Trim(), "Process")
}
$env:JAVA_HOME = "C:\OpenJDK-21"
.\mvnw.cmd -pl services/order-service spring-boot:run "-Dspring-boot.run.profiles=dev"
```

## 7. Running the Frontend Dashboard

```powershell
Set-Location frontend
npm install
npm run dev
```

Open `http://127.0.0.1:5174` in your browser.
