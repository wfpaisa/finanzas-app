import { expect, test } from "bun:test";
import { randomUUID } from "node:crypto";
import { available, withServer } from "./pocketbase";

test.skipIf(!available)(
  "MCP con dos personas",
  () =>
    withServer(true, async ({ api, key }) => {
      const url = api.replace("/api/", "/mcp");
      async function post(path: string, body: unknown, token = "", status = 200, origin = "") {
        const r = await fetch(path.startsWith("http") ? path : api + path, {
          method: body ? "POST" : "GET",
          headers: {
            "Content-Type": "application/json",
            Authorization: token,
            ...(origin ? { Origin: origin } : {}),
            ...(path.includes("dispositivo/") ? { "X-Finanzas-Dispositivo": key } : {}),
          },
          body: JSON.stringify(body),
        });
        if (r.status !== status) throw Error(path + " " + r.status + " " + (await r.text()));
        return [202, 405].includes(status) ? null : r.json();
      }
      await post(url, undefined, "", 405);
      await post(url, {}, "", 401);
      const setup = await post("finanzas/setup", { name: "Ana Perez", email: "demo@ejemplo.com", password: randomUUID() });
      const owner = setup.record.id;
      const token = async (scope: string, session = setup.token) =>
        "Bearer " + (await post("finanzas/tokens", { scope }, session)).token;
      let bearer = await token("read");
      const rpc = (method: string, params = {}) => post(url, { jsonrpc: "2.0", id: 1, method, params }, bearer);
      const call = (name: string, args = {}) => rpc("tools/call", { name, arguments: args });
      async function ok(name: string, args = {}) {
        const response = await call(name, args);
        if (response.error || response.result.isError) throw Error(name + " " + JSON.stringify(response));
        return response.result.structuredContent;
      }
      await post(url, {}, bearer, 403, "https://ejemplo.com");
      await post(url, { jsonrpc: "2.0", method: "notifications/initialized" }, bearer, 202, new URL(url).origin);
      expect((await rpc("initialize", { protocolVersion: "2025-03-26" })).result.protocolVersion).toBe("2025-03-26");
      expect((await rpc("ping")).result).toEqual({});
      expect((await rpc("tools/list")).result.tools).toHaveLength(6);
      const accountArgs = { name: "Banco Demo", type: "ahorros", refs: ["*1234"] };
      expect((await call("crear_cuenta", accountArgs)).error.code).toBe(-32602);
      expect((await ok("listar_cuentas")).items).toHaveLength(0);
      bearer = await token("write");
      expect((await rpc("tools/list")).result.tools).toHaveLength(14);
      const account = (await ok("crear_cuenta", accountArgs)).id;
      await ok("crear_cuenta", { name: "Otra", type: "efectivo" });
      await ok("editar_cuenta", { id: account, bank: "Banco Demo" });
      const device = "finanzas/dispositivo/";
      const notice = await post(device + "aviso", {
        owner,
        external_id: "demo",
        origin: "sms:banco demo",
        sms: true,
        sender: "Banco Demo",
        title: "",
        text: "Compraste $500 en Tienda Demo con tarjeta *00001234 el 26/12/2026 a las 09:30",
        received_at: Date.parse("2026-12-31T18:00:00Z"),
      });
      expect(notice.status).toBe("created");
      expect((await ok("buscar_movimientos", { account })).items[0]).toMatchObject({
        date: "2026-12-26",
        amount: 500,
        account: { id: account },
      });
      const category = (await ok("crear_categoria", { name: "Demo", kind: "expense" })).id;
      expect((await ok("listar_categorias")).items.some((c: any) => c.id === category)).toBe(true);
      await ok("registrar_movimiento", { type: "expense", amount: 100, account, category, date: "2026-12-27" });
      expect((await ok("resumen_mes", { ym: "2026-12" })).movimientos.expense).toBe(600);
      await ok("crear_programado", {
        kind: "expense",
        name: "Pago Demo",
        amount: 50,
        account,
        frequency: "monthly",
        day_of_month: 5,
      });
      expect((await ok("listar_programados")).items.length).toBe(1);
      await ok("asignar_cuenta_aviso", { account, origin: "sms:demo", ref: "*1234" });
      const item = { tipo: "sms", valor: "Banco Demo:" };
      await ok("permitir_origen_aviso", item);
      await ok("quitar_origen_aviso", item);
      const requests = (await post(device + "solicitudes?owner=" + owner, undefined)).items;
      expect(requests.map((r: any) => r.accion)).toEqual(["permitir", "quitar"]);
      await post(device + "solicitudes/aplicadas", { ids: requests.map((r: any) => r.id) });
      await post(device + "origenes", { owner, items: [item] });
      expect(await ok("ver_configuracion_avisos")).toMatchObject({ origenes: [item], solicitudes: [] });
      const inv = await post("finanzas/invitations", { name: "Ana Demo", email: "otra@ejemplo.com" }, setup.token);
      const other = await post("finanzas/invite/" + inv.token, { password: randomUUID() });
      bearer = await token("write", other.token);
      expect((await ok("listar_cuentas")).items).toHaveLength(0);
      expect((await ok("buscar_movimientos")).items).toHaveLength(0);
      expect(await ok("ver_configuracion_avisos")).toMatchObject({ origenes: [], reglas: [] });
      expect((await call("listar_cuentas", { owner })).error.code).toBe(-32602);
      const mine = (await ok("crear_cuenta", accountArgs)).id;
      for (const [name, args] of [
        ["editar_cuenta", { id: account, name: "Cambio" }],
        ["registrar_movimiento", { type: "expense", amount: 100, account }],
        ["registrar_movimiento", { type: "expense", amount: 100, account: mine, category }],
        ["registrar_movimiento", { type: "transfer", amount: 100, account: mine, to_account: account }],
        ["asignar_cuenta_aviso", { origin: "sms:demo", account }],
      ] as const)
        expect((await call(name, args)).result.isError).toBe(true);
    }),
  20000
);
