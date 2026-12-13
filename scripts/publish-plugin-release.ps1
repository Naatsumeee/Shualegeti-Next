param(
    [string]$Owner = "Naatsumeee",
    [string]$Repo = "Shualegeti-Next-Release",
    [Parameter(Mandatory = $true)][string]$Tag,
    [Parameter(Mandatory = $true)][string]$PackagePath,
    [Parameter(Mandatory = $true)][string]$Title,
    [string]$Notes = "Official plugin/asset pack release for Shualegeti-Next."
)

$ErrorActionPreference = "Stop"
$pkg = (Resolve-Path -LiteralPath $PackagePath).Path
$pkgName = [System.IO.Path]::GetFileName($pkg)

# 1. GitHub Release via gh CLI
$ghAuth = & gh auth status 2>&1
if ($LASTEXITCODE -ne 0) {
    throw "gh CLI is not authenticated: $ghAuth"
}
& gh release create $Tag $pkg --repo "$Owner/$Repo" --title $Title --notes $Notes
if ($LASTEXITCODE -ne 0) {
    throw "GitHub release failed for $Tag"
}
$ghUrl = "https://github.com/$Owner/$Repo/releases/download/$Tag/$pkgName"

# 2. Gitee Release via REST + curl.exe
$giteeToken = $env:GITEE_TOKEN
if ([string]::IsNullOrWhiteSpace($giteeToken)) {
    $giteeToken = [Environment]::GetEnvironmentVariable("GITEE_TOKEN", "User")
}
if ([string]::IsNullOrWhiteSpace($giteeToken)) {
    throw "GITEE_TOKEN not found in env or User environment variables"
}

$release = Invoke-RestMethod `
    -Method Post `
    -Uri "https://gitee.com/api/v5/repos/$Owner/$Repo/releases" `
    -Body @{
        access_token     = $giteeToken
        tag_name         = $Tag
        name             = $Title
        body             = $Notes
        target_commitish = "master"
    }

$resp = & curl.exe --silent --show-error --fail-with-body `
    -X POST `
    -F "access_token=$giteeToken" `
    -F "file=@$pkg" `
    "https://gitee.com/api/v5/repos/$Owner/$Repo/releases/$($release.id)/attach_files"
if ($LASTEXITCODE -ne 0) {
    throw "Gitee attachment upload failed with exit code $LASTEXITCODE"
}
$asset = $resp | ConvertFrom-Json
$giteeUrl = $asset.browser_download_url

Write-Host "GITHUB_URL=$ghUrl"
Write-Host "GITEE_URL=$giteeUrl"
