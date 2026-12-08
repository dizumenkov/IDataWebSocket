# Fetch the official Gradle 8.11.1 Wrapper JAR; verify before using it.
# Checksums: https://gradle.org/release-checksums/#v8.11.1
$ErrorActionPreference = "Stop"
$wrapperDir = Join-Path $PSScriptRoot "gradle/wrapper"
$target = Join-Path $wrapperDir "gradle-wrapper.jar"
$expected = "2db75c40782f5e8ba1fc278a5574bab070adccb2d21ca5a6e5ed840888448046"
$url = "https://raw.githubusercontent.com/gradle/gradle/v8.11.1/gradle/wrapper/gradle-wrapper.jar"
New-Item -ItemType Directory -Path $wrapperDir -Force | Out-Null

if (Test-Path -LiteralPath $target) {
    if ((Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant() -eq $expected) {
        Write-Host "Gradle Wrapper JAR already verified."
        exit 0
    }
    throw "Existing JAR checksum differs. Inspect/remove it before retrying."
}

$temporary = $target + ".download-" + [Guid]::NewGuid().ToString("N")
try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
    Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $temporary -TimeoutSec 60
    $actual = (Get-FileHash -LiteralPath $temporary -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -ne $expected) {
        throw "Gradle Wrapper JAR checksum mismatch; file was not installed."
    }
    Move-Item -LiteralPath $temporary -Destination $target
    Write-Host "Gradle Wrapper JAR verified and installed. Run .\gradlew.bat :app:assembleDebug"
}
finally {
    if (Test-Path -LiteralPath $temporary) {
        Remove-Item -LiteralPath $temporary
    }
}
