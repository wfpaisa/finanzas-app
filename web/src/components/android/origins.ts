import { BANCOS } from "../../lib/bancos";

export type Source = { tipo: "app" | "sms" | "alerta" | "excluida"; valor: string; account?: string };
export type Bank = { nombre: string; sources: Source[]; enabled: boolean; account: string };
export type Rule = { origin: string; ref: string; account: string };
export type App = { paquete: string; nombre: string; icono?: string };
export const origin = (s: Source) =>
  s.tipo === "sms" ? "sms:" + s.valor.trim().replace(/:+$/, "").trim() + ":" : s.tipo + ":" + s.valor;
export const rows = <T>(data: T[] | { items: T[] }) => (Array.isArray(data) ? data : data.items);

export function banks(apps: App[], saved: Source[], rules: Rule[], fallback: string) {
  const result: Bank[] = [];
  const used = new Set<string>();
  function add(nombre: string, sources: Source[]) {
    const keys = sources.map(origin);
    keys.forEach((key) => used.add(key));
    const match = saved.find((s) => keys.includes(origin(s)));
    const account = rules.find((r) => !r.ref && keys.includes(r.origin))?.account;
    result.push({
      nombre,
      sources,
      enabled: !!match || !saved.length,
      account: account || match?.account || fallback,
    });
  }
  for (const b of BANCOS) {
    const sources: Source[] = [{ tipo: "app", valor: b.paquete }];
    if (b.sms) sources.push({ tipo: "sms", valor: b.sms });
    if (
      apps.some((a) => a.paquete === b.paquete) ||
      saved.some((s) => sources.some((x) => origin(x) === origin(s)))
    )
      add(b.nombre, sources);
  }
  for (const s of saved) {
    if ((s.tipo === "app" || s.tipo === "sms") && !used.has(origin(s)))
      add(apps.find((a) => a.paquete === s.valor)?.nombre || s.valor.replace(/:+$/, ""), [s]);
  }
  return result;
}

export function importLines(text: string) {
  return text
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((line) => /^(app|prefijo|alerta|excluir):\s*\S/.test(line))
    .join("\n");
}

type AccountOption = {id:string; name:string; bank?:string};
const fold = (name:string) => name.toLocaleLowerCase("es").normalize("NFD").replace(/[\p{M}\s:]/gu,"");

export function matchingAccount(accounts: readonly AccountOption[], name:string) {
  const key = fold(name);
  return accounts.find(a => fold(a.name) === key)?.id ||
    accounts.find(a => a.bank && fold(a.bank) === key)?.id || "";
}

export async function ensureAccounts(selected:Bank[], existing:readonly AccountOption[], create:(name:string)=>Promise<AccountOption>) {
  const known = [...existing];
  for (const bank of selected) {
    if (bank.account && known.some(a => a.id === bank.account)) continue;
    bank.account = matchingAccount(known,bank.nombre);
    if (!bank.account) {
      const account = await create(bank.nombre);
      known.push(account);
      bank.account = account.id;
    }
  }
}

export const requiresSms = (selected:Bank[]) => selected.some(b => b.sources.every(s => s.tipo === "sms"));
