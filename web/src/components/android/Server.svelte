<script lang="ts">
  import { onMount } from "svelte";
  import { call, android, type Estado } from "../../lib/android.svelte";
  import { copyText } from "../../lib/copy";
  import { notify } from "../../lib/notify.svelte";
  import { Button } from "../ui";
  import Toggle from "./Toggle.svelte";

  let server = $state<Estado["servidor"]>();
  let busy = $state(false);
  let error = $state("");
  async function update(method = "estado", activo?: boolean) {
    busy = true;
    error = "";
    try {
      if (method !== "estado") await call("servidor." + method, { activo });
      server = await call("servidor.estado");
      if (method !== "estado") await android.refresh();
    } catch (e) {
      error = (e as Error).message;
    } finally {
      busy = false;
    }
  }
  onMount(() => {
    void update();
    return android.on("estado", () => {
      if (!busy) server = android.state?.servidor;
    });
  });
  async function copy(value: string) {
    if (await copyText(value)) notify.done("Se copió al portapapeles.");
    else notify.fail(new Error("No se pudo copiar. Selecciona el texto y cópialo."));
  }
  const config = (url: string) =>
    JSON.stringify({ mcpServers: { finanzas: { url, headers: { Authorization: "Bearer TU_TOKEN" } } } }, null, 2);
</script>

{#if error}
  <p role="alert">{error}</p>
  <Button onclick={() => update()}>Reintentar</Button>
{:else if !server}
  <p role="status">Consultando la conexión…</p>
{:else}
  <section class="card card-body">
    <Toggle label="Modo servidor" checked={server.activo} disabled={busy} change={(v) => update("cambiar", v)} />
    <p>Úsalo solo en una red de confianza. La conexión por HTTP no cifra los datos.</p>
    {#if server.activo}
      {#each server.direcciones as address}
        <strong class="address">{address}</strong>
        <Button onclick={() => copy(address)}>Copiar dirección</Button>
      {:else}
        <p>Conecta este celular a una red Wi‑Fi para obtener la dirección.</p>
        <Button onclick={() => update()}>Buscar dirección</Button>
      {/each}
    {/if}
    <ol>
      <li>Conecta ambos equipos a la misma red Wi‑Fi.</li>
      <li>Activa el modo servidor y abre la dirección en el navegador del otro equipo.</li>
      <li>Entra con el mismo correo y la misma clave que usas en Finanzas.</li>
    </ol>
  </section>
  <section class="card card-body">
    <Toggle label="Acceso por MCP" checked={!!server.mcp} disabled={busy} change={(v) => update("mcp", v)} />
    <p>Permite que otros programas consulten o cambien tus datos según los permisos del token.</p>
    <a class="btn" href="#/m?ver=ajustes&seccion=api">Crear token en Acceso por API</a>
    {#if !server.activo}<p>Para conectarte desde otro equipo, activa también el modo servidor.</p>{/if}
    {#if server.mcp}
      {#each server.activo && server.direcciones.length ? server.direcciones : ["http://127.0.0.1:3434"] as address}
        {@const url = address.replace(/\/$/, "") + "/mcp"}
        <code>{url}</code>
        <Button onclick={() => copy(url)}>Copiar dirección de MCP</Button>
        <p>Reemplaza TU_TOKEN por el token que creaste.</p>
        <code>{config(url)}</code>
        <Button onclick={() => copy(config(url))}>Copiar configuración</Button>
      {/each}
    {/if}
  </section>
{/if}

<style>
  .address {
    font: 600 1.18rem var(--font-num);
  }
  ol {
    list-style: decimal;
    padding-left: var(--sp-20);
    margin: 0;
  }
  li + li {
    margin-top: var(--sp-8);
  }
</style>
