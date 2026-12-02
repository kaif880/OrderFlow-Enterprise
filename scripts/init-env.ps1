param(
    [switch]$Force,
    [switch]$AppendMissing
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$ExamplePath = Join-Path $RepoRoot ".env.example"
$EnvPath = Join-Path $RepoRoot ".env"
$KeyDir = Join-Path $RepoRoot ".local\keys"
$PrivateKeyPath = Join-Path $KeyDir "jwt-private.pem"
$PublicKeyPath = Join-Path $KeyDir "jwt-public.pem"

function New-RandomSecret {
    param([int]$Length = 24)
    $bytes = New-Object byte[] $Length
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
    -join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] })
}

function New-StrongPassword {
    # Guarantees uppercase, lowercase, numeric, and special character complexity
    return "Of!" + (New-RandomSecret -Length 18) + "#9a"
}

function Ensure-RsaKeyPair {
    if ((Test-Path $PrivateKeyPath) -and (Test-Path $PublicKeyPath) -and (-not $Force)) {
        Write-Host "Local RSA keypair already exists at $KeyDir." -ForegroundColor Yellow
        return
    }
    New-Item -ItemType Directory -Force -Path $KeyDir | Out-Null
    $rsa = [System.Security.Cryptography.RSA]::Create(2048)
    try {
        $privPem = $rsa.ExportPkcs8PrivateKeyPem()
        $pubPem = $rsa.ExportSubjectPublicKeyInfoPem()
        [System.IO.File]::WriteAllText($PrivateKeyPath, $privPem, [System.Text.UTF8Encoding]::new($false))
        [System.IO.File]::WriteAllText($PublicKeyPath, $pubPem, [System.Text.UTF8Encoding]::new($false))
    } finally {
        $rsa.Dispose()
    }
    Write-Host "Generated local 2048-bit RSA JWT keypair at $KeyDir (gitignored)." -ForegroundColor Green
}

function Resolve-Placeholders {
    param([string]$Text)
    $res = [regex]::Replace($Text, "CHANGE_ME_LOCAL_BOOTSTRAP_ADMIN_PASSWORD", { param($m) New-StrongPassword })
    $res = [regex]::Replace($res, "CHANGE_ME_[A-Z0-9_]+", { param($m) New-RandomSecret -Length 28 })
    return $res
}

Ensure-RsaKeyPair

if ((Test-Path $EnvPath) -and (-not $Force)) {
    if ($AppendMissing) {
        $existingLines = Get-Content -Path $EnvPath
        $existingKeys = @{}
        foreach ($line in $existingLines) {
            if ($line -match '^\s*([A-Za-z0-9_]+)\s*=') {
                $existingKeys[$matches[1]] = $true
            }
        }
        $exampleLines = Get-Content -Path $ExamplePath
        $added = @()
        foreach ($line in $exampleLines) {
            if ($line -match '^\s*([A-Za-z0-9_]+)\s*=' -and (-not $existingKeys.ContainsKey($matches[1]))) {
                $added += (Resolve-Placeholders -Text $line)
            }
        }
        if ($added.Count -gt 0) {
            Add-Content -Path $EnvPath -Value ("`r`n# --- Added Phase 2 Variables ---`r`n" + ($added -join "`r`n")) -Encoding UTF8
            Write-Host "Appended $($added.Count) new environment variables to $EnvPath." -ForegroundColor Green
        } else {
            Write-Host "All .env.example variables are already present in $EnvPath." -ForegroundColor Yellow
        }
        exit 0
    }
    Write-Host ".env already exists at $EnvPath. Pass -AppendMissing to add new Phase 2 keys or -Force to regenerate." -ForegroundColor Yellow
    exit 0
}

$content = Get-Content -Path $ExamplePath -Raw
$generated = Resolve-Placeholders -Text $content

Set-Content -Path $EnvPath -Value $generated -Encoding UTF8
Write-Host "Generated gitignored .env with unique local development credentials at $EnvPath." -ForegroundColor Green
