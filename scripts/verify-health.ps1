$ErrorActionPreference = "Continue"

$services = @(
    @{ Name = "api-gateway"; Port = 8080 },
    @{ Name = "auth-service"; Port = 8081 },
    @{ Name = "order-service"; Port = 8082 },
    @{ Name = "inventory-service"; Port = 8083 },
    @{ Name = "payment-service"; Port = 8084 },
    @{ Name = "notification-service"; Port = 8085 }
)

foreach ($svc in $services) {
    $healthUrl = "http://localhost:$($svc.Port)/actuator/health"
    $infoUrl = "http://localhost:$($svc.Port)/api/v1/system/info"
    try {
        $health = Invoke-RestMethod -Uri $healthUrl -TimeoutSec 3
        $info = Invoke-RestMethod -Uri $infoUrl -TimeoutSec 3
        Write-Host ("[OK]   {0,-22} port={1} status={2} mode={3}" -f $svc.Name, $svc.Port, $health.status, $info.data.infrastructureMode) -ForegroundColor Green
    } catch {
        Write-Host ("[DOWN] {0,-22} port={1} error={2}" -f $svc.Name, $svc.Port, $_.Exception.Message) -ForegroundColor Red
    }
}
