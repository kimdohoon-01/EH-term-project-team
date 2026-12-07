param([Security.SecureString]$StaffCode)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$staffKeyFile = Join-Path $projectRoot '.local\staff-key'

if ($null -eq $StaffCode) {
    $StaffCode = Read-Host 'Enter the shared admin password (10-128 printable characters, no spaces)' -AsSecureString
    $confirmation = Read-Host 'Enter the same password again' -AsSecureString
    if ([Net.NetworkCredential]::new('', $StaffCode).Password -cne
        [Net.NetworkCredential]::new('', $confirmation).Password) {
        throw 'The two codes were different. The existing code was kept.'
    }
}

if ([Net.NetworkCredential]::new('', $StaffCode).Password -cnotmatch '^[!-~]{10,128}$') {
    throw 'Use 10 to 128 printable ASCII characters with no spaces.'
}

$folder = Split-Path -Parent $staffKeyFile
New-Item -ItemType Directory -Path $folder -Force | Out-Null
$encrypted = ConvertFrom-SecureString $StaffCode
$tempFile = Join-Path $folder ('staff-key-' + [Guid]::NewGuid().ToString('N') + '.tmp')
try {
    [IO.File]::WriteAllText($tempFile, $encrypted, [Text.Encoding]::ASCII)
    if (Test-Path -LiteralPath $staffKeyFile) {
        [IO.File]::Replace($tempFile, $staffKeyFile, [NullString]::Value)
    } else {
        [IO.File]::Move($tempFile, $staffKeyFile)
    }
} finally {
    if (Test-Path -LiteralPath $tempFile) { Remove-Item -LiteralPath $tempFile }
}

Write-Host 'Admin password saved for this Windows user. Restart Order & Go to apply it.'
if (![string]::IsNullOrWhiteSpace($env:STAFF_ACCESS_KEY)) {
    Write-Host 'STAFF_ACCESS_KEY is set in this terminal and takes precedence over the saved code.'
}
