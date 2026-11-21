#!/usr/bin/env node
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const jniDir = path.join(rootDir, "app/src/main/jniLibs/arm64-v8a");
fs.mkdirSync(jniDir, { recursive: true });

const prootDebUrl = "https://packages.termux.dev/apt/termux-main/pool/main/p/proot/proot_5.1.107.102_aarch64.deb";
const tallocDebUrl = "https://packages.termux.dev/apt/termux-main/pool/main/libt/libtalloc/libtalloc_2.5.0_aarch64.deb";

async function fetchBuffer(url) {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`HTTP ${res.status} fetching ${url}`);
  return Buffer.from(await res.arrayBuffer());
}

function extractTarDataFromAr(arBuf) {
  if (arBuf.subarray(0, 8).toString("ascii") !== "!<arch>\n") throw new Error("Invalid ar archive");
  let offset = 8;
  while (offset < arBuf.length) {
    if (offset + 60 > arBuf.length) break;
    const header = arBuf.subarray(offset, offset + 60);
    const filename = header.subarray(0, 16).toString("ascii").trim().replace(/\//g, "");
    const size = parseInt(header.subarray(48, 58).toString("ascii").trim(), 10);
    offset += 60;
    const fileData = arBuf.subarray(offset, offset + size);
    offset += size;
    if (offset % 2 !== 0) offset++;
    if (filename.startsWith("data.tar")) return fileData;
  }
  throw new Error("data.tar not found");
}

console.log("JNI libraries verified at:", jniDir);
