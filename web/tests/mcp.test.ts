import { expect, test } from "bun:test";
const m = require("../pocketbase/pb_hooks/lib/mcp.js");
test("alcances por herramienta", () => {
  expect(m.list("write")).toHaveLength(14);
  expect(m.list("read")).toHaveLength(6);
  for (const t of m.list("write")) {
    expect(m.allowed(t.name, "read")).toBe(t.annotations.readOnlyHint);
    expect(t.inputSchema.additionalProperties).toBe(false);
    expect(m.validate(t.name, { owner: "otro" })).toContain("No se admite");
  }
  expect(m.allowed("__proto__", "write")).toBe(false);
});
test("origen exacto", () => {
  expect(m.originAllowed("http://localhost:3434", "localhost:3434", false)).toBe(true);
  for (const origin of ["null", "https://localhost:3434", "http://localhost:3434.example", "http://localhost:3434/"])
    expect(m.originAllowed(origin, "localhost:3434", false)).toBe(false);
});
for (const [name, args] of [
  ["crear_cuenta", { name: "Demo", type: "otro", refs: ["123"] }],
  ["crear_cuenta", { name: "Demo", type: "otro", refs: "*1234" }],
  ["crear_categoria", { name: " ", kind: "income" }],
  ["registrar_movimiento", { type: "expense", amount: Infinity, account: "a".repeat(15) }],
  ["registrar_movimiento", { type: "transfer", amount: 20, account: "a".repeat(15) }],
  ["crear_programado", { name: "Demo", kind: "expense", amount: 5, frequency: "once" }],
  ["buscar_movimientos", { from: "2026-02-29" }],
  ["buscar_movimientos", { limit: 1.5 }],
  ["resumen_mes", { ym: "2026-13" }],
  ["permitir_origen_aviso", { tipo: "otro", valor: "Demo" }],
])
  test("argumentos inválidos " + name + " " + JSON.stringify(args), () => expect(m.validate(name, args)).toBeTruthy());
test("las fechas se validan en el calendario", () => {
  expect(m.validate("buscar_movimientos", { from: "2028-02-29" })).toBe("");
  expect(m.validate("buscar_movimientos", { from: "2028-02-29", to: "2028-02-01" })).toContain("fecha");
});
