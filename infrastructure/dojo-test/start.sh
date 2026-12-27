#!/usr/bin/env bash
# Starts a real Dojo, two real Sorobans and Bitcoin, reachable only through a private Tor network on this computer.
# Usage: start.sh WORK DOJO SOROBAN   (an empty folder, a built copy of Dojo's source, the soroban-server program)
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); mkdir -p "$1"; WORK=$(cd "$1" && pwd); DOJO=$(cd "$2" && pwd); SOROBAN=$(realpath "$3")
[ -z "$(ls -A "$WORK")" ] || { echo "$WORK isn't empty" >&2; exit 1; }
start(){ local log=$1; shift; setsid "$@" > "$WORK/$log.log" 2>&1 < /dev/null & echo $! >> "$WORK/pids"; }
wait_for(){ for _ in $(seq 90); do "$@" > /dev/null 2>&1 && return; sleep 1; done; echo "Timed out: $*" >&2; exit 1; }

# A client that starts without the private network's lines would use the real one, so nothing below runs if this fails.
"$HERE/tor-network.sh" "$WORK/tor"; cat "$WORK/tor/pids" >> "$WORK/pids"; grep -q DirAuthority "$WORK/tor/client.torrc"
cp "$WORK/tor/client.torrc" "$WORK/client.torrc"
mkdir -m 700 "$WORK/onions"
{ cat "$WORK/client.torrc"; echo "DataDirectory $WORK/onions"; echo "SocksPort 0"
  for each in dojo:18090 soroban-a:4242 soroban-b:4243; do
    printf 'HiddenServiceDir %s/onions/%s\nHiddenServicePort 80 127.0.0.1:%s\n' "$WORK" "${each%:*}" "${each#*:}"
  done; } > "$WORK/onions.torrc"
start onions tor -f "$WORK/onions.torrc" --defaults-torrc /dev/null
wait_for test -s "$WORK/onions/soroban-b/hostname"

# Bitcoin: a signet of our own, because Dojo's testnet addresses don't exist on regtest.
mkdir -m 777 "$WORK/bitcoin"
cat > "$WORK/bitcoin/bitcoin.conf" <<C
signet=1
txindex=1
[signet]
signetchallenge=51
rpcuser=user
rpcpassword=password
rpcport=18332
listen=0
fallbackfee=0.0001
zmqpubrawtx=tcp://127.0.0.1:19501
zmqpubhashblock=tcp://127.0.0.1:19502
C
docker run -d --rm --name phalanx-bitcoin --network host --user root -v "$WORK/bitcoin:/btc" --entrypoint bitcoind bitcoin/bitcoin:29.0 -datadir=/btc > /dev/null
docker run -d --rm --name phalanx-database --network host -e MARIADB_ROOT_PASSWORD=root -e MARIADB_DATABASE=dojo -e MARIADB_USER=user \
  -e MARIADB_PASSWORD=password -v "$DOJO/db-scripts:/docker-entrypoint-initdb.d:ro" mariadb:11 --bind-address=127.0.0.1 > /dev/null
printf '#!/usr/bin/env bash\nWORK=%q DOJO=%q exec %q/ctl.sh "$@"\n' "$WORK" "$DOJO" "$HERE" > "$WORK/ctl"; chmod +x "$WORK/ctl"
ctl(){ "$WORK/ctl" "$@"; }
wait_for ctl bitcoin createwallet miner
echo "Mining 102 blocks. This takes some minutes."
ctl mine 102
ctl index on

# Sorobans find each other through the private Tor network. The second one needs the first one's address.
mkdir "$WORK/bin"
cat > "$WORK/bin/tor" <<T
#!/usr/bin/env bash
# Soroban starts its own Tor. This points it at the private network and drops its fixed DNS port.
args=(); while ((\$#)); do if [ "\$1" = --DNSPort ]; then shift 2; else args+=("\$1"); shift; fi; done
exec $(command -v tor) "\${args[@]}" --defaults-torrc "$WORK/client.torrc"
T
# For the app's Tor. It loads its settings again once it runs, which drops a defaults file but keeps what is on the command line.
cat > "$WORK/bin/app-tor" <<T
#!/usr/bin/env bash
args=(); while read -r name value; do args+=("--\$name" "\$value"); done < "$WORK/client.torrc"
exec $(command -v tor) "\$@" "\${args[@]}"
T
chmod +x "$WORK/bin/tor" "$WORK/bin/app-tor"
soroban(){ # name, port, first peer
  local seed; seed=$(printf "$1$1%.0s" $(seq 32))
  start "soroban-$1" env PATH="$WORK/bin:$PATH" "$SOROBAN" --hostname 127.0.0.1 --port "$2" --directoryType memory --log debug --announce "" \
    --domain soroban-test --p2pRoom soroban-dojo-test --p2pSeed "$seed" --p2pListenPort $(($2 - 3200)) --p2pBootstrap "$3" --p2pDHTServerMode
}
# The address that the first one always gets from its seed. It has to know that it is the first one.
first=/onion3/442ou3blmjl544rvlzdsvic2jreh422ghqbj5uyg34xqdnldnnmp7rad:1042/p2p/16Uiu2HAm2ZXKtGZq5wpWXh2BVQmM7tz2ZGNQjMLaa6HX3MKeZhaA
soroban a 4242 "$first"
wait_for grep -q "Soroban started" "$WORK/soroban-a.log"
# A Soroban that can't reach its first peer when it starts stays alone for good, and still answers "success".
call(){ curl -s "http://127.0.0.1:$1/rpc" -H 'Content-Type: application/json' -d '{"jsonrpc":"2.0","id":1,"method":"directory.'"$2"'","params":[{"Name":"joined","Entry":"yes","Mode":"short"}]}'; }
joined(){ call 4243 Add && call 4242 List | grep -q yes; }
for attempt in 1 2 3 4 5; do
  soroban b 4243 "$first"
  for _ in $(seq 15); do sleep 1; if joined > /dev/null; then break 2; fi; done
  [ "$attempt" = 5 ] && { echo "The Sorobans didn't find each other" >&2; exit 1; }
  kill -- "-$(tail -1 "$WORK/pids")"; sleep 1
done

ctl dojo on
wait_for curl -sf -d apikey=testkey1 http://127.0.0.1:18090/test/v2/auth/login
echo "Ready: DOJO_TEST=$WORK"
