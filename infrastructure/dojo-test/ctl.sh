#!/usr/bin/env bash
# Runs or changes what start.sh started. Call it as WORK/ctl.
set -euo pipefail
cli(){ docker exec phalanx-bitcoin bitcoin-cli -rpcclienttimeout=0 -datadir=/btc "$@"; }
wallet(){ cli -rpcwallet=miner "$@"; }
what=$1; shift
case $what in
  bitcoin) cli "$@" ;;
  mine) to=$(wallet getnewaddress); end=$(($(cli getblockcount) + $1))
    while (($(cli getblockcount) < end)); do cli generatetoaddress 1 "$to" 100000000 > /dev/null; done ;;
  address) wallet getnewaddress "" bech32m ;;
  pay) wallet sendtoaddress "$1" "$2" ;;
  # A signed transaction that nobody has seen yet.
  sign) raw=$(wallet createrawtransaction '[]' "{\"$1\":$2}")
    hex=$(wallet fundrawtransaction "$raw" | sed -n 's/.*"hex": "\(.*\)".*/\1/p')
    wallet signrawtransactionwithwallet "$hex" | sed -n 's/.*"hex": "\(.*\)".*/\1/p' ;;
  index) if [ "$1" = on ]; then
      docker run -d --rm --name phalanx-index --network host --entrypoint Fulcrum cculianu/fulcrum:latest \
        -D /tmp/f -b 127.0.0.1:18332 -u user -p password -t 127.0.0.1:50001 > /dev/null
    else docker rm -f phalanx-index > /dev/null; fi ;;
  dojo) if [ "$1" = on ]; then
      setsid node "$(dirname "$0")/dojo.mjs" "$DOJO" "$(cat "$WORK/onions/soroban-a/hostname")" "$WORK" > /dev/null 2>&1 < /dev/null & echo $! > "$WORK/dojo.pid"
    else kill "$(cat "$WORK/dojo.pid")"; fi ;;
  # Each Soroban normally tells the others where it is, every 90 seconds.
  announce) for each in a b; do
      curl -s http://127.0.0.1:4243/rpc -H 'Content-Type: application/json' -d '{"jsonrpc":"2.0","id":1,"method":"directory.Add","params":[{"Name":"soroban.cluster.testnet.nodes","Mode":"long","Entry":"{\"version\":\"0.4.2\",\"url\":\"http://'"$(cat "$WORK/onions/soroban-$each/hostname")"'\"}"}]}'
    done ;;
  # Whole groups where there is one, because Soroban's own Tor would outlive it.
  stop) for pid in "$(cat "$WORK/dojo.pid")" $(cat "$WORK/pids"); do kill -- "-$pid" 2> /dev/null || kill "$pid" 2> /dev/null || true; done
    docker rm -f phalanx-index phalanx-database phalanx-bitcoin > /dev/null 2>&1 || true ;;
  *) echo "Unknown: $what" >&2; exit 1 ;;
esac
