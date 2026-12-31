export interface Copy {
  id: string;
  nombre: string;
  fecha?: number | string;
  createdTime?: string;
  size?: number | string;
  tamano?: number;
  bytes?: number;
}

export function copyDate(copy:Copy) {
  const parts = /^finanzas-(\d{4}-\d{2}-\d{2})(?:-(\d{2})(\d{2}))?\./.exec(copy.nombre);
  const timestamp = copy.fecha ?? copy.createdTime;
  const date = new Date(timestamp ?? (parts ? parts[1]+"T"+(parts[2] || "00")+":"+(parts[3] || "00") : ""));
  if (!Number.isFinite(date.getTime())) return "Fecha no disponible";
  return date.toLocaleString("es-CO",{ dateStyle:"medium", timeStyle:timestamp || parts?.[2] ? "short" : undefined });
}

export function copySize(copy:Copy) {
  const bytes = Number(copy.bytes ?? copy.tamano ?? copy.size);
  if (!Number.isFinite(bytes) || bytes < 0) return "";
  const index = Math.min(3, Math.max(0, Math.floor(Math.log2(bytes || 1)/10)));
  return (bytes / 1024**index).toLocaleString("es-CO",{maximumFractionDigits:1}) + " " + ["B","KB","MB","GB"][index];
}

export function passwordError(password:string, confirmation:string) {
  if (password.length < 8) return "Escribe una clave de al menos 8 caracteres.";
  return password === confirmation ? "" : "Las claves no coinciden. Revisa la confirmación.";
}
