#!/usr/bin/env bash
set -euo pipefail

# Remove Ubuntu's default non-interactive early-return guard in ~/.bashrc so
# non-interactive shells pick up PATH exports, without deleting custom case blocks.
if [ -f "$HOME/.bashrc" ] && grep -qE '^\*\) return;;$' "$HOME/.bashrc"; then
    python3 - "$HOME/.bashrc" <<'PY'
import pathlib, re, sys
path = pathlib.Path(sys.argv[1])
text = path.read_text(encoding="utf-8")
updated = re.sub(
    r"(?m)^case \$- in\n[ \t]*\*i\*\)\s*;;\n[ \t]*\*\)\s*return;;\nesac\n?",
    "",
    text,
)
if updated != text:
    path.write_text(updated, encoding="utf-8")
PY
fi

# Configure Google's Maven Central mirror to avoid 429 rate limits on shared cloud IPs
mkdir -p "$HOME/.gradle/init.d"
cat <<'EOF' > "$HOME/.gradle/init.d/maven-mirror.gradle"
def googleMavenCentral = "https://maven-central.storage-download.googleapis.com/maven2/"

def rewriteMavenCentral = { ArtifactRepository repo ->
    if (repo instanceof MavenArtifactRepository) {
        def urlStr = repo.url.toString()
        if (urlStr.startsWith("https://repo.maven.apache.org/maven2") ||
            urlStr.startsWith("https://repo1.maven.org/maven2")) {
            repo.url = uri(googleMavenCentral)
        }
    }
}

gradle.beforeSettings { settings ->
    settings.pluginManagement {
        repositories {
            maven {
                name = "GoogleMavenCentralMirror"
                url = uri(googleMavenCentral)
            }
            google()
            gradlePluginPortal()
        }
    }
    settings.dependencyResolutionManagement {
        repositories {
            all rewriteMavenCentral
        }
    }
}

gradle.settingsEvaluated { settings ->
    settings.dependencyResolutionManagement {
        repositories {
            all rewriteMavenCentral
        }
    }
}

gradle.allprojects {
    buildscript {
        repositories {
            all rewriteMavenCentral
        }
    }
    repositories.all rewriteMavenCentral
}
EOF

# Install JADX and Morphe Desktop CLI with pinned SHA-256 verification and atomic placement
TOOLS_DIR="$HOME/tools"
JADX_VERSION="1.5.7"
JADX_SHA256="1755e4242ade71a077438723689f404079592ec7764a3a0572f98fef94ebcbf3"
MORPHE_DESKTOP_VERSION="2.9.0"
MORPHE_DESKTOP_SHA256="3da858a137836cf0c98499183320d8689a4df90c7fc62e560156ff6c9d4b54bd"

mkdir -p "$TOOLS_DIR"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

if [ ! -x "$TOOLS_DIR/jadx/bin/jadx" ]; then
    JADX_ZIP="$TMP_DIR/jadx-${JADX_VERSION}.zip"
    curl --proto '=https' --tlsv1.2 -fsSL \
        "https://github.com/skylot/jadx/releases/download/v${JADX_VERSION}/jadx-${JADX_VERSION}.zip" \
        -o "$JADX_ZIP"
    echo "${JADX_SHA256}  ${JADX_ZIP}" | sha256sum -c -
    mkdir -p "$TMP_DIR/jadx"
    unzip -oq "$JADX_ZIP" -d "$TMP_DIR/jadx"
    rm -rf "$TOOLS_DIR/jadx"
    mv "$TMP_DIR/jadx" "$TOOLS_DIR/jadx"
fi

MORPHE_JAR="$TOOLS_DIR/morphe-desktop-${MORPHE_DESKTOP_VERSION}-all.jar"
if [ ! -f "$MORPHE_JAR" ] || ! echo "${MORPHE_DESKTOP_SHA256}  ${MORPHE_JAR}" | sha256sum -c - >/dev/null 2>&1; then
    MORPHE_TMP="$TMP_DIR/morphe-desktop-${MORPHE_DESKTOP_VERSION}-all.jar"
    curl --proto '=https' --tlsv1.2 -fsSL \
        "https://github.com/MorpheApp/morphe-desktop/releases/download/v${MORPHE_DESKTOP_VERSION}/morphe-desktop-${MORPHE_DESKTOP_VERSION}-all.jar" \
        -o "$MORPHE_TMP"
    echo "${MORPHE_DESKTOP_SHA256}  ${MORPHE_TMP}" | sha256sum -c -
    mv -f "$MORPHE_TMP" "$MORPHE_JAR"
fi
ln -sfn "$MORPHE_JAR" "$TOOLS_DIR/morphe-desktop.jar"

PATH_EXPORT='export PATH="$HOME/tools/jadx/bin:$PATH"'
grep -qxF "$PATH_EXPORT" "$HOME/.bashrc" || echo "$PATH_EXPORT" >> "$HOME/.bashrc"

# Pre-warm Gradle wrapper, Android SDK components, and verify build
./gradlew buildAndroid
