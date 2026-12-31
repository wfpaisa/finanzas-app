/**
 * Versiones nuevas de la app de Android. La búsqueda la hace el celular (ver
 * updates/Updates.kt); aquí queda la descarga en curso, que se ve igual en el
 * aviso al abrir y en Más → Actualizaciones.
 */
import { android, call } from "./android.svelte";
import { shouldWarn } from "./updates";

type Action = "buscar" | "instalar" | "automatica";

let busy = $state<"" | Action>("");
let percent = $state(0);
let error = $state("");
/** La versión del aviso que ya se cerró. Vive lo que dura abierta la app. */
let dismissed = $state("");

android.on("actualizacion", (e) => {
  const { recibido, total } = (e as CustomEvent<{ recibido: number; total: number }>).detail;
  percent = Math.floor((recibido / total) * 100);
});

export const updates = {
  get busy() {
    return busy;
  },
  get percent() {
    return percent;
  },
  get error() {
    return error;
  },
  /** Si el aviso de versión nueva debe estar a la vista. */
  get warn() {
    return shouldWarn(android.state?.actualizacion, dismissed);
  },
  /** Cierra el aviso; vuelve a salir al abrir la app otra vez o con otra versión. */
  dismiss() {
    dismissed = android.state?.actualizacion.disponible?.version ?? "";
  },
  async run(action: Action, params = {}) {
    if (busy) return;
    busy = action;
    error = "";
    percent = 0;
    try {
      await call("actualizacion." + action, params);
      await android.refresh();
    } catch (e) {
      error = (e as Error).message;
    } finally {
      busy = "";
    }
  },
};
