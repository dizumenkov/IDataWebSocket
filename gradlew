#!/bin/sh
# Minimal project launcher for the official Wrapper JAR, not an upstream-generated script.
set -eu
project_root=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
jar="$project_root/gradle/wrapper/gradle-wrapper.jar"
if [ ! -f "$jar" ]; then
    printf '%s\n' "First run: sh setup-wrapper.sh" >&2
    exit 1
fi
if [ -n "${JAVA_HOME:-}" ]; then
    java_command="$JAVA_HOME/bin/java"
else
    java_command="java"
fi
exec "$java_command" -Xmx64m -Xms64m -classpath "$jar" org.gradle.wrapper.GradleWrapperMain "$@"
