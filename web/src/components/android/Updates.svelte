<script lang="ts">
  import { android } from "../../lib/android.svelte";
  import { updates } from "../../lib/updates.svelte";
  import { Button } from "../ui";
  import Toggle from "./Toggle.svelte";
  import UpdateInstall from "./UpdateInstall.svelte";

  const update = $derived(android.state?.actualizacion);
  const checked = $derived(
    update?.revisada
      ? new Date(update.revisada).toLocaleString("es-CO", { dateStyle: "medium", timeStyle: "short" })
      : "",
  );
</script>

{#if update}
  <section class="card card-body">
    {#if update.disponible}
      <h2 class="card-title">Finanzas {update.disponible.version} está disponible</h2>
      <UpdateInstall />
    {:else}
      <h2 class="card-title">Tienes la versión {update.actual}</h2>
      <p role="status">
        {checked ? `No hay versiones nuevas. Última búsqueda: ${checked}` : "Aún no se han buscado versiones nuevas."}
      </p>
    {/if}
    {#if updates.error}<p role="alert">{updates.error}</p>{/if}
    <Button loading={updates.busy === "buscar"} disabled={!!updates.busy} onclick={() => updates.run("buscar")}>Buscar actualizaciones</Button>
  </section>
  <section class="card card-body">
    <Toggle label="Buscar al abrir Finanzas" checked={update.automatica} disabled={!!updates.busy}
      change={(activo) => updates.run("automatica", { activo })} />
    <p>Cada vez que abres Finanzas, consulta en GitHub si hay una versión nueva y te avisa. No envía tus datos ni descarga nada sin que lo pidas.</p>
  </section>
{/if}
