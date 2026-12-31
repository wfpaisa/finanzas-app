migrate(
  (app) => {
    app.db().newQuery(
      "CREATE TABLE _finanzas_automatico (owner TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE, fecha TEXT NOT NULL)"
    ).execute();
  },
  (app) => {
    app.db().newQuery("DROP TABLE _finanzas_automatico").execute();
  }
);
