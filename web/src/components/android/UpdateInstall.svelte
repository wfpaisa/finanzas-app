<!-- La versión nueva: qué trae y el botón que la descarga. -->
<script lang="ts">
  import { android } from "../../lib/android.svelte";
  import { updates } from "../../lib/updates.svelte";
  import { Button } from "../ui";
  import { copySize } from "./backups";

  const update = $derived(android.state?.actualizacion);
  const found = $derived(update?.disponible);
</script>

{#if update && found}
  <p>Tienes la versión {update.actual}. La descarga pesa {copySize({ id: "", nombre: "", bytes: found.tamano })}.</p>
  {#if found.notas.trim()}<p class="notes">{found.notas.trim()}</p>{/if}
  {#if updates.busy === "instalar"}
    <progress class="progress" max="100" value={updates.percent} aria-label="Descarga de la versión nueva"></progress>
    <p role="status">{updates.percent < 100 ? `Descargando: ${updates.percent} %` : "Comprobando la descarga…"}</p>
  {/if}
  <Button variant="secondary" loading={updates.busy === "instalar"} disabled={!!updates.busy} onclick={() => updates.run("instalar")}>
    Descargar e instalar
  </Button>
  <p>Android te pedirá confirmar la instalación. La primera vez también debes permitir que Finanzas instale aplicaciones. Tus datos se conservan.</p>
{/if}

<style>
  .notes {
    white-space: pre-line;
  }

  /* En el aviso, las novedades largas se deslizan para no esconder los botones. */
  :global(.phone-sheet) .notes {
    max-height: 35dvh;
    overflow-y: auto;
  }
</style>
