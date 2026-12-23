<#
.SYNOPSIS
    Idempotently extracts OliveSmart V5 ML artifacts from data/ml/olive_results_v5.zip
    and verifies every member SHA-256 digest against data/ml/artifact_sha256.json.
#>
$ErrorActionPreference = 'Stop'

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot '..\..')
$zipPath = Join-Path $repoRoot 'data\ml\olive_results_v5.zip'
$hashFile = Join-Path $repoRoot 'data\ml\artifact_sha256.json'
$targetDir = Join-Path $repoRoot 'backend\ml-service\artifacts\v5'

if (-not (Test-Path $zipPath)) {
    throw "Missing source archive: $zipPath"
}
if (-not (Test-Path $hashFile)) {
    throw "Missing integrity manifest: $hashFile"
}

$manifest = Get-Content $hashFile -Raw -Encoding UTF8 | ConvertFrom-Json
$actualZipHash = (Get-FileHash -Path $zipPath -Algorithm SHA256).Hash.ToLowerInvariant()
$expectedZipHash = $manifest.original_archive.sha256.ToLowerInvariant()
if ($actualZipHash -ne $expectedZipHash) {
    throw "Archive SHA-256 mismatch! Expected $expectedZipHash, got $actualZipHash"
}
Write-Host "Verified archive SHA-256: $actualZipHash" -ForegroundColor Green

New-Item -ItemType Directory -Force -Path $targetDir | Out-Null
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($zipPath)
try {
    foreach ($entry in $zip.Entries) {
        if ([string]::IsNullOrEmpty($entry.Name)) { continue }
        # Prevent Zip Slip traversal
        $destPath = [System.IO.Path]::GetFullPath((Join-Path $targetDir $entry.Name))
        if (-not $destPath.StartsWith([System.IO.Path]::GetFullPath($targetDir), [System.StringComparison]::OrdinalIgnoreCase)) {
            throw "Unsafe zip entry path: $($entry.FullName)"
        }
        [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $destPath, $true)
    }
} finally {
    $zip.Dispose()
}

# Verify every member SHA-256
$verifiedCount = 0
foreach ($prop in $manifest.members.PSObject.Properties) {
    $memberName = $prop.Name
    $expected = $prop.Value.ToLowerInvariant()
    $memberPath = Join-Path $targetDir $memberName
    if (-not (Test-Path $memberPath)) {
        throw "Missing extracted member: $memberName"
    }
    $actual = (Get-FileHash -Path $memberPath -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -ne $expected) {
        throw "SHA-256 mismatch for $memberName! Expected $expected, got $actual"
    }
    $verifiedCount++
}

Write-Host "Extracted and SHA-256 verified $verifiedCount/26 V5 members into $targetDir." -ForegroundColor Green
