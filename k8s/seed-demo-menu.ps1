# Adds only missing fixture menus to the running Kubernetes application.
param([int]$Port = 30080)
$ErrorActionPreference = 'Stop'
$base = "http://127.0.0.1:$Port/shop/api"
$encoded = & kubectl --context docker-desktop -n cafe-pickup get secret orderandgo-staff -o 'jsonpath={.data.access-key}'
if ($LASTEXITCODE -ne 0 -or !$encoded) { throw 'Deploy first to initialize the staff account.' }
$password = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($encoded))
$login = Invoke-RestMethod "$base/auth/login" -Method Post -SessionVariable staffSession -ContentType 'application/json' -Body (@{email='admin';password=$password} | ConvertTo-Json -Compress)
Remove-Variable password,encoded
if (!$login.staff) { throw 'Staff login failed.' }
try {
    $response = Invoke-WebRequest "$base/staff/menus" -WebSession $staffSession -UseBasicParsing
    $menus = [Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray()) | ConvertFrom-Json
    $knownNames = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    foreach ($menu in $menus) { [void]$knownNames.Add($menu.name.Trim()) }
    $fixtures = Get-Content -LiteralPath (Join-Path $PSScriptRoot '../order-and-go/docs/demo-menu.json') -Raw -Encoding UTF8 | ConvertFrom-Json
    $added = 0
    foreach ($menu in $fixtures) {
        if (!$knownNames.Add($menu.name.Trim())) { continue }
        $body = [Text.Encoding]::UTF8.GetBytes(($menu | ConvertTo-Json -Compress))
        Invoke-RestMethod "$base/staff/menus" -Method Post -WebSession $staffSession -ContentType 'application/json; charset=utf-8' -Body $body | Out-Null
        $added++
    }
    Write-Host "$added missing demo menus added. Existing menus unchanged."
} finally {
    Invoke-RestMethod "$base/staff/session" -Method Delete -WebSession $staffSession | Out-Null
}
