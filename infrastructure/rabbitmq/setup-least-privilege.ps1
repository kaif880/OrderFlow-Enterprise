$ErrorActionPreference = "Stop"

$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$envFile = Join-Path $repo ".env"
if (Test-Path $envFile) {
    Get-Content $envFile | ForEach-Object {
        if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)=(.*)$') {
            [Environment]::SetEnvironmentVariable($matches[1], $matches[2].Trim(), "Process")
        }
    }
}

$vhost = if ($env:ORDERFLOW_RABBITMQ_VHOST) { $env:ORDERFLOW_RABBITMQ_VHOST } else { "orderflow" }
$users = @(
    @{
        User = if ($env:ORDERFLOW_ORDER_RABBIT_USER) { $env:ORDERFLOW_ORDER_RABBIT_USER } else { "orderflow_order_mq" }
        Pass = $env:ORDERFLOW_ORDER_RABBIT_PASSWORD
        Configure = "^orderflow\.(events|dlx)\.exchange$|^orderflow\.order\."
        Write = "^orderflow\.(events|dlx)\.exchange$|^orderflow\.order\."
        Read = "^orderflow\.order\.|^orderflow\.(events|dlx)\.exchange$"
    },
    @{
        User = if ($env:ORDERFLOW_INVENTORY_RABBIT_USER) { $env:ORDERFLOW_INVENTORY_RABBIT_USER } else { "orderflow_inventory_mq" }
        Pass = $env:ORDERFLOW_INVENTORY_RABBIT_PASSWORD
        Configure = "^orderflow\.(events|dlx)\.exchange$|^orderflow\.inventory\."
        Write = "^orderflow\.(events|dlx)\.exchange$|^orderflow\.inventory\."
        Read = "^orderflow\.inventory\.|^orderflow\.(events|dlx)\.exchange$"
    },
    @{
        User = if ($env:ORDERFLOW_PAYMENT_RABBIT_USER) { $env:ORDERFLOW_PAYMENT_RABBIT_USER } else { "orderflow_payment_mq" }
        Pass = $env:ORDERFLOW_PAYMENT_RABBIT_PASSWORD
        Configure = "^orderflow\.(events|dlx)\.exchange$|^orderflow\.payment\."
        Write = "^orderflow\.(events|dlx)\.exchange$|^orderflow\.payment\."
        Read = "^orderflow\.payment\.|^orderflow\.(events|dlx)\.exchange$"
    },
    @{
        User = if ($env:ORDERFLOW_NOTIFICATION_RABBIT_USER) { $env:ORDERFLOW_NOTIFICATION_RABBIT_USER } else { "orderflow_notification_mq" }
        Pass = $env:ORDERFLOW_NOTIFICATION_RABBIT_PASSWORD
        Configure = "^orderflow\.(events|dlx)\.exchange$|^orderflow\.notification\."
        Write = "^orderflow\.(events|dlx)\.exchange$|^orderflow\.notification\."
        Read = "^orderflow\.notification\.|^orderflow\.(events|dlx)\.exchange$"
    }
)

foreach ($u in $users) {
    if (-not $u.Pass) {
        Write-Warning "Skipping $($u.User): password env variable not set."
        continue
    }
    $existing = docker exec orderflow-rabbitmq rabbitmqctl list_users -q | Select-String -Pattern ("^" + [regex]::Escape($u.User) + "\s")
    if (-not $existing) {
        docker exec orderflow-rabbitmq rabbitmqctl add_user $u.User $u.Pass | Out-Null
    } else {
        docker exec orderflow-rabbitmq rabbitmqctl change_password $u.User $u.Pass | Out-Null
    }
    docker exec orderflow-rabbitmq rabbitmqctl set_permissions -p $vhost $u.User $u.Configure $u.Write $u.Read | Out-Null
    Write-Host "Configured least-privilege RabbitMQ permissions for $($u.User) on vhost $vhost"
}
