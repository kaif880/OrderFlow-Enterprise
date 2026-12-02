$ErrorActionPreference = "Continue"

$services = @(
    @{ Name = "api-gateway"; Port = 8080 },
    @{ Name = "auth-service"; Port = 8081 },
    @{ Name = "order-service"; Port = 8082 },
    @{ Name = "inventory-service"; Port = 8083 },
    @{ Name = "payment-service"; Port = 8084 },
    @{ Name = "notification-service"; Port = 8085 }
)

$token = $null
if ($env:ORDERFLOW_BOOTSTRAP_ADMIN_EMAIL -and $env:ORDERFLOW_BOOTSTRAP_ADMIN_PASSWORD) {
    try {
        $loginBody = @{
            email = $env:ORDERFLOW_BOOTSTRAP_ADMIN_EMAIL
            password = $env:ORDERFLOW_BOOTSTRAP_ADMIN_PASSWORD
        } | ConvertTo-Json
        $loginResp = Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/v1/auth/login" -ContentType "application/json" -Body $loginBody -TimeoutSec 5
        $token = $loginResp.data.accessToken
    } catch {
        Write-Warning "Admin login check skipped or failed: $($_.Exception.Message)"
    }
}

foreach ($svc in $services) {
    $healthUrl = "http://localhost:$($svc.Port)/actuator/health"
    $infoUrl = "http://localhost:$($svc.Port)/api/v1/system/info"
    try {
        $health = Invoke-RestMethod -Uri $healthUrl -TimeoutSec 4
        if ($token) {
            $info = Invoke-RestMethod -Uri $infoUrl -Headers @{ Authorization = "Bearer $token" } -TimeoutSec 4
            Write-Host ("[OK]   {0,-22} port={1} status={2} mode={3}" -f $svc.Name, $svc.Port, $health.status, $info.data.infrastructureMode) -ForegroundColor Green
        } else {
            Write-Host ("[OK]   {0,-22} port={1} status={2} (authenticated /system/info skipped: no admin env)" -f $svc.Name, $svc.Port, $health.status) -ForegroundColor Green
        }
    } catch {
        Write-Host ("[DOWN] {0,-22} port={1} error={2}" -f $svc.Name, $svc.Port, $_.Exception.Message) -ForegroundColor Red
    }
}
