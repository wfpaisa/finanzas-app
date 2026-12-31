<script lang="ts">
  import { android } from "../../lib/android.svelte";
  import Notices from "./Notices.svelte";
  import Configure from "./Configure.svelte";
  import Backups from "./Backups.svelte";
  import Server from "./Server.svelte";
  import Updates from "./Updates.svelte";
  import { Button } from "../ui";

  let { page }: { page: string } = $props();
  const titles: Record<string, string> = {
    avisos: "Avisos del banco",
    "avisos-config": "Configurar avisos",
    respaldos: "Respaldos",
    servidor: "Modo servidor",
    actualizaciones: "Actualizaciones",
  };
</script>

<div class="phone">
  <header class="page-head"><h1>{titles[page]}</h1></header>
  {#if android.error}
    <p role="alert">{android.error}</p>
    <Button onclick={android.refresh}>Reintentar</Button>
  {:else if !android.state}
    <p role="status">Consultando este celular…</p>
  {:else if page === "avisos"}
    <Notices />
  {:else if page === "avisos-config"}
    <Configure />
  {:else if page === "respaldos"}
    <Backups />
  {:else if page === "servidor"}
    <Server />
  {:else if page === "actualizaciones"}
    <Updates />
  {/if}
</div>
