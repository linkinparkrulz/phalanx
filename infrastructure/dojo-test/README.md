# A real Dojo on your own computer

`start.sh` starts Dojo, two Sorobans, Bitcoin Core and Fulcrum, and a private Tor network that is the only way to reach
them. Nothing here touches the real Tor network or real coins.

You need Linux, Docker, Node 22 or newer, Go, and `tor` with `tor-gencert`. Get the two servers first:

```sh
git clone https://github.com/Dojo-Open-Source-Project/samourai-dojo dojo   # tested with 1.30.0
(cd dojo && corepack pnpm install && corepack pnpm run build)
git clone https://github.com/Dojo-Open-Source-Project/soroban              # tested with 0.4.2
(cd soroban && go build -o ../soroban-server ./cmd/server)
```

Then, from this folder:

```sh
./start.sh /tmp/dojo-test ~/dojo ~/soroban-server    # some minutes, mostly mining
(cd ../../android && DOJO_TEST=/tmp/dojo-test ./gradlew :core:dojo:test)
(cd ../../android && DOJO_TEST=/tmp/dojo-test ./gradlew :features:proposals:testDebugUnitTest --tests '*LocalDojoPaymentTest')
/tmp/dojo-test/ctl stop
```

`ctl` also pays addresses, mines blocks, and turns the Dojo or its index off. See `ctl.sh`.
`start.sh` writes test settings into the built copy of Dojo, so don't use that copy for anything else.
