import { Database } from "bun:sqlite";
import { expect, test } from "bun:test";
import samples from "../../app/src/test/resources/avisos.json";
const { parse, register } = require("../pocketbase/pb_hooks/lib/avisos.js");
const { local, admin } = require("../pocketbase/pb_hooks/lib/dispositivo.js");
const origin = "sms:banco demo";
const accounts = [
  { id: "a", refs: ["*1234"] },
  { id: "b", refs: ["*5678", "@ana123"] },
];
function read(text: string, extra = {}, list = accounts.slice(0, 1), rules: object[] = []) {
  return parse({ origin, text, sender: "Banco Demo", ...extra }, list, rules);
}
for (const [i, amount] of [
  [0, 50000],
  [1, 25300],
  [2, 300000],
  [3, 120000],
  [4, 10],
  [5, 25300],
  [6, 90500],
  [7, 300000],
  [8, 1000000],
  [9, 1000000],
  [10, 72310.25],
  [11, 7.45],
  [12, 640500],
  [13, 10],
  [14, 50000],
]) {
  const sample = samples[i];
  test("Aviso ficticio " + i + " " + sample.nombre, () => {
    const result = read(sample.texto, { title: sample.titulo });
    expect(result.parsed.amount).toBe(amount);
    if (i === 4 || i === 13) expect(result.reason).toBe("currency");
  });
}
for (const verb of [
  "Recibiste",
  "Te enviaron",
  "Te transfirieron",
  "Te consignaron",
  "CONSIGNACIÓN",
  "Abono",
  "NÓMINA",
  "Devolución",
  "Reverso",
  "Reembolso",
]) {
  test(verb, () =>
    expect(read(verb + " $9,6 de Ana Perez").parsed).toMatchObject({
      type: "income",
      amount: 9.6,
      description: "Ana Perez",
    })
  );
}
for (const verb of ["COMPRASTE", "Compra", "Pagaste", "Pago", "Enviaste", "Transferiste", "Retiraste", "Retiro", "DÉBITO"]) {
  test(verb, () =>
    expect(read(verb + " $1.000.000,50 en Tienda Demo el 12/09/26").parsed).toMatchObject({
      type: "expense",
      amount: 1000000.5,
      description: "Tienda Demo",
    })
  );
}
for (const phrase of ["rechazada", "NO FUE EXITOSA", "declinada", "fallida", "no se pudo", "sin fondos"]) {
  test(phrase, () => expect(read("Compra $50.000 " + phrase)).toEqual({ status: "ignored", reason: "declined" }));
}
for (const word of ["Saldo", "CUPO", "disponible", "Comisión"]) {
  test(word + " antes", () => expect(read(word + ": $100,00. Compra $2.000").parsed.amount).toBe(2000));
  test(word + " después", () =>
    expect(read("Compraste $12.35 en Tienda Demo " + word + " $100").parsed).toMatchObject({
      amount: 12.35,
      description: "Tienda Demo",
    })
  );
}
test("solo saldo", () => expect(read("Compra. Saldo disponible $900").reason).toBe("amount"));
test("sin verbo", () => expect(read("$40").reason).toBe("type"));
test("euros", () => expect(read("Pago EUR 5").reason).toBe("currency"));
test("título con verbo y monto", () =>
  expect(read("en Tienda Demo", { title: "Compraste COP 500" }).parsed.description).toBe("Tienda Demo"));
test("sin comercio", () => expect(read("Retiro $50").parsed.description).toBe("Aviso de Banco Demo"));
test("teléfono", () => expect(read("Pago $50 a Ana Perez 3000000000").parsed.description).toBe("Ana Perez"));
test("dos cuentas", () => expect(read("Compra $50", {}, accounts).reason).toBe("account"));
for (const dest of ["*5678", "@ana123"]) {
  test("transferencia a " + dest, () =>
    expect(read("Transferiste $50 de *1234 a " + dest, {}, accounts).parsed).toMatchObject({
      type: "transfer",
      account: "a",
      to_account: "b",
    })
  );
}
test("pago de tarjeta", () =>
  expect(read("Pagaste $100 a tu tarjeta de crédito *5678 desde *1234", {}, accounts).parsed).toMatchObject({
    type: "transfer",
    account: "a",
    to_account: "b",
  }));
test("tarjeta sin destino", () => expect(read("Pago de tu tarjeta de crédito $100").reason).toBe("to_account"));
const rules = [
  { origin, ref: "", account: "a" },
  { origin, ref: "*1234", account: "b" },
];
test("regla antes que terminación", () => expect(read("Pago $50 *1234", {}, accounts, rules).parsed.account).toBe("b"));
test("terminación antes que regla general", () =>
  expect(read("Pago $50 *5678", {}, accounts, rules).parsed.account).toBe("b"));
test("terminación desconocida", () => expect(read("Pago $50 *9999", {}, accounts, rules).reason).toBe("account"));
test("regla general", () => expect(read("Pago $50", {}, accounts, rules).parsed.account).toBe("a"));
for (const amount of [0, -1, NaN, Infinity, "100"]) {
  test("monto inválido " + amount, () => expect(read("Pago $50", { choice: { amount } }).reason).toBe("amount"));
}
test("tipo inválido", () => expect(read("Pago $50", { choice: { type: "otro" } }).reason).toBe("type"));
test("loopback por dirección del socket", () => {
  for (const addr of ["127.0.0.1:1234", "[::1]:443", "[::ffff:127.0.0.1]:80"]) expect(local(addr)).toBe(true);
  for (const addr of ["192.0.2.1:80", "127.0.0.1.example:1234", "[::2]:80"]) expect(local(addr)).toBe(false);
});
test("administración remota", () => {
  for (const path of [
    "/_/",
    "/api/collections/_superusers/auth-with-password",
    "/api/backups",
    "/api/settings",
    "/api/logs",
    "/api/finanzas/setup",
  ])
    expect(admin(path, "POST")).toBe(true);
  expect(admin("/api/finanzas/setup", "GET")).toBe(false);
});
test("pago con tarjeta es gasto", () =>
  expect(read("Pagaste $100 con tu tarjeta de crédito *1234").parsed.type).toBe("expense"));
test("divisa después del símbolo", () => expect(read("Pago $10 USD").reason).toBe("currency"));
test("comercio antes del monto", () => expect(read("Compra en Mercado Demo por $500").parsed.description).toBe("Mercado Demo"));

const received_at = Date.parse("2027-01-01T03:00:00Z");
for (const [title, text, amount, type, description, ref, to_ref, date] of [
  [
    "",
    "Banco Demo: Compraste COP60.000,00 en TIENDA DEMO con tu T.Cred *1234, el 26/12/2026 a las 09:30. Si tienes dudas, encuentranos aqui: 6010000000",
    60000,
    "expense",
    "Tienda Demo",
    "*1234",
    "",
    "2026-12-26",
  ],
  [
    "",
    "Banco Demo: Transferiste $85,000 desde tu cuenta *1234 a la cuenta *00000005678 el 30/12/2026 a las 10:15. ¿Dudas? Llamanos al 018000000000",
    85000,
    "transfer",
    "Aviso de Banco Demo",
    "*1234",
    "*00000005678",
    "2026-12-30",
  ],
  [
    "",
    "Banco Demo: Recibiste un pago de Nomina de EMPRESA DEMO por $2,500,000.00 en tu cuenta de Ahorros *1234",
    2500000,
    "income",
    "Empresa Demo",
    "*1234",
    "",
    "2026-12-31",
  ],
  [
    "",
    "Banco Demo: Recibiste una transferencia por $120,000 de ANA PEREZ en tu cuenta *1234, el 30/12/2026 a las 11:51.",
    120000,
    "income",
    "Ana Perez",
    "*1234",
    "",
    "2026-12-30",
  ],
  [
    "Compra aprobada por $45.000,00",
    "Tu compra en Tienda Demo por $45.000,00 con tu tarjeta terminada en 1234 ha sido APROBADA.",
    45000,
    "expense",
    "Tienda Demo",
    "*1234",
    "",
    "2026-12-31",
  ],
] as const)
  test("Plan " + amount, () => {
    const result = read(text, { title, received_at }, accounts);
    expect(result).toMatchObject({
      status: "ready",
      parsed: { amount, type, description, ref, to_ref, date, account: "a", to_account: to_ref ? "b" : "" },
    });
  });
for (const text of [
  "Gastaste $50 en 2026",
  "$10 fue tu gasto en abril",
  "Tu informe de compra $20",
  "Te pedimos disculpas por la compra $20",
  "Tienes $500 disponibles",
  "Cupo aprobado $20",
  "Tu factura vence $20",
  "Recuerda pagar $20",
])
  test(text, () => expect(read(text)).toEqual({ status: "ignored", reason: "informative" }));
for (const stamp of ["01/01/2027 01:00", "31/11/2026 01:00", "01/11/2026 22:00", "25/12/2026 24:15", "25/12/2026 12:60"])
  test("Descarta " + stamp, () =>
    expect(read("Compra $40 el " + stamp, { received_at }).parsed.timestamp).toBe(received_at)
  );
test("terminaciones largas distintas", () => {
  const list = [
    { id: "a", refs: ["*00001234"] },
    { id: "b", refs: ["*11111234"] },
  ];
  expect(read("Pago $100 *11111234", {}, list).parsed.account).toBe("b");
  expect(read("Pago $100 *22221234", {}, list).reason).toBe("account");
  expect(read("Pago $100 *1234", {}, list).reason).toBe("account");
  expect(read("Pago $100 *1234", {}, [list[0], accounts[1]]).parsed.account).toBe("a");
});
test("una regla larga se compara igual que una terminación de cuenta", () => {
  const rule = { origin, ref: "*12345678", account: "a" };
  expect(read("Pago $50 *5678", {}, accounts, [rule]).parsed.account).toBe("a");
  expect(read("Pago $50 *00005678", {}, [accounts[0], { id: "c", refs: [] }], [rule]).reason).toBe("account");
});
test("omite el teléfono y la puntuación", () => {
  expect(read("Compra $25 en TIENDA DEMO! Tel. 6010000000").parsed).toMatchObject({
    description: "Tienda Demo",
    ref: "",
    amount: 25,
  });
});
test("el teléfono no reemplaza un monto ausente", () => {
  expect(read("Compra en Tienda Demo. Llama al 6010000000")).toMatchObject({
    reason: "amount",
    parsed: { amount: 0, ref: "", to_ref: "" },
  });
});

test("el saldo a la fecha no es el monto de la compra", () => {
  expect(read("Saldo a la fecha: $900.000. Compraste $20.000 con tu tarjeta *1234.").parsed.amount).toBe(20000);
});
test("el saldo disponible no invalida una operación confirmada", () => {
  const text = "Compraste $20.000 con tu tarjeta *1234. Tienes $90.000 disponibles.";
  expect(read(text)).toMatchObject({ status: "ready", parsed: { type: "expense", amount: 20000 } });
  expect(read(text + " Tu informe").reason).toBe("informative");
  expect(read(text + " Rechazada").reason).toBe("declined");
  expect(read("Compraste ayer. Tienes $90.000 disponibles.").reason).toBe("informative");
});
for (const label of ["cuenta de ahorros número", "cuenta nro.", "producto no.", "bolsillo num.", "llave", "cuenta corriente"]) {
  test("destino con " + label, () => {
    expect(read("Transferiste $85.000 desde tu cuenta *1234 a tu " + label + " *5678", {}, accounts))
      .toMatchObject({ status: "ready", parsed: { account: "a", type: "transfer", to_account: "b" } });
  });
}
test("dos referencias propias sin destino claro requieren revisión", () => {
  expect(read("Enviaste $85.000 desde *1234, destino *5678", {}, accounts))
    .toMatchObject({ status: "review", reason: "to_account" });
});

class NoticeRecord {
  constructor(public table: string, public fields: Record<string, string | number> = {}) {}
  get id() { return this.getString("id"); }
  getString(k: string) { return String(this.fields[k] ?? ""); }
  getFloat(k: string) { return Number(this.fields[k]); }
  set(k: string, v: string | number) { this.fields[k] = v; }
}

function bank() {
  const db = new Database(":memory:");
  db.run(`
    CREATE TABLE accounts (id, owner, refs, archived DEFAULT 0);
    CREATE TABLE aviso_rules (owner, origin, ref);
    CREATE TABLE ignored_imports (owner, external_id);
    CREATE TABLE transactions (id PRIMARY KEY, owner, external_id, source, date, type, amount, account, to_account, category, description, notes, created, recurring_key);
    CREATE TABLE avisos (id PRIMARY KEY, owner, external_id, origin, [transaction], received_at, account, type, amount);
  `);
  for (const a of accounts) db.run("INSERT INTO accounts(id,owner,refs) VALUES (?, 'u', ?)", [a.id, JSON.stringify(a.refs)]);
  const collection = {
    removeIndex: () => db.run("DROP INDEX IF EXISTS idx_aviso_pair"),
    addIndex: (name: string, unique: boolean, columns: string) =>
      db.run(`CREATE ${unique ? "UNIQUE" : ""} INDEX ${name} ON avisos (${columns})`),
  };
  const migrationApp = {
    findCollectionByNameOrId: () => collection,
    save: () => {},
    db: () => ({ newQuery: (sql: string) => ({ execute: () => db.run(sql) }) }),
  };
  type Migration = (app: typeof migrationApp) => void;
  let rollback!: Migration;
  const migration = require("node:fs").readFileSync(import.meta.dir + "/../pocketbase/pb_migrations/1793100000_aviso_pair.js", "utf8");
  new Function("migrate", migration)((up: Migration, down: Migration) => {
    up(migrationApp);
    rollback = down;
  });
  let sequence = 0;
  const app = {
    runInTransaction(fn: (tx: unknown) => void) { db.transaction(() => fn(this))(); },
    findCollectionByNameOrId: (table: string) => table,
    findRecordsByFilter(table: string, filter: string, sort: string, limit: number, offset: number, params: Record<string, string | number>) {
      const values: (string | number)[] = [];
      const where = filter.replaceAll("&&", "AND").replace(/\btransaction\b/g, "[transaction]").replace(/\{:(\w+)\}/g, (_, k) => {
        values.push(params[k]);
        return "?";
      });
      const rows = db.query(`SELECT * FROM ${table} WHERE ${where}`).all(...values);
      return rows.map(row => new NoticeRecord(table, row as NoticeRecord["fields"]));
    },
    save(r: NoticeRecord) {
      if (r.id) {
        db.run("DELETE FROM " + r.table + " WHERE id = ?", [r.id]);
      } else r.set("id", String(++sequence));
      const keys = Object.keys(r.fields);
      db.run(`INSERT INTO ${r.table} ([${keys.join("],[")}]) VALUES (${keys.map(() => "?")})`, Object.values(r.fields));
    },
  };
  function send(text: string, from = origin, delay = 0) {
    const globals = globalThis as Record<string, unknown>;
    const previous = globals.Record;
    globals.Record = NoticeRecord;
    try {
      return register(app, { owner: "u", origin: from, received_at: received_at + delay, text, external_id: "e" + ++sequence });
    } finally {
      globals.Record = previous;
    }
  }
  return { db, send, rollback: () => rollback(migrationApp) };
}

const transfer = "Transferiste $85.000 desde *1234 a *5678";
const income = "Recibiste $85.000 en *5678";
for (const from of [origin, "app:banco.demo"]) {
  for (const first of [transfer, income]) {
    test("un traslado con dos avisos, primero " + first + ", segundo por " + from, () => {
      const { db, send, rollback } = bank();
      const initial = send(first);
      expect(initial.status).toBe("created");
      if (first === income) db.run("UPDATE transactions SET category = 'c', description = 'Ana Perez'");
      expect(send(first === transfer ? income : transfer, from, 1000)).toEqual({ status: "duplicate", transaction: initial.transaction });
      expect(db.query("SELECT * FROM transactions").all()).toMatchObject([
        { type: "transfer", account: "a", to_account: "b", amount: 85000, category: "", description: read(transfer, { sender: "" }, accounts).parsed.description },
      ]);
      expect(db.query("SELECT * FROM avisos").all()).toHaveLength(2);
      // El mismo ingreso, avisado también por otra vía, no cuenta otra vez.
      expect(send(income, "app:otro", 2000)).toEqual({ status: "duplicate", transaction: initial.transaction });
      // Otro ingreso igual de una vía que ya avisó sí es distinto.
      expect(send(income, "app:otro", 3000).status).toBe("created");
      rollback();
      expect(db.query("SELECT * FROM avisos").all()).toHaveLength(from === origin ? 3 : 4);
      db.close();
    });
  }
}
test("se respetan los ingresos marcados, editados o fuera del intervalo y las compras repetidas", () => {
  for (const change of ["recurring_key = 'rec:r'", "amount = 1", "account = 'a'", "type = 'expense'", ""]) {
    const { db, send } = bank();
    send(income);
    if (change) db.run("UPDATE transactions SET " + change);
    expect(send(transfer, origin, change ? 0 : 600001).status).toBe("created");
    const buy = "Compraste $20.000 con tu tarjeta *1234";
    expect(send(buy).status).toBe("created");
    expect(send(buy).status).toBe("created");
    db.close();
  }
});
