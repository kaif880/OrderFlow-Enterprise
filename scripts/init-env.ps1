param(
    [switch]$Force
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$ExamplePath = Join-Path $RepoRoot ".env.example"
$EnvPath = Join-Path $RepoRoot ".env"

if ((Test-Path $EnvPath) -and (-not $Force)) {
    Write-Host ".env already exists at $EnvPath. Pass -Force to regenerate." -ForegroundColor Yellow
    exit 0
}

function New-RandomSecret {
    param([int]$Length = 24)
    $bytes = New-Object byte[] $Length
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
    -join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] })
}

$content = Get-Content -Path $ExamplePath -Raw
$pattern = "CHANGE_ME_[A-Z0-9_]+"
$generated = [regex]::Replace($content, $pattern, { param($m) New-RandomSecret -Length 28 })

Set-Content -Path $EnvPath -Value $generated -Encoding UTF8
Write-Host "Generated gitignored .env with unique local development credentials at $EnvPath." -ForegroundColor Green
