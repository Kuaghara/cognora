[CmdletBinding()]
param()

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$toolRoot = "D:\tools\zhijian-dev"
$cacheRoot = Join-Path $toolRoot "cache"
$pythonRoot = "D:\Python312"
$mingwBin = "D:\mingw64\bin"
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

if (Test-Path -LiteralPath $mingwBin -PathType Container) {
    $entries += $mingwBin
}

$env:PATH = ($entries -join ";") + ";" + $env:PATH
$env:GOROOT = Join-Path $toolRoot "go"
$env:GOPATH = Join-Path $toolRoot "gopath"
$env:GOPROXY = "https://goproxy.cn,https://proxy.golang.org,direct"
$env:CGO_LDFLAGS = "-lsynchronization"
$env:UV_PYTHON = Join-Path $pythonRoot "python.exe"
if (Test-Path -LiteralPath "D:\jdk" -PathType Container) {
    $env:JAVA_HOME = "D:\jdk"
    $env:PATH = "D:\jdk\bin;" + $env:PATH
}

# Route all dev/build/lint/ML caches and session temp files to D:\tools\zhijian-dev\cache
$gradleUserHome = $env:GRADLE_USER_HOME
if ([string]::IsNullOrWhiteSpace($gradleUserHome) -or $gradleUserHome.Trim() -match "^[Cc]:") {
    $gradleUserHome = Join-Path $cacheRoot "gradle"
}
else {
    $gradleUserHome = $gradleUserHome.Trim()
}

$cacheEnv = [ordered]@{
    # Go (reuse populated cache\go-build and cache\go\mod to avoid duplicating caches)
    GOCACHE                  = Join-Path $cacheRoot "go-build"
    GOMODCACHE               = Join-Path $cacheRoot "go\mod"
    GOTMPDIR                 = Join-Path $cacheRoot "go-tmp"
    GOLANGCI_LINT_CACHE      = Join-Path $cacheRoot "golangci-lint"
    BUF_CACHE_DIR            = Join-Path $cacheRoot "buf"

    # Python / ML
    UV_CACHE_DIR             = Join-Path $cacheRoot "uv"
    UV_PYTHON_INSTALL_DIR    = Join-Path $cacheRoot "uv-python"
    UV_TOOL_DIR              = Join-Path $cacheRoot "uv-tools"
    PIP_CACHE_DIR            = Join-Path $cacheRoot "pip"
    RUFF_CACHE_DIR           = Join-Path $cacheRoot "ruff"
    HF_HOME                  = Join-Path $cacheRoot "huggingface"
    HUGGINGFACE_HUB_CACHE    = Join-Path $cacheRoot "huggingface\hub"
    MODELSCOPE_CACHE         = Join-Path $cacheRoot "modelscope"
    TORCH_HOME               = Join-Path $cacheRoot "torch"
    XDG_CACHE_HOME           = Join-Path $cacheRoot "xdg"
    NPM_CONFIG_CACHE         = Join-Path $cacheRoot "npm"
    PYRIGHT_PYTHON_CACHE_DIR = Join-Path $cacheRoot "pyright-python"

    # Kotlin / Android (reuse pre-existing non-C: GRADLE_USER_HOME such as D:\GradleCache)
    GRADLE_USER_HOME         = $gradleUserHome
    KONAN_DATA_DIR           = Join-Path $cacheRoot "konan"
    ANDROID_USER_HOME        = Join-Path $cacheRoot "android"

    # Temp/scratch for the activated shell session
    TEMP                     = Join-Path $cacheRoot "tmp"
    TMP                      = Join-Path $cacheRoot "tmp"
}

foreach ($entry in $cacheEnv.GetEnumerator()) {
    if (-not (Test-Path -LiteralPath $entry.Value -PathType Container)) {
        New-Item -ItemType Directory -Path $entry.Value -Force | Out-Null
    }
    Set-Item -Path ("Env:{0}" -f $entry.Key) -Value $entry.Value
}

Write-Host "Cognora development toolchain activated from D:." -ForegroundColor Green
Write-Host "  go      $(& (Join-Path $env:GOROOT 'bin\go.exe') version)"
$golangciLint = Join-Path $env:GOPATH "bin\golangci-lint.exe"
if (Test-Path -LiteralPath $golangciLint -PathType Leaf) {
    Write-Host "  lint    $(& $golangciLint --version)"
}
Write-Host "  uv      $(& (Join-Path $toolRoot 'uv\uv.exe') --version)"
Write-Host "  buf     $(& (Join-Path $env:GOPATH 'bin\buf.exe') --version)"
Write-Host "  protoc  $(& (Join-Path $toolRoot 'protoc\bin\protoc.exe') --version)"
Write-Host "  python  $(& (Join-Path $pythonRoot 'python.exe') --version)"
if (Test-Path -LiteralPath "D:\jdk" -PathType Container) {
    Write-Host "  java    $env:JAVA_HOME"
}
$docker = Join-Path "D:\Docker\DockerDesktop\resources\bin" "docker.exe"
if (Test-Path -LiteralPath $docker -PathType Leaf) {
    Write-Host "  docker  $(& $docker --version)"
    Write-Host "  compose $(& $docker compose version)"
}
Write-Host "  cache   $cacheRoot"
