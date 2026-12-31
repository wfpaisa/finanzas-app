export interface Bridge {
  postMessage(text: string): void;
  onmessage: ((event: MessageEvent<string>) => void) | null;
}

export function connect(
  bridge: Bridge | undefined,
  onEvent: (event: string, data: unknown) => void,
  timeout = 20000,
) {
  let serial = 0;

  const pending = new Map<number, (ok: boolean, value: unknown) => void>();
  const dialogs = new Set([
    "permiso.pedir",
    "archivo.fin",
    "respaldo.conectar",
    "respaldo.guardarArchivo",
    "respaldo.restaurarArchivo",
    "bloqueo.cambiar",
    "actualizacion.buscar",
    "actualizacion.instalar",
  ]);

  function receive(text: string) {
    let message;
    try {
      message = JSON.parse(text);
    } catch {
      return;
    }
    if (!message) return;
    const { id, ok, result, error: reason, event, data } = message;
    if (!event) return pending.get(id)?.(ok, ok ? result : reason);
    onEvent(event, data);
  }
  if (bridge) bridge.onmessage = (e) => receive(e.data);

  function call<T = void>(method: string, params: object = {}): Promise<T> {
    return new Promise((resolve, reject) => {
      if (!bridge) return reject(new Error("Abre Finanzas en Android para usar esta opción."));
      const id = ++serial;
      const timer = dialogs.has(method)
        ? undefined
        : setTimeout(
            () => finish(false, "Este celular tardó demasiado en responder. Inténtalo de nuevo."),
            method.startsWith("respaldo.") ? 300000 : timeout,
          );
      function finish(ok: boolean, value: unknown) {
        clearTimeout(timer);
        pending.delete(id);
        if (ok) resolve(value as T);
        else
          reject(
            new Error(
              (typeof value === "string" && value) || "No se pudo completar la solicitud. Inténtalo de nuevo.",
            ),
          );
      }
      pending.set(id, finish);
      try {
        bridge.postMessage(JSON.stringify({ id, method, params }));
      } catch {
        finish(false, null);
      }
    });
  }

  async function saveFile(blob: Blob, nombre: string) {
    const { id } = await call<{ id: string }>("archivo.inicio", { nombre, tipo: blob.type || "application/zip" });
    const size = 384 * 1024;
    for (let i = 0; i < blob.size; i += size) {
      const bytes = new Uint8Array(await blob.slice(i, i + size).arrayBuffer());
      let binary = "";
      for (let j = 0; j < bytes.length; j += 8192) binary += String.fromCharCode(...bytes.subarray(j, j + 8192));
      await call("archivo.parte", { id, base64: btoa(binary) });
    }
    await call("archivo.fin", { id });
  }

  return { call, saveFile };
}
