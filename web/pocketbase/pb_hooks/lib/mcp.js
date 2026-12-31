function string(max, pattern) {
  return { type: "string", minLength: 1, maxLength: max, pattern: pattern || "\\S" };
}
function options(values) {
  return { type: "string", enum: values.split(" ") };
}
function integer(min, max) {
  return { type: "integer", minimum: min, maximum: max };
}
function tool(description, write, properties, required) {
  return {
    description: description,
    annotations: { readOnlyHint: !write },
    inputSchema: {
      type: "object",
      properties: properties,
      required: required || [],
      additionalProperties: false,
    },
  };
}

var id = string(15, "^[a-zA-Z0-9]{15}$");
var date = string(10, "^[0-9]{4}-[0-9]{2}-[0-9]{2}$");
date.format = "date";
var month = string(7, "^[0-9]{4}-(0[1-9]|1[0-2])$");
var amount = { type: "number", exclusiveMinimum: 0 };
var kind = options("income expense transfer");
var bool = { type: "boolean" };
var ref = string(100, "^(\\*?[0-9]{4,}|@[a-zA-Z0-9_.-]+)$");
var accountFields = {
  name: string(80),
  type: options("ahorros corriente inversion cdt pension efectivo tarjeta credito inmueble otro"),
  bank: string(60),
  initial_balance: { type: "number" },
  credit_limit: { type: "number", minimum: 0 },
  refs: { type: "array", items: ref, maxItems: 30, description: "Terminaciones o llaves, por ejemplo *1234 o @ana123." },
  exclude_from_total: bool,
  notes: string(1000),
};
var originFields = { tipo: options("app sms alerta excluida"), valor: string(300) };
var tools = {
  resumen_mes: tool("Consulta ingresos, gastos, ahorros y saldo del mes (AAAA-MM).", false, { ym: month }),
  listar_cuentas: tool("Consulta tus cuentas y sus terminaciones.", false, {}),
  crear_cuenta: tool("Crea una cuenta con sus terminaciones opcionales.", true, accountFields, ["name", "type"]),
  editar_cuenta: tool(
    "Actualiza los campos indicados de una cuenta. refs reemplaza sus terminaciones.",
    true,
    Object.assign({ id: id }, accountFields),
    ["id"]
  ),
  listar_categorias: tool("Consulta tus categorías de ingresos y gastos.", false, {}),
  crear_categoria: tool(
    "Crea una categoría de ingresos o gastos.",
    true,
    { name: string(60), kind: options("income expense"), icon: string(60) },
    ["name", "kind"]
  ),
  buscar_movimientos: tool("Busca movimientos por texto, fechas, monto, cuenta o categoría.", false, {
    q: string(300),
    type: kind,
    from: date,
    to: date,
    account: string(80),
    category: string(60),
    tag: string(80),
    source: string(40),
    min: { type: "number", minimum: 0 },
    max: { type: "number", minimum: 0 },
    page: integer(1, 1000000),
    limit: integer(1, 1000),
    sort: options("date -date amount -amount"),
    notes: bool,
    attachments: bool,
  }),
  registrar_movimiento: tool(
    "Registra un gasto, ingreso o transferencia. Usa identificadores de tus cuentas y categorías.",
    true,
    {
      type: kind,
      amount: amount,
      date: date,
      account: id,
      to_account: id,
      category: id,
      description: string(200),
      notes: string(5000),
    },
    ["type", "amount", "account"]
  ),
  listar_programados: tool("Consulta tus movimientos programados.", false, {}),
  crear_programado: tool(
    "Programa un movimiento mensual, anual o de una sola vez. Para una sola vez indica start_date.",
    true,
    {
      name: string(80),
      kind: kind,
      amount: amount,
      frequency: options("monthly yearly once"),
      day_of_month: integer(1, 31),
      month: integer(1, 12),
      start_date: date,
      end_date: date,
      account: id,
      to_account: id,
      category: id,
      auto_create: bool,
    },
    ["name", "kind", "amount", "frequency"]
  ),
  ver_configuracion_avisos: tool("Consulta orígenes, reglas, terminaciones y solicitudes pendientes.", false, {}),
  asignar_cuenta_aviso: tool(
    "Asigna una cuenta a un origen app:paquete o sms:prefijo y, opcionalmente, a una terminación.",
    true,
    {
      origin: string(300, "^(app|sms):\\S.*$"),
      ref: ref,
      account: id,
    },
    ["origin", "account"]
  ),
  permitir_origen_aviso: tool("Solicita al celular que agregue un origen para los avisos.", true, originFields, [
    "tipo",
    "valor",
  ]),
  quitar_origen_aviso: tool("Solicita al celular que quite un origen de los avisos.", true, originFields, ["tipo", "valor"]),
};

function has(obj, k) {
  return Object.prototype.hasOwnProperty.call(obj, k);
}
function allowed(name, scope) {
  return has(tools, name) && (scope === "write" || tools[name].annotations.readOnlyHint);
}
function list(scope) {
  return Object.keys(tools)
    .filter(function (name) {
      return allowed(name, scope);
    })
    .map(function (name) {
      return Object.assign({ name: name }, tools[name]);
    });
}

function valid(s, v) {
  if (s.type === "array")
    return (
      Array.isArray(v) &&
      v.length <= s.maxItems &&
      v.every(function (item) {
        return valid(s.items, item);
      })
    );
  if (s.type === "integer" || s.type === "number")
    return (
      typeof v === "number" &&
      isFinite(v) &&
      (s.type !== "integer" || Math.floor(v) === v) &&
      (s.minimum === undefined || v >= s.minimum) &&
      (s.maximum === undefined || v <= s.maximum) &&
      (s.exclusiveMinimum === undefined || v > s.exclusiveMinimum)
    );
  if (typeof v !== s.type) return false;
  if (s.enum) return s.enum.indexOf(v) >= 0;
  if (s.type !== "string") return true;
  if (v.length > s.maxLength || !new RegExp(s.pattern).test(v)) return false;
  if (s.format === "date") {
    var d = new Date(v + "T12:00:00.000Z");
    return isFinite(d.getTime()) && d.toISOString().slice(0, 10) === v;
  }
  return true;
}
function validate(name, a) {
  if (!has(tools, name)) return "La herramienta no existe.";
  if (!a || typeof a !== "object" || Array.isArray(a)) return "Indica los argumentos en un objeto.";
  var schema = tools[name].inputSchema;
  var keys = Object.keys(a);
  for (var i = 0; i < keys.length; i++) {
    var k = keys[i];
    if (!has(schema.properties, k)) return "No se admite el campo " + k + ".";
    if (!valid(schema.properties[k], a[k])) return "Revisa el valor de " + k + ".";
  }
  for (var j = 0; j < schema.required.length; j++) {
    if (!has(a, schema.required[j])) return "Falta el campo " + schema.required[j] + ".";
  }
  if (name === "editar_cuenta" && keys.length === 1) return "Indica qué campo de la cuenta quieres cambiar.";
  if (a.from > a.to || a.start_date > a.end_date) return "La fecha inicial debe ser anterior o igual a la final.";
  if (a.min > a.max) return "El monto mínimo supera el máximo.";
  if (name === "crear_programado") {
    if (a.frequency === "once" && !a.start_date) return "Indica la fecha del movimiento.";
    if (a.frequency === "yearly" && !a.month) return "Indica el mes del movimiento anual.";
    if (a.auto_create && (!a.account || (a.frequency !== "once" && !a.day_of_month)))
      return "Para el registro automático indica la cuenta y el día.";
  }
  if (name === "registrar_movimiento" || name === "crear_programado") {
    if ((a.type || a.kind) === "transfer") {
      if (!a.account || !a.to_account || a.account === a.to_account || a.category)
        return "Elige dos cuentas distintas y omite la categoría de la transferencia.";
    } else if (a.to_account) return "Solo las transferencias tienen cuenta de destino.";
  }
  return "";
}

function own(app, owner, col, id) {
  var row = app.findRecordsByFilter(col, "owner = {:u} && id = {:id}", "", 1, 0, { u: owner, id: id })[0];
  if (!row) throw new Error("No se encontró la cuenta o categoría entre tus datos.");
  return row;
}
function rows(app, owner, col) {
  return app.findRecordsByFilter(col, "owner = {:u}", col === "aviso_solicitudes" ? "created" : "name", 0, 0, { u: owner });
}
function search(app, owner, a) {
  return require(__hooks + "/lib/search.js").search(app, owner, {
    get: function (k) {
      if (!has(a, k)) return "";
      return typeof a[k] === "number" ? String(a[k]).replace(".", ",") : String(a[k]);
    },
  });
}
function read(app, u, name, a) {
  var plan = require(__hooks + "/lib/plan.js");
  if (name === "listar_cuentas") return { items: rows(app, u, "accounts") };
  if (name === "listar_categorias") return { items: rows(app, u, "categories") };
  if (name === "listar_programados") return { items: rows(app, u, "recurring") };
  if (name === "buscar_movimientos") return search(app, u, a);
  if (name === "resumen_mes") {
    var ym = a.ym || plan.today().slice(0, 7);
    var end = new Date(Date.UTC(+ym.slice(0, 4), +ym.slice(5), 0)).toISOString().slice(0, 10);
    var sums = search(app, u, { from: ym + "-01", to: end, limit: 1 }).sums;
    return {
      ym: ym,
      movimientos: sums,
      saldo: sums.income - sums.expense,
      plan: plan.monthPlan(app, u, ym, { months: 0 }).summary,
    };
  }
  var snapshot = app.findRecordsByFilter("aviso_origenes", "owner = {:u}", "", 1, 0, { u: u })[0];
  return {
    origenes: snapshot ? JSON.parse(snapshot.getString("items") || "[]") : [],
    reglas: require(__hooks + "/lib/avisos.js").rules(app, u),
    solicitudes: rows(app, u, "aviso_solicitudes"),
    cuentas: rows(app, u, "accounts").map(function (r) {
      return { id: r.id, name: r.getString("name"), refs: JSON.parse(r.getString("refs") || "[]") };
    }),
  };
}

function write(app, u, name, a) {
  if (a.account) own(app, u, "accounts", a.account);
  if (a.to_account) own(app, u, "accounts", a.to_account);
  if (a.category && own(app, u, "categories", a.category).getString("kind") !== (a.kind || a.type))
    throw new Error("La categoría no corresponde al tipo de movimiento.");
  if (name === "asignar_cuenta_aviso") {
    require(__hooks + "/lib/avisos.js").saveRule(app, { owner: u, origin: a.origin, ref: a.ref, account: a.account });
    return { ok: true };
  }
  var cols = {
    crear_cuenta: "accounts",
    editar_cuenta: "accounts",
    crear_categoria: "categories",
    registrar_movimiento: "transactions",
    crear_programado: "recurring",
    permitir_origen_aviso: "aviso_solicitudes",
    quitar_origen_aviso: "aviso_solicitudes",
  };
  var col = cols[name];
  var r = a.id ? own(app, u, col, a.id) : new Record(app.findCollectionByNameOrId(col));
  r.set("owner", u);
  Object.keys(a).forEach(function (k) {
    if (k !== "id") r.set(k, tools[name].inputSchema.properties[k].format === "date" ? a[k] + " 12:00:00.000Z" : a[k]);
  });
  if (col === "transactions") {
    if (!a.date) r.set("date", require(__hooks + "/lib/plan.js").today() + " 12:00:00.000Z");
    r.set("source", "manual");
  }
  if (col === "aviso_solicitudes") r.set("accion", name === "permitir_origen_aviso" ? "permitir" : "quitar");
  app.save(r);
  return { id: r.id };
}

function originAllowed(origin, host, tls) {
  return !origin || origin.toLowerCase() === (tls ? "https://" : "http://") + host.toLowerCase();
}
function serve(e) {
  if ($os.getenv("FINANZAS_MCP") !== "1") throw new NotFoundError();
  var req = e.request;
  if (!originAllowed(req.header.get("Origin"), req.host, !!req.tls))
    throw new ForbiddenError("El origen de la solicitud no está permitido.");
  if (req.method !== "POST") {
    e.response.header().set("Allow", "POST");
    return e.noContent(405);
  }
  var tokens = require(__hooks + "/lib/tokens.js");
  var header = req.header.get("Authorization");
  var raw = tokens.fromHeader(header);
  e.response.header().set("Cache-Control", "no-store");
  if (!/^Bearer\s+/i.test(header) || !raw) throw new UnauthorizedError("Usa un token de acceso por API.");
  var auth = tokens.authenticate(e.app, raw);
  var scope = auth.token.getString("scope"),
    u = auth.user.id;
  var msg;
  try {
    msg = e.requestInfo().body || {};
  } catch (_) {
    return fail(-32700, "No se pudo leer el mensaje JSON.");
  }
  var id = msg.id;
  function fail(code, message) {
    return e.json(200, { jsonrpc: "2.0", id: id === undefined ? null : id, error: { code: code, message: message } });
  }
  function ok(value) {
    return e.json(200, { jsonrpc: "2.0", id: id, result: value });
  }
  if (msg.jsonrpc !== "2.0" || typeof msg.method !== "string") return fail(-32600, "La solicitud JSON-RPC no es válida.");
  if (msg.method === "notifications/initialized") return e.noContent(202);
  if (typeof id !== "number" && typeof id !== "string") return fail(-32600, "Falta un identificador válido.");
  if (has(msg, "params") && (!msg.params || typeof msg.params !== "object" || Array.isArray(msg.params)))
    return fail(-32602, "Envía los parámetros en un objeto.");
  var params = msg.params || {};
  if (msg.method === "initialize") {
    var versions = ["2025-11-25", "2025-06-18", "2025-03-26"];
    return ok({
      protocolVersion: versions.indexOf(params.protocolVersion) >= 0 ? params.protocolVersion : versions[0],
      capabilities: { tools: {} },
      serverInfo: { name: "finanzas", version: "1.0.0" },
    });
  }
  if (msg.method === "ping") return ok({});
  if (msg.method === "tools/list") return ok({ tools: list(scope) });
  if (msg.method !== "tools/call") return fail(-32601, "El método no existe.");
  var name = params.name;
  if (typeof name !== "string" || !allowed(name, scope))
    return fail(-32602, "La herramienta no está disponible con este token.");
  var a = has(params, "arguments") ? params.arguments : {};
  var why = validate(name, a);
  if (why) return fail(-32602, why);
  try {
    var data;
    if (tools[name].annotations.readOnlyHint) data = read(e.app, u, name, a);
    else
      e.app.runInTransaction(function (tx) {
        data = write(tx, u, name, a);
      });
    var text = JSON.stringify(data);
    return ok({ content: [{ type: "text", text: text }], structuredContent: JSON.parse(text) });
  } catch (err) {
    var message =
      err instanceof Error && /^(No se encontró la cuenta|La categoría no corresponde)/.test(err.message)
        ? err.message
        : "No se pudo completar la operación. Revisa los datos e inténtalo de nuevo.";
    return ok({ isError: true, content: [{ type: "text", text: message }] });
  }
}
module.exports = { serve: serve, list: list, validate: validate, allowed: allowed, originAllowed: originAllowed };
