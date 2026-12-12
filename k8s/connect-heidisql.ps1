# Reconnect the five existing local HeidiSQL sessions after Docker Desktop restarts.
$ErrorActionPreference = 'Stop'
$kubectl = (Get-Command kubectl.exe).Source
$services = [ordered]@{'menu-db'=13306;'payment-db'=13307;'user-db'=13308;'order-db'=13309;'notification-db'=13310}
$logs = Join-Path $PSScriptRoot '../order-and-go/.logs/heidisql'
New-Item -ItemType Directory -Path $logs -Force | Out-Null
foreach ($entry in $services.GetEnumerator()) {
    $service = $entry.Key
    $port = $entry.Value
    if (!(Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue)) {
        $arguments = @('--context','docker-desktop','-n','cafe-pickup','port-forward','--address','127.0.0.1',"svc/$service","${port}:3306")
        Start-Process -FilePath $kubectl -ArgumentList $arguments -WindowStyle Hidden -RedirectStandardOutput (Join-Path $logs "$service.out.log") -RedirectStandardError (Join-Path $logs "$service.err.log")
    }
}
Start-Sleep -Seconds 2
foreach ($entry in $services.GetEnumerator()) {
    if (!(Get-NetTCPConnection -LocalPort $entry.Value -State Listen -ErrorAction SilentlyContinue)) {
        throw "Port $($entry.Value) not listening; check $logs"
    }
    Write-Host "$($entry.Key): 127.0.0.1:$($entry.Value) ready"
}
