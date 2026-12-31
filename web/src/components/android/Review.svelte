<script lang="ts">
  import { untrack } from "svelte";
  import { call } from "../../lib/android.svelte";
  import { store } from "../../lib/store.svelte";
  import { TX_TYPES } from "../../lib/labels";
  import { Button, Input, Select } from "../ui";
  import Sheet from "./Sheet.svelte";
  import { reasons, type Notice } from "./notices";

  let {
    notice,
    discarded,
    close,
    done,
  }: {
    notice: Notice;
    discarded: boolean;
    close: () => void;
    done: () => void;
  } = $props();
  const p = untrack(() => notice.parsed ?? notice);
  let type = $state(p.type || "");
  let amount = $state(untrack(() => (notice.reason === "currency" ? undefined : p.amount)));
  let account = $state(p.account || "");
  let to = $state(p.to_account || "");
  let category = $state(p.category || "");
  let description = $state(p.description || "");
  let remember = $state(false);
  let busy = $state(false);
  let error = $state("");
  const reason = $derived(notice.reason?.toLowerCase() ?? "");
  async function submit(action: string) {
    busy = true;
    error = "";
    try {
      const choice =
        action === "resolver"
          ? {
              type,
              amount,
              account,
              description,
              remember,
              category: type === "transfer" ? "" : category,
              to_account: type === "transfer" ? to : "",
            }
          : undefined;
      await call("avisos." + action, { id: notice.id, choice });
      done();
    } catch (e) {
      error = (e as Error).message;
    } finally {
      busy = false;
    }
  }
</script>

<Sheet title={discarded ? "Aviso descartado" : "Revisar aviso"} close={() => !busy && close()}>
  <strong>{notice.title || notice.sender || notice.origin}</strong>
  <p>{notice.text}</p>
  <p>
    {reasons[reason] ||
      (discarded
        ? "Finanzas no identificó un movimiento en el aviso."
        : "Confirma los datos antes de registrar el movimiento.")}
  </p>
  {#if error}<p role="alert">{error}</p>{/if}
  {#if discarded}
    {#if notice.text && reason !== "verification_code"}
      <p>El aviso volverá a «Por revisar» para que confirmes los datos.</p>
      <Button variant="secondary" loading={busy} onclick={() => submit("recuperar")}>
        Registrar de todos modos
      </Button>
    {/if}
  {:else}
    {#if notice.status === "ERROR"}
      <p>No se pudo registrar el aviso. Inténtalo de nuevo o completa los datos.</p>
      <Button disabled={busy} onclick={() => submit("reintentar")}>Reintentar el registro</Button>
    {/if}
    <form
      class="fields"
      onsubmit={(e) => {
        e.preventDefault();
        void submit("resolver");
      }}
    >
      <label>
        Tipo de movimiento
        <Select bind:value={type} required onchange={() => (category = "")}>
          <option value="">Elige el tipo</option>
          {#each TX_TYPES as t}<option value={t.id}>{t.label}</option>{/each}
        </Select>
      </label>
      <label>
        Monto en pesos
        <input
          class="input-form-control field-control"
          type="number"
          inputmode="decimal"
          min="0.01"
          step="0.01"
          required
          bind:value={amount}
        />
      </label>
      <label>
        {type === "transfer" ? "Cuenta de origen" : "Cuenta"}
        <Select required bind:value={account}>
          <option value="">Elige una cuenta</option>
          {#each store.activeAccounts as a}<option value={a.id}>{a.name}</option>{/each}
        </Select>
      </label>
      {#if type === "transfer"}
        <label>
          Cuenta de destino
          <Select required bind:value={to}>
            <option value="">Elige otra cuenta</option>
            {#each store.activeAccounts as a}<option disabled={a.id === account} value={a.id}>
                {a.name}
              </option>{/each}
          </Select>
        </label>
        {#if account && to === account}<p role="alert">Elige una cuenta de destino distinta.</p>{/if}
      {:else}
        <label>
          Categoría
          <Select bind:value={category}>
            <option value="">Sin categoría</option>
            {#each store.categories.filter((c) => c.kind === type) as c}<option value={c.id}>
                {c.name}
              </option>{/each}
          </Select>
        </label>
      {/if}
      <label>Descripción<Input bind:value={description} /></label>
      <label class="choice">
        <input type="checkbox" bind:checked={remember} /><i
          class="choice-box hgi-stroke hgi-tick-01"
          aria-hidden="true"
        ></i>Usar esta cuenta para los próximos avisos de {notice.sender || notice.origin}
      </label>
      <Button
        type="submit"
        variant="secondary"
        loading={busy}
        disabled={type === "transfer" && !!account && account === to}
      >
        Registrar movimiento
      </Button>
      <Button type="button" disabled={busy} onclick={() => submit("descartar")}>Descartar aviso</Button>
    </form>
  {/if}
</Sheet>
