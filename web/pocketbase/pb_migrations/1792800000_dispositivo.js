migrate(
  (app) => {
    const accounts = app.findCollectionByNameOrId("accounts");
    accounts.fields.add(new JSONField({ name: "refs", maxSize: 4000 }));
    app.save(accounts);
    const tx = app.findCollectionByNameOrId("transactions");
    const source = tx.fields.getByName("source");
    source.values = source.values.concat(["notificacion"]);
    app.save(tx);

    const relation = (name, collection) => ({
      name,
      type: "relation",
      required: true,
      maxSelect: 1,
      cascadeDelete: true,
      collectionId: app.findCollectionByNameOrId(collection).id,
    });
    const common = [
      relation("owner", "users"),
      relation("account", "accounts"),
      { name: "origin", type: "text", required: true, max: 300 },
      { name: "created", type: "autodate", onCreate: true },
    ];
    app.save(
      new Collection({
        type: "base",
        name: "aviso_rules",
        fields: common.concat([{ name: "ref", type: "text", max: 100 }]),
        indexes: ["CREATE UNIQUE INDEX idx_aviso_rule ON aviso_rules (owner, origin, ref)"],
      }),
    );
    app.save(
      new Collection({
        type: "base",
        name: "avisos",
        fields: common.concat([
          relation("transaction", "transactions"),
          { name: "external_id", type: "text", required: true, max: 200 },
          { name: "received_at", type: "number", required: true, onlyInt: true },
          { name: "type", type: "select", required: true, values: ["income", "expense", "transfer"], maxSelect: 1 },
          { name: "amount", type: "number", required: true },
        ]),
        indexes: [
          "CREATE UNIQUE INDEX idx_aviso_ext ON avisos (owner, external_id)",
          "CREATE UNIQUE INDEX idx_aviso_pair ON avisos ([transaction], origin)",
          "CREATE INDEX idx_aviso_match ON avisos (owner, account, type, amount, received_at)",
        ],
      }),
    );

    const settings = app.settings();
    app.db().newQuery("CREATE TABLE _antes_dispositivo (cron TEXT, limits_json TEXT)").execute();
    app
      .db()
      .newQuery("INSERT INTO _antes_dispositivo VALUES ({:cron}, {:limits})")
      .bind({ cron: settings.backups.cron, limits: JSON.stringify(settings.rateLimits) })
      .execute();
    settings.backups.cron = "";
    settings.rateLimits.enabled = true;
    settings.rateLimits.rules = [
      "*:auth",
      "/api/finanzas/invite/",
      "POST /api/finanzas/setup",
      "POST /api/finanzas/invitations",
      "POST /api/finanzas/invitations/",
    ].map((label) => ({ label, duration: 60, maxRequests: 10 }));
    app.save(settings);
  },
  (app) => {
    const previous = new DynamicModel({ cron: "", limits_json: "" });
    app.db().newQuery("SELECT * FROM _antes_dispositivo").one(previous);
    const settings = app.settings();
    settings.backups.cron = previous.cron;
    const limits = JSON.parse(previous.limits_json);
    settings.rateLimits.enabled = limits.enabled;
    settings.rateLimits.rules = limits.rules;
    app.save(settings);
    app.db().newQuery("DROP TABLE _antes_dispositivo").execute();
    for (const name of ["avisos", "aviso_rules"]) app.delete(app.findCollectionByNameOrId(name));
    const accounts = app.findCollectionByNameOrId("accounts");
    accounts.fields.removeByName("refs");
    app.save(accounts);
    const tx = app.findCollectionByNameOrId("transactions");
    const source = tx.fields.getByName("source");
    app.db().newQuery("UPDATE transactions SET source = '' WHERE source = 'notificacion'").execute();
    source.values = source.values.filter((v) => v !== "notificacion");
    app.save(tx);
  },
);
