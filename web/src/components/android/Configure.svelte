<script lang="ts">
  import { onMount } from "svelte";
  import { android, call } from "../../lib/android.svelte";
  import { BANCOS, ALERTAS_SUGERIDAS } from "../../lib/bancos";
  import { reload, store } from "../../lib/store.svelte";
  import { notify } from "../../lib/notify.svelte";
  import { goBack } from "../../lib/router.svelte";
  import { Button, Input, Select, Textarea } from "../ui";
  import BankPicker from "./BankPicker.svelte";
  import Icon from "../Icon.svelte";
  import { pb, session } from "../../lib/pb.svelte";
  import { nextColor } from "../../lib/palettes";
  import type { Account } from "../../lib/types";
  import { matchingAccount, ensureAccounts, requiresSms } from "./origins";
  import Explore from "./Explore.svelte";
  import { banks, rows, origin, importLines, type Bank, type Source, type App, type Rule } from "./origins";
  import { reasons, type Parsed } from "./notices";
  import { money } from "../../lib/format";
  import { txTypeLabel } from "../../lib/labels";

  const status = $derived(android.state!.avisos);
  const permissions = $derived([
    ["notificaciones", "Leer notificaciones", status.permisoNotificaciones],
    ["sms", "Leer mensajes SMS", status.permisoSms],
    ["publicar", "Mostrar avisos de Finanzas", status.permisoPublicar],
    ["bateria", "Permitir actividad en segundo plano", status.sinRestriccionBateria],
  ] as const);
  let loading = $state(true);
  let busy = $state(false);
  let error = $state("");
  let list = $state<Bank[]>([]);
  let advanced = $state(false);
  let apps = $state<App[]>([]);
  let rules = $state<Rule[]>([]);
  let extras = $state<Source[]>([]);
  let savedItems: Source[] = [];
  let kind = $state<Source["tipo"]>("alerta");
  let value = $state("");
  let pasted = $state("");
  let selected = $state("");
  let ref = $state("");
  let account = $state("");
  let sample = $state("");
  let result = $state("");
  const accounts = $derived(store.activeAccounts);
  const enabled = $derived(list.filter((b) => b.enabled));
  const sources = $derived(enabled.flatMap((b) => b.sources.map((s) => ({ ...s, account: b.account }))));
  const current = $derived(sources.find((s) => origin(s) === selected));
  async function load() {
    loading = true;
    error = "";
    try {
      const [saved, mapping] = await Promise.all([
        call<Source[]>("origenes.listar"),
        call<Rule[]>("reglas.listar"),
      ]);
      // Incluye las apps agregadas a mano para mostrar su nombre y no el del paquete.
      const extra = rows(saved).filter((s) => s.tipo === "app").map((s) => s.valor);
      const suggested = await call<App[]>("origenes.sugeridos", { catalogo: [...BANCOS, ...extra] });
      apps = rows(suggested);
      rules = rows(mapping);
      savedItems = rows(saved);
      list = banks(apps, savedItems, rules, "");
      for (const b of list) {
        if (!accounts.some(a => a.id === b.account)) b.account = matchingAccount(accounts,b.nombre);
      }
      extras = rows(saved).filter((x) => x.tipo === "alerta" || x.tipo === "excluida");
      if (!rows(saved).length) extras = ALERTAS_SUGERIDAS.map((valor) => ({ tipo: "alerta", valor }));
      selected = sources[0] ? origin(sources[0]) : "";
    } catch (e) {
      error = (e as Error).message;
    } finally {
      loading = false;
    }
  }
  onMount(() => {
    void load();
  });
  async function run(task: () => Promise<void>) {
    busy = true;
    try {
      await task();
    } catch (e) {
      notify.fail(e);
    } finally {
      busy = false;
    }
  }
  async function advancedOptions() {
    apps = rows(await call<App[]>("origenes.apps"));
  }
  function stage() {
    const kinds: Record<string, Source["tipo"]> = {
      app: "app",
      prefijo: "sms",
      alerta: "alerta",
      excluir: "excluida",
    };
    for (const line of importLines(pasted).split("\n")) {
      const [key, ...rest] = line.split(":");
      add(kinds[key],rest.join(":"));
    }
    pasted = "";
    advanced = false;
    notify.done("Revisa las cuentas antes de activar los avisos.");
  }
  function add(kind: Source["tipo"], input:string) {
    const valor = input.trim();
    if (!valor) return;
    const item = { tipo: kind, valor };
    if (kind === "alerta" || kind === "excluida") {
      if (!extras.some((s) => origin(s) === origin(item))) extras.push(item);
    } else {
      const existing = list.find((b) => b.sources.some((s) => origin(s) === origin(item)));
      if (existing) existing.enabled = true;
      else {
        const nombre = apps.find(a => a.paquete === valor)?.nombre || valor.replace(/:+$/, "");
        list.push({
          nombre,
          sources: [item],
          enabled: true,
          account: matchingAccount(accounts,nombre),
        });
      }
      selected = origin(item);
      notify.done("Se agregó el banco a la lista. Revisa la cuenta y guarda los cambios.");
    }
    value = "";
  }
  async function activate() {
    if (!sources.length) throw new Error("Selecciona un banco o agrégalo en Opciones avanzadas.");
    if (sources.some(s => s.tipo === "app") && !status.permisoNotificaciones)
      throw new Error("Permite leer las notificaciones para recibir avisos de las apps.");
    if (!status.permisoSms && requiresSms(enabled))
      throw new Error("Permite leer los SMS para registrar avisos de los bancos que solo envían mensajes.");
    const active = status.activos;
    const missingSms = !status.permisoSms && sources.some(s => s.tipo === "sms");
    const selectedBanks = enabled.slice();
    if (selectedBanks.some(b => !b.account || !accounts.some(a => a.id === b.account))) {
      // Al reintentar, la creación anterior pudo completarse sin que llegara la respuesta.
      await reload("accounts");
      const colors = store.accounts.map(a => a.palette);
      try {
        await ensureAccounts(selectedBanks,accounts,async name => {
          const palette = nextColor(colors);
          const account = await pb.collection("accounts").create<Account>({
            owner:session.id, name, bank:name, type:"ahorros", icon:"bank", palette, sort:colors.length, initial_balance:0,
          });
          colors.push(palette);
          return account;
        });
      } finally { await reload("accounts"); }
    }
    const items = [...selectedBanks.flatMap(b => b.sources.map(s => ({...s,account:b.account}))), ...extras];
    await call("origenes.activar", {items, activos:true});
    savedItems = items;
    try { localStorage.removeItem("avisos-inicio-" + session.id); } catch {}
    await android.refresh();
    notify.done((active ? "Se guardaron los cambios." : "Se activaron los avisos del banco.") + (missingSms ? " Falta permiso para leer los SMS." : ""));
    goBack("#/m?ver=avisos");
  }
  async function deactivate() {
    await call("origenes.activar", {items:savedItems,activos:false});
    await android.refresh();
    notify.done("Se desactivaron los avisos. Tus bancos y cuentas siguen guardados.");
  }
  async function assign(rule: Rule) {
    await call("reglas.guardar", rule);
    rules = rows(await call<Rule[]>("reglas.listar"));
    ref = "";
    notify.done("Se actualizaron las cuentas por terminación.");
  }
  async function test() {
    if (!current) return;
    const answer = await call<{ parsed?: Parsed; reason?: string; status: string }>("avisos.probar", {
      tipo: current.tipo,
      valor: current.valor,
      texto: sample,
    });
    const p = answer.parsed;
    result = answer.reason
      ? reasons[answer.reason] || "Revisa los datos del aviso."
      : p
        ? [txTypeLabel(p.type || ""), money(p.amount), p.description, store.account(p.account || "")?.name]
            .filter(Boolean)
            .join(" · ")
        : "Finanzas no identificó un movimiento.";
  }
</script>

{#if loading}<p role="status">Buscando bancos en este celular…</p>
{:else if error}<p role="alert">{error}</p>
  <Button onclick={load}>Reintentar</Button>
{:else}
  <section class="card card-body">
    <h2 class="card-title">Bancos y cuentas</h2>
    {#each list as b}
      <div class="line">
        <label class="choice">
          <input type="checkbox" disabled={busy} bind:checked={b.enabled} /><i
            class="choice-box hgi-stroke hgi-tick-01"
            aria-hidden="true"
          ></i>{b.nombre}
        </label>
        {#if b.enabled}
          <div class="account">
            <Select disabled={busy} aria-label={"Cuenta de " + b.nombre} bind:value={b.account}>
              <option value="">Crear cuenta «{b.nombre}»</option>
              {#each accounts as a}<option value={a.id}>{a.name}</option>{/each}
            </Select>
          </div>
        {/if}
      </div>
    {:else}<p>No encontramos bancos. Agrega uno en Opciones avanzadas.</p>{/each}
    {#if enabled.some(b => !b.account)}<p>Al guardar, Finanzas creará las cuentas de ahorros que falten, con saldo inicial de cero.</p>{/if}
  </section>
  <section class="card card-body">
    <h2 class="card-title">Permisos de Android</h2>
    {#each permissions as [cual, label, allowed]}
      <div class="line">
        <span>{label}</span>
        {#if allowed}<strong>Permitido</strong>
        {:else}<Button
            disabled={busy}
            aria-label={"Permitir: " + label}
            onclick={() =>
              run(async () => {
                await call("permiso.pedir", { cual });
                await android.refresh();
              })}
          >
            Permitir
          </Button>{/if}
      </div>
    {/each}
  </section>
  <Button variant="secondary" loading={busy} onclick={() => run(activate)}>{status.activos ? "Guardar cambios" : "Activar avisos"}</Button>
  {#if status.activos}
    <Button variant="ghost" disabled={busy} onclick={() => run(deactivate)}>Desactivar avisos</Button>
  {/if}
  <details
    class="card card-body"
    bind:open={advanced}
    ontoggle={(e) => {
      if (e.currentTarget.open) void run(advancedOptions);
    }}
  >
    <summary>Opciones avanzadas<Icon name="arrow-right-01"/></summary>
    <div class="fields">
      {#if advanced}
        <BankPicker {apps} {add} selected={sources.filter(s=>s.tipo==="app").map(s=>s.valor)}/>
      {/if}
      <h2 class="card-title">Palabras de alerta y apps excluidas</h2>
      <p>Recibe alertas si un aviso de otro banco contiene estas palabras. Excluye las apps que no quieras explorar.</p>
      <label>Filtro<Select bind:value={kind} onchange={() => value=""}>
        <option value="alerta">Palabra de alerta</option><option value="excluida">App excluida</option>
      </Select></label>
      {#if kind === "excluida"}
        <label>App para excluir<Select bind:value><option value="">Elige una app</option>
          {#each apps as app}<option value={app.paquete}>{app.nombre}</option>{/each}
        </Select></label>
      {:else}<label>Palabra de alerta<Input bind:value/></label>{/if}
      <Button disabled={!value.trim()} onclick={() => add(kind,value)}>{kind === "alerta" ? "Agregar palabra" : "Excluir app"}</Button>
      {#each extras as item}
        <div class="line">
          <span>
            {item.tipo === "alerta"
              ? item.valor
              : "Excluir " + (apps.find((a) => a.paquete === item.valor)?.nombre || item.valor)}
          </span>
          <Button aria-label={"Quitar " + item.valor} onclick={() => (extras = extras.filter((x) => x !== item))}>
            Quitar
          </Button>
        </div>
      {:else}<p>Agrega una palabra o elige una app para excluirla.</p>{/each}
      <p>Guarda los bancos y filtros con «{status.activos ? "Guardar cambios" : "Activar avisos"}».</p>
      <h2 class="card-title">Cuentas por terminación</h2>
      <p>Si tienes varias cuentas en un banco, asigna a cada una los últimos dígitos que aparecen en sus avisos.</p>
      {#each rules.filter((r) => r.ref) as r}
        <div class="line">
          <span>{r.origin} · {r.ref} · {store.account(r.account)?.name || "Sin cuenta"}</span>
          <Button disabled={busy} onclick={() => run(() => assign({ ...r, account: "" }))}>Quitar</Button>
        </div>
      {/each}
      <label>
        Origen para asignar una cuenta o probar un aviso
        <Select bind:value={selected}>
          <option value="">Elige un origen</option>
          {#each sources as s}<option value={origin(s)}>
              {s.tipo === "sms" ? "SMS" : "App"} · {apps.find((a) => a.paquete === s.valor)?.nombre || s.valor}
            </option>{/each}
        </Select>
      </label>
      <label>Terminación de la cuenta o tarjeta<Input bind:value={ref} /></label>
      <label>
        Cuenta<Select bind:value={account}>
          <option value="">Elige una cuenta</option>
          {#each accounts as a}<option value={a.id}>{a.name}</option>{/each}
        </Select>
      </label>
      <Button
        disabled={busy || !current || !ref.trim() || !account}
        onclick={() => run(() => assign({ origin: selected, ref: ref.trim(), account }))}
      >
        Guardar terminación
      </Button>
      <h2 class="card-title">Probar un aviso</h2>
      <p>Elige el origen arriba y pega un aviso para ver qué movimiento se registraría.</p>
      <label>Texto del aviso<Textarea bind:value={sample} /></label>
      <Button disabled={busy || !current || !sample.trim()} onclick={() => run(test)}>Probar sin registrar</Button>
      {#if result}<p role="status">{result}</p>{/if}
      {#if advanced}<Explore />{/if}
      <h2 class="card-title">Pegar configuración</h2>
      <label>Configuración anterior<Textarea bind:value={pasted} /></label>
      <p>Solo se importan las apps, los inicios de SMS, las palabras de alerta y las exclusiones.</p>
      <Button disabled={busy || !importLines(pasted)} onclick={stage}>Importar configuración</Button>
    </div>
  </details>
{/if}
<style>
  .account { min-width:0; flex:1 1 12rem; }
  .line:has(.account) { flex-wrap:wrap; gap:var(--sp-4); }
</style>
