<!-- Exporta e importa los datos de la cuenta para pasarlos entre la web y el celular. -->
<script lang="ts">
  import { android, saveFile } from "../../lib/android.svelte";
  import type { Backup, BackupFiles } from "../../lib/backupZip";
  import { notify } from "../../lib/notify.svelte";
  import { pb } from "../../lib/pb.svelte";
  import { reload, touchTransactions } from "../../lib/store.svelte";
  import Icon from "../Icon.svelte";
  import { Button, ConfirmDialog } from "../ui";

  let exporting = $state(false);
  let backupFile = $state<{ name: string; data: Backup; files: BackupFiles; count: number; attachments: number } | null>(null);
  let restoring = $state(false);
  let fileInput = $state<HTMLInputElement>();

  async function exportBackup() {
    exporting = true;
    try {
      const { exportZip } = await import("../../lib/backupZip");
      const blob = await exportZip();
      const name = `finanzas-datos-${new Date().toISOString().slice(0, 10)}.zip`;
      if (android.available) return await saveFile(blob, name);
      const a = document.createElement("a");
      a.href = URL.createObjectURL(blob);
      a.download = name;
      a.click();
      URL.revokeObjectURL(a.href);
    } catch (err) {
      notify.fail(err);
    } finally {
      exporting = false;
    }
  }

  async function pickBackup(file: File | undefined) {
    if (!file) return;
    try {
      const { readBackup } = await import("../../lib/backupZip");
      const { backup, files } = await readBackup(file);
      const count = backup.data.transactions?.length ?? 0;
      const attachments = [...files.values()].reduce((n, l) => n + l.length, 0);
      backupFile = { name: file.name, data: backup, files, count, attachments };
    } catch (err) {
      notify.fail(err);
    } finally {
      if (fileInput) fileInput.value = "";
    }
  }

  async function restoreBackup() {
    if (!backupFile) return;
    restoring = true;
    try {
      const r = await pb.send<{ transactions: number; accounts: number; files?: Record<string, string> }>("/api/finanzas/backup", {
        method: "POST",
        body: backupFile.data,
      });
      let failed = 0;
      if (backupFile.files.size) {
        const { uploadFiles } = await import("../../lib/backupZip");
        failed = await uploadFiles(backupFile.files, r.files ?? {});
      }
      // El respaldo trae el nombre y el color de fondo: la sesión los recoge.
      await pb.collection("users").authRefresh();
      await reload();
      touchTransactions();
      const attachments = backupFile.attachments - failed;
      backupFile = null;
      notify.done(`Importado: ${r.accounts} cuentas y ${r.transactions} movimientos${attachments ? `, con ${attachments} adjuntos` : ""}.`);
      if (failed) notify.fail(new Error(`${failed} adjuntos no se pudieron subir.`));
    } catch (err) {
      notify.fail(err);
    } finally {
      restoring = false;
    }
  }
</script>

<div class="card">
  <div class="card-head">
    <div>
      <h3 class="card-title">Importar y exportar</h3>
      <p class="card-sub">Pasa tus cuentas, categorías, movimientos, programaciones, ahorros y adjuntos entre la versión web y la de Android.</p>
    </div>
  </div>
  <div class="card-body data-actions">
    <Button loading={exporting} onclick={exportBackup}><Icon name="database-export" />Exportar mis datos</Button>
    <Button onclick={() => fileInput?.click()}><Icon name="database-import" />Importar datos</Button>
    <input bind:this={fileInput} type="file" accept=".zip,.json,application/zip,application/json" hidden onchange={(e) => pickBackup(e.currentTarget.files?.[0])} />
    <p class="small muted">Importar acepta un archivo ZIP o JSON creado con «Exportar mis datos» y reemplaza tus datos actuales.</p>
  </div>
</div>

<ConfirmDialog
  open={!!backupFile}
  onClose={() => (backupFile = null)}
  title="Importar datos"
  message={`${backupFile?.name} contiene ${backupFile?.count} movimientos${backupFile?.attachments ? ` y ${backupFile.attachments} adjuntos` : ""}. Al continuar, reemplazará todos tus datos actuales. Expórtalos primero si quieres conservarlos.`}
  confirmLabel="Reemplazar todo"
  busy={restoring}
  onConfirm={restoreBackup}
/>

<style>
  .data-actions {
    display: flex;
    flex-wrap: wrap;
    gap: var(--sp-8);

    & p {
      flex-basis: 100%;
      margin: 0;
    }
  }
</style>
