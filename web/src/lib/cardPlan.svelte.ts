/**
 * Lo de las tarjetas de crédito en el plan de un mes, al día: carga los gastos
 * con tarjeta y los pagos a las tarjetas del mes, y los junta con la deuda de
 * hoy (ver `cardPlan`). Se llama al crear el componente que lo muestra.
 */
import { cardDebt, cardMovement, cardPlan, isCard, type CardExpense } from "./cards";
import { monthRange, today } from "./finance";
import { notify } from "./notify.svelte";
import { overlay } from "./outbox";
import { cachedList, offline } from "./offline.svelte";
import { pb } from "./pb.svelte";
import { store } from "./store.svelte";
import type { Transaction } from "./types";

type Row = Pick<Transaction, "id" | "date" | "type" | "amount" | "account" | "to_account" | "external_id" | "recurring_key">;

export function useCardPlan(ym: () => string) {
  const thisYm = today().slice(0, 7);
  let serverRows = $state<Row[]>([]);
  const cards = $derived(store.activeAccounts.filter(isCard).map((a) => a.id));

  $effect(() => {
    void store.txVersion;
    const month = ym();
    const ids = cards;
    if (!ids.length) {
      serverRows = [];
      return;
    }
    let alive = true;
    const [from, to] = monthRange(month);
    const params: Record<string, string> = { from, to };
    ids.forEach((id, i) => (params[`a${i}`] = id));
    const any = (field: string) => `(${ids.map((_, i) => `${field} = {:a${i}}`).join(" || ")})`;
    const filter = pb.filter(
      `date >= {:from} && date < {:to} && ((type = "expense" && ${any("account")}) || (type = "transfer" && ${any("to_account")}))`,
      params,
    );
    cachedList<Row>(
      `cards-month-v2:${month}`,
      () =>
        pb
          .collection("transactions")
          .getFullList<Row>({
            filter,
            fields: "id,date,type,amount,account,to_account,external_id,recurring_key",
            batch: 500,
          }),
      (rows) => alive && (serverRows = rows),
    ).catch(notify.fail);
    return () => (alive = false);
  });

  const card = $derived(new Set(cards));
  const rows = $derived(overlay("transactions", serverRows, offline.forTotals, (t) => cardMovement(t, ym(), card)));
  const keyOf = (t: Row) => t.recurring_key || t.external_id || "";
  // Las transferencias para un pago ya están en los pagos programados.
  const planned = $derived(new Set(store.recurring.filter((r) => r.kind === "transfer" && r.for_payment).map((r) => r.id)));
  const expenses = $derived<CardExpense[]>(rows
    .filter((t) => t.type === "expense")
    .map((t) => ({ amount: t.amount, programmed: keyOf(t).startsWith("rec:") })));
  const paid = $derived(rows
    .filter((t) => t.type === "transfer" && !card.has(t.account) && !planned.has(keyOf(t).split(":")[1] ?? ""))
    .reduce((sum, t) => sum + t.amount, 0));

  const debt = $derived(cardDebt(store.accounts, (id) => store.balance(id)));
  const plan = $derived(cardPlan(ym(), thisYm, debt, expenses, paid));
  return {
    get current() {
      return plan;
    },
    /** Si hay tarjetas de crédito activas. */
    get any() {
      return cards.length > 0;
    },
  };
}
