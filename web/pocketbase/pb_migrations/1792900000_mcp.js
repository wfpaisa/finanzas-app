migrate(
  (app) => {
    const owner = {
      name: "owner",
      type: "relation",
      required: true,
      maxSelect: 1,
      collectionId: app.findCollectionByNameOrId("users").id,
      cascadeDelete: true,
    };
    app.save(
      new Collection({
        type: "base",
        name: "aviso_solicitudes",
        fields: [
          owner,
          { name: "accion", type: "select", required: true, maxSelect: 1, values: ["permitir", "quitar"] },
          { name: "tipo", type: "select", required: true, maxSelect: 1, values: ["app", "sms", "alerta", "excluida"] },
          { name: "valor", type: "text", required: true, max: 300 },
          { name: "created", type: "autodate", onCreate: true },
        ],
        indexes: ["CREATE INDEX idx_solicitudes_owner ON aviso_solicitudes(owner, created)"],
      })
    );
    app.save(
      new Collection({
        type: "base",
        name: "aviso_origenes",
        fields: [owner, { name: "items", type: "json", maxSize: 100000 }],
        indexes: ["CREATE UNIQUE INDEX idx_origenes_owner ON aviso_origenes(owner)"],
      })
    );
  },
  (app) => {
    for (const col of ["aviso_solicitudes", "aviso_origenes"]) app.delete(app.findCollectionByNameOrId(col));
  }
);
