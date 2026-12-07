param(
    [string]$EnvironmentFile = '.env',
    [string]$Project = 'orderflow-release',
    [switch]$Monitoring
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$compose = @('compose', '--project-directory', $root, '--project-name', $Project, '--env-file', $EnvironmentFile,
    '-f', (Join-Path $root 'docker-compose.yml'), '-f', (Join-Path $root 'docker-compose.deploy.yml'))
if ($Monitoring) {
    $compose += @('-f', (Join-Path $root 'docker-compose.monitoring.yml'), '-f', (Join-Path $root 'docker-compose.deploy-monitoring.yml'), '--profile', 'monitoring')
}
$json = & docker @compose config --format json
if ($LASTEXITCODE -ne 0) { throw 'Compose could not resolve the deployment configuration.' }
$config = ($json -join "`n") | ConvertFrom-Json -AsHashtable

foreach ($service in $config.services.GetEnumerator()) {
    foreach ($setting in ($service.Value.environment ?? @{}).GetEnumerator()) {
        if ($setting.Key -notmatch '(_PASSWORD|_PASS|_SECRET)$') { continue }
        if ($setting.Key -eq 'ORDERFLOW_BOOTSTRAP_ADMIN_PASSWORD' -and !$setting.Value) { continue }
        if ($setting.Value.Length -lt 16 -or $setting.Value -match '^(CHANGE_ME_|example|replace)') {
            throw "Set a unique, strong value for $($setting.Key) in the deployment environment."
        }
    }
    foreach ($mount in $service.Value.volumes) {
        if ($mount.type -eq 'bind' -and !(Test-Path -LiteralPath $mount.source)) {
            throw "Deployment bind source is missing for service $($service.Key) at $($mount.target)."
        }
    }
}
if ($Monitoring) {
    foreach ($secret in $config.secrets.GetEnumerator()) {
        if (!(Test-Path -LiteralPath $secret.Value.file -PathType Leaf)) { throw "Missing monitoring input $($secret.Key)." }
    }
}
$origin = $config.services.gateway.environment.ORDERFLOW_GATEWAY_CORSALLOWEDORIGINS
$secureCookie = $config.services.auth.environment.ORDERFLOW_AUTH_COOKIE_SECURE
if ($origin -notmatch '^http://(127\.0\.0\.1|localhost)(:\d+)?$' -and
    ($origin -notmatch '^https://[a-zA-Z0-9.-]+(:\d+)?$' -or $secureCookie -ne 'true')) {
    throw 'Use an HTTPS origin and secure cookies for external deployment.'
}
"Deployment configuration validated for $Project."
