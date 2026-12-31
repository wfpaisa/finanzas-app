<script lang="ts">
  import Icon from "../Icon.svelte";
  import { android } from "../../lib/android.svelte";
  import { session } from "../../lib/pb.svelte";
  const status = $derived(android.state?.avisos);
  const count = $derived(status?.porRevisar ?? 0);
  const key = "avisos-inicio-" + session.id;
  let invite = $state(false);
  if (android.available) {
    try { invite = localStorage.getItem(key) === "1"; } catch {}
  }
  function dismiss() {
    invite = false;
    try { localStorage.removeItem(key); } catch {}
  }
  const missing = $derived(status?.activos && (!status.permisoNotificaciones || !status.permisoPublicar || !status.permisoSms));
</script>

{#if status && (count || missing || (invite && !status.activos))}
  <div class="card notice">
    <a href={count ? "#/m?ver=avisos" : "#/m?ver=avisos-config"}>
      <Icon name="notification-01" size={19} />
      <span>{count ? (count === 1 ? "1 aviso del banco por revisar" : count + " avisos del banco por revisar") : missing ? "Revisa los permisos de los avisos del banco" : "Activa los avisos del banco para registrar movimientos automáticamente"}</span>
      <Icon name="arrow-right-01" size={16} />
    </a>
    {#if invite && !status.activos && !count}
      <button type="button" class="btn-icon" aria-label="Ocultar sugerencia de avisos" onclick={dismiss}><Icon name="cancel-01" /></button>
    {/if}
  </div>
{/if}
<style>
  .notice, .notice a { display:flex; flex-direction:row; align-items:center; }
  .notice a { flex:1; min-width:0; gap:var(--sp-10); padding:var(--sp-12) var(--sp-16); min-height:48px; color:var(--text-primary); text-decoration:none; font-weight:600; }
  .notice span { flex:1; font-size:0.95rem; line-height:1.35; text-align:left; overflow-wrap:anywhere; }
  .notice button { margin-right:var(--sp-8); min-width:44px; min-height:44px; }
</style>
