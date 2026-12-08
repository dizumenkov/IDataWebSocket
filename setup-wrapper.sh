#!/bin/sh
# Fetch the official Gradle 8.11.1 Wrapper JAR; verify before using it.
# Checksums: https://gradle.org/release-checksums/#v8.11.1
set -eu
project_root=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
wrapper_dir="$project_root/gradle/wrapper"
target="$wrapper_dir/gradle-wrapper.jar"
expected="2db75c40782f5e8ba1fc278a5574bab070adccb2d21ca5a6e5ed840888448046"
url="https://raw.githubusercontent.com/gradle/gradle/v8.11.1/gradle/wrapper/gradle-wrapper.jar"

checksum() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$1" | awk '{print $1}'
    else
        printf '%s\n' "Install sha256sum or shasum first." >&2
        exit 1
    fi
}

mkdir -p "$wrapper_dir"
if [ -f "$target" ]; then
    if [ "$(checksum "$target")" = "$expected" ]; then
        printf '%s\n' "Gradle Wrapper JAR already verified."
        exit 0
    fi
    printf '%s\n' "Existing JAR checksum differs. Inspect/remove it before retrying." >&2
    exit 1
fi
temporary=$(mktemp "$wrapper_dir/.wrapper-download.XXXXXX")
trap 'rm -f "$temporary"' EXIT HUP INT TERM
curl --fail --location --retry 2 --proto '=https' --tlsv1.2 "$url" --output "$temporary"
if [ "$(checksum "$temporary")" != "$expected" ]; then
    printf '%s\n' "Gradle Wrapper JAR checksum mismatch; file was not installed." >&2
    exit 1
fi
mv "$temporary" "$target"
printf '%s\n' "Gradle Wrapper JAR verified and installed. Run ./gradlew :app:assembleDebug"
