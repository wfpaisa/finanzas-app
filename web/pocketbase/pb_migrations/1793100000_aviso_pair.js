migrate(
  (app) => {
    const avisos = app.findCollectionByNameOrId("avisos");
    avisos.removeIndex("idx_aviso_pair");
    avisos.addIndex("idx_aviso_pair", true, "[transaction], origin, type", "");
    app.save(avisos);
  },
  (app) => {
    const avisos = app.findCollectionByNameOrId("avisos");
    avisos.removeIndex("idx_aviso_pair");
    // El índice anterior solo admite un aviso por origen. Se conserva el del traslado.
    app.db().newQuery(
      "DELETE FROM avisos WHERE type = 'income' AND EXISTS (" +
        "SELECT 1 FROM avisos t WHERE t.[transaction] = avisos.[transaction] AND t.origin = avisos.origin AND t.type = 'transfer')"
    ).execute();
    avisos.addIndex("idx_aviso_pair", true, "[transaction], origin", "");
    app.save(avisos);
  },
);
