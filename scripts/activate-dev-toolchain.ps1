[CmdletBinding()]
param()

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$toolRoot = "D:\tools\zhijian-dev"
$pythonRoot = "D:\Python312"
$entries = @(
    (Join-Path $toolRoot "go\bin"),
    (Join-Path $toolRoot "gopath\bin"),
    (Join-Path $toolRoot "uv"),
    (Join-Path $toolRoot "protoc\bin"),
    "D:\Docker\DockerDesktop\resources\bin",
    $pythonRoot
)

$missing = @($entries | Where-Object { -not (Test-Path -LiteralPath $_ -PathType Container) })
if ($missing.Count -gt 0) {
    $missing | ForEach-Object { Write-Host "Missing tool directory: $_" -ForegroundColor Red }
    exit 1
}

$env:PATH = ($entries -join ";") + ";" + $env:PATH
$env:GOROOT = Join-Path $toolRoot "go"
$env:GOPATH = Join-Path $toolRoot "gopath"
$env:GOCACHE = Join-Path $toolRoot "cache\go-build"
$env:GOMODCACHE = Join-Path $toolRoot "cache\go\mod"
$env:GOPROXY = "https://goproxy.cn,https://proxy.golang.org,direct"
$env:UV_CACHE_DIR = Join-Path $toolRoot "cache\uv"
$env:UV_PYTHON = Join-Path $pythonRoot "python.exe"

Write-Host "Zhijian development toolchain activated from D:." -ForegroundColor Green
Write-Host "  go      $(& (Join-Path $env:GOROOT 'bin\go.exe') version)"
Write-Host "  uv      $(& (Join-Path $toolRoot 'uv\uv.exe') --version)"
Write-Host "  buf     $(& (Join-Path $env:GOPATH 'bin\buf.exe') --version)"
Write-Host "  protoc  $(& (Join-Path $toolRoot 'protoc\bin\protoc.exe') --version)"
Write-Host "  python  $(& (Join-Path $pythonRoot 'python.exe') --version)"
$docker = Join-Path "D:\Docker\DockerDesktop\resources\bin" "docker.exe"
if (Test-Path -LiteralPath $docker -PathType Leaf) {
    Write-Host "  docker  $(& $docker --version)"
    Write-Host "  compose $(& $docker compose version)"
}
