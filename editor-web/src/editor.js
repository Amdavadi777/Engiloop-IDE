// EngiLoop code editor: CodeMirror 6 running in an Android WebView.
// Talks to Kotlin through window.EngiLoopHost (@JavascriptInterface) and exposes
// window.engiloop for Kotlin to call via evaluateJavascript.
import { EditorState, Compartment } from "@codemirror/state";
import {
  EditorView, keymap, lineNumbers, highlightActiveLine, highlightActiveLineGutter,
  drawSelection, dropCursor, rectangularSelection, crosshairCursor, highlightSpecialChars,
} from "@codemirror/view";
import { defaultKeymap, history, historyKeymap, indentWithTab, undo, redo } from "@codemirror/commands";
import { searchKeymap, highlightSelectionMatches, openSearchPanel, gotoLine } from "@codemirror/search";
import {
  foldGutter, foldKeymap, indentOnInput, bracketMatching, syntaxHighlighting,
  defaultHighlightStyle, StreamLanguage, indentUnit,
} from "@codemirror/language";
import { autocompletion, completionKeymap, closeBrackets, closeBracketsKeymap } from "@codemirror/autocomplete";
import { MergeView } from "@codemirror/merge";
import { kotlin, dart } from "@codemirror/legacy-modes/mode/clike";
import { shell } from "@codemirror/legacy-modes/mode/shell";
import { javascript } from "@codemirror/lang-javascript";
import { python } from "@codemirror/lang-python";
import { html } from "@codemirror/lang-html";
import { css } from "@codemirror/lang-css";
import { json } from "@codemirror/lang-json";
import { xml } from "@codemirror/lang-xml";
import { java } from "@codemirror/lang-java";
import { cpp } from "@codemirror/lang-cpp";
import { php } from "@codemirror/lang-php";
import { sql } from "@codemirror/lang-sql";
import { yaml } from "@codemirror/lang-yaml";
import { markdown } from "@codemirror/lang-markdown";

const host = window.EngiLoopHost || {
  onChange() {}, onSave() {}, onReady() {}, onCursor() {},
};

const LANGS = {
  kt: () => StreamLanguage.define(kotlin), kts: () => StreamLanguage.define(kotlin),
  dart: () => StreamLanguage.define(dart),
  sh: () => StreamLanguage.define(shell), bash: () => StreamLanguage.define(shell),
  js: () => javascript(), mjs: () => javascript(), cjs: () => javascript(),
  jsx: () => javascript({ jsx: true }), ts: () => javascript({ typescript: true }),
  tsx: () => javascript({ jsx: true, typescript: true }),
  py: () => python(), html: () => html(), htm: () => html(), vue: () => html(),
  css: () => css(), scss: () => css(), json: () => json(),
  xml: () => xml(), svg: () => xml(), java: () => java(),
  c: () => cpp(), h: () => cpp(), cpp: () => cpp(), cc: () => cpp(), hpp: () => cpp(),
  php: () => php(), sql: () => sql(), yml: () => yaml(), yaml: () => yaml(),
  md: () => markdown(), markdown: () => markdown(),
};

function languageFor(name) {
  const lower = (name || "").toLowerCase();
  if (lower === "dockerfile" || lower.endsWith(".gradle")) return StreamLanguage.define(kotlin);
  const ext = lower.includes(".") ? lower.split(".").pop() : "";
  const f = LANGS[ext];
  return f ? f() : [];
}

function themeFor(dark) {
  return EditorView.theme({
    "&": { height: "100%", fontSize: "var(--engiloop-font, 14px)", backgroundColor: dark ? "#1b1b1f" : "#fdfbff", color: dark ? "#e4e1e6" : "#1b1b1f" },
    ".cm-scroller": { fontFamily: "'JetBrains Mono', 'Droid Sans Mono', monospace", lineHeight: "1.5" },
    ".cm-gutters": { backgroundColor: dark ? "#1b1b1f" : "#fdfbff", color: dark ? "#8f8f99" : "#77777f", border: "none" },
    ".cm-activeLine, .cm-activeLineGutter": { backgroundColor: dark ? "#2a2a31" : "#eeeef6" },
    "&.cm-focused .cm-selectionBackground, .cm-selectionBackground": { backgroundColor: dark ? "#3c4a7a" : "#c9d3ff" },
    ".cm-cursor": { borderLeftColor: dark ? "#b8c4ff" : "#3d5ba9" },
  }, { dark });
}

const language = new Compartment();
const theme = new Compartment();
const readOnly = new Compartment();
const wrap = new Compartment();
const tabSize = new Compartment();

let view = null;
let merge = null;
let savedText = "";
let pendingSave = null;
let lineEnding = "\n";
let currentPath = "";
let lastDirty = false;

function notifyChange() {
  const dirty = view.state.doc.toString() !== savedText;
  if (dirty !== lastDirty) { lastDirty = dirty; host.onChange(currentPath, dirty); }
}

function extensions(opts) {
  return [
    lineNumbers(), highlightActiveLineGutter(), highlightSpecialChars(), history(), foldGutter(),
    drawSelection(), dropCursor(), EditorState.allowMultipleSelections.of(true), indentOnInput(),
    syntaxHighlighting(defaultHighlightStyle, { fallback: true }), bracketMatching(), closeBrackets(),
    autocompletion(), rectangularSelection(), crosshairCursor(), highlightActiveLine(), highlightSelectionMatches(),
    keymap.of([
      { key: "Mod-s", run: () => { save(); return true; }, preventDefault: true },
      { key: "Mod-g", run: gotoLine },
      ...closeBracketsKeymap, ...defaultKeymap, ...searchKeymap, ...historyKeymap,
      ...foldKeymap, ...completionKeymap, indentWithTab,
    ]),
    language.of(languageFor(opts.name)),
    theme.of(themeFor(!!opts.dark)),
    readOnly.of(EditorState.readOnly.of(!!opts.readOnly)),
    wrap.of(opts.wrap ? EditorView.lineWrapping : []),
    tabSize.of([EditorState.tabSize.of(opts.tabSize || 4), indentUnit.of(" ".repeat(opts.tabSize || 4))]),
    EditorView.updateListener.of((u) => {
      if (u.docChanged) notifyChange();
      if (u.selectionSet || u.docChanged) {
        const pos = u.state.selection.main.head;
        const line = u.state.doc.lineAt(pos);
        host.onCursor(line.number, pos - line.from + 1);
      }
    }),
  ];
}

function root() { return document.getElementById("editor"); }

function destroy() {
  if (view) { view.destroy(); view = null; }
  if (merge) { merge.destroy(); merge = null; }
  root().innerHTML = "";
}

/** Text is stored with "\n" in the editor; the original line ending is restored on save. */
function normalise(text) {
  lineEnding = text.includes("\r\n") ? "\r\n" : "\n";
  return lineEnding === "\r\n" ? text.replace(/\r\n/g, "\n") : text;
}

function open(text, opts) {
  destroy();
  currentPath = (opts && opts.path) || "";
  lastDirty = false;
  pendingSave = null;
  savedText = normalise(text || "");
  view = new EditorView({ state: EditorState.create({ doc: savedText, extensions: extensions(opts || {}) }), parent: root() });
  view.focus();
  notifyChange();
}

function content() {
  const t = view ? view.state.doc.toString() : "";
  return lineEnding === "\r\n" ? t.replace(/\n/g, "\r\n") : t;
}

/** Hands the text to Kotlin for writing. Only sends when there are unsaved changes. */
function save(force) {
  if (!view || !currentPath) return;
  const text = view.state.doc.toString();
  if (!force && text === savedText) return;
  pendingSave = text;
  host.onSave(currentPath, content());
}

/** Kotlin calls this after the file was written to disk, so the dirty marker clears. */
function markSaved(path) {
  if (!view || path !== currentPath || pendingSave === null) return;
  savedText = pendingSave;
  pendingSave = null;
  notifyChange();
}

function isDirty() { return !!view && view.state.doc.toString() !== savedText; }

/** Read-only side-by-side (or stacked on narrow screens) diff of an agent change. */
function diff(original, modified, opts) {
  destroy();
  currentPath = "";
  const o = opts || {};
  const shared = [lineNumbers(), syntaxHighlighting(defaultHighlightStyle, { fallback: true }), languageFor(o.name),
    themeFor(!!o.dark), EditorState.readOnly.of(true), EditorView.lineWrapping];
  merge = new MergeView({
    a: { doc: normalise(original || ""), extensions: shared },
    b: { doc: normalise(modified || ""), extensions: shared },
    parent: root(), orientation: "a-b", collapseUnchanged: { margin: 3, minSize: 6 }, gutter: true,
  });
}

function run(cmd) {
  if (!view) return false;
  switch (cmd) {
    case "undo": return undo(view);
    case "redo": return redo(view);
    case "find": return openSearchPanel(view);
    case "goto": return gotoLine(view);
    default: return false;
  }
}

function setOption(name, value) {
  if (!view) return;
  const effects = {
    dark: () => theme.reconfigure(themeFor(!!value)),
    readOnly: () => readOnly.reconfigure(EditorState.readOnly.of(!!value)),
    wrap: () => wrap.reconfigure(value ? EditorView.lineWrapping : []),
    tabSize: () => tabSize.reconfigure([EditorState.tabSize.of(value), indentUnit.of(" ".repeat(value))]),
    fontSize: () => { document.documentElement.style.setProperty("--engiloop-font", value + "px"); return null; },
  }[name];
  const e = effects && effects();
  if (e) view.dispatch({ effects: e });
}

function goTo(line, col) {
  if (!view) return;
  const l = view.state.doc.line(Math.max(1, Math.min(line, view.state.doc.lines)));
  const pos = Math.min(l.from + Math.max(0, (col || 1) - 1), l.to);
  view.dispatch({ selection: { anchor: pos }, scrollIntoView: true });
  view.focus();
}

window.engiloop = { open, content, save, markSaved, isDirty, diff, run, setOption, goTo };
host.onReady();
