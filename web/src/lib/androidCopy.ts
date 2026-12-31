/** Las copias de seguridad de Android se restauran en el celular; aquí no se importan. */
export function rejectAndroidCopy(entries: string[], text = "") {
  const locked = text.startsWith("FINZ01");
  if (locked || entries.includes("data.db"))
    throw new Error(
      `Este archivo es una copia de seguridad de Android${locked ? " con clave" : ""}. Ábrelo en el celular con «Restaurar copia desde un archivo».`,
    );
}
