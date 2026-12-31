function fold(s) {
  return String(s || "")
    .toLowerCase()
    .replace(/[áéíóúü]/g, function (c) {
      return "aeiouu".charAt("áéíóúü".indexOf(c));
    });
}

function money(s) {
  var re =
    /(us\$|[€£$]|\b(?:cop|usd|eur|mxn|ars|pen|clp|brl|cad|gbp|jpy|chf|aud|cny|uyu|ves|crc|dop))\s*\$?\s*(\d+(?:[.,]\d+)*)|(\d+(?:[.,]\d+)*)\s*(cop|usd|eur|mxn|ars|pen|clp|brl|cad|gbp|jpy|chf|aud|cny|uyu|ves|crc|dop)\b/g;
  var m;
  while ((m = re.exec(s))) {
    if (
      /\b(saldo|cupo|disponible|comision)(?:\s+(?:actual|restante|total|de|es|por|disponible|cuenta|tu|a|la|fecha|hoy|al|corte|nuevo|final|en|su|del|dia))*[\s:=]*$/.test(
        s.slice(0, m.index)
      )
    )
      continue;
    var raw = m[2] || m[3];
    var currency = m[1] || m[4];
    var suffix = /^\s*(usd|eur|mxn|ars|pen|clp|brl|cad|gbp|jpy|chf|aud|cny|uyu|ves|crc|dop)\b/.exec(s.slice(re.lastIndex));
    if (suffix) currency = suffix[1];
    var value = Number(
      raw
        .replace(/[.,](?=\d{1,2}$)/, "#")
        .replace(/[.,]/g, "")
        .replace("#", ".")
    );
    return {
      amount: isFinite(value) ? value : 0,
      currency: { $: "COP", us$: "USD", "€": "EUR", "£": "GBP" }[currency] || currency.toUpperCase(),
      end: re.lastIndex,
    };
  }
  return { amount: 0, currency: "COP", end: 0 };
}

function refKey(ref) {
  return fold(ref).trim().replace(/^\*+/, "");
}

function refScore(left, right) {
  var a = refKey(left),
    b = refKey(right);
  if (!a || !b) return 0;
  if (a === b) return 2;
  if (!/^\d{4,}$/.test(a) || !/^\d{4,}$/.test(b) || (a.length > 4 && b.length > 4)) return 0;
  return a.slice(-4) === b.slice(-4) ? 1 : 0;
}

function resolve(origin, ref, accounts, rules, exact) {
  var other = false,
    general = "",
    score = 0,
    id = "";
  function consider(key, account) {
    var rank = refScore(key, ref);
    if (rank > score) {
      score = rank;
      id = account;
    } else if (rank && rank === score && account !== id) id = "";
  }
  rules.forEach(function (r) {
    if (
      r.origin !== origin ||
      !accounts.some(function (a) {
        return a.id === r.account;
      })
    )
      return;
    if (!r.ref) general = r.account;
    else {
      other = true;
      consider(r.ref, r.account);
    }
  });
  if (score) return id;
  accounts.forEach(function (a) {
    if (Array.isArray(a.refs))
      a.refs.forEach(function (v) {
        consider(v, a.id);
      });
  });
  if (score) return id;
  return exact || (ref && other) ? "" : general || (accounts.length === 1 ? accounts[0].id : "");
}

function movementTime(text, received) {
  var m = /\b(\d{1,2})[/-](\d{1,2})[/-](\d{4})[ ,]+(?:a las? )?(\d{1,2}):(\d{2})(?::(\d{2}))?\b/.exec(text);
  if (!m || +m[4] > 23 || +m[5] > 59 || +m[6] > 59) return received;
  var local = new Date(Date.UTC(+m[3], +m[2] - 1, +m[1], +m[4], +m[5], +m[6] || 0));
  if (local.getUTCDate() !== +m[1] || local.getUTCMonth() + 1 !== +m[2] || local.getUTCFullYear() !== +m[3]) return received;
  var time = local.getTime() + 18000000;
  return time <= received && received - time < 60 * 86400000 ? time : received;
}

function displayName(value) {
  var name = value.replace(/[\s.,:;!?¡¿-]+$/, "").trim();
  if (name === name.toUpperCase())
    name = name.toLowerCase().replace(/(^|\s)\S/g, function (c) {
      return c.toUpperCase();
    });
  return name.slice(0, 80);
}

function merchant(text, end, income, sender) {
  // El título puede repetir el monto antes del nombre que aparece en el texto.
  var before = (income ? /\bde (?:n[oó]mina de )?([^$*]+?) por (?:cop|\$)/i : /\ben ([^$*]+?) por (?:cop|\$)/i).exec(text);
  if (before && !/\d{7}|@/.test(before[1])) return displayName(before[1]);
  var tail = text.slice(end);
  if (end && !/\b(?:en|a|de)\s+/i.test(tail))
    tail = text.slice(0, end).replace(/(?:por |de )?(?:cop\s*)?\$?\s*[\d.,]+$/i, "");
  var m = (income ? /\b(?:en|a|de)\s+/ : /\b(?:en|a)\s+/).exec(fold(tail));
  if (m) {
    var name = tail.slice(m.index + m[0].length);
    var stop = fold(name).search(
      /\b(?:con|el(?= \d)|las(?= \d)|saldo|cupo|disponible|comision|tarjeta|cuenta|desde|por|en (?:tu|su|la) (?:cuenta|producto|bolsillo|deposito)|a las|tel|celular|telefono|hoy|fecha|hora|tu tarjeta|tu cuenta)\b|\*\d|\+?\d[\d -]{6,}\d|\d{1,4}[:\/-]\d|[.;,](?:\s|$)/
    );
    if (stop >= 0) name = name.slice(0, stop);
    name = name.replace(/[ ,.:;-]+$/, "").trim();
    if (name && !/^(la|tu|mi|su)$/i.test(name) && !/[$@]/.test(name)) return displayName(name);
  }
  return ("Aviso de " + sender).slice(0, 80);
}

function parse(b, accounts, rules) {
  accounts = accounts || [];
  rules = rules || [];
  var c = b.choice || {};
  var text = ((b.title || "") + " " + (b.text || "")).replace(/\s+/g, " ").trim();
  var s = fold(text);
  var automatic = !Object.keys(c).length;
  if (automatic && /\b(rechazad[ao]|no fue exitos[ao]|declinad[ao]|fallid[ao]|no se pudo|sin fondos)\b/.test(s))
    return { status: "ignored", reason: "declined" };
  if (
    automatic &&
    (/\b(gastaste .* en \d{4}|fue tu gasto en|tu informe|te pedimos disculpas|cupo aprobado|tu factura vence|recuerda pagar)\b/.test(
      s
    ) ||
      (/\btienes .* disponibles?\b/.test(s) &&
        !/\b(?:compraste|pagaste|transferiste|enviaste|retiraste) (?:por )?(?:cop *\$?|\$) *\d/.test(s)))
  )
    return { status: "ignored", reason: "informative" };
  var time = movementTime(s, b.received_at);
  var cash = money(s);
  var income =
    /\b(recibiste|te enviaron|te transfirieron|te consignaron|consignacion|abono|nomina|devolucion|reverso|reembolso)\b/.test(
      s
    );
  var card = /\b(pago|pagaste)\b.*\btarjeta de credito\b/.test(s) && !/\bcon (?:tu |la )?tarjeta de credito\b/.test(s);
  var send = /\b(enviaste|transferiste)\b/.test(s);
  var expense = send || /\b(compraste|compra|pagaste|pago|retiraste|retiro|debito)\b/.test(s);
  var ref = "",
    dest = "",
    match;
  var source = "", sourceRef = "", ambiguous = false;
  var refs = /\*+\s*(\d{3,})|@[\w.-]+|(?:terminad[ao] en|terminacion|cuenta|tarjeta)\s*[:#-]?\s*(\d{4,})\b/g;
  while ((match = refs.exec(s))) {
    var token = match[1] || match[2] ? "*" + (match[1] || match[2]) : match[0].replace(/\.$/, "");
    if (send && !dest) {
      var own = resolve(b.origin, token, accounts, rules, true);
      if (own && source && own !== source) ambiguous = true;
      if (own && !source) {
        source = own;
        sourceRef = token;
      }
    }
    var before = s.slice(0, match.index);
    if (
      (send || card) &&
      (/\b(?:a|hacia|para)\s+(?:(?:tu|la|mi|otra|cuenta|tarjeta|de|credito|ahorros|terminada|en|numero|nro|no|num|producto|bolsillo|llave|corriente)\.?\s*)*$/.test(before) ||
        (card && /tarjeta de credito\s*$/.test(before)))
    )
      dest = token;
    else ref = token;
  }
  if (ambiguous && !dest) ref = sourceRef;
  var to = dest && resolve(b.origin, dest, accounts, rules, true);
  var type = c.type;
  if (type === undefined) {
    if (card || (send && (to || c.to_account || (ambiguous && !dest)))) type = "transfer";
    else if (income) type = "income";
    else type = expense ? "expense" : "";
  }
  var p = {
    type: type,
    amount: c.amount !== undefined ? c.amount : cash.amount,
    currency: cash.currency,
    description: c.description || merchant(text, cash.end, type === "income", b.sender || "tu banco"),
    ref: ref,
    to_ref: dest,
    date: time ? new Date(time - 18000000).toISOString().slice(0, 10) : "",
    timestamp: time,
    account: c.account || resolve(b.origin, ref, accounts, rules, false),
    to_account: type === "transfer" ? c.to_account || to || "" : "",
  };
  var reason = "";
  if (cash.currency !== "COP" && c.amount === undefined) reason = "currency";
  else if (["income", "expense", "transfer"].indexOf(type) < 0) reason = "type";
  else if (typeof p.amount !== "number" || !isFinite(p.amount) || p.amount <= 0) reason = "amount";
  else if (!p.account) reason = "account";
  else if (type === "transfer" && (!p.to_account || p.to_account === p.account)) reason = "to_account";
  return reason ? { status: "review", reason: reason, parsed: p } : { status: "ready", parsed: p };
}

function first(app, col, filter, params, sort) {
  return app.findRecordsByFilter(col, filter, sort || "", 1, 0, params)[0];
}

function rules(app, owner) {
  return app.findRecordsByFilter("aviso_rules", "owner = {:u}", "origin,ref", 0, 0, { u: owner }).map(function (r) {
    return { origin: r.getString("origin"), ref: r.getString("ref"), account: r.getString("account") };
  });
}

function validOrigin(b) {
  if (!b.owner || typeof b.origin !== "string" || !/^(sms|app):\S/.test(b.origin)) throw new BadRequestError();
}

function owned(app, col, id, owner) {
  if (!first(app, col, "id = {:id} && owner = {:u}", { id: id, u: owner })) throw new BadRequestError();
}

function saveRule(app, b) {
  validOrigin(b);
  var ref = b.ref || "";
  if (/^\d+$/.test(ref)) ref = "*" + ref;
  var rule = first(app, "aviso_rules", "owner = {:u} && origin = {:o} && ref = {:r}", { u: b.owner, o: b.origin, r: ref });
  if (b.account === "") {
    if (rule) app.delete(rule);
    return;
  }
  owned(app, "accounts", b.account, b.owner);
  if (!rule) rule = new Record(app.findCollectionByNameOrId("aviso_rules"));
  rule.set("owner", b.owner);
  rule.set("origin", b.origin);
  rule.set("ref", ref);
  rule.set("account", b.account);
  app.save(rule);
}

function register(app, b) {
  validOrigin(b);
  if (
    (b.dry_run !== true && (typeof b.external_id !== "string" || !b.external_id.trim())) ||
    typeof b.received_at !== "number" ||
    !(b.received_at > 0) ||
    !isFinite(new Date(b.received_at).getTime())
  )
    throw new BadRequestError();
  var result;
  app.runInTransaction(function (tx) {
    result = store(tx, b);
  });
  return result;
}

// Un traslado propio puede generar un aviso de salida y otro de ingreso en la cuenta destino.
function pairTransfer(app, b, p) {
  var incoming = p.type === "income";
  var type = incoming ? "transfer" : "income";
  var account = incoming ? p.account : p.to_account;
  var logs = app.findRecordsByFilter(
    "avisos",
    "owner = {:u} && type = {:t} && amount = {:m} && received_at > {:lo} && received_at < {:hi}" +
      (incoming ? "" : " && account = {:a}"),
    "received_at",
    0,
    0,
    { u: b.owner, t: type, m: p.amount, lo: p.timestamp - 600000, hi: p.timestamp + 600000, a: account }
  );
  for (var i = 0; i < logs.length; i++) {
    var id = logs[i].getString("transaction");
    var tx = first(app, "transactions", "id = {:id} && owner = {:u}", { id: id, u: b.owner });
    if (!tx || tx.getString("type") !== type || tx.getFloat("amount") !== p.amount) continue;
    if (tx.getString(incoming ? "to_account" : "account") !== account) continue;
    if (incoming) {
      if (first(app, "avisos", "transaction = {:id} && type = {:t}", { id: id, t: "income" })) continue;
    } else {
      if (tx.getString("recurring_key")) continue;
      tx.set("type", "transfer");
      tx.set("account", p.account);
      tx.set("to_account", account);
      tx.set("description", p.description);
      tx.set("category", "");
      app.save(tx);
    }
    return id;
  }
  return "";
}

function store(app, b) {
  var u = b.owner,
    c = b.choice || {};
  if (b.dry_run !== true) {
    var params = { u: u, e: b.external_id };
    var filter = "owner = {:u} && external_id = {:e}";
    if (first(app, "ignored_imports", filter, params)) return { status: "ignored", reason: "deleted" };
    var old = first(app, "transactions", filter, params);
    if (old) return { status: "duplicate", transaction: old.id };
    var seen = first(app, "avisos", filter, params);
    if (seen) return { status: "duplicate", transaction: seen.getString("transaction") };
  }

  var accounts = app
    .findRecordsByFilter("accounts", "owner = {:u} && archived = false", "", 0, 0, { u: u })
    .map(function (a) {
      return { id: a.id, refs: JSON.parse(a.getString("refs") || "[]") };
    });
  var result = parse(b, accounts, rules(app, u));
  if (result.status !== "ready" && b.dry_run !== true) return result;
  var p = result.parsed;
  if (!p) return { status: result.status, reason: result.reason, parsed: null };
  if (p.account) owned(app, "accounts", p.account, u);
  if (p.to_account || c.to_account) owned(app, "accounts", p.to_account || c.to_account, u);
  var cat = c.category;
  if (cat === undefined && p.type !== "transfer") {
    var last = first(
      app,
      "transactions",
      "owner = {:u} && description = {:d} && type = {:t}",
      { u: u, d: p.description, t: p.type },
      "-date,-created"
    );
    cat = last && last.getString("category");
  }
  if (cat) owned(app, "categories", cat, u);
  p.category = p.type === "transfer" ? "" : cat || "";
  if (b.dry_run === true) return result;
  if (c.remember) saveRule(app, { owner: u, origin: b.origin, ref: p.ref, account: p.account });

  // Emparejar cada aviso una sola vez por origen conserva dos compras iguales.
  var matches = app.findRecordsByFilter(
    "avisos",
    "owner = {:u} && account = {:a} && type = {:t} && amount = {:m} && origin != {:o} && received_at > {:lo} && received_at < {:hi}",
    "received_at",
    0,
    0,
    { u: u, a: p.account, t: p.type, m: p.amount, o: b.origin, lo: p.timestamp - 600000, hi: p.timestamp + 600000 }
  );
  var id = "";
  for (var i = 0; i < matches.length; i++) {
    var candidate = matches[i].getString("transaction");
    // Por tipo: un traslado puede tener del mismo origen el aviso de salida y el de ingreso.
    if (!first(app, "avisos", "transaction = {:id} && origin = {:o} && type = {:t}", { id: candidate, o: b.origin, t: p.type })) {
      id = candidate;
      break;
    }
  }
  if (!id && (p.type === "income" || p.type === "transfer")) {
    id = pairTransfer(app, b, p);
  }
  var status = id ? "duplicate" : "created";
  if (!id) {
    var tx = new Record(app.findCollectionByNameOrId("transactions"));
    tx.set("owner", u);
    tx.set("external_id", b.external_id);
    tx.set("source", "notificacion");
    tx.set("date", p.date + " 12:00:00.000Z");
    tx.set("type", p.type);
    tx.set("amount", p.amount);
    tx.set("account", p.account);
    tx.set("to_account", p.to_account);
    tx.set("category", p.category);
    tx.set("description", p.description);
    tx.set("notes", "Registrado desde un aviso de " + (b.sender || "tu banco") + ".");
    app.save(tx);
    id = tx.id;
  }
  var log = new Record(app.findCollectionByNameOrId("avisos"));
  log.set("transaction", id);
  log.set("received_at", p.timestamp);
  ["owner", "origin", "external_id"].forEach(function (k) {
    log.set(k, b[k]);
  });
  ["account", "type", "amount"].forEach(function (k) {
    log.set(k, p[k]);
  });
  app.save(log);
  return { status: status, transaction: id };
}

module.exports = { parse: parse, register: register, rules: rules, saveRule: saveRule };
