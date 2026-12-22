// Optional portable desktop runner for the wasm32-wasip1 build. Expose only the output directory.
import { WASI } from "node:wasi";
import { readFileSync, mkdirSync } from "node:fs";
import { resolve } from "node:path";

const [modulePath, output, depth, iterations, ...flops] = process.argv.slice(2);
if (!flops.length) throw Error("Pass wasm file, output directory, depth, iteration count and flops");
mkdirSync(output, { recursive: true });
const wasi = new WASI({
  version: "preview1",
  args: ["android_textures", "/out", depth, iterations, ...flops],
  preopens: { "/out": resolve(output) },
});
const { instance } = await WebAssembly.instantiate(readFileSync(modulePath), wasi.getImportObject());
process.exitCode = wasi.start(instance);
