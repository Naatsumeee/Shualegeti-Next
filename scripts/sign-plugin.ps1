param(
    [Parameter(Mandatory = $true)][string]$SourceDir,
    [Parameter(Mandatory = $true)][string]$OutFile,
    [string]$KeyPath = "",
    [switch]$SkipSign
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$repoRoot = Split-Path -Parent $PSScriptRoot
if (-not $KeyPath) {
    $KeyPath = Join-Path $repoRoot ".keys\plugin-ed25519.key"
}
$src = (Resolve-Path -LiteralPath $SourceDir).Path.TrimEnd('\', '/')
$javaExe = "C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot\bin\java.exe"
$edTool = Join-Path $PSScriptRoot "Ed25519Tool.java"

$manifestJson = Join-Path $src "plugin.json"
$packJson = Join-Path $src "pack.json"
if (-not (Test-Path -LiteralPath $manifestJson) -and -not (Test-Path -LiteralPath $packJson)) {
    throw "SourceDir must contain plugin.json or pack.json: $src"
}

$files = Get-ChildItem -LiteralPath $src -Recurse -File | Where-Object {
    $_.Name -ne "manifest.sha256" -and $_.Name -ne "SIGNATURE"
} | Sort-Object { $_.FullName.Substring($src.Length + 1).Replace('\', '/') }

$lines = New-Object System.Collections.Generic.List[string]
foreach ($f in $files) {
    $rel = $f.FullName.Substring($src.Length + 1).Replace('\', '/')
    $hash = (Get-FileHash -LiteralPath $f.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    $lines.Add("$hash  $rel")
}

$manifestShaPath = Join-Path $src "manifest.sha256"
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText($manifestShaPath, ($lines -join "`n") + "`n", $utf8NoBom)

$sigPath = Join-Path $src "SIGNATURE"
if ($SkipSign) {
    if (Test-Path -LiteralPath $sigPath) { Remove-Item -LiteralPath $sigPath -Force }
} else {
    if (-not (Test-Path -LiteralPath $KeyPath)) {
        throw "Signing key not found: $KeyPath"
    }
    & $javaExe $edTool sign $KeyPath $manifestShaPath $sigPath
    if ($LASTEXITCODE -ne 0) {
        throw "Ed25519 signing failed"
    }
}

$outParent = Split-Path -Parent $OutFile
if ($outParent -and -not (Test-Path -LiteralPath $outParent)) {
    New-Item -ItemType Directory -Force -Path $outParent | Out-Null
}
if (Test-Path -LiteralPath $OutFile) {
    Remove-Item -LiteralPath $OutFile -Force
}

$zip = [System.IO.Compression.ZipFile]::Open($OutFile, [System.IO.Compression.ZipArchiveMode]::Create)
try {
    $allFiles = Get-ChildItem -LiteralPath $src -Recurse -File | Sort-Object { $_.FullName.Substring($src.Length + 1).Replace('\', '/') }
    foreach ($f in $allFiles) {
        $rel = $f.FullName.Substring($src.Length + 1).Replace('\', '/')
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $f.FullName, $rel, [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    }
} finally {
    $zip.Dispose()
}

$pkgHash = (Get-FileHash -LiteralPath $OutFile -Algorithm SHA256).Hash.ToLowerInvariant()
$pkgSize = (Get-Item -LiteralPath $OutFile).Length
Write-Host "PACKAGED=$OutFile"
Write-Host "SIZE=$pkgSize"
Write-Host "SHA256=$pkgHash"
