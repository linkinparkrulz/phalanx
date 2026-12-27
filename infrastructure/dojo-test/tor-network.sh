#!/usr/bin/env bash
# A private Tor network on this computer: 3 directory servers, 4 relays.
# Usage: tor-network.sh WORK. Writes WORK/client.torrc with the lines a client needs, and WORK/pids.
set -euo pipefail
W=$1; mkdir -p "$W"; chmod 700 "$W"; IP=127.0.0.1
gencert(){ tor-gencert --create-identity-key -m 12 -a "$IP:$2" -i "$1/keys/authority_identity_key" -s "$1/keys/authority_signing_key" -c "$1/keys/authority_certificate" --passphrase-fd 0 </dev/null 2>/dev/null <<<"x"; }
: > "$W/dirs"
for i in 0 1 2; do
  D=$W/a$i; mkdir -p "$D/keys"; chmod 700 "$D" "$D/keys"
  gencert "$D" $((7100+i))
  printf 'DataDirectory %s\nNickname a%s\nORPort %s\nAddress %s\nAssumeReachable 1\nSocksPort 0\n' "$D" $i $((7000+i)) $IP > "$D/first.torrc"
  tor -f "$D/first.torrc" --defaults-torrc /dev/null --list-fingerprint >/dev/null
  FP=$(cut -d' ' -f2 "$D/fingerprint"); V3=$(awk '/^fingerprint/{print $2}' "$D/keys/authority_certificate")
  echo "DirAuthority a$i orport=$((7000+i)) no-v2 v3ident=$V3 $IP:$((7100+i)) $FP" >> "$W/dirs"
done
common(){ cat <<C
TestingTorNetwork 1
PathsNeededToBuildCircuits 0.25
TestingDirAuthVoteExit *
TestingDirAuthVoteHSDir *
TestingDirAuthVoteGuard *
AssumeReachable 1
Address $IP
DataDirectory $1
Log notice file $1/log
SafeLogging 0
C
cat "$W/dirs"; }
for i in 0 1 2; do common "$W/a$i" > "$W/a$i/torrc"; cat >> "$W/a$i/torrc" <<C
Nickname a$i
SocksPort 0
ORPort $IP:$((7000+i))
DirPort $IP:$((7100+i))
AuthoritativeDirectory 1
V3AuthoritativeDirectory 1
ContactInfo test@test.test
ExitRelay 0
TestingV3AuthInitialVotingInterval 5
TestingV3AuthInitialVoteDelay 2
TestingV3AuthInitialDistDelay 2
V3AuthVotingInterval 10
V3AuthVoteDelay 2
V3AuthDistDelay 2
C
done
for i in 0 1 2 3; do D=$W/r$i; mkdir -p "$D"; chmod 700 "$D"; common "$D" > "$D/torrc"; printf 'Nickname r%s\nSocksPort 0\nORPort 127.0.0.1:%s\nExitRelay 0\n' $i $((7010+i)) >> "$D/torrc"; done
sed '/^Address/d;/^DataDirectory/d;/^Log/d;/^AssumeReachable/d;/DirAuthVote/d' < <(common x) > "$W/client.torrc"
for n in a0 a1 a2 r0 r1 r2 r3; do tor -f "$W/$n/torrc" --defaults-torrc /dev/null >/dev/null 2>&1 & echo $! >> "$W/pids"; done
