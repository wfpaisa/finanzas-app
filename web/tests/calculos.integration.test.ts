import { expect, test } from "bun:test";
import { randomUUID } from "node:crypto";
import { available, withServer } from "./pocketbase";

test.skipIf(!available)(
  "reservas en varias cuentas y traslados con dos avisos, con PocketBase",
  () =>
    withServer(false, async ({ api, key }) => {
      let token = "";
      async function request(path: string, body?: unknown, method = body ? "POST" : "GET") {
        const r = await fetch(api + path, {
          method,
          headers: { "Content-Type": "application/json", "X-Finanzas-Dispositivo": key, Authorization: token },
          body: JSON.stringify(body),
        });
        const data = r.status === 204 ? null : await r.json();
        if (!r.ok) throw Error(path + " " + r.status + " " + JSON.stringify(data));
        return data;
      }
      const setup = await request("finanzas/setup", { name: "Ana Perez", email: "demo@ejemplo.com", password: randomUUID() });
      token = setup.token;
      const owner = setup.record.id;
      const create = (col: string, data: object) => request(`collections/${col}/records`, data);
      const a = (await create("accounts", { owner, name: "Banco Demo", type: "ahorros", refs: ["*1234"] })).id;
      const b = (await create("accounts", { owner, name: "Banco Principal", type: "ahorros", refs: ["*5678"] })).id;

      // Lo reservado sale de cada cuenta donde estaba, y vuelve al borrar el pago.
      const saving = (await create("savings", { owner, name: "Predial", kind: "provision", monthly_amount: 10000, target_amount: 120000 })).id;
      const r = (
        await create("recurring", { owner, kind: "expense", name: "Predial", amount: 120000, frequency: "yearly", month: 3, account: a, saving })
      ).id;
      const reserve = (account: string, amount: number) =>
        create("saving_movements", { saving, account, amount, created_by: owner, date: "2026-02-01 12:00:00.000Z" });
      await reserve(a, 20000);
      await reserve(b, 60000);
      const balances = async () => {
        const out: Record<string, number> = { [a]: 0, [b]: 0 };
        for (const m of (await request("collections/saving_movements/records?perPage=100")).items) out[m.account] += m.amount;
        return [out[a], out[b]];
      };
      const pay = await create("transactions", {
        owner, type: "expense", amount: 120000, account: a, date: "2026-03-05 12:00:00.000Z", source: "manual", external_id: `rec:${r}:2026`,
      });
      expect(await balances()).toEqual([0, 0]);
      await request(`collections/transactions/records/${pay.id}`, undefined, "DELETE");
      expect(await balances()).toEqual([20000, 60000]);

      // El banco avisa la salida y la entrada, con el mismo origen: un solo traslado.
      const notice = (text: string, external_id: string, received_at: number) =>
        request("finanzas/dispositivo/aviso", { owner, origin: "sms:banco demo", sms: true, sender: "Banco Demo", title: "", text, external_id, received_at });
      const out = "Transferiste $85.000 desde tu cuenta *1234 a la cuenta *5678";
      const into = "Recibiste $85.000 en tu cuenta *5678";
      const noon = Date.parse("2026-02-02T17:00:00Z");
      for (const [i, pair] of [[out, into], [into, out]].entries()) {
        const at = noon + i * 86400000;
        const first = await notice(pair[0], `uno${i}`, at);
        expect(first.status).toBe("created");
        expect(await notice(pair[1], `dos${i}`, at + 5000)).toEqual({ status: "duplicate", transaction: first.transaction });
        expect(await request(`collections/transactions/records/${first.transaction}`)).toMatchObject({ type: "transfer", account: a, to_account: b });
      }
      const saldos = Object.fromEntries((await request("collections/account_balances/records")).items.map((x: { id: string; balance: number }) => [x.id, x.balance]));
      expect([saldos[a], saldos[b]]).toEqual([-170000, 170000]);
    }),
  30000,
);
