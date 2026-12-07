param(
    [int]$Port = 8082,
    [switch]$AddMissing
)

$ErrorActionPreference = 'Stop'
$base = "http://127.0.0.1:$Port/api/menus"
$key = if ($env:INTERNAL_API_KEY) { $env:INTERNAL_API_KEY } else { 'local-orderandgo-only' }
$headers = @{ 'X-Internal-Key' = $key }
$response = Invoke-WebRequest "${base}?includeInactive=true" -Headers $headers -UseBasicParsing
# Decode JSON names explicitly so Korean text compares correctly in Windows PowerShell 5.1.
$menus = [Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray()) | ConvertFrom-Json
if ($menus -and !$AddMissing) {
    Write-Host 'Menus already exist; no demo data added.'
    return
}

$knownNames = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
foreach ($menu in $menus) {
    [void]$knownNames.Add($menu.name.Trim())
}

$dataPath = Join-Path $PSScriptRoot '../docs/demo-menu.json'
$demoMenus = Get-Content -LiteralPath $dataPath -Raw -Encoding UTF8 | ConvertFrom-Json
$added = 0
foreach ($menu in $demoMenus) {
    if (!$knownNames.Add($menu.name.Trim())) { continue }

    $body = [Text.Encoding]::UTF8.GetBytes(($menu | ConvertTo-Json -Compress))
    Invoke-RestMethod $base -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body $body | Out-Null
    $added++
}
Write-Host "$added demo menus added through the menu service API."
