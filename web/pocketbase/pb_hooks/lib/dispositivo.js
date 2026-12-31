function local(addr) {
  return /^(?:127(?:\.\d{1,3}){3}|\[::1\]|\[::ffff:127(?:\.\d{1,3}){3}\]):\d+$/.test(addr);
}

function admin(path, method) {
  return (
    /^\/(?:_(?:\/|$)|api\/(?:collections\/_superusers(?:\/|$)|backups|settings|logs))/.test(path) ||
    (method === "POST" && /^\/api\/finanzas\/setup\/?$/.test(path))
  );
}

function key(e) {
  var secret = $os.getenv("FINANZAS_DEVICE_KEY");
  if (!secret) throw new NotFoundError();
  if (!local(e.request.remoteAddr) || !$security.equal(secret, e.request.header.get("X-Finanzas-Dispositivo")))
    throw new ForbiddenError();
  return secret;
}

function handle(e, action) {
  var secret = key(e);
  var query = e.request.url.query();
  if (action === "hola") return { firma: $security.hs256(query.get("nonce"), secret) };
  if (action === "respaldo") {
    var name = "finanzas-" + new Date().toISOString().replace(/[:.]/g, "-") + ".zip";
    e.app.createBackup(e.request.context(), name);
    return { name: name };
  }
  if (action === "automatico") {
    var s = require(__hooks + "/lib/scheduler.js");
    return s.run(e.app, "");
  }
  if (action === "solicitudes") {
    var pending = e.app.findRecordsByFilter("aviso_solicitudes", "owner = {:u}", "created", 0, 0, { u: query.get("owner") });
    return {
      items: pending.map(function (r) {
        return { id: r.id, accion: r.getString("accion"), tipo: r.getString("tipo"), valor: r.getString("valor") };
      }),
    };
  }
  var a = require(__hooks + "/lib/avisos.js");
  if (e.request.method === "GET") return { items: a.rules(e.app, query.get("owner")) };
  var body = e.requestInfo().body || {};
  if (action === "solicitudes/aplicadas" || action === "origenes") {
    e.app.runInTransaction(function (tx) {
      if (action === "origenes") {
        if (!body.owner || !Array.isArray(body.items)) throw new BadRequestError();
        var rec =
          tx.findRecordsByFilter("aviso_origenes", "owner = {:u}", "", 1, 0, { u: body.owner })[0] ||
          new Record(tx.findCollectionByNameOrId("aviso_origenes"));
        rec.set("owner", body.owner);
        rec.set("items", body.items);
        tx.save(rec);
      } else {
        if (!Array.isArray(body.ids)) throw new BadRequestError();
        body.ids.forEach(function (id) {
          var row = tx.findRecordsByFilter("aviso_solicitudes", "id = {:id}", "", 1, 0, { id: id })[0];
          if (row) tx.delete(row);
        });
      }
    });
    return { ok: true };
  }
  if (action === "aviso") return a.register(e.app, body);
  e.app.runInTransaction(function (tx) {
    a.saveRule(tx, body);
  });
  return { items: a.rules(e.app, body.owner) };
}

module.exports = { local: local, admin: admin, handle: handle };
