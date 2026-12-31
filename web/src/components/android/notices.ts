import type { Transaction } from "../../lib/types";

export interface Parsed {
  type?: string;
  amount?: number;
  account?: string;
  to_account?: string;
  category?: string;
  description?: string;
  currency?: string;
}
export interface Notice extends Parsed {
  id: number;
  origin: string;
  sender?: string;
  title?: string;
  text: string;
  receivedAt: number;
  status?: string;
  parsed?: Parsed;
  reason?: string;
  transaction?: string | Transaction;
}
export interface Visible {
  clave: string;
  titulo: string;
  texto: string;
  nombre?: string;
}
export const reasons: Record<string, string> = {
  no_amount: "El aviso no incluye un monto reconocible.",
  has_link: "El SMS contiene un enlace.",
  advertising: "El aviso parece publicidad.",
  sender_not_allowed: "El SMS no llegó de un número corto.",
  prefix_not_allowed: "El inicio del SMS no coincide con un banco permitido.",
  app_not_allowed: "La app no está en la lista de bancos permitidos.",
  alert_match: "El aviso contiene una palabra de alerta y viene de un origen sin configurar.",
  account: "Elige la cuenta del movimiento.",
  to_account: "Elige la cuenta de destino.",
  type: "Indica qué tipo de movimiento hiciste.",
  amount: "Confirma el monto del movimiento.",
  currency: "El aviso usa otra moneda. Ingresa el monto en pesos.",
  declined: "El banco rechazó la operación.",
  informative: "El aviso parece informativo.",
  deleted: "Ya eliminaste este movimiento.",
  duplicate: "Este movimiento parece repetido.",
  manual: "Descartaste este aviso.",
  verification_code: "El aviso contenía un código de verificación. Finanzas no guardó el texto.",
};
