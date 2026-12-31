<script lang="ts">
  import { onMount } from "svelte";
  import { call, android } from "../../lib/android.svelte";
  import { Button } from "../ui";
  import Toggle from "./Toggle.svelte";
  import { copySize } from "./backups";

  const update = $derived(android.state?.actualizacion);
  const found = $derived(update?.disponible);
  let busy = $state<"" | "buscar" | "instalar" | "automatica">("");
  let percent = $state(0);
  let error = $state("");
  const checked = $derived(
    update?.revisada
      ? new Date(update.revisada).toLocaleString("es-CO", { dateStyle: "medium", timeStyle: "short" })
      : "",
  );
  onMount(() =>
    android.on("actualizacion", (e) => {
      const { recibido, total } = (e as CustomEvent<{ recibido: number; total: number }>).detail;
      percent = Math.floor((recibido / total) * 100);
    }),
  );
  async function run(action: "buscar" | "instalar" | "automatica", params = {}) {
    busy = action;
    error = "";
    percent = 0;
    try {
      await call("actualizacion." + action, params);
      await android.refresh();
    } catch (e) {
      error = (e as Error).message;
    } finally {
      busy = "";
    }
  }
</script>

{#if update}
  <section class="card card-body">
    {#if found}
      <h2 class="card-title">Finanzas {found.version} está disponible</h2>
      <p>Tienes la versión {update.actual}. La descarga pesa {copySize({ id: "", nombre: "", bytes: found.tamano })}.</p>
      {#if found.notas.trim()}<p class="notes">{found.notas.trim()}</p>{/if}
      {#if busy === "instalar"}
        <progress class="progress" max="100" value={percent} aria-label="Descarga de la versión nueva"></progress>
        <p role="status">{percent < 100 ? `Descargando: ${percent} %` : "Comprobando la descarga…"}</p>
      {/if}
      <Button variant="secondary" loading={busy === "instalar"} disabled={!!busy} onclick={() => run("instalar")}>
        Descargar e instalar
      </Button>
      <p>Android te pedirá confirmar la instalación. La primera vez también debes permitir que Finanzas instale aplicaciones. Tus datos se conservan.</p>
    {:else}
      <h2 class="card-title">Tienes la versión {update.actual}</h2>
      <p role="status">
        {checked ? `No hay versiones nuevas. Última búsqueda: ${checked}` : "Aún no se han buscado versiones nuevas."}
      </p>
    {/if}
    {#if error}<p role="alert">{error}</p>{/if}
    <Button loading={busy === "buscar"} disabled={!!busy} onclick={() => run("buscar")}>Buscar actualizaciones</Button>
  </section>
  <section class="card card-body">
    <Toggle label="Buscar una vez al día" checked={update.automatica} disabled={!!busy}
      change={(activo) => run("automatica", { activo })} />
    <p>Al abrir Finanzas, consulta en GitHub si hay una versión nueva. No envía tus datos ni descarga nada sin que lo pidas.</p>
  </section>
{/if}

<style>
  .notes {
    white-space: pre-line;
  }
</style>
