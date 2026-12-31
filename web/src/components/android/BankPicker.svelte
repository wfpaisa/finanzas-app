<script lang="ts">
  import Icon from "../Icon.svelte";
  import { Button, Input } from "../ui";
  import type { App } from "./origins";
  let {apps, add, selected}: {apps:App[]; add:(type:"app"|"sms",value:string)=>void; selected:string[]} = $props();
  let query = $state("");
  let prefix = $state("");
  const filtered = $derived(apps.filter(a => a.nombre.toLowerCase().includes(query.trim().toLowerCase())));
</script>
<h2 class="card-title">Agregar otro banco</h2>
<p>Busca la app de tu banco y selecciónala para asignarle una cuenta.</p>
<label>Buscar entre las apps instaladas<Input type="search" bind:value={query}/></label>
<div class="installed">
  {#each filtered as app}
    {@const added = selected.includes(app.paquete)}
    <button type="button" disabled={added} class="row-action" onclick={() => add("app",app.paquete)}>
      {#if app.icono?.startsWith("data:image/")}<img src={app.icono} loading="lazy" width="32" height="32" alt=""/>
      {:else}<Icon name="bank" size={22}/>{/if}
      <span>{app.nombre}</span>
      <Icon name={added ? "tick-01" : "add-01"} size={18}/>
    </button>
  {:else}
    <p>{query ? "No hay coincidencias. Prueba con otro nombre." : "No encontramos apps. Puedes agregar el inicio de un SMS."}</p>
  {/each}
</div>
<details>
  <summary>Solo recibo SMS<Icon name="arrow-right-01"/></summary>
  <div class="fields">
    <p>Escribe el nombre que aparece al comienzo de los mensajes del banco.</p>
    <label>Inicio del SMS<Input bind:value={prefix}/></label>
    <Button disabled={!prefix.replace(/:/g,"").trim()} onclick={() => {add("sms",prefix); prefix="";}}>Agregar banco por SMS</Button>
  </div>
</details>
<style>
  .installed { max-height: 14rem; overflow:auto; }
  .installed button { display:grid; align-items:center; grid-template-columns: 2rem minmax(0,1fr) auto; gap:var(--sp-12); }
  .installed img { max-width:100%; height:auto; }
</style>
