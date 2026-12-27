// Runs Dojo's three servers and, in front of them, the pages that its nginx serves on testnet.
// Usage: node dojo.mjs DOJO SOROBAN_ONION WORK
import { fork } from "node:child_process";
import { writeFileSync, readFileSync, openSync } from "node:fs";
import http from "node:http";
const [dojo, sorobanOnion, work] = process.argv.slice(2);
const { default: ex } = await import(`${dojo}/keys/index-example.ts`);
const t = structuredClone(ex.testnet);
Object.assign(t.db, { port: 3306, database: "dojo" });
t.indexer.active = "local_indexer"; t.indexer.localIndexer.type = "fulcrum";
t.auth.activeStrategy = "localApiKey"; t.auth.mandatory = true;
t.auth.jwt.accessToken.expires = 20;
t.auth.strategies.localApiKey = { apiKeys: ["testkey1"], adminKey: "adminkey1" };
t.auth.strategies.auth47 = { hostname: "http://127.0.0.1:18080", paymentCodes: [] };
t.soroban.rpc = "http://127.0.0.1:4242/rpc"; t.soroban.externalRpc = `http://${sorobanOnion}/rpc`;
writeFileSync(`${dojo}/dist/keys/index.js`, "export default " + JSON.stringify({ testnet: t }));
const net = `${dojo}/dist/lib/bitcoin/network.js`;
writeFileSync(net, readFileSync(net, "utf8").replace(/ibdBlockHeight(\s*[:=]\s*)[\d_e]+/g, (_, x) => `ibdBlockHeight${x}1`));
const log = openSync(`${work}/dojo.log`, "a");
const ps = ["accounts", "pushtx", "tracker"].map((m) => fork(`${dojo}/dist/${m}/index.js`, [], { cwd: `${dojo}/dist`, stdio: ["ignore", log, log, "ipc"] }));
http.createServer((q, s) => {
  const push = q.url.startsWith("/test/v2/pushtx/"), pre = push ? "/test/v2/pushtx/" : "/test/v2/";
  if (!q.url.startsWith(pre)) return s.end('{"status":"ok"}');
  const p = http.request({ host: "127.0.0.1", port: push ? 18081 : 18080, path: "/" + q.url.slice(pre.length), method: q.method, headers: q.headers }, (r) => { s.writeHead(r.statusCode, r.headers); r.pipe(s); });
  p.on("error", () => { s.writeHead(502); s.end("<html>502 Bad Gateway</html>"); }); q.pipe(p);
}).listen(18090, "127.0.0.1");
for (const g of ["SIGTERM", "SIGINT"]) process.on(g, () => { ps.forEach((p) => p.kill("SIGKILL")); process.exit(); });
