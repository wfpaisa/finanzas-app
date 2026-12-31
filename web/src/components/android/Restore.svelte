<script lang="ts">
  import Sheet from "./Sheet.svelte";
  import Backups from "./Backups.svelte";
  import { Button } from "../ui";
  let open = $state(false);
</script>

<div class="phone">
  <Button type="button" onclick={() => (open = true)}>¿Ya usabas Finanzas? Restaura un respaldo.</Button>
</div>
{#if open}
  <Sheet title="Restaurar un respaldo" close={() => (open = false)}><Backups first /></Sheet>
{/if}
