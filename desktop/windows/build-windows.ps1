#Requires -Version 5.1
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$CoreBat = Join-Path $ScriptDir 'build-windows-core.bat'
$ProjectFile = Join-Path $ScriptDir 'BrowserOS.Windows.csproj'
$OutputDir = Join-Path $ScriptDir '..\build\windows-win-x64'
$CoreJar = Join-Path $ScriptDir '..\build\browseros-core.jar'
$FilterAsset = Join-Path $ScriptDir '..\..\common\assets\light.txt'
$ExtensionsSrc = Join-Path $ScriptDir '..\..\extensions\built-in'

Write-Host '== 1/3 Building shared Java core (browseros-core.jar) ==' -ForegroundColor Cyan
if (-not (Test-Path $CoreBat)) {
    throw "Missing core build script: $CoreBat"
}
& cmd.exe /c "`"$CoreBat`""
if ($LASTEXITCODE -ne 0) {
    throw "build-windows-core.bat failed with exit code $LASTEXITCODE"
}
if (-not (Test-Path $CoreJar)) {
    throw "Expected core JAR was not produced at: $CoreJar"
}

Write-Host '== 2/3 Checking .NET 8 SDK & Java runtime ==' -ForegroundColor Cyan
$dotnet = Get-Command dotnet -ErrorAction SilentlyContinue
if (-not $dotnet) {
    throw '.NET 8 SDK not found on PATH. Install it from https://dotnet.microsoft.com/download/dotnet/8.0'
}
$dotnetVersion = (& $dotnet.Source --version).Trim()
Write-Host "dotnet SDK: $dotnetVersion"
if ($dotnetVersion -match '^(\d+)\.' -and [int]$Matches[1] -lt 8) {
    throw ".NET 8 SDK or newer is required (found $dotnetVersion)."
}

$java = Get-Command java -ErrorAction SilentlyContinue
if (-not $java) {
    Write-Warning 'java.exe was not found on PATH. At runtime, set JAVA_HOME or install JDK 17+ so browseros-core.jar can launch.'
}
if (-not (Test-Path $FilterAsset)) {
    Write-Warning "Filter list asset not found at $FilterAsset; built-in domain rules will still be active."
}
if (-not (Test-Path $ExtensionsSrc)) {
    Write-Warning "Built-in extensions directory not found at $ExtensionsSrc."
}

Write-Host '== 3/3 Publishing Rachana (BrowserOS.Windows, Release, win-x64) ==' -ForegroundColor Cyan
& $dotnet.Source publish $ProjectFile `
    -c Release `
    -r win-x64 `
    --self-contained false `
    -o $OutputDir
if ($LASTEXITCODE -ne 0) {
    throw "dotnet publish failed with exit code $LASTEXITCODE"
}

$PublishedExtDir = Join-Path $OutputDir 'extensions\built-in'
if ((Test-Path $ExtensionsSrc) -and -not (Test-Path $PublishedExtDir)) {
    New-Item -ItemType Directory -Path $PublishedExtDir -Force | Out-Null
    Copy-Item -Path (Join-Path $ExtensionsSrc '*') -Destination $PublishedExtDir -Recurse -Force
}

Write-Host ''
Write-Host "Built Windows shell output: $OutputDir" -ForegroundColor Green
Write-Host "Run: Join-Path '$OutputDir' 'Rachana.exe'"
