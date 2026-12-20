import { existsSync, readFileSync, writeFileSync } from "fs";
import axios from "axios";
import { ensureMigrated, getCatalogMUT, getActiveProfile, upsertLegacyMut } from "./profiles";

const STATE_FILE = "./auth-state.json";

interface AuthState {
  mut: string;
  bearerToken: string;
  mutSetAt: number;
}

let state: AuthState = { mut: "", bearerToken: "", mutSetAt: 0 };
let storefront = "us";

// Persist across restarts
if (existsSync(STATE_FILE)) {
  try { state = JSON.parse(readFileSync(STATE_FILE, "utf8")); } catch {}
}

// Migrate the legacy single MUT into the multi-profile store.
ensureMigrated(state.mut || "");

function save() {
  try { writeFileSync(STATE_FILE, JSON.stringify(state)); } catch {}
}

export const setStorefront = (sf: string) => { storefront = sf; };
export const getStorefront = () => storefront;
export const setMUT = (token: string) => {
  state.mut = token;
  state.mutSetAt = Date.now();
  save();
  if (token) upsertLegacyMut(token);
};
// Catalog MUT: active MUT profile, else any MUT profile (fallback),
// else the legacy auth-state token.
export const getMUT = () => getCatalogMUT() || state.mut;
export const hasMUT = () => getMUT().length > 0;
export const setBearerToken = (t: string) => { state.bearerToken = t; save(); };
export const getBearerToken = () => state.bearerToken;
export async function scrapeBearerFromWeb(): Promise<string> {
  const ax = axios.create({
    baseURL: "https://music.apple.com",
    headers: { "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15" },
  });
  const html: string = (await ax.get("/")).data;
  const scriptMatch = html.match(/crossorigin src="(\/assets\/index.+?\.js)"/);
  if (!scriptMatch) throw new Error("Could not find script asset URL");
  const js: string = (await ax.get(scriptMatch[1])).data;
  const tokenMatch = js.match(/(eyJ[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]*)/);
  if (!tokenMatch) throw new Error("Could not find JWT in script");
  return tokenMatch[1];
}

let bearerScrapePromise: Promise<void> | null = null;
let bearerScrapedAt = 0;
const BEARER_MAX_AGE_MS = 12 * 60 * 60 * 1000; // 12 hours

export function ensureBearer(): Promise<void> {
  const stale = Date.now() - bearerScrapedAt > BEARER_MAX_AGE_MS;
  if (state.bearerToken && !stale) return Promise.resolve();
  if (bearerScrapePromise) return bearerScrapePromise;
  bearerScrapePromise = scrapeBearerFromWeb()
    .then((t) => { if (t) { setBearerToken(t); bearerScrapedAt = Date.now(); } })
    .catch((e) => { console.warn("[auth] Bearer scrape failed:", e); })
    .finally(() => { bearerScrapePromise = null; });
  return bearerScrapePromise;
}

/** Force an immediate bearer re-scrape (call after 401 from Apple). */
export function invalidateBearer(): void {
  bearerScrapedAt = 0;
}

export const getStatus = () => ({
  hasMUT: hasMUT(),
  mutSetAt: state.mutSetAt ? new Date(state.mutSetAt).toISOString() : null,
  hasBearer: state.bearerToken.length > 0,
  activeProfile: (() => {
    const p = getActiveProfile();
    return p ? { id: p.id, label: p.label, type: p.type } : null;
  })(),
});
