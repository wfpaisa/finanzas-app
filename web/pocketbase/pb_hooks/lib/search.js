/**
 * Buscar movimientos como en la app: por texto y con filtros que se combinan.
 *
 * Los filtros de PocketBase (`~`) distinguen tildes y mayúsculas fuera del
 * ASCII ("notificacion" no encuentra "notificación"), no miran el nombre de la
 * cuenta ni las etiquetas que hereda la categoría. Aquí el texto se compara sin
 * tildes ni mayúsculas, palabra por palabra, en todo lo que tiene el movimiento.
 *
 * `GET /api/finanzas/buscar?q=…&type=…&from=…` (ver `parse` para los demás).
 */

var MAX_LIMIT = 1000;
var TYPES = ["income", "expense", "transfer"];

/** Sin tildes, sin mayúsculas y con los espacios de sobra quitados. */
function fold(s) {
  return String(s == null ? "" : s)
    .toLowerCase()
    .replace(/[áàäâã]/g, "a")
    .replace(/[éèëê]/g, "e")
    .replace(/[íìïî]/g, "i")
    .replace(/[óòöôõ]/g, "o")
    .replace(/[úùüû]/g, "u")
    .replace(/ñ/g, "n")
    .replace(/ç/g, "c")
    .replace(/\s+/g, " ")
    .trim();
}

/** "a, b ,c" → ["a", "b", "c"]. */
function list(raw) {
  return String(raw || "")
    .split(",")
    .map(function (x) {
      return x.trim();
    })
    .filter(Boolean);
}

/** "si" / "no" / "" → true / false / null. */
function yesNo(raw, name) {
  var v = fold(raw);
  if (!v) return null;
  if (v === "si" || v === "true" || v === "1") return true;
  if (v === "no" || v === "false" || v === "0") return false;
  throw new BadRequestError("`" + name + "` va como si o no.");
}

function day(raw, name) {
  var v = String(raw || "").trim();
  if (!v) return "";
  if (!/^\d{4}-\d{2}-\d{2}$/.test(v)) throw new BadRequestError("`" + name + "` va como AAAA-MM-DD, por ejemplo 2026-09-15.");
  return v;
}

function num(raw, name) {
  var v = String(raw || "").trim();
  if (!v) return null;
  var n = Number(v.replace(/[$\s.]/g, "").replace(",", "."));
  if (!isFinite(n)) throw new BadRequestError("`" + name + "` va como un número sin separadores, por ejemplo 125000.");
  return n;
}

/** Lee la consulta de la URL. */
function parse(q) {
  var get = function (k) {
    return String(q.get(k) || "");
  };
  var types = list(get("type"));
  for (var i = 0; i < types.length; i++)
    if (TYPES.indexOf(types[i]) < 0) throw new BadRequestError("`type` va como income, expense o transfer (o varios separados por coma).");
  var sort = get("sort") || "-date";
  if (["date", "-date", "amount", "-amount"].indexOf(sort) < 0) throw new BadRequestError("`sort` va como date, -date, amount o -amount.");
  var limit = Number(get("limit") || 100);
  var page = Number(get("page") || 1);
  if (!(limit >= 1)) limit = 100;
  if (!(page >= 1)) page = 1;
  return {
    q: get("q"),
    types: types,
    accounts: list(get("account")),
    categories: list(get("category")),
    tags: list(get("tag")),
    sources: list(get("source")),
    from: day(get("from"), "from"),
    to: day(get("to"), "to"),
    min: num(get("min"), "min"),
    max: num(get("max"), "max"),
    notes: yesNo(get("notes"), "notes"),
    attachments: yesNo(get("attachments"), "attachments"),
    sort: sort,
    limit: Math.min(Math.floor(limit), MAX_LIMIT),
    page: Math.floor(page),
  };
}

function jsonList(rec, field) {
  try {
    var v = JSON.parse(rec.getString(field) || "[]");
    return Array.isArray(v) ? v.map(String) : [];
  } catch (_) {
    return [];
  }
}

/**
 * Los ids que corresponden a lo pedido: cada valor puede ser un id o parte de
 * un nombre ("bancolombia", "mercado"), sin tildes ni mayúsculas.
 */
function resolve(values, byId) {
  var out = {};
  for (var i = 0; i < values.length; i++) {
    var v = values[i];
    if (byId[v]) {
      out[v] = true;
      continue;
    }
    var f = fold(v);
    var found = false;
    for (var id in byId) {
      if (fold(byId[id].name).indexOf(f) >= 0) {
        out[id] = true;
        found = true;
      }
    }
    if (!found) throw new BadRequestError("No hay ninguna cuenta ni categoría que se llame «" + v + "». Revisa el nombre o usa su id.");
  }
  return out;
}

/** Si lo buscado es un monto ("15000", "$15.000"): si el del movimiento empieza así. */
function amountMatches(amount, word) {
  var w = word.replace(/[$\s]/g, "");
  if (!/^\d[\d.,]*$/.test(w)) return false;
  return String(Math.round(Math.abs(amount))).indexOf(w.replace(/[.,]/g, "")) === 0;
}

function search(app, userId, query) {
  var o = parse(query);

  var accounts = {};
  var accs = app.findRecordsByFilter("accounts", "owner = {:u}", "", 0, 0, { u: userId });
  for (var i = 0; i < accs.length; i++) accounts[accs[i].id] = { id: accs[i].id, name: accs[i].getString("name") };
  var categories = {};
  var cats = app.findRecordsByFilter("categories", "owner = {:u}", "", 0, 0, { u: userId });
  for (var j = 0; j < cats.length; j++)
    categories[cats[j].id] = { id: cats[j].id, name: cats[j].getString("name"), tags: jsonList(cats[j], "tags") };

  var wantAcc = o.accounts.length ? resolve(o.accounts, accounts) : null;
  var noCategory = false;
  var catValues = o.categories.filter(function (c) {
    if (fold(c) === "none" || fold(c) === "sin categoria") noCategory = true;
    else return true;
    return false;
  });
  var wantCat = catValues.length ? resolve(catValues, categories) : null;
  var wantTags = o.tags.map(function (t) {
    return fold(t).replace(/^#/, "");
  });
  var wantSources = o.sources.map(function (s) { return fold(s) === "aviso del banco" ? "notificacion" : fold(s); });
  var words = fold(o.q).split(" ").filter(Boolean);

  // Lo que el servidor filtra bien va en la consulta; lo demás, aquí.
  var parts = ["owner = {:u}"];
  var params = { u: userId };
  if (o.from) {
    parts.push("date >= {:from}");
    params.from = o.from + " 00:00:00.000Z";
  }
  if (o.to) {
    parts.push("date <= {:to}");
    params.to = o.to + " 23:59:59.999Z";
  }
  var all = app.findRecordsByFilter("transactions", parts.join(" && "), "-date,-created", 0, 0, params);

  var hits = [];
  for (var k = 0; k < all.length; k++) {
    var r = all[k];
    var type = r.getString("type");
    var amount = r.getFloat("amount");
    var acc = r.getString("account");
    var to = r.getString("to_account");
    var catId = r.getString("category");
    var cat = categories[catId];
    var own = jsonList(r, "tags");
    var inherited = cat ? cat.tags : [];
    var tags = own.concat(
      inherited.filter(function (t) {
        return own.indexOf(t) < 0;
      }),
    );
    var notes = r.getString("notes");
    var files = jsonList(r, "attachments");
    var source = r.getString("source");

    if (o.types.length && o.types.indexOf(type) < 0) continue;
    if (wantAcc && !wantAcc[acc] && !(to && wantAcc[to])) continue;
    if ((wantCat || noCategory) && !((wantCat && wantCat[catId]) || (noCategory && !catId && type !== "transfer"))) continue;
    if (o.min !== null && amount < o.min) continue;
    if (o.max !== null && amount > o.max) continue;
    if (o.notes !== null && !!notes.trim() !== o.notes) continue;
    if (o.attachments !== null && !!files.length !== o.attachments) continue;
    if (wantSources.length && wantSources.indexOf(fold(source)) < 0) continue;
    if (wantTags.length) {
      var folded = tags.map(fold);
      var anyTag = wantTags.some(function (t) {
        return folded.indexOf(t) >= 0;
      });
      if (!anyTag) continue;
    }
    if (words.length) {
      var hay = fold(
        [
          r.getString("description"),
          notes,
          cat ? cat.name : "",
          accounts[acc] ? accounts[acc].name : "",
          accounts[to] ? accounts[to].name : "",
          tags.join(" "),
          source,
          source === "notificacion" ? "Aviso del banco" : "",
          r.getString("external_id"),
          r.getString("recurring_key"),
        ].join(" \n "),
      );
      var all_ = true;
      for (var w = 0; w < words.length; w++) {
        if (hay.indexOf(words[w]) < 0 && !amountMatches(amount, words[w])) {
          all_ = false;
          break;
        }
      }
      if (!all_) continue;
    }

    hits.push({
      id: r.id,
      date: r.getString("date").slice(0, 10),
      type: type,
      amount: amount,
      description: r.getString("description"),
      notes: notes,
      tags: own,
      category_tags: inherited,
      category: cat ? { id: cat.id, name: cat.name } : null,
      account: accounts[acc] || null,
      to_account: to ? accounts[to] || { id: to, name: "" } : null,
      source: source,
      external_id: r.getString("external_id"),
      recurring_key: r.getString("recurring_key"),
      attachments: files.length,
      created: r.getString("created"),
    });
  }

  if (o.sort === "amount") hits.sort(function (a, b) { return a.amount - b.amount; });
  if (o.sort === "-amount") hits.sort(function (a, b) { return b.amount - a.amount; });
  if (o.sort === "date") hits.reverse();

  var sums = { income: 0, expense: 0, transfer: 0 };
  for (var h = 0; h < hits.length; h++) sums[hits[h].type] += hits[h].amount;

  var start = (o.page - 1) * o.limit;
  return {
    items: hits.slice(start, start + o.limit),
    page: o.page,
    perPage: o.limit,
    totalItems: hits.length,
    totalPages: Math.max(1, Math.ceil(hits.length / o.limit)),
    sums: sums,
  };
}

module.exports = { search: search, fold: fold };
