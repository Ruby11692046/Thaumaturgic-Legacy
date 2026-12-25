#!/bin/sh
# Compile Thaumaturgic Legacy with javac directly (no Gradle project yet).
# CLASSPATH must contain NeoForge/Minecraft/Thaumaturge/Legacy Connector/
# JEI/element-suppressor and their libraries, colon-separated.
set -eu
: "${CLASSPATH:?set CLASSPATH to the dependency jars (colon-separated)}"
JAVAC="${JAVAC:-javac}"
JAR="${JAR:-jar}"
rm -rf build/classes
mkdir -p build/classes
find src/main/java -name '*.java' > build/sources.txt
"$JAVAC" -proc:none -cp "$CLASSPATH" -d build/classes @build/sources.txt
cp -r src/main/resources/. build/classes/
"$JAR" --create --file build/thaumaturgic-legacy.jar -C build/classes .
echo "built build/thaumaturgic-legacy.jar"
