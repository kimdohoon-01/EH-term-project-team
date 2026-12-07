param(
    [string]$ClientKey,
    [Security.SecureString]$SecretKey
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$localFolder = Join-Path $projectRoot '.local'
$configPath = Join-Path $localFolder 'toss-test.json'

if ([string]::IsNullOrWhiteSpace($ClientKey)) {
    $ClientKey = (Read-Host 'Enter the Toss Payments individual TEST client key (test_ck_...)').Trim()
}
if ($null -eq $SecretKey) {
    $SecretKey = Read-Host 'Enter the matching TEST secret key (test_sk_...)' -AsSecureString
}
if ($ClientKey -cnotmatch '^test_ck_[A-Za-z0-9_-]+\z' -or
    [Net.NetworkCredential]::new('', $SecretKey).Password -cnotmatch '^test_sk_[A-Za-z0-9_-]+\z') {
    throw 'Use a matching pair of individual test keys: test_ck_... and test_sk_.... Live and widget keys are not accepted.'
}

$clientProtected = ConvertTo-SecureString $ClientKey -AsPlainText -Force
try {
    $config = @{
        protectedClientKey = ConvertFrom-SecureString $clientProtected
        protectedSecretKey = ConvertFrom-SecureString $SecretKey
    } | ConvertTo-Json
} finally {
    $clientProtected.Dispose()
}

New-Item -ItemType Directory -Path $localFolder -Force | Out-Null
$tempPath = Join-Path $localFolder ('toss-test-' + [Guid]::NewGuid().ToString('N') + '.tmp')
try {
    [IO.File]::WriteAllText($tempPath, $config, [Text.Encoding]::ASCII)
    if (Test-Path -LiteralPath $configPath) {
        [IO.File]::Replace($tempPath, $configPath, [NullString]::Value)
    } else {
        [IO.File]::Move($tempPath, $configPath)
    }
} finally {
    if (Test-Path -LiteralPath $tempPath) { Remove-Item -LiteralPath $tempPath }
}

Write-Host 'Toss Payments test keys saved for this Windows user. Restart Order & Go to apply them.'
if ($env:TOSS_CLIENT_KEY -or $env:TOSS_SECRET_KEY) {
    Write-Host 'Remove the Toss key environment variables to use the saved configuration.'
}
