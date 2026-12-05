[CmdletBinding()]
param()

Set-StrictMode -Version Latest
$ErrorActionPreference = "Continue"

$repoRoot = Split-Path -Parent $PSScriptRoot
$results = [System.Collections.Generic.List[object]]::new()

function Add-Result {
    param(
        [ValidateSet("OK", "MISSING", "WARN")]
        [string]$Status,
        [string]$Name,
        [string]$Detail
    )

    $results.Add([pscustomobject]@{
        Status = $Status
        Name   = $Name
        Detail = $Detail
    })

    $color = switch ($Status) {
        "OK" { "Green" }
        "MISSING" { "Red" }
        "WARN" { "Yellow" }
    }

    Write-Host ("[{0,-7}] {1,-22} {2}" -f $Status, $Name, $Detail) -ForegroundColor $color
}

function Invoke-VersionCommand {
    param(
        [string]$CommandPath,
        [string[]]$Arguments
    )

    $raw = & $CommandPath @Arguments 2>&1
    $exitCode = $LASTEXITCODE
    $cleanLines = foreach ($item in $raw) {
        if ($item -is [System.Management.Automation.ErrorRecord]) {
            $item.Exception.Message
        }
        else {
            [string]$item
        }
    }
    $text = (($cleanLines | Out-String).Trim() -replace "\s+", " ")
    if ($text.Length -gt 180) {
        $text = $text.Substring(0, 177) + "..."
    }

    return [pscustomobject]@{
        ExitCode = $exitCode
        Text     = $text
    }
}

function Test-RequiredTool {
    param(
        [string]$Name,
        [string]$CommandName,
        [string[]]$VersionArguments
    )

    $command = Get-Command $CommandName -CommandType Application -ErrorAction SilentlyContinue |
        Select-Object -First 1

    if (-not $command) {
        Add-Result "MISSING" $Name "Command '$CommandName' is not available on PATH."
        return
    }

    try {
        $version = Invoke-VersionCommand -CommandPath $command.Source -Arguments $VersionArguments
        if ($version.ExitCode -ne 0 -or [string]::IsNullOrWhiteSpace($version.Text)) {
            Add-Result "MISSING" $Name "Found '$($command.Source)' but version check failed: $($version.Text)"
            return
        }

        Add-Result "OK" $Name "$($command.Source) | $($version.Text)"
    }
    catch {
        Add-Result "MISSING" $Name "Found '$($command.Source)' but execution failed: $($_.Exception.Message)"
    }
}

function Test-OptionalTool {
    param(
        [string]$Name,
        [string]$CommandName,
        [string[]]$VersionArguments,
        [string]$Remediation
    )

    $command = Get-Command $CommandName -CommandType Application -ErrorAction SilentlyContinue |
        Select-Object -First 1

    if (-not $command) {
        Add-Result "WARN" $Name $Remediation
        return
    }

    try {
        $version = Invoke-VersionCommand -CommandPath $command.Source -Arguments $VersionArguments
        if ($version.ExitCode -ne 0 -or [string]::IsNullOrWhiteSpace($version.Text)) {
            Add-Result "WARN" $Name "Found '$($command.Source)' but version check failed: $($version.Text)"
            return
        }

        Add-Result "OK" $Name "$($command.Source) | $($version.Text)"
    }
    catch {
        Add-Result "WARN" $Name "Found '$($command.Source)' but execution failed: $($_.Exception.Message)"
    }
}

Write-Host "Cognora environment check" -ForegroundColor Cyan
Write-Host "Repository: $repoRoot"
Write-Host "No software will be installed by this script.`n"

Test-RequiredTool -Name "go" -CommandName "go" -VersionArguments @("version")
Test-RequiredTool -Name "golangci-lint" -CommandName "golangci-lint" -VersionArguments @("--version")
Test-RequiredTool -Name "uv" -CommandName "uv" -VersionArguments @("--version")
Test-RequiredTool -Name "buf" -CommandName "buf" -VersionArguments @("--version")
Test-RequiredTool -Name "protoc" -CommandName "protoc" -VersionArguments @("--version")
Test-RequiredTool -Name "docker" -CommandName "docker" -VersionArguments @("--version")
Test-RequiredTool -Name "python" -CommandName "python" -VersionArguments @("--version")
Test-RequiredTool -Name "adb" -CommandName "adb" -VersionArguments @("version")
Test-RequiredTool -Name "java" -CommandName "java" -VersionArguments @("-version")
Test-RequiredTool -Name "git" -CommandName "git" -VersionArguments @("--version")

$docker = Get-Command docker -CommandType Application -ErrorAction SilentlyContinue |
    Select-Object -First 1
if ($docker) {
    try {
        $dockerInfo = & $docker.Source info --format "{{.ServerVersion}}" 2>&1
        if ($LASTEXITCODE -ne 0) {
            Add-Result "WARN" "docker daemon" "Docker CLI exists, but the engine is unavailable: $(($dockerInfo | Out-String).Trim())"
        }
        else {
            Add-Result "OK" "docker daemon" "Server $((($dockerInfo | Out-String).Trim()))"
        }

        $composeVersion = & $docker.Source compose version 2>&1
        if ($LASTEXITCODE -ne 0) {
            Add-Result "WARN" "docker compose" "Docker Compose v2 plugin is unavailable: $(($composeVersion | Out-String).Trim())"
        }
        else {
            Add-Result "OK" "docker compose" "$(($composeVersion | Out-String).Trim())"
        }
    }
    catch {
        Add-Result "WARN" "docker daemon" "Could not query Docker: $($_.Exception.Message)"
    }
}

$configPath = Join-Path $repoRoot "config/app.yaml"
if (-not (Test-Path -LiteralPath $configPath -PathType Leaf)) {
    Add-Result "MISSING" "config/app.yaml" "Required configuration file is missing."
}
else {
    $configText = Get-Content -Raw -LiteralPath $configPath
    $requiredFragments = @(
        "app_profile:",
        "profiles:",
        "business_api:",
        "ai_service:",
        "database_dsn_env:",
        "redis_url:",
        "cognora:",
        "deepseek-flash",
        "reasoning_effort:",
        "mtls_enabled:"
    )
    $legacyFragments = @(
        "AI_DB_DSN",
        "zhijian:",
        "run_lease_ttl:",
        "deepseek-v4-pro"
    )
    $missingFragments = @(
        $requiredFragments | Where-Object { -not $configText.Contains($_) }
    )
    $foundLegacy = @(
        $legacyFragments | Where-Object { $configText.Contains($_) }
    )

    if ($missingFragments.Count -gt 0) {
        Add-Result "MISSING" "config/app.yaml" "File exists but required keys are missing: $($missingFragments -join ', ')"
    }
    elseif ($foundLegacy.Count -gt 0) {
        Add-Result "MISSING" "config/app.yaml" "File still contains retired legacy keys: $($foundLegacy -join ', ')"
    }
    else {
        Add-Result "OK" "config/app.yaml" "$configPath"
    }
}

$envPath = Join-Path $repoRoot ".env"
if (-not (Test-Path -LiteralPath $envPath -PathType Leaf)) {
    Add-Result "WARN" ".env" "Missing. Copy .env.example to .env before docker compose up."
}
else {
    $envLines = Get-Content -LiteralPath $envPath
    $envEntries = @{}
    foreach ($line in $envLines) {
        if ($line -match "^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$") {
            $envEntries[$matches[1]] = $matches[2]
        }
    }

    $requiredEnvKeys = @(
        "COMPOSE_PROJECT_NAME",
        "JWT_SIGNING_KEY",
        "INTERNAL_AUTH_SIGNING_KEY"
    )
    $mysqlKeyPairs = @(
        @{ Primary = "MYSQL_DATABASE"; Legacy = "BUSINESS_DB_NAME" },
        @{ Primary = "MYSQL_USER"; Legacy = "BUSINESS_DB_USER" },
        @{ Primary = "MYSQL_PASSWORD"; Legacy = "BUSINESS_DB_PASSWORD" },
        @{ Primary = "MYSQL_ROOT_PASSWORD"; Legacy = "BUSINESS_DB_ROOT_PASSWORD" }
    )
    $missingEnvKeys = [System.Collections.Generic.List[string]]::new()
    $placeholderKeys = [System.Collections.Generic.List[string]]::new()
    $legacyDbFallbackKeys = [System.Collections.Generic.List[string]]::new()

    foreach ($key in $requiredEnvKeys) {
        if (-not $envEntries.ContainsKey($key) -or [string]::IsNullOrWhiteSpace($envEntries[$key])) {
            $missingEnvKeys.Add($key)
        }
        elseif ($envEntries[$key] -match "replace_with") {
            $placeholderKeys.Add($key)
        }
    }

    foreach ($pair in $mysqlKeyPairs) {
        $primary = $pair.Primary
        $legacy = $pair.Legacy
        if ($envEntries.ContainsKey($primary) -and -not [string]::IsNullOrWhiteSpace($envEntries[$primary])) {
            if ($envEntries[$primary] -match "replace_with") {
                $placeholderKeys.Add($primary)
            }
        }
        elseif ($envEntries.ContainsKey($legacy) -and -not [string]::IsNullOrWhiteSpace($envEntries[$legacy])) {
            $legacyDbFallbackKeys.Add("$legacy->$primary")
            if ($envEntries[$legacy] -match "replace_with") {
                $placeholderKeys.Add($legacy)
            }
        }
        else {
            $missingEnvKeys.Add($primary)
        }
    }

    if ($missingEnvKeys.Count -gt 0) {
        Add-Result "MISSING" ".env" "Required keys are missing or empty: $($missingEnvKeys -join ', ')"
    }
    elseif ($placeholderKeys.Count -gt 0) {
        Add-Result "WARN" ".env" "Development placeholders still need replacement: $($placeholderKeys -join ', ')"
    }
    elseif ($legacyDbFallbackKeys.Count -gt 0) {
        Add-Result "WARN" ".env" "Using legacy BUSINESS_DB_* fallback ($($legacyDbFallbackKeys -join ', ')); migrate to MYSQL_* per .env.example."
    }
    else {
        Add-Result "OK" ".env" "Local environment file exists and required keys are populated."
    }

    $retiredAiDbKeys = @(
        "AI_DB_NAME",
        "AI_DB_USER",
        "AI_DB_PASSWORD",
        "AI_DB_ROOT_PASSWORD"
    ) | Where-Object { $envEntries.ContainsKey($_) -and -not [string]::IsNullOrWhiteSpace($envEntries[$_]) }
    if ($retiredAiDbKeys.Count -gt 0) {
        Add-Result "WARN" ".env legacy AI_DB_*" "Retired keys still present (single cognora DB only): $($retiredAiDbKeys -join ', ')"
    }

    if (-not $envEntries.ContainsKey("DEEPSEEK_API_KEY") -or [string]::IsNullOrWhiteSpace($envEntries["DEEPSEEK_API_KEY"])) {
        Add-Result "WARN" "LLM provider key" "DEEPSEEK_API_KEY is empty; AI features must use configured degradation paths."
    }
}

$openssl = Get-Command openssl -CommandType Application -ErrorAction SilentlyContinue |
    Select-Object -First 1
if (-not $openssl) {
    $opensslCandidates = @(
        (Join-Path $env:ProgramFiles "Git/usr/bin/openssl.exe"),
        (Join-Path ${env:ProgramFiles(x86)} "Git/usr/bin/openssl.exe"),
        (Join-Path $env:LOCALAPPDATA "Programs/Git/usr/bin/openssl.exe")
    )
    $opensslPath = $opensslCandidates |
        Where-Object { $_ -and (Test-Path -LiteralPath $_ -PathType Leaf) } |
        Select-Object -First 1
}
else {
    $opensslPath = $openssl.Source
}

if ($opensslPath) {
    $opensslVersion = Invoke-VersionCommand -CommandPath $opensslPath -Arguments @("version")
    if ($opensslVersion.ExitCode -eq 0 -and -not [string]::IsNullOrWhiteSpace($opensslVersion.Text)) {
        Add-Result "OK" "openssl" "$opensslPath | $($opensslVersion.Text)"
    }
    else {
        Add-Result "WARN" "openssl" "Found '$opensslPath' but version check failed: $($opensslVersion.Text)"
    }
}
else {
    Add-Result "WARN" "openssl" "Not installed; scripts/generate-dev-certs.ps1 cannot generate development mTLS certificates."
}

$gradleWrapper = Join-Path $repoRoot "front/gradlew.bat"
if (Test-Path -LiteralPath $gradleWrapper -PathType Leaf) {
    Add-Result "OK" "gradle wrapper" $gradleWrapper
}
else {
    Add-Result "WARN" "gradle wrapper" "front/gradlew.bat is missing."
}

$androidSdk = $env:ANDROID_HOME
if ([string]::IsNullOrWhiteSpace($androidSdk)) {
    $androidSdk = $env:ANDROID_SDK_ROOT
}
if ([string]::IsNullOrWhiteSpace($androidSdk)) {
    $localProperties = Join-Path $repoRoot "front/local.properties"
    if (Test-Path -LiteralPath $localProperties -PathType Leaf) {
        $sdkLine = Get-Content -LiteralPath $localProperties |
            Where-Object { $_ -match "^\s*sdk\.dir\s*=" } |
            Select-Object -First 1
        if ($sdkLine) {
            $androidSdk = ($sdkLine -split "=", 2)[1].Trim() -replace "\\:", ":" -replace "\\\\", "\"
        }
    }
}

if ([string]::IsNullOrWhiteSpace($androidSdk)) {
    Add-Result "WARN" "Android SDK" "ANDROID_HOME/ANDROID_SDK_ROOT is unset and front/local.properties has no sdk.dir."
}
elseif (-not (Test-Path -LiteralPath $androidSdk -PathType Container)) {
    Add-Result "WARN" "Android SDK" "Configured SDK path does not exist: $androidSdk"
}
else {
    Add-Result "OK" "Android SDK" $androidSdk
}

foreach ($dockerfile in @("business-api/Dockerfile", "ai-service/Dockerfile")) {
    $path = Join-Path $repoRoot $dockerfile
    if (Test-Path -LiteralPath $path -PathType Leaf) {
        Add-Result "OK" $dockerfile $path
    }
    else {
        Add-Result "WARN" $dockerfile "Expected by docker-compose.yml but the Dockerfile has not been created yet."
    }
}

$okCount = @($results | Where-Object Status -eq "OK").Count
$warnCount = @($results | Where-Object Status -eq "WARN").Count
$missingCount = @($results | Where-Object Status -eq "MISSING").Count

Write-Host "`nSummary: OK=$okCount WARN=$warnCount MISSING=$missingCount" -ForegroundColor Cyan
if ($missingCount -gt 0) {
    Write-Host "Environment is not ready. Install or repair the MISSING required tools; this script does not install them." -ForegroundColor Red
    exit 1
}

Write-Host "Required environment checks passed. Review WARN items before starting the full stack." -ForegroundColor Green
exit 0
