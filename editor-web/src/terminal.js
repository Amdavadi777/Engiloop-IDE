// EngiLoop terminal: xterm.js in an Android WebView. Kotlin owns the PTY WebSocket
// (authenticated with the engine password) and passes output in via engiloopTerm.write;
// keystrokes go back through window.EngiLoopTerm (@JavascriptInterface).
import { Terminal } from "@xterm/xterm";
import { FitAddon } from "@xterm/addon-fit";
import "@xterm/xterm/css/xterm.css";

const host = window.EngiLoopTerm || { onInput() {}, onResize() {}, onReady() {} };

const DARK = { background: "#1b1b1f", foreground: "#e4e1e6", cursor: "#b8c4ff", selectionBackground: "#3c4a7a" };
const LIGHT = { background: "#fdfbff", foreground: "#1b1b1f", cursor: "#3d5ba9", selectionBackground: "#c9d3ff" };

const term = new Terminal({
  fontFamily: "'JetBrains Mono', 'Droid Sans Mono', monospace",
  fontSize: 13,
  cursorBlink: true,
  scrollback: 5000,
  allowProposedApi: false,
  theme: DARK,
});
const fit = new FitAddon();
term.loadAddon(fit);
term.open(document.getElementById("terminal"));

// Sticky modifiers from the on-screen key row: the next key is sent with Ctrl or Alt.
let ctrl = false;
let alt = false;

function applyModifiers(data) {
  if (data.length !== 1) { ctrl = alt = false; return data; }
  let out = data;
  if (ctrl) {
    const c = data.toUpperCase().charCodeAt(0);
    if (c >= 64 && c <= 95) out = String.fromCharCode(c - 64);
    else if (data === " ") out = "\u0000";
    else if (data === "?") out = "\u007f";
  }
  if (alt) out = "\u001b" + out;
  ctrl = alt = false;
  return out;
}

term.onData((data) => host.onInput(applyModifiers(data)));

let lastSize = "";
function resize() {
  try { fit.fit(); } catch (e) { return; }
  const key = term.cols + "x" + term.rows;
  if (key !== lastSize) { lastSize = key; host.onResize(term.cols, term.rows); }
}
new ResizeObserver(() => resize()).observe(document.getElementById("terminal"));

window.engiloopTerm = {
  write(text) { term.write(text); },
  reset() { term.reset(); },
  focus() { term.focus(); },
  setDark(dark) { term.options.theme = dark ? DARK : LIGHT; document.body.style.background = (dark ? DARK : LIGHT).background; },
  setFontSize(px) { term.options.fontSize = px; resize(); },
  modifier(name) { if (name === "ctrl") ctrl = !ctrl; if (name === "alt") alt = !alt; term.focus(); return { ctrl, alt }; },
  size() { return { cols: term.cols, rows: term.rows }; },
};

resize();
host.onReady();
