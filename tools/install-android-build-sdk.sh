#!/usr/bin/env bash
set -euo pipefail

# Run after the Android SDK bootstrap step in GitHub Actions.
packages=(
    'platforms;android-37.2'
    'build-tools;37.0.0'
    'cmake;4.1.2'
    'ndk;30.0.16248370'
    'cmdline-tools;24.0'
    'platform-tools'
)
if [[ ${1:-} == --with-legacy-ndk ]]; then
    packages+=('ndk;28.0.13004108')
fi

for attempt in 1 2 3; do
    if sdkmanager --sdk_root="$ANDROID_HOME" --channel=0 --install "${packages[@]}"; then
        printf '%s\n' "$ANDROID_HOME/cmdline-tools/24.0/bin" >> "$GITHUB_PATH"
        exit 0
    fi
    if [[ $attempt -lt 3 ]]; then
        echo "::warning::SDK installation failed (attempt $attempt/3); clearing partial downloads before retry"
        rm -rf "$ANDROID_HOME/.temp" "$ANDROID_HOME/.downloadIntermediates"
        sleep "$((attempt * 15))"
    fi
done

echo '::error::Failed to install Android SDK packages after 3 attempts'
exit 1
