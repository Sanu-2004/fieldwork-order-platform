$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$envFile = Join-Path $projectRoot '.env'
if (Test-Path -LiteralPath $envFile) {
    Write-Host 'Using the existing .env file.'
    exit 0
}

function New-Secret {
    $bytes = New-Object byte[] 32
    $random = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $random.GetBytes($bytes)
        [Convert]::ToBase64String($bytes)
    } finally {
        $random.Dispose()
    }
}

@(
    "JWT_SECRET=$(New-Secret)"
    "DB_PASSWORD=$(New-Secret)"
    'ADMIN_EMAIL=admin@example.test'
    "ADMIN_PASSWORD=$(New-Secret)"
    "GRAFANA_PASSWORD=$(New-Secret)"
) | Set-Content -LiteralPath $envFile -Encoding Ascii
Write-Host 'Created .env with local credentials.'
