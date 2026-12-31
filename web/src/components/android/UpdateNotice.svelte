<!-- El aviso de versión nueva que sale al abrir la app. -->
<script lang="ts">
  import { android } from "../../lib/android.svelte";
  import { route } from "../../lib/router.svelte";
  import { txModal } from "../../lib/ui.svelte";
  import { updates } from "../../lib/updates.svelte";
  import { Button } from "../ui";
  import Sheet from "./Sheet.svelte";
  import UpdateInstall from "./UpdateInstall.svelte";

  const onPage = $derived(route.query.get("ver") === "actualizaciones");
  // En Actualizaciones ya se está viendo: no hace falta avisar al salir de ahí.
  $effect(() => {
    if (onPage && updates.warn) updates.dismiss();
  });
</script>

<!-- Si ya se está registrando un movimiento, espera a que termine. -->
{#if updates.warn && !onPage && !txModal.open}
  <Sheet title="Finanzas {android.state?.actualizacion.disponible?.version} está disponible" close={updates.dismiss}>
    <UpdateInstall />
    {#if updates.error}<p role="alert">{updates.error}</p>{/if}
    <Button onclick={updates.dismiss}>Ahora no</Button>
    <p>Puedes actualizar después en Más → Actualizaciones.</p>
  </Sheet>
{/if}
