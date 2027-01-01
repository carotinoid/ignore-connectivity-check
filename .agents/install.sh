#!/usr/bin/env bash
set -euo pipefail

# Ensure non-interactive shells source ~/.bashrc completely
sed -i '/case \$- in/,/esac/d' "$HOME/.bashrc" 2>/dev/null || true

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

# Install JADX and Morphe Desktop CLI for APK analysis and --validate verification
TOOLS_DIR="$HOME/tools"
JADX_VERSION="1.5.7"
MORPHE_DESKTOP_VERSION="2.9.0"
mkdir -p "$TOOLS_DIR"

if [ ! -x "$TOOLS_DIR/jadx/bin/jadx" ]; then
    JADX_ZIP="$TOOLS_DIR/jadx-${JADX_VERSION}.zip"
    curl -fsSL "https://github.com/skylot/jadx/releases/download/v${JADX_VERSION}/jadx-${JADX_VERSION}.zip" -o "$JADX_ZIP"
    unzip -oq "$JADX_ZIP" -d "$TOOLS_DIR/jadx"
    rm -f "$JADX_ZIP"
fi

if [ ! -f "$TOOLS_DIR/morphe-desktop-${MORPHE_DESKTOP_VERSION}-all.jar" ]; then
    curl -fsSL "https://github.com/MorpheApp/morphe-desktop/releases/download/v${MORPHE_DESKTOP_VERSION}/morphe-desktop-${MORPHE_DESKTOP_VERSION}-all.jar" \
        -o "$TOOLS_DIR/morphe-desktop-${MORPHE_DESKTOP_VERSION}-all.jar"
fi
ln -sfn "$TOOLS_DIR/morphe-desktop-${MORPHE_DESKTOP_VERSION}-all.jar" "$TOOLS_DIR/morphe-desktop.jar"

PATH_EXPORT='export PATH="$HOME/tools/jadx/bin:$PATH"'
grep -qxF "$PATH_EXPORT" "$HOME/.bashrc" || echo "$PATH_EXPORT" >> "$HOME/.bashrc"

# Pre-warm Gradle wrapper, Android SDK components, and verify build
./gradlew buildAndroid
