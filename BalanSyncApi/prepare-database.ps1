[CmdletBinding()]
param(
    [ValidatePattern('^[a-z][a-z0-9_]{0,63}$')]
    [string]$DatabaseName = 'balansync'
)

$ErrorActionPreference = 'Stop'
$schema = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'src/main/resources/schema.sql') -Raw
$directory = Join-Path $PSScriptRoot 'target/database'
New-Item -ItemType Directory -Path $directory -Force | Out-Null
$destination = Join-Path $directory 'setup.sql'
# Generate a reviewable file only. No server connection, credentials, or data copy.
# CREATE DATABASE deliberately fails if this name already exists. Use a NEW name
# instead of running this against an existing database.
$header = @"
-- BalanSync: fresh online database, no accounts or sample transactions.
-- Execute using the administrator connection in TiDB Cloud's SQL Editor.
-- Stop if any statement fails. Never disable foreign_key_checks.
CREATE DATABASE $DatabaseName CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE $DatabaseName;

"@
[System.IO.File]::WriteAllText($destination, $header + $schema, [System.Text.UTF8Encoding]::new($false))
Write-Output "Database setup SQL prepared: $destination"
Write-Output 'No database was created or changed. Run this file only in your new cloud instance.'
