$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

if (-not (Test-Path ".env")) {
    Write-Error "Missing .env file. Run 'pwsh ./scripts/init-env.ps1' first."
    exit 1
}

docker info *> $null
if ($LASTEXITCODE -ne 0) {
    Write-Error "Docker daemon is not running. Start Docker Desktop (Linux engine) and retry."
    exit 1
}

docker compose up -d --wait
docker compose ps
