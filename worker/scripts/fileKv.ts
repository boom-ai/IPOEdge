import { existsSync, mkdirSync, readFileSync, renameSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";

/** The three KV operations the pipeline uses, backed by one JSON file per key. */
export function fileKv(dir: string): KVNamespace {
  mkdirSync(dir, { recursive: true });
  const file = (key: string) => join(dir, `${encodeURIComponent(key)}.json`);
  const kv = {
    async get(key: string, type?: string) {
      const f = file(key);
      if (!existsSync(f)) return null;
      const s = readFileSync(f, "utf8");
      return type === "json" ? JSON.parse(s) : s;
    },
    async put(key: string, value: string) {
      const f = file(key);
      writeFileSync(`${f}.tmp`, value);
      renameSync(`${f}.tmp`, f);
    },
    async delete(key: string) { rmSync(file(key), { force: true }); },
  };
  return kv as unknown as KVNamespace;
}
