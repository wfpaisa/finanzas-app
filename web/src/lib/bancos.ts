export interface Banco {
  nombre: string;
  paquete: string;
  sms?: string;
}

export const BANCOS: readonly Banco[] = [
  { nombre: "Bancolombia", paquete: "co.com.bancolombia.personas.superapp", sms: "Bancolombia:" },
  { nombre: "Nequi", paquete: "com.nequi.MobileApp" },
  { nombre: "Nubank", paquete: "com.nu.production" },
  { nombre: "Bold", paquete: "co.bold", sms: "BoldCF:" },
];

export const ALERTAS_SUGERIDAS = ["Pagaste", "Recibiste", "Transferiste", "Compraste"] as const;
