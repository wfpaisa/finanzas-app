import { randomUUID } from "node:crypto";
import { existsSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
const bin = process.env.PB_BIN || new URL("../pocketbase/pocketbase", import.meta.url).pathname;
export const available = existsSync(bin);
export async function withServer(mcp: boolean, run: (ctx: { api: string; key: string; dir: string }) => Promise<void>) {
  const dir = mkdtempSync(join(tmpdir(), "finanzas-"));
  const listener = Bun.listen({ hostname: "127.0.0.1", port: 0, socket: { data() {} } });
  const address = "127.0.0.1:" + listener.port;
  listener.stop(true);
  const key = randomUUID();
  const pb = join(import.meta.dir, "../pocketbase");
  const proc = Bun.spawn(
    [
      bin,
      "serve",
      "--http",
      address,
      "--dir",
      dir,
      "--hooksDir",
      join(pb, "pb_hooks"),
      "--migrationsDir",
      join(pb, "pb_migrations"),
      "--dev=false",
    ],
    {
      // Sin PATH, PocketBase no encuentra con qué abrir el navegador cuando falta el superusuario.
      env: { ...process.env, PATH: "", FINANZAS_DEVICE_KEY: key, FINANZAS_MCP: mcp ? "1" : "" },
      stdout: "ignore",
      stderr: "inherit",
    }
  );
  const api = "http://" + address + "/api/";
  try {
    for (let i = 0; i < 150; i++) {
      if (
        await fetch(api + "health")
          .then((r) => r.ok)
          .catch(() => false)
      )
        break;
      if (proc.exitCode !== null) throw Error("PocketBase no arrancó");
      await Bun.sleep(50);
    }
    await run({ api, key, dir });
  } finally {
    proc.kill();
    await proc.exited;
    rmSync(dir, { recursive: true, force: true });
  }
}
