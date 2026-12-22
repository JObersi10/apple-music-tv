import { startLogServer } from "./logserver"
startLogServer()
import { Hono } from "hono"
import { cors } from "hono/cors"
import { logger } from "hono/logger"
import { AppleMusic, AuthType, Region } from "@syncfm/applemusic-api"
import { searchRoutes } from "./routes/search"
import { albumRoutes } from "./routes/albums"
import { songRoutes } from "./routes/songs"
import { artistRoutes } from "./routes/artists"
import authRoutes from "./routes/auth"
import profilesRoutes from "./routes/profiles"
import lyricsRoutes from "./routes/lyrics"
import libraryRoutes from "./routes/library"
import streamRoutes from "./routes/stream"
import motionRoutes from "./routes/motion"
import homeRoutes from "./routes/home"
import browseRoutes from "./routes/browse"
import { identifyRoutes } from "./routes/identify"
import { translateRoutes } from "./routes/translate"
import { ratingsRoutes } from "./routes/ratings"
import { reportRoutes } from "./routes/report"
import { audioFeaturesRoutes } from "./routes/audiofeatures"

export const music = new AppleMusic({ region: Region.US, authType: AuthType.Scraped })
await music.init()
console.log("✓ Apple Music client initialised")

// Clear stream cache on startup so stale files don't persist across restarts.
import fs from "fs"
import os from "os"
import path from "path"
const STREAM_CACHE = path.join(os.tmpdir(), "am_stream_cache")
try {
  if (fs.existsSync(STREAM_CACHE)) {
    fs.rmSync(STREAM_CACHE, { recursive: true, force: true })
  }
  fs.mkdirSync(STREAM_CACHE, { recursive: true })
  console.log("✓ Stream cache cleared")
} catch (e: any) {
  console.warn("⚠ Could not clear stream cache:", e.message)
}

// Scrape bearer JWT at startup so stream routes work immediately
import { setBearerToken } from "./auth"
import axios from "axios"
;(async () => {
  try {
    const ax = axios.create({ baseURL: "https://music.apple.com", headers: { "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15" } })
    const html: string = (await ax.get("/")).data
    const scriptMatch = html.match(/crossorigin src="(\/assets\/index.+?\.js)"/)
    if (!scriptMatch) throw new Error("no script tag found")
    const js: string = (await ax.get(scriptMatch[1])).data
    const tokenMatch = js.match(/(eyJ[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]*)/)
    if (!tokenMatch) throw new Error("no JWT in script")
    setBearerToken(tokenMatch[1])
    console.log("✓ Bearer JWT scraped")
  } catch (e: any) {
    console.warn("⚠ Bearer scrape failed on startup:", e.message)
  }
})()

const app = new Hono()
app.use("*", logger())
app.use("*", cors({ origin: "*" }))

app.get("/health", (c) => c.json({ ok: true }))
app.get("/api/status/apple", async (c) => {
  const { checkAppleStatus } = await import("./apple-status")
  return c.json(await checkAppleStatus())
})
app.post("/api/log", async (c) => {
  const { level, msg } = await c.req.json()
  console.log(`[${level ?? "PLR"}] ${msg}`)
  return c.json({ ok: true })
})
app.route("/auth",          authRoutes)
app.route("/api/profiles",  profilesRoutes)
app.route("/api/search",    searchRoutes)
app.route("/api/albums",    albumRoutes)
app.route("/api/songs",     songRoutes)
app.route("/api/artists",   artistRoutes)
app.route("/api/lyrics",    lyricsRoutes)
app.route("/api/library",   libraryRoutes)
app.route("/api/stream",    streamRoutes)
app.route("/api/motion",    motionRoutes)
app.route("/api/home",      homeRoutes)
app.route("/api/browse",    browseRoutes)
app.route("/api/identify",  identifyRoutes)
app.route("/api/translate", translateRoutes)
app.route("/api/ratings",   ratingsRoutes)
app.route("/api/report",    reportRoutes)
app.route("/api/audiofeatures", audioFeaturesRoutes)

app.onError((err, c) => {
  console.error(err)
  return c.json({ error: err.message }, 500)
})

const PORT = Number(process.env.PORT ?? 3000)

/**
 * LAN addresses this machine is reachable on. The TV needs one of these typed into
 * first-run setup, and "0.0.0.0" tells you nothing — so print the real ones.
 */
function lanAddresses(): string[] {
  const out: string[] = []
  for (const [name, addrs] of Object.entries(os.networkInterfaces())) {
    for (const a of addrs ?? []) {
      if (a.family !== "IPv4" || a.internal) continue
      out.push(`${a.address}  (${name})`)
    }
  }
  return out
}

console.log(`🎵 Proxy running on http://0.0.0.0:${PORT}`)
const addrs = lanAddresses()
if (addrs.length === 0) {
  console.log("   No LAN address found — is this machine on Wi-Fi/Ethernet?")
} else {
  console.log("   Enter this on the TV:")
  for (const a of addrs) console.log(`     http://${a.split("  ")[0]}:${PORT}   ${a.split("  ")[1]}`)
}
// Advertise over mDNS/Bonjour so the TV/Switch can auto-find this machine when its IP changes —
// no more typing an IP or getting stuck in standalone when the server moves. The app browses for
// `_amproxy._tcp`. Best-effort: if the dep/stack isn't available we just skip it.
;(async () => {
  try {
    const mod: any = await import("bonjour-service")
    const Bonjour = mod.Bonjour ?? mod.default
    const bonjour = new Bonjour()
    bonjour.publish({ name: "Apple Music TV Proxy", type: "amproxy", protocol: "tcp", port: PORT })
    console.log("   mDNS: advertising _amproxy._tcp on this LAN")
  } catch (e: any) {
    console.log(`   mDNS advertise skipped (${e?.message ?? e})`)
  }
})()

export default { port: PORT, fetch: app.fetch, idleTimeout: 0 }
