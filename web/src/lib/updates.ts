type Update = { automatica: boolean; disponible: { version: string } | null };

/** Se avisa de una versión nueva si la búsqueda al abrir está activa y ese aviso no se ha cerrado. */
export const shouldWarn = (update: Update | undefined, dismissed: string) =>
  !!update?.automatica && !!update.disponible && update.disponible.version !== dismissed;
