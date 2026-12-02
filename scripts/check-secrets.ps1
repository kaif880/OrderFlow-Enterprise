$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

$trackedEnv = git ls-files .env ".env.*" .local "*.pem" "*.key" 2>$null | Where-Object { $_ -ne ".env.example" }
if ($trackedEnv) {
    Write-Error "Tracked secret files found in git: $($trackedEnv -join ', ')"
    exit 1
}

$patterns = @(
    '-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----',
    'AKIA[0-9A-Z]{16}',
    'ghp_[A-Za-z0-9]{36}',
    'AIza[0-9A-Za-z\-_]{35}',
    'sk-[A-Za-z0-9]{32,}'
)

$findings = @()
$files = Get-ChildItem -Recurse -File | Where-Object {
    $_.FullName -notmatch '\\(\.git|\.local|node_modules|target|dist|dist-test|logs)\\' -and
    $_.Name -ne '.env'
}

foreach ($file in $files) {
    foreach ($pattern in $patterns) {
        $matches = Select-String -Path $file.FullName -Pattern $pattern -ErrorAction SilentlyContinue
        if ($matches) {
            $findings += $matches
        }
    }
}

if ($findings.Count -gt 0) {
    $findings | Format-Table Path, LineNumber, Line
    exit 1
}

Write-Host "Secret hygiene check passed: 0 tracked .env files and 0 secret patterns detected." -ForegroundColor Green
