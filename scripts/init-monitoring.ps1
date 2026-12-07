param(
    [ValidatePattern('^[a-zA-Z0-9_.:/-]+$')][string]$VirtualHost = 'orderflow',
    [ValidatePattern('^[a-zA-Z0-9.-]+$')][string]$ApplicationHost = 'host.docker.internal',
    [string]$RuntimeDirectory = '.local/monitoring',
    [switch]$ContainerTargets
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$runtime = if ([IO.Path]::IsPathRooted($RuntimeDirectory)) { $RuntimeDirectory } else { Join-Path $root $RuntimeDirectory }
$null = New-Item -ItemType Directory -Force $runtime

function Get-OrCreateSecret([string]$Name) {
    $path = Join-Path $runtime $Name
    if (-not (Test-Path -LiteralPath $path)) {
        $bytes = [byte[]]::new(32)
        [Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
        [IO.File]::WriteAllText($path, [Convert]::ToHexString($bytes))
    }
    return [IO.File]::ReadAllText($path)
}

$null = Get-OrCreateSecret 'metrics-scrape-key'
$null = Get-OrCreateSecret 'grafana-admin-password'
$null = Get-OrCreateSecret 'grafana-db-password'
$null = Get-OrCreateSecret 'grafana-db-admin-password'
$reader = Get-OrCreateSecret 'prometheus-reader-password'

$webConfig = Join-Path $runtime 'prometheus-web.yml'
if (-not (Test-Path -LiteralPath $webConfig)) {
    $hashLine = $reader | docker run --rm -i --entrypoint htpasswd httpd:2.4.66-alpine -niBC 12 metrics-reader
    if ($LASTEXITCODE -ne 0 -or ($hashLine -join '') -notmatch '^metrics-reader:(\$2[aby]\$[0-9]{2}\$[./A-Za-z0-9]{53})$') {
        throw 'Could not generate the Prometheus reader credential hash.'
    }
    [IO.File]::WriteAllText($webConfig, "basic_auth_users:" + [Environment]::NewLine + '  metrics-reader: "' + $Matches[1] + '"' + [Environment]::NewLine)
}

$grafana = [IO.File]::ReadAllText((Join-Path $root 'monitoring/grafana/datasource-template.yml'))
[IO.File]::WriteAllText((Join-Path $runtime 'datasource.yml'), $grafana.Replace('__PROMETHEUS_READER__', $reader))

$prometheus = [IO.File]::ReadAllText((Join-Path $root 'monitoring/prometheus/prometheus.yml'))
$prometheus = $prometheus.Replace('vhost: ["orderflow"]', 'vhost: ["' + $VirtualHost + '"]')
if ($ContainerTargets) {
    $targets = @('gateway', 'auth', 'order', 'inventory', 'payment', 'notification')
    for ($index = 0; $index -lt $targets.Count; $index++) {
        $port = 8080 + $index
        $prometheus = $prometheus.Replace("host.docker.internal:${port}", "$($targets[$index]):${port}")
    }
} else {
    $prometheus = $prometheus.Replace('host.docker.internal:', $ApplicationHost + ':')
}
[IO.File]::WriteAllText((Join-Path $runtime 'prometheus.yml'), $prometheus)
"Monitoring configuration is ready under $runtime."
