import { connect, type Bridge } from "./androidBridge";
declare global {
  interface Window {
    FinanzasAndroid?: Bridge;
  }
}

export interface Estado {
  version: string;
  avisos: {
    activos: boolean;
    permisoNotificaciones: boolean;
    permisoSms: boolean;
    permisoPublicar: boolean;
    sinRestriccionBateria: boolean;
    pendientes: number;
    porRevisar: number;
    falloEn: number;
  };
  servidor: { activo: boolean; direcciones: string[]; mcp: boolean };
  actualizacion: {
    actual: string;
    automatica: boolean;
    revisada: number;
    disponible: { version: string; notas: string; tamano: number } | null;
  };
  bloqueo: { activo: boolean; disponible: boolean };
  respaldo: {
    conectado: boolean;
    activo: boolean;
    soloWifi: boolean;
    protegido: boolean;
    ultimo?: number | string;
    error?: string;
  };
}

let bridge = typeof window === "undefined" ? undefined : window.FinanzasAndroid;
export const simulated =
  import.meta.env.DEV && !bridge && new URLSearchParams(location.search).get("android") === "demo";
if (import.meta.env.DEV && simulated) {
  const simulator = import("./androidDemo");
  bridge = {
    onmessage: null,
    postMessage(text) {
      void simulator.then((m) =>
        m.receive(text, (data) => this.onmessage?.(new MessageEvent("message", { data: JSON.stringify(data) }))),
      );
    },
  };
}

let state = $state<Estado>();
let error = $state("");
const events = new EventTarget();
let version = 0;
export const { call, saveFile } = connect(bridge, (event, data) => {
  if (event === "estado") {
    const next = data as Estado | undefined;
    if (next?.avisos && next.bloqueo) {
      version++;
      state = next;
      error = "";
    } else void refresh();
  }
  events.dispatchEvent(new CustomEvent(event, { detail: data }));
});

async function refresh() {
  const request = ++version;
  try {
    const next = await call<Estado>("estado");
    if (version !== request) return;
    state = next;
    error = "";
  } catch (e) {
    if (request === version) error = (e as Error).message;
  }
}

export const android = {
  available: !!bridge,
  call,
  refresh,
  get state() {
    return state;
  },
  get error() {
    return error;
  },
  on(name: string, listener: EventListener) {
    events.addEventListener(name, listener);
    return () => events.removeEventListener(name, listener);
  },
};

// Android espera hexadecimal incluso cuando el tema usa OKLCH.
export function sendTheme(dark: boolean) {
  const ctx = document.createElement("canvas").getContext("2d")!;
  ctx.fillStyle = getComputedStyle(document.documentElement).backgroundColor;
  ctx.fillRect(0, 0, 1, 1);
  const rgb = ctx.getImageData(0, 0, 1, 1).data.slice(0, 3);
  const background = "#" + Array.from(rgb, (n) => n.toString(16).padStart(2, "0")).join("");
  return call("tema", { dark, background });
}
