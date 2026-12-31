import { pb } from "./pb.svelte";
import { BANCOS } from "./bancos";
import type { Estado } from "./android.svelte";
import type { Source, Rule } from "../components/android/origins";
import type { Notice } from "../components/android/notices";
import type { Transaction } from "./types";

const mode = new URLSearchParams(location.search).get("estado");
const empty = mode === "vacio" || mode === "inicio";
const state: Estado = {
  version: "demo",
  bloqueo: { activo: false, disponible: mode !== "sin-bloqueo" },
  actualizacion: { actual: "1.1.0", automatica: true, revisada: empty ? 0 : Date.now(), disponible: null },
  servidor: { activo: false, mcp: false, direcciones: [] },
  respaldo: { conectado: !empty, activo: false, soloWifi: true, protegido: false, ultimo: empty ? 0 : Date.now() },
  avisos: {
    activos: !empty,
    permisoNotificaciones: !empty,
    permisoPublicar: !empty,
    permisoSms: mode === "permisos",
    sinRestriccionBateria: false,
    pendientes: 0,
    porRevisar: 0,
    falloEn: 0,
  },
};
const release = {
  version: "1.2.0",
  notas: "- Busca movimientos por etiqueta.\n- Corrige el orden de los programados.",
  tamano: 40000000,
};
if (mode === "actualizacion") state.actualizacion.disponible = release;
const apps = [...BANCOS.slice(0, 2), { nombre: "Banco Demo", paquete: "app.demo" }];
const sample = { description: "Tienda Demo", amount: 45000, type: "expense" };
const notice = (id: number): Notice => ({
  id,
  origin: "app:app.demo",
  sender: "Banco Demo",
  receivedAt: Date.now() - id * 60000,
  text: "Compraste $45.000 en Tienda Demo con tu tarjeta *1234.",
  parsed: sample,
});
function registered(n: Notice): Notice {
  return {
    ...n,
    transaction: {
      owner: "",
      external_id: "",
      collectionName: "transactions",
      collectionId: "",
      ...n.parsed,
      source: "notificacion",
      id: "demo" + n.id,
      date: new Date(n.receivedAt).toISOString(),
      tags: [],
      attachments: [],
      notes: "",
      account: n.parsed?.account || "",
      category: n.parsed?.category || "",
      to_account: n.parsed?.to_account || "",
    } as Transaction,
  };
}
const groups: Record<string, Notice[]> = {
  revisar: empty
    ? []
    : [
        notice(1),
        {
          ...notice(2),
          reason: "to_account",
          parsed: { type: "transfer", amount: 50000 },
          text: "Transferiste $50.000.",
        },
      ],
  registrados: empty ? [] : [registered(notice(3))],
  descartados: empty ? [] : [{ ...notice(4), reason: "declined", text: "Compra rechazada en Tienda Demo." }],
};
let next = 5;
let visible = empty ? [] : [{ clave: "1", nombre: "Banco Demo", titulo: "Compra", texto: notice(1).text }];
let exploration = false;
let explored = visible.slice();
let origins: Source[] = [];
let rules: Rule[] = [];
let copies:import("../components/android/backups").Copy[] = empty ? [] : [{ id: "1", nombre: "finanzas-2026-01-01-1010.zip", bytes: 235000 }];
const permissions = {
  sms: "permisoSms",
  notificaciones: "permisoNotificaciones",
  publicar: "permisoPublicar",
  bateria: "sinRestriccionBateria",
} as const;

export function receive(text: string, send: (message: unknown) => void) {
  const { id, method, params: p } = JSON.parse(text);
  const reply = (result: unknown = true) => send({ id, ok: true, result });
  if (mode === "error" && !["tema", "sesion", "estado"].includes(method))
    return send({ id, ok: false, error: "No se pudo consultar este celular. Inténtalo de nuevo." });
  if (mode === "cargando" && method !== "tema") return;
  state.avisos.porRevisar = groups.revisar.length;
  switch (method) {
    case "estado":
      return reply(state);
    case "sesion":
    case "tema":
    case "archivo.parte":
    case "archivo.fin":
      return reply();
    case "archivo.inicio":
      return reply({ id: "demo" });
    case "bloqueo.cambiar":
      state.bloqueo.activo = p.activo;
      break;
    case "permiso.pedir":
      state.avisos[permissions[p.cual as keyof typeof permissions]] = true;
      break;
    case "actualizacion.buscar":
      state.actualizacion.revisada = Date.now();
      state.actualizacion.disponible = mode === "vacio" ? null : release;
      send({ event: "estado", data: state });
      return reply(state.actualizacion);
    case "actualizacion.automatica":
      state.actualizacion.automatica = p.activo;
      break;
    case "actualizacion.instalar": {
      let step = 0;
      const timer = setInterval(() => {
        send({ event: "actualizacion", data: { recibido: (++step * release.tamano) / 10, total: release.tamano } });
        if (step < 10) return;
        clearInterval(timer);
        reply();
      }, 200);
      return;
    }
    case "servidor.estado":
      return reply(state.servidor);
    case "servidor.cambiar":
      state.servidor.activo = p.activo;
      state.servidor.direcciones = p.activo ? ["http://192.0.2.1:3434"] : [];
      break;
    case "servidor.mcp":
      state.servidor.mcp = p.activo;
      break;
    case "respaldo.estado":
      return reply(state.respaldo);
    case "respaldo.listar":
      return reply(copies);
    case "respaldo.conectar":
    case "respaldo.desconectar":
      state.respaldo.conectado = method === "respaldo.conectar";
      if (!state.respaldo.conectado) state.respaldo.activo=false;
      break;
    case "respaldo.configurar":
      Object.assign(state.respaldo, { activo: p.activo, soloWifi: p.soloWifi });
      if (p.clave || p.quitarClave) state.respaldo.protegido = !!p.clave;
      break;
    case "respaldo.ahora":
      state.respaldo.ultimo = Date.now();
      copies.unshift({
        id: String(next++),
        bytes: 540000, fecha:Date.now(), nombre: "finanzas-" + Date.now() + (state.respaldo.protegido ? ".finz" : ".zip"),
      });
      break;
    case "respaldo.guardarArchivo":
    case "respaldo.restaurarArchivo":
    case "respaldo.restaurar":
      return reply();
    case "origenes.apps":
      return reply(mode === "vacio" ? [] : apps);
    case "origenes.sugeridos":
      return reply(mode === "vacio" ? [] : apps.slice(0, 2));
    case "origenes.listar":
      return reply(origins);
    case "origenes.activar":
      origins = p.items;
      state.avisos.activos = p.activos ?? true;
      break;
    case "origenes.importar":
      for (const line of p.texto.split("\n")) {
        const [key, ...rest] = line.split(":");
        origins.push({
          tipo: key === "prefijo" ? "sms" : key === "excluir" ? "excluida" : key,
          valor: rest.join(":").trim(),
        });
      }
      break;
    case "reglas.listar":
      return reply(rules);
    case "reglas.guardar":
      rules = rules.filter((x) => x.origin !== p.origin || x.ref !== p.ref);
      if (p.account) rules.push(p);
      break;
    case "exploracion.estado":
      return reply({ activo: exploration });
    case "exploracion.listar":
      return reply(explored);
    case "exploracion.iniciar":
      exploration = true;
      explored = visible.slice();
      break;
    case "exploracion.detener":
      exploration = false;
      break;
    case "exploracion.borrar":
      explored = [];
      break;
    case "avisos.probar": {
      const amount = p.texto.match(/[\d.]+/)?.[0];
      return reply(
        amount ? { parsed: { ...sample, amount: Number(amount.replaceAll(".", "")) } } : { reason: "amount" },
      );
    }
    case "avisos.listar":
      return reply({ items: groups[p.grupo], hayMas: false });
    case "avisos.visibles":
      return reply(visible);
    case "avisos.agregarVisible":
      visible = [];
      groups.revisar.unshift(notice(next++));
      break;
    case "avisos.reintentar":
    case "avisos.recuperar":
    case "avisos.descartar":
    case "avisos.resolver": {
      const list = method === "avisos.recuperar" ? groups.descartados : groups.revisar;
      const [item] = list.splice(
        list.findIndex((n) => n.id === p.id),
        1,
      );
      if (method === "avisos.recuperar") groups.revisar.unshift({ ...item, reason: undefined });
      else if (method === "avisos.descartar") groups.descartados.unshift({ ...item, reason: "manual" });
      else {
        groups.registrados.unshift(registered({ ...item, parsed: p.choice ?? item.parsed }));
        send({ event: "movimientos" });
      }
      break;
    }
    default:
      return send({ id, ok: false, error: "Esta opción no está disponible." });
  }
  state.avisos.porRevisar = groups.revisar.length;
  send({ event: "estado", data: state });
  reply();
}

// La sesión y las cuentas de prueba viven solo en esta pestaña.
export function start() {
  const record = {
    id: "demo",
    name: "Ana Perez",
    email: "demo@ejemplo.com",
    collectionId: "users",
    collectionName: "users",
  };
  const token = "demo." + btoa(JSON.stringify({ exp: Date.now() / 1000 + 86400 })) + ".demo";
  const accounts = empty ? [] : [{ id: "ahorros", name: "Ahorros", type: "ahorros", palette: "tint-1" }];
  pb.realtime.subscribe = async () => async () => {};
  pb.beforeSend = (url, options) => ({
    url,
    options: {
      ...options,
      fetch: async () => {
        const path = new URL(url).pathname;
        if (path.endsWith("/setup") && options.method !== "POST") return Response.json({ open: true });
        if (path.endsWith("/setup") || path.includes("/auth-")) return Response.json({ record, token });
        const transactions = groups.registrados.map((n) => n.transaction);
        if (path.endsWith("/backup")) return Response.json({ app: "finanzas", data: { transactions } });
        if (path.includes("/accounts/") && options.method === "POST") {
          const account = { ...JSON.parse(String(options.body)), id: "cuenta" + next++ };
          accounts.push(account);
          return Response.json(account);
        }
        if (path.includes("/accounts/") && options.method === "PATCH") {
          const account = accounts.find(a=>a.id===path.split("/").at(-1));
          if (account) return Response.json(Object.assign(account,JSON.parse(String(options.body))));
        }
        const items = path.includes("/accounts/")
          ? accounts
          : path.includes("/transactions/")
            ? transactions
            : path.includes("/categories/")
              ? [{ id: "compras", name: "Compras", kind: "expense", palette: "tint-1" }]
              : [];
        return Response.json({ items, totalItems: items.length, totalPages: 1, page: 1, perPage: 500 });
      },
    },
  });
  if (mode !== "inicio") pb.authStore.save(token, record);
}
