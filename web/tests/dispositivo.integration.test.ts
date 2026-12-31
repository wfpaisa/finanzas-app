import { Database } from "bun:sqlite";
import { expect, test } from "bun:test";
import { createHmac, randomUUID } from "node:crypto";
import { existsSync } from "node:fs";
import { join } from "node:path";
import { available, withServer } from "./pocketbase";
test.skipIf(!available)(
  "dispositivo con PocketBase",
  () =>
    withServer(false, async ({ api, key, dir }) => {
      expect(
        (await fetch(api.replace("/api/", "/mcp"), { method: "POST", headers: { Authorization: "Bearer fin_demo" } })).status
      ).toBe(404);
      const device = "finanzas/dispositivo/";
      let token = "";
      async function request(path: string, body?: unknown, code = 200, secret = key, method = body ? "POST" : "GET") {
        const r = await fetch(api + path, {
          method,
          headers: { "Content-Type": "application/json", "X-Finanzas-Dispositivo": secret, Authorization: token },
          body: JSON.stringify(body),
        });
        const data = r.status === 204 ? null : await r.json();
        if (r.status !== code) throw Error(path + " " + r.status + " " + JSON.stringify(data));
        return data;
      }
      const setup = await request("finanzas/setup", {
        name: "Ana Perez",
        email: "demo@ejemplo.com",
        password: randomUUID(),
      });
      const owner = setup.record.id;

      const hola = device + "hola?nonce=prueba";
      expect(await request(hola)).toEqual({ firma: createHmac("sha256", key).update("prueba").digest("hex") });
      await request(hola, undefined, 403, "incorrecta");
      token = setup.token;
      await request("collections/avisos/records", undefined, 403);
      await request("collections/aviso_rules/records", undefined, 403);
      const accounts = "collections/accounts/records";
      const account = (await request(accounts, { owner, name: "Banco Demo", type: "ahorros", refs: ["*1234"] })).id;
      await request(accounts, { owner, name: "Otra", type: "efectivo" });
      const b = {
        owner,
        origin: "sms:banco demo",
        sms: true,
        sender: "Banco Demo",
        title: "",
        text: "Compraste $50.000 en Tienda Demo con tarjeta *1234",
        external_id: "uno",
        received_at: Date.parse("2026-02-02T03:00:00Z"),
      };
      const send = (changes = {}) => request(device + "aviso", { ...b, ...changes });
      for (const choice of [
        { account: "inexistente" },
        { category: "inexistente" },
        { type: "transfer", to_account: "inexistente" },
      ])
        await request(device + "aviso", { ...b, choice }, 400);
      const created = await send();
      expect(created.status).toBe("created");
      const tx = "collections/transactions/records/" + created.transaction;
      expect(await request(tx)).toMatchObject({
        source: "notificacion",
        account,
        amount: 50000,
        description: "Tienda Demo",
        date: "2026-02-01 12:00:00.000Z",
      });
      const duplicate = { status: "duplicate", transaction: created.transaction };
      expect(await send()).toEqual(duplicate);
      const app = { origin: "app:com.bancodemo.app", sms: false, external_id: "dos" };
      expect(await send(app)).toEqual(duplicate);
      expect((await send({ external_id: "tres" })).status).toBe("created");
      expect((await send({ ...app, external_id: "fuera", received_at: b.received_at + 600000 })).status).toBe("created");
      const category = (await request("collections/categories/records?filter=kind%3D%27expense%27")).items[0].id;
      await send({ external_id: "categoria", choice: { category }, received_at: b.received_at + 86400000 });
      const db = new Database(join(dir, "data.db"), { readonly: true });
      try {
        const version = db.query("PRAGMA data_version");
        const before = version.get();
        expect(await send({ dry_run: true, external_id: "prueba", choice: { remember: true } })).toMatchObject({
          status: "ready", parsed: { account, category, amount: 50000, description: "Tienda Demo" },
        });
        expect(await send({ dry_run: true, external_id: undefined, text: "Compra $50 en Tienda Demo" })).toMatchObject({
          status: "review", reason: "account", parsed: { account: "", category },
        });
        expect(await send({ dry_run: true, text: "Compra rechazada" })).toEqual({
          status: "ignored", reason: "declined", parsed: null,
        });
        expect(version.get()).toEqual(before);
      } finally {
        db.close();
      }
      const next = await send({ external_id: "siguiente", received_at: b.received_at + 172800000 });
      expect((await request("collections/transactions/records/" + next.transaction)).category).toBe(category);
      const pending = { external_id: "cuatro", text: "Recibiste COP 200" };
      expect(await send(pending)).toMatchObject({ status: "review", reason: "account" });
      expect((await send({ ...pending, choice: { account, remember: true } })).status).toBe("created");
      expect((await send({ ...pending, external_id: "cinco" })).status).toBe("created");
      expect((await request(device + "reglas?owner=" + owner)).items[0].account).toBe(account);
      const rule = { owner, origin: b.origin, ref: "*5678", account };
      expect((await request(device + "reglas", rule)).items.length).toBe(2);
      expect((await request(device + "reglas", { ...rule, account: "" })).items.length).toBe(1);
      await request(tx, undefined, 204, key, "DELETE");
      for (const input of [{}, app]) expect(await send(input)).toEqual({ status: "ignored", reason: "deleted" });
      await request("collections/recurring/records", {
        owner,
        account,
        name: "Pago Demo",
        kind: "expense",
        amount: 100,
        auto_create: true,
        frequency: "monthly",
        day_of_month: 1,
      });
      await request("collections/savings/records", { owner, name: "Ahorro Demo", auto: true, monthly_amount: 50, day_of_month: 1 });
      const temp = new Database(join(dir, "data.db"));
      try {
        temp.run("CREATE TRIGGER fallo_aporte BEFORE INSERT ON saving_movements BEGIN SELECT RAISE(ABORT, 'Fallo de prueba'); END");
        await request(device + "automatico", {}, 400);
        expect(temp.query("SELECT owner FROM _finanzas_automatico").all()).toEqual([]);
        expect(temp.query("SELECT id FROM transactions WHERE source = 'recurrente'").all()).toEqual([]);
        temp.run("DROP TRIGGER fallo_aporte");
      } finally {
        temp.close();
      }
      expect(await request(device + "automatico", {})).toEqual({ transactions: 1, movements: 1 });
      expect(await request(device + "automatico", {})).toEqual({ transactions: 0, movements: 0 });
      const backup = await request(device + "respaldo", {});
      expect(existsSync(join(dir, "backups", backup.name))).toBe(true);
      const json = await request("finanzas/backup");
      expect(json.data.accounts.find((a: any) => a.id === account).refs).toEqual(["*1234"]);
      await request("finanzas/backup", json);
      const restored = await request("finanzas/backup");
      const newId = restored.data.accounts.find((a: any) => a.name === "Banco Demo").id;
      expect(restored.data.aviso_rules[0].account).toBe(newId);
      expect(newId).not.toBe(account);
      delete json.data.aviso_rules;
      for (const row of json.data.accounts) delete row.refs;
      await request("finanzas/backup", json);
      await request("finanzas/invitations", { name: "Ana Demo", email: "otra@ejemplo.com" });
      const state = new Database(join(dir, "data.db"), { readonly: true });
      try {
        const marks = state.query("SELECT owner FROM _finanzas_automatico");
        expect(marks.all()).toEqual([]);
        await request("finanzas/automatic/run", {});
        expect(marks.all()).toEqual([{ owner }]);
        await request(device + "automatico", {});
        expect(marks.all()).toHaveLength(2);
      } finally {
        state.close();
      }
      token = "";
      for (let i = 0; i < 11; i++) await request("collections/users/auth-with-password", {}, i === 10 ? 429 : 400);
      await request(hola);
      for (let i = 0; i < 11; i++) await request("finanzas/invite/demo", undefined, i === 10 ? 429 : 404);
    }),
  20000
);
