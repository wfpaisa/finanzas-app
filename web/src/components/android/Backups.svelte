<script lang="ts">
  import { onMount } from "svelte";
  import { call, type Estado } from "../../lib/android.svelte";
  import { notify } from "../../lib/notify.svelte";
  import { logout } from "../../lib/pb.svelte";
  import { Button, Input } from "../ui";
  import DataTransfer from "../app/DataTransfer.svelte";
  import Toggle from "./Toggle.svelte";
  import { rows } from "./origins";
  import Sheet from "./Sheet.svelte";

  import Icon from "../Icon.svelte";
  import { copyDate, copySize, passwordError, type Copy } from "./backups";

  let { first = false }: { first?: boolean } = $props();
  let disconnect = $state(false);
  let confirmation = $state("");
  let protect = $state(false);
  let drive = $state<Estado["respaldo"]>();
  let copies = $state<Copy[]>([]);
  let all = $state(false);
  const RECENT = 5;
  let target = $state<Copy | null>(null);
  let key = $state("");
  let password = $state("");
  const problem = $derived(passwordError(password, confirmation));
  let busy = $state(false);
  let error = $state("");
  async function run(method = "", params: object = {}) {
    if (busy) return;
    busy = true;
    error = "";
    try {
      if (method) {
        const result = await call<{ cancelado?: boolean }>("respaldo." + method, params);
        if (result?.cancelado) return;
        if (method.startsWith("restaurar")) {
          logout();
          location.reload();
          return;
        }
        if (method === "configurar" && ("clave" in params || "quitarClave" in params)) {
          password = confirmation = "";
          protect = false;
        }
        if (method === "desconectar") disconnect = false;
        if (method === "ahora" || method === "guardarArchivo") notify.done("Se guardó el respaldo.");
      }
      drive = await call<Estado["respaldo"]>("respaldo.estado");
      copies = drive.conectado ? rows(await call<Copy[]>("respaldo.listar")) : [];
    } catch (e) {
      error = (e as Error).message;
    } finally {
      busy = false;
    }
  }
  onMount(() => {
    void run();
  });
  function configure(changes: object) {
    void run("configurar", { activo: drive?.activo, soloWifi: drive?.soloWifi, ...changes });
  }
  function close() {
    if (!busy) {
      target = null;
      key = "";
      error = "";
    }
  }
</script>

{#if !first}
  <div class="intro">
    <h2 class="card-title">Copias de seguridad</h2>
    <p class="card-sub">Guardan todo lo que hay en este celular para recuperarlo si lo pierdes o lo cambias. Solo se abren con Finanzas para Android.</p>
  </div>
{:else}
  <p class="card-sub">Elige una copia de seguridad guardada con Finanzas para Android. Si exportaste tus datos desde la versión web, crea primero tu cuenta e impórtalos en Más → Respaldos.</p>
{/if}
{#if error && !target && !disconnect}
  <p role="alert">{error}</p>
  <Button onclick={() => run()}>Volver a consultar</Button>
{/if}
{#if busy && !target && !disconnect}<p role="status">Consultando los respaldos…</p>{/if}
{#if drive && (!first || !drive.conectado)}
  <section class="card card-body">
    {#if !first}
      <h2 class="card-title">Último respaldo</h2>
      <p>{drive.ultimo ? new Date(drive.ultimo).toLocaleString("es-CO",{dateStyle:"medium",timeStyle:"short"}) : "Aún no has guardado un respaldo."}</p>
      {#if drive.error}<p role="alert">{drive.error}</p>{/if}
    {/if}
    {#if drive.conectado}
      <Button variant="secondary" disabled={busy} onclick={() => run("ahora")}>Respaldar ahora</Button>
    {:else}
      <Button variant="secondary" disabled={busy} onclick={() => run("conectar")}>Conectar Google Drive</Button>
    {/if}
    {#if !first}
      <Toggle label="Respaldo diario" checked={drive.activo} disabled={busy || !drive.conectado} change={(activo) => configure({activo})}/>
      <Toggle label="Solo por Wi‑Fi" checked={drive.soloWifi} disabled={busy || !drive.conectado} change={(soloWifi) => configure({soloWifi})}/>
    {/if}
  </section>
{/if}
{#if drive}
  <section class="card card-body">
    <h2 class="card-title">Copias en Google Drive</h2>
    {#if drive.conectado}
      {#if !first}
        <p class="card-sub">Finanzas conserva una copia por día de los últimos 7 días, una por semana de las últimas 4 semanas y una por mes de los últimos 3 meses. Al guardar una copia nueva, borra las demás.</p>
      {/if}
      {#each all ? copies : copies.slice(0, RECENT) as c}
        <div class="line copy">
          <span>{copyDate(c)}{#if copySize(c)}<small>{copySize(c)}</small>{/if}</span>
          <Button disabled={busy} aria-label={"Restaurar respaldo del " + copyDate(c)} onclick={() => target=c}>Restaurar</Button>
        </div>
      {:else}
        {#if !busy && !error}
          <p>Aún no hay respaldos en Google Drive. {first ? "Puedes restaurar un archivo de este celular." : "Guarda el primero con «Respaldar ahora»."}</p>
        {/if}
      {/each}
      {#if copies.length > RECENT}
        <Button variant="ghost" aria-expanded={all} onclick={() => all = !all}>{all ? "Ver solo las más recientes" : `Ver las ${copies.length} copias`}</Button>
      {/if}
    {:else}<p>Conecta Google Drive para ver tus respaldos.</p>{/if}
  </section>
{/if}
<section class="card card-body">
  <h2 class="card-title">Copias en un archivo</h2>
  {#if !first}<Button disabled={busy} onclick={() => run("guardarArchivo")}>Guardar copia en un archivo</Button>{/if}
  <Button disabled={busy} onclick={() => target = { id:"", nombre:"" }}>Restaurar copia desde un archivo</Button>
</section>
{#if !first && drive}
  <details class="card card-body" bind:open={protect} ontoggle={e => {if (!e.currentTarget.open) password=confirmation="";}}>
    <summary>Proteger con clave<Icon name="arrow-right-01"/></summary>
    <div class="fields">
      {#if drive.protegido}
        <p>Los nuevos respaldos se guardan con clave. Los anteriores conservan su protección.</p>
        <Button disabled={busy} onclick={() => configure({quitarClave:true})}>Guardar los próximos respaldos sin clave</Button>
      {:else}
        <p>Usa al menos 8 caracteres. Guarda la clave en un lugar seguro. Sin ella no podrás recuperar los datos.</p>
        <label>Clave<Input type="password" autocomplete="new-password" minlength={8} bind:value={password}/></label>
        <label>Confirmar clave<Input type="password" autocomplete="new-password" minlength={8} bind:value={confirmation}/></label>
        {#if problem && (confirmation || (password && password.length < 8))}<p role="alert">{problem}</p>{/if}
        <Button disabled={busy || !!problem} onclick={() => configure({clave:password})}>Guardar clave</Button>
      {/if}
    </div>
  </details>
{/if}
{#if drive?.conectado}
  <Button variant="ghost" disabled={busy} onclick={() => disconnect=true}>Desconectar Google Drive</Button>
{/if}
{#if !first}
  <div class="intro">
    <h2 class="card-title">Versión web</h2>
    <p class="card-sub">Para traer tus datos de la web, expórtalos allí e impórtalos aquí. También puedes llevarlos de este celular a la web.</p>
  </div>
  <DataTransfer />
{/if}
{#if disconnect}
  <Sheet title="Desconectar Google Drive" close={() => {if (!busy) disconnect=false;}}>
    <p>Finanzas dejará de guardar respaldos diarios. Los respaldos que ya guardaste en Google Drive se conservarán. Puedes volver a conectar tu cuenta cuando quieras.</p>
    {#if error}<p role="alert">{error}</p>{/if}
    <Button variant="danger" loading={busy} onclick={() => run("desconectar")}>Desconectar Google Drive</Button>
    <Button disabled={busy} onclick={() => disconnect=false}>Cancelar</Button>
  </Sheet>
{/if}
{#if target}
  <Sheet title="Restaurar respaldo" {close}>
    {#if target.nombre}<strong>{copyDate(target)}</strong>{/if}
    <p>
      Finanzas guardará una copia de los datos actuales antes de reemplazar todos los datos de este celular con los
      del respaldo.
    </p>
    <label>
      Clave del respaldo, si está protegido<Input type="password" autocomplete="off" bind:value={key} />
    </label>
    {#if error}<p role="alert">{error}</p>{/if}
    <Button
      variant="danger"
      loading={busy}
      onclick={() =>
        run(target?.id ? "restaurar" : "restaurarArchivo", {
          id: target?.id || undefined,
          clave: key || undefined,
        })}
    >
      Restaurar y reemplazar datos
    </Button>
    <Button disabled={busy} onclick={close}>Cancelar</Button>
  </Sheet>
{/if}
<style>
  .intro { display:grid; gap:var(--sp-4); margin-top:var(--sp-8); }
  .copy { flex-wrap:wrap; }
  .copy small { display:block; }
  .copy + .copy { border-top:1px solid var(--border); padding-top:var(--sp-8); }
</style>
