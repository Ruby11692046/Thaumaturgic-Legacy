#!/bin/bash
# Direct javac build (Gradle daemon cannot run in this environment).
# Compile classpath: Mojang-mapped merged Minecraft jar from the NeoForm
# runtime cache + NeoForge universal + FML loader + bus + slf4j + gson +
# fastutil, all from ~/workspace/modding (see ENVIRONMENT.md there).
# JEI and Dist are compile-only stubs under stubs/ (signatures from Legacy
# 0.5.7 bytecode); they are provided at runtime and must NOT enter the jar.
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/modding/tools/jdk-21.0.13.1+2}"
export PATH="$JAVA_HOME/bin:$PATH"
MODDING="$HOME/workspace/modding"
MC_JAR="${MC_JAR:-$(ls "$MODDING"/gradle-home/caches/neoformruntime/intermediate_results/rename_*_output.jar | head -n1)}"
NF_JAR="$MODDING/local-maven/net/neoforged/neoforge/21.1.268/neoforge-21.1.268-universal.jar"
FML_JAR="$MODDING/local-maven/net/neoforged/fancymodloader/loader/4.0.45/loader-4.0.45.jar"
BUS_JAR="$MODDING/local-maven/net/neoforged/bus/8.0.5/bus-8.0.5.jar"
SLF4J_JAR="$MODDING/local-maven/org/slf4j/slf4j-api/2.0.9/slf4j-api-2.0.9.jar"
GSON_JAR="$MODDING/local-maven/com/google/code/gson/gson/2.10.1/gson-2.10.1.jar"
FASTUTIL_JAR="$MODDING/local-maven/it/unimi/dsi/fastutil/8.5.12/fastutil-8.5.12.jar"
DFU_JAR="$MODDING/local-maven/com/mojang/datafixerupper/8.0.16/datafixerupper-8.0.16.jar"
BRIGADIER_JAR="$MODDING/local-maven/com/mojang/brigadier/1.3.10/brigadier-1.3.10.jar"
CP="$MC_JAR:$NF_JAR:$FML_JAR:$BUS_JAR:$SLF4J_JAR:$GSON_JAR:$FASTUTIL_JAR:$DFU_JAR:$BRIGADIER_JAR"

rm -rf build
mkdir -p build/stub-classes build/classes build/test-classes build/jar build/libs

echo "== compiling stubs (compile-only, not packaged) =="
find stubs -name '*.java' > build/stub-sources.txt
javac -proc:none -encoding UTF-8 -cp "$CP" -d build/stub-classes @build/stub-sources.txt

echo "== compiling mod =="
find src/main/java -name '*.java' > build/sources.txt
javac -proc:none -encoding UTF-8 -cp "$CP:build/stub-classes" -d build/classes @build/sources.txt
echo "compiled $(find build/classes -name '*.class' | wc -l) classes"

echo "== core tests =="
find src/test/java -name '*.java' > build/test-sources.txt
javac -proc:none -encoding UTF-8 -cp "$CP:build/classes" -d build/test-classes @build/test-sources.txt
java -cp "build/classes:build/test-classes:$GSON_JAR:$SLF4J_JAR" element_suppressor.CoreTest

echo "== packaging =="
cp -r build/classes/. build/jar/
cp -r src/main/resources/. build/jar/
JAR_OUT="build/libs/element-suppressor-0.1.11.jar"
jar --create --file "$JAR_OUT" -C build/jar .
if jar tf "$JAR_OUT" | grep -E '^mezz/|^net/neoforged/api/'; then
  echo "ERROR: compile-only stub classes leaked into jar" >&2; exit 1
fi
jar tf "$JAR_OUT" | grep -qx 'META-INF/neoforge.mods.toml' || { echo "ERROR: mods.toml missing" >&2; exit 1; }
echo "jar contents clean: $(jar tf "$JAR_OUT" | wc -l) entries"
ls -l "$JAR_OUT"
sha256sum "$JAR_OUT"
