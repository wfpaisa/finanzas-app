import "./styles/fonts.css";
import { android, simulated } from "./lib/android.svelte";
import "./styles/global.css";
import "./styles/app.css";
import "./styles/finanzas.css";
import "./styles/glass.css";
import "./styles/solido.css";
import "./styles/transitions.css";
import "./styles/android.css";

import { mount } from "svelte";

import App from "./App.svelte";

const root = document.getElementById("root");
if (!root) throw new Error("Falta el elemento #root en el HTML");

if (import.meta.env.DEV && simulated) {
  void import("./lib/androidDemo").then((m) => {
    m.start();
    mount(App, { target: root });
  });
} else mount(App, { target: root });

// La app queda guardada en el teléfono para abrir sin internet (public/sw.js).
// En desarrollo no: pelearía con la recarga en caliente de Vite.
if (import.meta.env.PROD && !android.available && "serviceWorker" in navigator) {
  addEventListener("load", () => void navigator.serviceWorker.register("/sw.js").catch(() => {}));
}
