#!/usr/bin/env bash
# BeatDrop #93: prepare this Codespace as persistent-AVD proof host.
# Idempotent. No secrets printed. Runner token minted via in-codespace gh.
set -euo pipefail
echo "== kvm =="
sudo chmod 0666 /dev/kvm || true
test -r /dev/kvm -a -w /dev/kvm && echo KVM-OK
echo "== java =="
export JAVA_HOME="$(ls -d /usr/local/sdkman/candidates/java/17* 2>/dev/null | head -1 || true)"
[ -n "$JAVA_HOME" ] && export PATH="$JAVA_HOME/bin:$PATH"
java -version
echo "== android sdk =="
export ANDROID_HOME="$HOME/android-sdk"
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
if [ ! -x "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" ]; then
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  cd /tmp
  curl -fsSL -o cmdtools.zip https://dl.google.com/android/repository/commandlinetools-linux-15859902_latest.zip
  unzip -q -o cmdtools.zip -d "$ANDROID_HOME/cmdline-tools"
  mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
fi
yes | sdkmanager --licenses >/dev/null 2>&1 || true
sdkmanager --install "platform-tools" "platforms;android-35" "build-tools;35.0.0" "emulator" "system-images;android-37.0;google_apis_ps16k;x86_64"
df -h / | tail -1
echo "== avd =="
if ! avdmanager list avd | grep -q "Name: beatdrop-qa"; then
  echo no | avdmanager create avd -n beatdrop-qa -k "system-images;android-37.0;google_apis_ps16k;x86_64" -d pixel_9_pro
fi
echo "== runner =="
mkdir -p ~/actions-runner
cd ~/actions-runner
if [ ! -x ./config.sh ]; then
  VER=$(curl -fsSL https://api.github.com/repos/actions/runner/releases/latest | grep -o '"tag_name": "v[^"]*"' | head -1 | sed 's/.*v//;s/"//')
  echo "runner version $VER"
  curl -fsSL -o runner.tar.gz "https://github.com/actions/runner/releases/download/v${VER}/actions-runner-linux-x64-${VER}.tar.gz"
  tar xzf runner.tar.gz && rm runner.tar.gz
fi
cat > ~/actions-runner/.env <<EOF
ANDROID_HOME=$HOME/android-sdk
ANDROID_SDK_ROOT=$HOME/android-sdk
EOF
if [ ! -f .runner ]; then
  TOK=$(gh api -X POST repos/alroy214/BeatDrop/actions/runners/registration-token --jq .token)
  ./config.sh --url https://github.com/alroy214/BeatDrop --token "$TOK" --name beatdrop-codespaces --labels beatdrop-codespaces --work _work --unattended --replace
  unset TOK
fi
pgrep -f Runner.Listener >/dev/null || nohup ./run.sh > ~/runner.log 2>&1 &
sleep 5
tail -n 5 ~/runner.log || true
echo SETUP-DONE
