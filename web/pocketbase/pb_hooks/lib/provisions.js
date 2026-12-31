/**
 * Provisiones: lo que se aparta mes a mes para un gasto recurrente (el
 * predial, el SOAT) es un ahorro de tipo "provision" unido al recurrente
 * (`recurring.saving`). Al pagarlo, lo apartado se libera: un retiro por cada
 * cuenta que tenía algo reservado, con la marca `pay:<marca del pago>` (y
 * `@2`, `@3`… en las demás cuentas). Si se paga más, lo demás salió de la
 * plata libre; si se paga menos, lo que sobra queda libre. Al borrar el pago,
 * los retiros se borran y lo apartado vuelve.
 */

/**
 * La marca de pago de un movimiento: la que puso la app (`external_id`) o la
 * de un movimiento que ya existía y se unió al programado (`recurring_key`).
 */
function keyOf(tx) {
  var ext = tx.getString("external_id");
  return tx.getString("recurring_key") || (ext.indexOf("rec:") === 0 ? ext : "");
}

/** El recurrente de un movimiento marcado (`rec:<id>:…`), si tiene provisión. */
function provisionOf(app, tx) {
  var ext = keyOf(tx);
  if (ext.indexOf("rec:") !== 0) return null;
  var id = ext.split(":")[1];
  try {
    var r = app.findRecordById("recurring", id);
    if (!r.getString("saving") || r.getString("owner") !== tx.getString("owner")) return null;
    return r;
  } catch (_) {
    return null;
  }
}

/** Pagado: libera todo lo apartado. No hace nada si no hay provisión, nada apartado o ya se liberó. */
function onPaid(app, tx) {
  var r = provisionOf(app, tx);
  if (!r) return null;
  var saving = r.getString("saving");
  var key = "pay:" + keyOf(tx);
  var first = null;
  app.runInTransaction(function (db) {
    var list = db.findRecordsByFilter("saving_movements", "saving = {:s}", "", 0, 0, { s: saving });
    var balances = Object.create(null);
    var total = 0;
    for (var i = 0; i < list.length; i++) {
      if (list[i].getString("external_id") === key) return;
      var account = list[i].getString("account");
      var amount = list[i].getFloat("amount");
      balances[account] = (balances[account] || 0) + amount;
      total += amount;
    }
    if (Math.round(total) <= 0) return;
    var count = 0;
    // El pago puede salir de una cuenta distinta de las que tienen la reserva.
    Object.keys(balances).forEach(function (id) {
      // Los centavos que dejan las sumas con decimales no son una reserva.
      if (Math.abs(balances[id]) < 0.005) return;
      var mv = new Record(db.findCollectionByNameOrId("saving_movements"));
      mv.set("saving", saving);
      if (id) mv.set("account", id);
      mv.set("created_by", tx.getString("owner"));
      mv.set("amount", -balances[id]);
      mv.set("date", tx.getString("date") || new Date().toISOString());
      mv.set("note", "Pago de " + r.getString("name"));
      count++;
      mv.set("external_id", count === 1 ? key : key + "@" + count);
      db.save(mv);
      if (!first) first = mv;
    });
  });
  return first;
}

/** El pago se borró o se desmarcó: lo apartado vuelve. `key`: la marca que tenía, si ya se la quitaron. */
function onUnpaid(app, tx, key) {
  var ext = key || keyOf(tx);
  if (ext.indexOf("rec:") !== 0) return;
  app.runInTransaction(function (db) {
    var list = db.findRecordsByFilter("saving_movements", "(external_id = {:k} || external_id ~ {:prefix}) && created_by = {:u}", "", 0, 0, {
      k: "pay:" + ext,
      prefix: "pay:" + ext + "@%",
      u: tx.getString("owner"),
    });
    for (var i = 0; i < list.length; i++) db.delete(list[i]);
  });
}

module.exports = { onPaid: onPaid, onUnpaid: onUnpaid };
