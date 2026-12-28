#!/usr/bin/env bash
# Builds the real Soroban server, starts it on this computer only, and lets three separate programs with new identities make
# a testnet wallet through it. Needs Go, git, JDK 21, the Android SDK and rustup. Usage: test.sh [folder to keep the server in]
set -euo pipefail

COMMIT=e1b826eba1f52be5a5f59153eb7474e1f0dc8ca7 # 0.4.2
PORT=${PORT:-4242}
WORK=${1:-$(mktemp -d)}
ANDROID=$(cd "$(dirname "$0")/../../android" && pwd)

mkdir -p "$WORK"
if [ ! -x "$WORK/soroban-server" ]; then
  [ -d "$WORK/source" ] || git clone -q https://github.com/Dojo-Open-Source-Project/soroban "$WORK/source"
  git -C "$WORK/source" checkout -q "$COMMIT"
  (cd "$WORK/source" && go build -o "$WORK/soroban-server" ./cmd/server)
fi

"$WORK/soroban-server" -hostname 127.0.0.1 -port "$PORT" -directoryType memory > "$WORK/log" 2>&1 &
SERVER=$!
trap 'kill $SERVER 2> /dev/null || true' EXIT
for _ in $(seq 50); do
  curl -s --noproxy 127.0.0.1 -o /dev/null "http://127.0.0.1:$PORT/rpc" && break
  sleep 0.2
done

cd "$ANDROID"
SOROBAN_TEST="http://127.0.0.1:$PORT" ./gradlew :features:walletcreation:testDebugUnitTest --tests '*LocalSorobanTest'
