<script lang="ts">
  import { onMount, untrack } from "svelte";
  import { android, call } from "../../lib/android.svelte";
  import { route } from "../../lib/router.svelte";
  import { pb } from "../../lib/pb.svelte";
  import { txModal } from "../../lib/ui.svelte";
  import { money } from "../../lib/format";
  import type { Transaction } from "../../lib/types";
  import { Button } from "../ui";
  import Segmented from "../app/Segmented.svelte";
  import { rows } from "./origins";
  import Review from "./Review.svelte";
  import Sheet from "./Sheet.svelte";
  import Icon from "../Icon.svelte";
  import { TX_TYPES } from "../../lib/labels";
  import { reasons, type Notice, type Visible } from "./notices";

  const groups = [
    { id: "revisar", label: "Por revisar" },
    { id: "registrados", label: "Registrados" },
    { id: "descartados", label: "Descartados" },
  ];
  let group = $state("revisar");
  let items = $state<Notice[]>([]);
  let selected = $state<Notice>();
  let visible = $state<Visible[]>();
  let more = $state(false);
  let loading = $state(false);
  let busy = $state(false);
  let error = $state("");
  let visibleError = $state("");
  let request = 0;
  const status = $derived(android.state!.avisos);

  const missing = $derived(!status.permisoNotificaciones || !status.permisoPublicar || !status.permisoSms);
  async function list(grupo: string, antes?: number) {
    const token = ++request;
    loading = true;
    error = "";
    if (!antes) {
      items = [];
      more = false;
    }
    try {
      const result = await call<{ items: Notice[]; hayMas: boolean }>("avisos.listar", {
        grupo,
        antes,
        limite: 30,
      });
      if (token !== request) return;
      items = [...items, ...result.items];
      more = result.hayMas;
    } catch (e) {
      if (token === request) error = (e as Error).message;
    } finally {
      if (token === request) loading = false;
    }
  }
  $effect(() => {
    const current = group;
    untrack(() => void list(current));
  });
  onMount(() =>
    android.on("estado", () => {
      if (!selected && !visible) void list(group);
    }),
  );
  function done() {
    selected = undefined;
    void android.refresh();
    if (group === "descartados") group = "revisar";
    else void list(group);
  }
  $effect(() => {
    const id = route.query.get("movimiento");
    if (id && /^[a-zA-Z0-9_-]+$/.test(id)) {
      group = "registrados";
      void openTransaction(id);
    }
  });
  function open(item: Notice) {
    if (group !== "registrados") {
      selected = item;
      return;
    }
    void openTransaction(item.transaction);
  }
  async function openTransaction(transaction: Notice["transaction"]) {
    if (!transaction) {
      error = "El movimiento ya no está disponible.";
      return;
    }
    try {
      const tx =
        typeof transaction === "string"
          ? await pb.collection("transactions").getOne<Transaction>(transaction)
          : transaction;
      txModal.edit(tx);
    } catch {
      error = "No se pudo abrir el movimiento. Comprueba que aún exista.";
    }
  }
  async function show(clave?: string) {
    visibleError = "";
    busy = true;
    visible ??= [];
    try {
      if (clave) {
        await call("avisos.agregarVisible", { clave });
        done();
      }
      const next = rows(await call<Visible[]>("avisos.visibles"));
      if (visible) visible = next;
    } catch (e) {
      visibleError = (e as Error).message;
    } finally {
      busy = false;
    }
  }
</script>

<section class="card card-body">
  <strong class="reading" class:active={status.activos && !missing} class:attention={status.activos && missing}>
    <Icon name={!status.activos ? "pause" : missing ? "alert-02" : "checkmark-circle-02"} size={20}/>
    {!status.activos ? "Lectura desactivada" : missing ? "Faltan permisos" : "Lectura activa"}
  </strong>
  <p>{!status.activos ? "Configura tus bancos para registrar movimientos automáticamente." :
    !status.permisoNotificaciones ? "Permite leer notificaciones para registrar los avisos de las apps." :
    !status.permisoSms ? "Se registran los avisos de las apps. Falta permiso para leer los SMS." :
    !status.permisoPublicar ? "Permite que Finanzas te avise cuando debas revisar un movimiento." :
    "Los avisos de tus bancos se registran como movimientos."}</p>
  {#if status.pendientes}<p>Avisos pendientes de procesar: {status.pendientes}</p>{/if}
  {#if status.falloEn}<p role="alert">No se pudo guardar un aviso. Revisa las notificaciones visibles.</p>{/if}
  <div class="actions"><a class="btn" href="#/m?ver=avisos-config">Configurar avisos</a>
  <Button onclick={() => show()}>Notificaciones visibles</Button></div>
</section>
<Segmented full tabs label="Estado de los avisos" options={groups} bind:value={group} />
<div role="tabpanel" aria-label={groups.find((g) => g.id === group)?.label} class="card card-body">
  {#each items as n (n.id)}
    {@const p = n.parsed ?? n}
    {@const kind = TX_TYPES.find(t => t.id === p.type)}
    <button class="row-action entry" onclick={() => open(n)}>
      <span class={"symbol " + (kind?.id === "income" ? "tone-income" : kind?.id === "expense" ? "tone-expense" : "tint-10")}>
        <Icon name={kind?.icon ?? "notification-01"} size={17}/>
      </span>
      <span class="detail">
      <span class="line">
        <strong>{p.description || n.title || kind?.label || "Aviso del banco"}</strong><b>
          {p.amount ? money(p.amount) : "Sin monto"}
        </b>
      </span>
      <small>
        {n.sender || n.origin} · {new Date(n.receivedAt).toLocaleString("es-CO", {
          dateStyle: "short",
          timeStyle: "short",
        })}
      </small>
      {#if group !== "registrados"}
        <small>{reasons[n.reason?.toLowerCase() ?? ""] || (group === "descartados" ? "No se identificó un movimiento." : n.status === "ERROR" ? "No se pudo registrar." : "Confirma los datos.")}</small>
      {/if}
      </span>
    </button>
  {/each}
  {#if loading}<p role="status">Buscando avisos…</p>
  {:else if error}<p role="alert">{error}</p>
    <Button onclick={() => list(group)}>Reintentar</Button>
  {:else if !items.length}
    <p>
      {group === "revisar"
        ? "No tienes avisos por revisar."
        : group === "registrados"
          ? "Aún no hay movimientos registrados desde avisos."
          : "No hay avisos descartados."} Puedes consultar las notificaciones visibles.
    </p>
  {:else if more}<Button onclick={() => list(group, items.at(-1)?.id)}>Ver más avisos</Button>{/if}
</div>
{#if selected}
  <Review notice={selected} discarded={group === "descartados"} close={() => (selected = undefined)} {done} />
{/if}
{#if visible}
  <Sheet title="Notificaciones visibles" close={() => (visible = undefined)}>
    {#if busy}<p role="status">Consultando notificaciones…</p>
    {:else if visibleError}<p role="alert">{visibleError}</p>
      <Button onclick={() => show()}>Reintentar</Button>
    {:else}
      {#each visible as n}
        <strong>{n.nombre || n.titulo}</strong>
        <p>{n.texto}</p>
        <Button onclick={() => show(n.clave)}>Agregar aviso</Button>
      {:else}<p>No hay avisos en la barra de notificaciones. Vuelve cuando recibas uno.</p>{/each}
    {/if}
  </Sheet>
{/if}
<style>
  .reading, .actions, .entry { display:flex; align-items:center; gap:var(--sp-10); }
  .reading { color:var(--text-secondary); }
  .active, .tone-income { color:var(--success); }
  .attention, .tone-expense { color:var(--danger); }
  .actions { flex-wrap:wrap; gap:var(--sp-6); }
  .actions :global(.btn) { flex:1 1 max-content; padding-inline:var(--sp-8); font-size:var(--text-sm); }
  .detail { min-width:0; flex:1; display:grid; gap:var(--sp-4); }
  .entry .line { min-height:0; flex-wrap:wrap; }
  .entry b { font-family:var(--font-num); }
  .symbol { width:2.25rem; height:2.25rem; display:grid; place-items:center; border-radius:var(--radius-md); flex:none; }
  .tone-income { background:var(--success-bg); }
  .tone-expense { background:var(--danger-bg); }
</style>
