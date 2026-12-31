<script lang="ts">
  import { onMount } from "svelte";
  import { call } from "../../lib/android.svelte";
  import { Button, Select } from "../ui";
  import type { Visible } from "./notices";
  import { rows } from "./origins";

  let active = $state(false);
  let days = $state(3);
  let items = $state<Visible[]>([]);
  let error = $state("");
  let busy = $state(false);
  let confirm = $state(false);
  async function load(action = "") {
    busy = true;
    error = "";
    try {
      if (action) await call("exploracion." + action, { dias: days });
      active = (await call<{ activo: boolean }>("exploracion.estado")).activo;
      items = rows(await call<Visible[]>("exploracion.listar"));
      confirm = false;
    } catch (e) {
      error = (e as Error).message;
    } finally {
      busy = false;
    }
  }
  onMount(() => {
    void load();
  });
</script>

<h2 class="card-title">Modo exploración</h2>
<p>Revisa las notificaciones que recibe este celular para identificar otros bancos.</p>
{#if error}
  <p role="alert">{error}</p>
  <Button onclick={() => load()}>Reintentar</Button>
{:else if busy}<p role="status">Consultando la exploración…</p>
{:else}
  {#if !active}
    <label>
      Duración<Select bind:value={days}>
        {#each [3, 7, 14] as d}<option value={d}>{d} días</option>{/each}
      </Select>
    </label>
  {/if}
  <Button onclick={() => load(active ? "detener" : "iniciar")}>
    {active ? "Detener exploración" : "Iniciar exploración"}
  </Button>
  {#each items as n}
    <strong>{n.nombre || n.titulo}</strong>
    <p>{n.texto}</p>
  {:else}<p>Aún no hay notificaciones para explorar.</p>{/each}
  {#if active}<Button onclick={() => load()}>Actualizar notificaciones</Button>{/if}
  {#if items.length}
    {#if confirm}
      <p>Se borrarán las notificaciones de la exploración. Los movimientos se conservarán. No podrás deshacerlo.</p>
      <Button variant="danger" onclick={() => load("borrar")}>Borrar notificaciones</Button>
      <Button onclick={() => (confirm = false)}>Cancelar</Button>
    {:else}<Button onclick={() => (confirm = true)}>Borrar exploración</Button>{/if}
  {/if}
{/if}
