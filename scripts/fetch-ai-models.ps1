[CmdletBinding()]
param(
    [string]$Destination = (Join-Path (Split-Path -Parent $PSScriptRoot) "models")
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$aiService = Join-Path $repoRoot "ai-service"
$modelDir = [System.IO.Path]::GetFullPath($Destination)
$senseVoiceDir = Join-Path $modelDir "SenseVoiceSmall"

. (Join-Path $PSScriptRoot "activate-dev-toolchain.ps1")

New-Item -ItemType Directory -Force -Path $senseVoiceDir | Out-Null

Push-Location $aiService
try {
    uv sync --extra inference --no-dev
    if ($LASTEXITCODE -ne 0) {
        throw "Unable to install the inference dependency set."
    }

    $env:MODELSCOPE_CACHE = Join-Path $modelDir ".modelscope-cache"
    uv run --extra inference python -c @"
from modelscope import snapshot_download

snapshot_download(
    'iic/SenseVoiceSmall',
    local_dir=r'$senseVoiceDir',
)
"@
    if ($LASTEXITCODE -ne 0) {
        throw "Unable to download SenseVoiceSmall."
    }
} finally {
    Pop-Location
}

Write-Host "SenseVoiceSmall is ready at $senseVoiceDir" -ForegroundColor Green
Write-Host "Set SENSEVOICE_MODEL_PATH=$senseVoiceDir for the local profile." -ForegroundColor Yellow
