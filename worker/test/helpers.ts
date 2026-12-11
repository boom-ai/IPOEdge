import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import type { Env } from "../src/types";

const dir = dirname(fileURLToPath(import.meta.url));
export const fixture = (name: string): string => readFileSync(join(dir, "fixtures", name), "utf8");
export const real = (name: string): string => readFileSync(join(dir, "fixtures", "real", name), "utf8");
export const realJson = (name: string): unknown => JSON.parse(real(name));
export const fixtureJson = (name: string): unknown => JSON.parse(fixture(name));

/** 2026-12-11 12:00 IST */
export const NOW = new Date("2026-12-11T06:30:00Z");

export class MockKV {
  store = new Map<string, string>();
  async get(key: string, type?: string): Promise<unknown> {
    const v = this.store.get(key);
    if (v === undefined) return null;
    return type === "json" ? JSON.parse(v) : v;
  }
  async put(key: string, value: string): Promise<void> { this.store.set(key, value); }
  async delete(key: string): Promise<void> { this.store.delete(key); }
}

export function mockEnv(extra: Partial<Env> = {}): Env & { IPO_KV: MockKV & KVNamespace } {
  return { IPO_KV: new MockKV() as unknown as MockKV & KVNamespace, ...extra } as Env & { IPO_KV: MockKV & KVNamespace };
}
