[CmdletBinding()]
param(
    [string]$OutputDirectory = (Join-Path (Split-Path -Parent $PSScriptRoot) "config/certs"),
    [switch]$Force
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$openssl = Get-Command openssl -CommandType Application -ErrorAction SilentlyContinue |
    Select-Object -First 1
if ($openssl) {
    $opensslPath = $openssl.Source
}
else {
    $opensslCandidates = @(
        (Join-Path $env:ProgramFiles "Git/usr/bin/openssl.exe"),
        (Join-Path ${env:ProgramFiles(x86)} "Git/usr/bin/openssl.exe"),
        (Join-Path $env:LOCALAPPDATA "Programs/Git/usr/bin/openssl.exe")
    )
    $opensslPath = $opensslCandidates |
        Where-Object { $_ -and (Test-Path -LiteralPath $_ -PathType Leaf) } |
        Select-Object -First 1
}

if (-not $opensslPath) {
    Write-Host "OpenSSL was not found on PATH or in the standard Git for Windows installation directory. This script never installs software." -ForegroundColor Red
    Write-Host "Install OpenSSL, reopen the terminal, and run this script again." -ForegroundColor Red
    exit 2
}

$resolvedOutputDirectory = [System.IO.Path]::GetFullPath($OutputDirectory)
$generatedFiles = @(
    "dev-ca.crt",
    "dev-ca.key",
    "dev-ca.srl",
    "business-api.crt",
    "business-api.key",
    "ai-service.crt",
    "ai-service.key"
)

$existingFiles = @(
    $generatedFiles |
        ForEach-Object { Join-Path $resolvedOutputDirectory $_ } |
        Where-Object { Test-Path -LiteralPath $_ }
)
if ($existingFiles.Count -gt 0 -and -not $Force) {
    Write-Host "Development certificate files already exist. Re-run with -Force to replace them:" -ForegroundColor Red
    $existingFiles | ForEach-Object { Write-Host "  $_" -ForegroundColor Red }
    exit 2
}

if (-not (Test-Path -LiteralPath $resolvedOutputDirectory -PathType Container)) {
    New-Item -ItemType Directory -Path $resolvedOutputDirectory | Out-Null
}

foreach ($file in $existingFiles) {
    Remove-Item -LiteralPath $file -Force
}

$tempRoot = [System.IO.Path]::GetFullPath([System.IO.Path]::GetTempPath())
$tempDirectory = Join-Path $tempRoot ("zhijian-mtls-" + [Guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $tempDirectory | Out-Null

function Invoke-OpenSsl {
    param([string[]]$Arguments)

    $previousErrorActionPreference = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $output = & $opensslPath @Arguments 2>&1
        $exitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previousErrorActionPreference
    }

    if ($exitCode -ne 0) {
        throw "openssl $($Arguments -join ' ') failed with exit code $exitCode`n$((($output | Out-String).Trim()))"
    }
}

function Write-CertificateConfig {
    param(
        [string]$Path,
        [string]$CommonName,
        [string[]]$DnsNames,
        [string[]]$IpAddresses
    )

    $altNames = [System.Collections.Generic.List[string]]::new()
    for ($index = 0; $index -lt $DnsNames.Count; $index++) {
        $altNames.Add("DNS.$($index + 1) = $($DnsNames[$index])")
    }
    for ($index = 0; $index -lt $IpAddresses.Count; $index++) {
        $altNames.Add("IP.$($index + 1) = $($IpAddresses[$index])")
    }

    $content = @"
[req]
distinguished_name = dn
prompt = no

[dn]
CN = $CommonName

[v3_req]
basicConstraints = critical, CA:FALSE
keyUsage = critical, digitalSignature, keyEncipherment
extendedKeyUsage = serverAuth, clientAuth
subjectAltName = @alt_names

[alt_names]
$($altNames -join "`n")
"@

    [System.IO.File]::WriteAllText($Path, $content, (New-Object System.Text.UTF8Encoding($false)))
}

try {
    $caKey = Join-Path $resolvedOutputDirectory "dev-ca.key"
    $caCert = Join-Path $resolvedOutputDirectory "dev-ca.crt"

    Invoke-OpenSsl @("genrsa", "-out", $caKey, "4096")
    Invoke-OpenSsl @(
        "req", "-x509", "-new", "-sha256", "-days", "3650", "-nodes",
        "-key", $caKey,
        "-subj", "/CN=Zhijian Development Internal CA",
        "-out", $caCert
    )

    $services = @(
        @{
            Name = "business-api"
            DnsNames = @("business-api", "localhost")
            IpAddresses = @("127.0.0.1")
        },
        @{
            Name = "ai-service"
            DnsNames = @("ai-service", "localhost")
            IpAddresses = @("127.0.0.1")
        }
    )

    foreach ($service in $services) {
        $name = $service.Name
        $configPath = Join-Path $tempDirectory "$name-openssl.cnf"
        $csrPath = Join-Path $tempDirectory "$name.csr"
        $certPath = Join-Path $resolvedOutputDirectory "$name.crt"
        $keyPath = Join-Path $resolvedOutputDirectory "$name.key"

        Write-CertificateConfig -Path $configPath -CommonName $name -DnsNames $service.DnsNames -IpAddresses $service.IpAddresses

        Invoke-OpenSsl @(
            "req", "-new", "-newkey", "rsa:2048", "-nodes", "-sha256",
            "-keyout", $keyPath,
            "-out", $csrPath,
            "-config", $configPath,
            "-subj", "/CN=$name"
        )
        Invoke-OpenSsl @(
            "x509", "-req", "-sha256", "-days", "825",
            "-in", $csrPath,
            "-CA", $caCert,
            "-CAkey", $caKey,
            "-CAcreateserial",
            "-out", $certPath,
            "-extfile", $configPath,
            "-extensions", "v3_req"
        )
        Invoke-OpenSsl @("verify", "-CAfile", $caCert, $certPath)
    }

    Write-Host "Development mTLS certificates generated in:" -ForegroundColor Green
    Write-Host "  $resolvedOutputDirectory"
    Write-Host "Generated files:"
    $generatedFiles | ForEach-Object { Write-Host "  $_" }
    Write-Host "`nCompose expects these file names and maps them to the service-specific MTLS_* environment variables." -ForegroundColor Cyan
    Write-Host "These files are for local development only. Do not commit the private keys or reuse them outside development." -ForegroundColor Yellow
}
catch {
    Write-Host "Certificate generation failed:" -ForegroundColor Red
    Write-Host $_.Exception.Message -ForegroundColor Red
    exit 1
}
finally {
    $resolvedTempDirectory = [System.IO.Path]::GetFullPath($tempDirectory)
    if ($resolvedTempDirectory.StartsWith($tempRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
        Remove-Item -LiteralPath $resolvedTempDirectory -Recurse -Force -ErrorAction SilentlyContinue
    }
}
