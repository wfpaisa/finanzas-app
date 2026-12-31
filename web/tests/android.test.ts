import { shouldWarn } from "../src/lib/updates";
import { expect, test } from "bun:test";
import { matchingAccount, banks, importLines, origin } from "../src/components/android/origins";
import { rejectAndroidCopy } from "../src/lib/androidCopy";
import { SOURCE_LABEL } from "../src/lib/labels";
import { BANCOS } from "../src/lib/bancos";

test("marca bancos instalados y agrupa la app y el SMS bajo una cuenta", () => {
  const [bank] = banks([BANCOS[0]], [], [], "cuenta");
  expect(bank.enabled).toBe(true);
  expect(bank.account).toBe("cuenta");
  expect(bank.sources.map(origin)).toEqual(["app:" + BANCOS[0].paquete, "sms:" + BANCOS[0].sms]);
});

test("respeta la cuenta guardada y no agrega bancos nuevos a la selección guardada", () => {
  const map = [{ origin: "app:" + BANCOS[0].paquete, ref: "", account: "ahorros" }];
  const saved = [{ tipo: "app" as const, valor: BANCOS[0].paquete }];
  const list = banks(BANCOS.slice(0, 2), saved, map, "");
  expect(list.map((b) => [b.enabled, b.account])).toEqual([
    [true, "ahorros"],
    [false, ""],
  ]);
});

test("solo envía al puente las cuatro líneas de configuración permitidas", () => {
  const text =
    "app:app.demo\r\nprefijo:Banco Demo:\nalerta:Pagaste\nexcluir:app.otra\nusuario:Ana Perez\nalerta:  \n";
  expect(importLines(text)).toBe("app:app.demo\nprefijo:Banco Demo:\nalerta:Pagaste\nexcluir:app.otra");
});

test("usa el mismo nombre de origen en filtros y búsqueda", () => {
  expect(SOURCE_LABEL.notificacion).toBe("Aviso del banco");
});

import { connect, type Bridge } from "../src/lib/androidBridge";

test("el navegador sin puente rechaza llamadas con un mensaje en español", async () => {
  const { call } = connect(undefined, () => {});
  await expect(call("estado")).rejects.toThrow("Android");
});

test("distingue eventos, respuestas fuera de orden y diálogos sin límite", async () => {
  const events: string[] = [];
  const bridge: Bridge = { onmessage: null, postMessage() {} };
  const send = (data: object) => bridge.onmessage?.(new MessageEvent("message", { data: JSON.stringify(data) }));
  const { call } = connect(bridge, (event) => events.push(event), 5);
  const dialog = call("permiso.pedir");
  const failed = call("avisos.listar");
  send({ id: 2, ok: false, error: "No se pudo leer el aviso." });
  await expect(failed).rejects.toThrow("No se pudo leer el aviso.");
  send({ event: "movimientos" });
  await expect(call("estado")).rejects.toThrow("tardó demasiado");
  send({ id: 1, ok: true, result: true });
  expect(await dialog).toBe(true);
  expect(events).toEqual(["movimientos"]);
});

test("envía el ZIP en orden y sin exceder el límite del puente", async () => {
  const bytes = new Uint8Array(600000).map((_, i) => i % 256);
  const parts: string[] = [];
  const methods: string[] = [];
  const bridge: Bridge = {
    onmessage: null,
    postMessage(text) {
      const { method, id, params } = JSON.parse(text);
      methods.push(method);
      if (method === "archivo.parte") parts.push(atob(params.base64));
      bridge.onmessage?.(
        new MessageEvent("message", { data: JSON.stringify({ id, ok: true, result: { id: "archivo" } }) }),
      );
    },
  };
  await connect(bridge, () => {}).saveFile(new Blob([bytes]), "finanzas.zip");
  expect(methods).toEqual(["archivo.inicio", "archivo.parte", "archivo.parte", "archivo.fin"]);
  expect(parts.every((s) => s.length <= 512 * 1024)).toBe(true);
  expect(Buffer.from(parts.join(""), "latin1").equals(bytes)).toBe(true);
});

test("reconoce la cuenta aunque cambien los espacios o los dos puntos", () => {
  expect(matchingAccount([{ id: "a", name: "Banco Principal" }], "BancoPrincipal:")).toBe("a");
  expect(banks([], [{ tipo: "sms", valor: "BancoPrincipal:" }], [], "")[0].nombre).toBe("BancoPrincipal");
});

test("la descarga de una actualización no vence por tiempo", async () => {
  const bridge: Bridge = { onmessage: null, postMessage() {} };
  const { call } = connect(bridge, () => {}, 5);
  const install = call("actualizacion.instalar");
  await expect(call("estado")).rejects.toThrow("tardó demasiado");
  bridge.onmessage?.(new MessageEvent("message", { data: '{"id":1,"ok":true,"result":true}' }));
  expect(await install).toBe(true as never);
});

test("avisa de una versión nueva hasta que se cierra el aviso", () => {
  const update = { automatica: true, disponible: { version: "1.2.0" } };
  expect(shouldWarn(undefined, "")).toBe(false);
  expect(shouldWarn({ ...update, disponible: null }, "")).toBe(false);
  expect(shouldWarn(update, "")).toBe(true);
  expect(shouldWarn(update, "1.2.0")).toBe(false);
  expect(shouldWarn(update, "1.1.9")).toBe(true);
  expect(shouldWarn({ ...update, automatica: false }, "")).toBe(false);
});

test("al importar explica que una copia de Android se restaura en el celular", () => {
  expect(() => rejectAndroidCopy(["data.db"])).toThrow("Restaurar copia");
  expect(() => rejectAndroidCopy([], "FINZ01demo")).toThrow("con clave");
  rejectAndroidCopy(["finanzas.json"], "{}");
});
