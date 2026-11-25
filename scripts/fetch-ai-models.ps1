[CmdletBinding()]
param(
    [string]$Destination = (Join-Path (Split-Path -Parent $PSScriptRoot) "models"),
    [switch]$SkipSenseVoice,
    [switch]$SkipMathOcr
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$aiService = Join-Path $repoRoot "ai-service"
$modelDir = [System.IO.Path]::GetFullPath($Destination)
$senseVoiceDir = Join-Path $modelDir "SenseVoiceSmall"
$mathOcrDir = Join-Path $modelDir "math_ocr"
$mfdDir = Join-Path $mathOcrDir "mfd"
$mfrDir = Join-Path $mathOcrDir "mfr"

. (Join-Path $PSScriptRoot "activate-dev-toolchain.ps1")

New-Item -ItemType Directory -Force -Path $senseVoiceDir, $mfdDir, $mfrDir | Out-Null

Push-Location $aiService
try {
    if (-not $SkipSenseVoice) {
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
        Write-Host "SenseVoiceSmall is ready at $senseVoiceDir" -ForegroundColor Green
    }

    if (-not $SkipMathOcr) {
        $hfEndpoint = if ($env:HF_ENDPOINT) { $env:HF_ENDPOINT.TrimEnd('/') } else { "https://huggingface.co" }
        Write-Host "Downloading lightweight Pix2Text MFD + MFR ONNX models from $hfEndpoint to $mathOcrDir ..." -ForegroundColor Cyan

        $downloads = @(
            @{ Url = "$hfEndpoint/breezedeus/pix2text-mfd-1.5/resolve/main/pix2text-mfd-1.5.onnx"; Dest = (Join-Path $mfdDir "pix2text-mfd-1.5.onnx") },
            @{ Url = "$hfEndpoint/breezedeus/pix2text-mfr-1.5/resolve/main/encoder_model.onnx"; Dest = (Join-Path $mfrDir "encoder_model.onnx") },
            @{ Url = "$hfEndpoint/breezedeus/pix2text-mfr-1.5/resolve/main/decoder_model.onnx"; Dest = (Join-Path $mfrDir "decoder_model.onnx") },
            @{ Url = "$hfEndpoint/breezedeus/pix2text-mfr-1.5/resolve/main/tokenizer.json"; Dest = (Join-Path $mfrDir "tokenizer.json") },
            @{ Url = "$hfEndpoint/breezedeus/pix2text-mfr-1.5/resolve/main/config.json"; Dest = (Join-Path $mfrDir "config.json") }
        )

        foreach ($item in $downloads) {
            if ((Test-Path $item.Dest) -and ((Get-Item $item.Dest).Length -gt 0)) {
                Write-Host "  [cached] $($item.Dest)" -ForegroundColor DarkGray
                continue
            }
            $partFile = "$($item.Dest).part"
            Write-Host "  downloading $($item.Url) -> $($item.Dest)"
            $ok = $false
            for ($attempt = 1; $attempt -le 6; $attempt++) {
                curl.exe -fSL --connect-timeout 15 --retry 3 --retry-delay 2 -C - -o $partFile $item.Url
                if ($LASTEXITCODE -eq 0) {
                    $ok = $true
                    break
                }
                Write-Host "  attempt $attempt failed (exit=$LASTEXITCODE), resuming..." -ForegroundColor Yellow
                Start-Sleep -Seconds 2
            }
            if (-not $ok) {
                throw "Failed to download $($item.Url)"
            }
            Move-Item -Force $partFile $item.Dest
        }
        Write-Host "Math OCR ONNX models are ready at $mathOcrDir" -ForegroundColor Green
    }
} finally {
    Pop-Location
}

Write-Host "Local env hints:" -ForegroundColor Yellow
Write-Host "  SENSEVOICE_MODEL_PATH=$senseVoiceDir" -ForegroundColor Yellow
Write-Host "  MATH_OCR_MODEL_DIR=$mathOcrDir" -ForegroundColor Yellow
