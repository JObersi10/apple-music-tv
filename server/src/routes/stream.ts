import { Hono } from "hono";
import axios from "axios";
import { getMUT, getBearerToken, ensureBearer, invalidateBearer } from "../auth";
import { spawn } from "child_process";
import path from "path";
import fs from "fs";
import os from "os";
import { acquireHiro, type HiroQuality } from "../providers/hiro";
import { getProfile, getActiveProfile, type Profile } from "../profiles";

const stream = new Hono();

const PYTHON = process.env.PYTHON_BIN || "python3";
const DECRYPT_SCRIPT = path.join(import.meta.dir, "../../stream_decrypt.py");
const MV_DECRYPT_SCRIPT = path.join(import.meta.dir, "../../mv_decrypt.py");

const CACHE_DIR = path.join(os.tmpdir(), "am_stream_cache");
fs.mkdirSync(CACHE_DIR, { recursive: true });
// Drop only partial (.tmp) files on startup — those are the ones that cause Bad
// Position errors. Completed .mp4s are atomically renamed and stay valid, so we
// keep them: with --watch, wiping the cache on every code edit would be brutal.
try {
  const stale = fs.readdirSync(CACHE_DIR).filter((f) => !f.endsWith(".mp4") && !f.endsWith(".flac"));
  for (const f of stale) { try { fs.unlinkSync(path.join(CACHE_DIR, f)); } catch (_) {} }
  if (stale.length > 0) console.log(`[stream] cleared ${stale.length} partial cache file(s) on startup`);
} catch (_) {}
evictCache();

// In-flight decrypt jobs, keyed by songId, so ExoPlayer's several parallel
// Range connections share one decrypt instead of racing.
/** An in-flight decrypt. `child` is kept so a prefetch can be killed when the
 *  user jumps to a different song and needs the bandwidth now. */
interface InFlightJob {
  promise: Promise<string>;
  child?: import("child_process").ChildProcess;
  background: boolean;
}
const inFlight_ref = new Map<string, InFlightJob>();

/**
 * Songs Apple has withdrawn (failureType 3077). ExoPlayer retries a failed source a
 * few times, and each retry was a fresh webPlayback + license round-trip for an
 * answer we already had. Remembered for the process lifetime.
 */
const unavailableIds = new Set<string>();

function cachePath(songId: string) {
  return path.join(CACHE_DIR, `${songId.replace(/[^a-zA-Z0-9._-]/g, "_")}.mp4`);
}

// ── Lossless/Atmos via Hiro provider (opt-in, device profiles only) ──
const LOSSLESS_ENABLED = process.env.LOSSLESS_PLAYBACK === "1";

function codecCachePath(songId: string, quality: HiroQuality) {
  const suffix = quality === "atmos" ? "atmos" : quality === "hi-res" ? "hires" : "alac";
  const ext = quality === "atmos" ? "mp4" : "flac";
  return path.join(CACHE_DIR, `${songId.replace(/[^a-zA-Z0-9._-]/g, "_")}.${suffix}.${ext}`);
}

function requestedQuality(c: any): HiroQuality | null {
  const q = (c.req.header("x-amtv-quality") || c.req.query("q") || "").toLowerCase();
  return q === "atmos" || q === "hi-res" || q === "alac" ? q : null;
}

function effectiveProfile(c: any): Profile | null {
  const id = c.req.header("x-amtv-profile") || c.req.query("profile");
  return getProfile(id);
}

async function serveAudioFile(c: any, filePath: string, servedCodec: string) {
  const size = fs.statSync(filePath).size;
  const rangeHeader = c.req.header("range");
  const common: Record<string, string> = {
    "Content-Type": filePath.endsWith(".flac") ? "audio/flac" : "audio/mp4",
    "Accept-Ranges": "bytes",
    "Cache-Control": "no-store",
    "X-Served-Codec": servedCodec,
  };
  const file = Bun.file(filePath);
  if (rangeHeader) {
    const m = rangeHeader.match(/bytes=(\d*)-(\d*)/);
    let start = m && m[1] ? parseInt(m[1], 10) : 0;
    let end = m && m[2] ? parseInt(m[2], 10) : size - 1;
    if (isNaN(start) || start < 0) start = 0;
    if (isNaN(end) || end >= size) end = size - 1;
    if (start > end) {
      return new Response(null, { status: 416, headers: { ...common, "Content-Range": `bytes */${size}` } });
    }
    return new Response(file.slice(start, end + 1), {
      status: 206,
      headers: { ...common, "Content-Range": `bytes ${start}-${end}/${size}`, "Content-Length": String(end - start + 1) },
    });
  }
  return new Response(file, { status: 200, headers: { ...common, "Content-Length": String(size) } });
}

/** Try the Hiro provider; null means fall through to the AAC path. */
async function tryHiroServe(c: any, songId: string): Promise<Response | null> {
  if (!LOSSLESS_ENABLED) return null;
  const q = requestedQuality(c);
  if (!q) return null;
  const prof = effectiveProfile(c);
  if (!prof || prof.type !== "device") return null;
  const dest = codecCachePath(songId, q);
  const r = await acquireHiro(songId, q, dest);
  if (!r) return null;
  // Ladder-served files can land in the requested quality's cache
  // slot with a different codec's container (e.g. FLAC content in
  // the .atmos.mp4 slot). Rename to the served codec's extension.
  let finalDest = dest;
  if ((r.servedCodec === "alac" || r.servedCodec === "hi-res") && dest.endsWith(".mp4")) {
    finalDest = codecCachePath(songId, r.servedCodec === "hi-res" ? "hi-res" : "alac");
    try { fs.renameSync(dest, finalDest); } catch (_) { finalDest = dest; }
  }
  console.log(`[stream] hiro serve ${songId} codec=${r.servedCodec} profile=${prof.label}`);
  return serveAudioFile(c, finalDest, r.servedCodec);
}

const CACHE_MAX_BYTES = 500 * 1_048_576; // 500 MB

/**
 * Evict least-recently-used cache files until the directory is under
 * CACHE_MAX_BYTES. Capping by bytes (not file count) keeps the ceiling honest —
 * an AAC track is ~25 MB but a lossless fallback can be 350 MB.
 */
function evictCache() {
  try {
    const files = fs.readdirSync(CACHE_DIR)
      .filter((f) => f.endsWith(".mp4") || f.endsWith(".flac"))
      .map((f) => {
        const p = path.join(CACHE_DIR, f);
        const st = fs.statSync(p);
        return { p, mtime: st.mtimeMs, size: st.size };
      })
      .sort((a, b) => b.mtime - a.mtime); // newest first

    let total = 0;
    let freed = 0;
    for (const f of files) {
      total += f.size;
      if (total <= CACHE_MAX_BYTES) continue;
      try {
        fs.unlinkSync(f.p);
        freed += f.size;
        console.log(`[stream] evicted ${path.basename(f.p)} (${(f.size / 1_048_576).toFixed(1)} MB)`);
      } catch (_) {} // still on disk (in use?) — leave it counted
    }
    if (freed > 0) {
      console.log(`[stream] cache ${((total - freed) / 1_048_576).toFixed(0)}MB / ${CACHE_MAX_BYTES / 1_048_576}MB after eviction`);
    }
  } catch (_) {}
}


/**
 * A library song can point at an asset Apple has since pulled (failureType 3077,
 * "no longer available") even though the same recording is still in the catalogue
 * under a different id. Resolve the library row's catalog equivalent so we can
 * retry there instead of declaring the track dead.
 */
async function resolveCatalogId(libraryId: string, mut: string): Promise<string | null> {
  try {
    const res = await axios.get(
      `https://amp-api-edge.music.apple.com/v1/me/library/songs/${libraryId}?include=catalog`,
      {
        headers: {
          Authorization: `Bearer ${getBearerToken()}`,
          "Music-User-Token": mut,
          Origin: "https://music.apple.com",
        },
      }
    );
    return res.data?.data?.[0]?.relationships?.catalog?.data?.[0]?.id ?? null;
  } catch (_) {
    return null;
  }
}

/**
 * Kill every running prefetch so a song the user is waiting on gets the whole
 * pipe. Four concurrent decrypts split the WAN download four ways: measured 13-17s
 * each instead of ~6s, and the foreground track finished in 33s. A killed prefetch
 * is cheap — Android re-requests N+1 at the next song boundary anyway.
 */
function abortBackgroundJobs(exceptSongId?: string) {
  for (const [id, job] of inFlight_ref) {
    if (id === exceptSongId || !job.child) continue;
    // Kill stale FOREGROUND jobs too, not just prefetches. Skipping mid-decrypt left
    // the abandoned song still downloading and competing with the one now playing —
    // no prefetch involved, so the old background-only sweep never touched it.
    // ExoPlayer's parallel Range requests share a job by songId, so a different id
    // always means the user moved on.
    const kind = job.background ? "prefetch" : "abandoned decrypt";
    console.log(`[stream] aborting ${kind} ${id} — foreground request needs the bandwidth`);
    try { job.child.kill("SIGKILL"); } catch (_) {}
  }
}

/** Decrypt a song to a seekable cache file (once), returning its path. */
async function ensureDecrypted(songId: string, mut: string, background = false): Promise<string> {
  if (unavailableIds.has(songId)) {
    const err: any = new Error(`decrypt skipped: ${songId} previously reported UNAVAILABLE`);
    err.exitCode = 2;   // 404 → permanent skip, no retry storm
    throw err;
  }
  const out = cachePath(songId);
  if (fs.existsSync(out) && fs.statSync(out).size > 0) {
    console.log(`[stream] cache hit ${songId} (${(fs.statSync(out).size / 1_048_576).toFixed(1)} MB)`);
    const now = new Date();
    try { fs.utimesSync(out, now, now); } catch (_) {}
    return out;
  }

  const existing = inFlight_ref.get(songId);
  if (existing) {
    // A prefetch the user has now caught up to. Promote it so it survives the
    // abort sweep below rather than killing work that's already half done.
    if (!background && existing.background) {
      existing.background = false;
      console.log(`[stream] promoted prefetch ${songId} to foreground`);
    }
    if (!background) abortBackgroundJobs(songId);
    return existing.promise;
  }

  if (!background) abortBackgroundJobs();

  const entry: InFlightJob = { promise: null as any, background };

  entry.promise = (async () => {
    const t0 = Date.now();
    const tmpOut = out + ".tmp";
    try { if (fs.existsSync(tmpOut)) fs.unlinkSync(tmpOut); } catch (_) {}
    console.log(`[stream] decrypt start ${songId}`);

    const params = await getStreamParams(songId, mut);
    const { streamUrl, adamId, keyUri } = params;
    if ((params as any).direct) {
      // Uploaded / iTunes-Match: the asset URL is the user's own unprotected file — download it straight
      // to the cache (no decryption). ExoPlayer sniffs + Range-seeks it. Remux to a faststart MP4 (stream
      // copy) so M4A with a trailing moov still seeks instantly; if copy can't container it (e.g. raw
      // MP3), fall back to a plain download.
      console.log(`[stream] direct download ${songId} ← ${streamUrl.substring(0, 60)}…`);
      const ff = process.env.FFMPEG_BIN || "ffmpeg";
      const remuxed = await new Promise<boolean>((resolve) => {
        const child = spawn(ff, ["-y", "-i", streamUrl, "-map", "0:a:0", "-c:a", "copy",
          "-movflags", "+faststart", "-f", "mp4", tmpOut]);
        entry.child = child;
        let stderr = "";
        child.stderr.on("data", (d) => { stderr += d.toString(); });
        child.on("error", () => resolve(false));
        child.on("close", (code) => {
          if (code === 0 && fs.existsSync(tmpOut) && fs.statSync(tmpOut).size > 0) resolve(true);
          else { console.log(`[stream] direct remux copy failed (${code}), raw download`); resolve(false); }
        });
      });
      if (!remuxed) {
        try { if (fs.existsSync(tmpOut)) fs.unlinkSync(tmpOut); } catch (_) {}
        const resp = await axios.get(streamUrl, { responseType: "stream", timeout: 60_000,
          headers: { "User-Agent": "AppleMusicTV" } });
        await new Promise<void>((resolve, reject) => {
          const ws = fs.createWriteStream(tmpOut);
          resp.data.pipe(ws);
          ws.on("finish", () => resolve());
          ws.on("error", reject);
          resp.data.on("error", reject);
        });
      }
    } else {
    const args = JSON.stringify({
      adamId, keyUri, streamUrl, bearer: getBearerToken(), mut, outPath: tmpOut,
    });
    await new Promise<void>((resolve, reject) => {
      const child = spawn(PYTHON, [DECRYPT_SCRIPT, args]);
      entry.child = child;
      let stderr = "";
      child.stdout.on("data", (d) => { console.log("[decrypt]", d.toString().trimEnd()); });
      child.stderr.on("data", (d) => { stderr += d.toString(); });
      child.on("error", reject);
      child.on("close", (code) => {
        if (code === 0) resolve();
        else {
          try { if (fs.existsSync(tmpOut)) fs.unlinkSync(tmpOut); } catch (_) {}
          // The one failure that looks like a dead MUT but isn't: the decrypt script's TLS handshake
          // hitting a MITM proxy. Name it so the log doesn't send the next reader hunting for a token.
          const hint = stderr.includes("CERTIFICATE_VERIFY_FAILED")
            ? " — TLS cert rejected; a system/VPN proxy is intercepting. stream_decrypt.py ignores OS "
              + "proxy settings; set AM_HTTP_PROXY + AM_CA_BUNDLE in server/.env to use one deliberately."
            : "";
          const err = new Error(`decrypt exited ${code}: ${stderr}${hint}`);
          (err as any).exitCode = code;
          reject(err);
        }
      });
    });
    }
    fs.renameSync(tmpOut, out);
    const sizeMb = (fs.statSync(out).size / 1_048_576).toFixed(1);
    console.log(`[stream] decrypt done ${songId} ${sizeMb} MB in ${((Date.now() - t0) / 1000).toFixed(1)}s`);
    evictCache();
    return out;
  })();

  inFlight_ref.set(songId, entry);
  try {
    return await entry.promise;
  } catch (e: any) {
    // Pulled library asset — the catalogue copy usually still works.
    const unavailable = String(e?.message ?? "").includes("3077");
    if (unavailable) unavailableIds.add(songId);
    if (unavailable && songId.startsWith("i.")) {
      const catalogId = await resolveCatalogId(songId, mut);
      if (catalogId && catalogId !== songId) {
        console.log(`[stream] ${songId} unavailable — retrying as catalog ${catalogId}`);
        inFlight_ref.delete(songId);
        return ensureDecrypted(catalogId, mut, background);
      }
    }
    throw e;
  } finally {
    inFlight_ref.delete(songId);
  }
}

const playHeaders = (mut: string) => ({
  Authorization: `Bearer ${getBearerToken()}`,
  Cookie: `media-user-token=${mut}`,
  Origin: "https://music.apple.com",
  "Content-Type": "application/json",
});

/** If the playlist is a master playlist, follow it to the best media playlist. */
async function resolveMediaPlaylist(url: string): Promise<{ url: string; text: string }> {
  const res = await axios.get(url);
  const text: string = res.data;

  if (!text.includes("#EXT-X-STREAM-INF")) {
    return { url, text };
  }

  // Master playlist — pick best variant under 500 kbps (avoids ALAC/lossless),
  // falling back to lowest available if everything is above the cap.
  let bestBw = -1;
  let bestUrl = "";
  let fallbackBw = Infinity;
  let fallbackUrl = "";
  const lines = text.split("\n");
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (line.startsWith("#EXT-X-STREAM-INF")) {
      const bwMatch = line.match(/BANDWIDTH=(\d+)/);
      const bw = bwMatch ? parseInt(bwMatch[1]) : 0;
      const nextUrl = lines[i + 1]?.trim();
      if (!nextUrl || nextUrl.startsWith("#")) continue;
      const resolved = nextUrl.startsWith("http") ? nextUrl : url.substring(0, url.lastIndexOf("/") + 1) + nextUrl;
      console.log(`[stream] variant bw=${bw} url=${resolved.substring(0, 60)}…`);
      if (bw <= 500_000) {
        if (bw >= bestBw) { bestBw = bw; bestUrl = resolved; }
      } else {
        if (bw < fallbackBw) { fallbackBw = bw; fallbackUrl = resolved; }
      }
    }
  }
  console.log(`[stream] picked bw=${bestBw >= 0 ? bestBw : fallbackBw} (cap=500kbps, had_under=${bestBw >= 0})`);
  if (!bestUrl) bestUrl = fallbackUrl;
  if (!bestUrl) throw new Error("No variant in master playlist");

  const mediaRes = await axios.get(bestUrl);
  return { url: bestUrl, text: mediaRes.data };
}

async function getStreamParams(songId: string, mut: string) {
  await ensureBearer();

  const isLibrary = songId.startsWith("i.");
  const numericId = songId.replace(/^[a-z]+\./, "");

  const WEB_PLAYBACK = "https://play.itunes.apple.com/WebObjects/MZPlay.woa/wa/webPlayback";

  // For a library row, the salableAdamId fallback needs the REAL catalog id — stripping
  // the "i." prefix just leaves the library suffix (not numeric), so the fallback never
  // worked. Resolve the catalog id from the library song's catalog relationship. This is
  // what recovers dead library rows (failureType 1010, NoSalableAdamId) whose catalog
  // copy still plays.
  const bodies: Array<Record<string, string>> = [];
  if (isLibrary) {
    bodies.push({ universalLibraryId: songId });
    const catId = await resolveCatalogId(songId, mut);
    if (catId && catId !== songId) bodies.push({ salableAdamId: catId });
  } else {
    bodies.push({ salableAdamId: numericId });
    bodies.push({ universalLibraryId: songId });
  }

  let entry: any;
  for (const bodyBase of bodies) {
    console.log(`[stream] webPlayback body:`, JSON.stringify(bodyBase));
    const res = await axios.post(WEB_PLAYBACK, { ...bodyBase, language: "en-US" }, { headers: playHeaders(mut) });
    console.log(`[stream] webPlayback status=${res.status} songList.length=${res.data?.songList?.length ?? 0}`);
    entry = res.data?.songList?.[0];
    if (entry) break;
  }
  if (!entry) throw new Error("No songList in webPlayback — MUT may be invalid or expired");

  const adamId = String(entry.songId);
  const assets: any[] = entry.assets ?? [];
  console.log(`[stream] adamId=${adamId} assets=${assets.map((a: any) => a.flavor).join(", ")}`);

  // Prefer 28:ctrp256 (AAC-LC 256k) over 32:ctrp64 (HE-AAC 64k). Apple's own asset metadata states
  // the distinction — `metadata.bitRate` is 256 for ctrp256, 64 for ctrp64 — so the suffix is a
  // quality tier, and preferring ctrp64 was serving 64k HE-AAC (whose SBR also makes Android's FDK
  // decoder emit silence on some tracks).
  const asset =
    assets.find((a: any) => a.flavor === "28:ctrp256") ||
    assets.find((a: any) => a.flavor === "32:ctrp64") ||
    assets.find((a: any) => a.flavor?.includes("ctrp")) ||
    assets.find((a: any) => typeof a.URL === "string" && a.URL);

  if (!asset?.URL) {
    const flavors = assets.map((a: any) => a.flavor).join(", ") || "none";
    // No streamable asset in this storefront (preview-only / withdrawn). Cache it so we
    // stop re-hitting webPlayback on every ExoPlayer retry, and signal a permanent skip.
    unavailableIds.add(songId);
    const err: any = new Error(`No playable asset (flavors: ${flavors})`);
    err.exitCode = 2;   // treated as 404 → ExoPlayer skips without retrying
    throw err;
  }

  console.log(`[stream] asset flavor=${asset.flavor} url=${asset.URL.substring(0, 80)}…`);

  // GENUINE uploads hand back the user's OWN file directly — an unprotected audio blob
  // (store-***.blobstore.apple.com) with NO flavor and no CENC key; the asset URL IS the playable
  // file, so we serve it directly (download + remux), skipping decrypt. The ONLY reliable signal is a
  // flavorless chosen asset. `is-itunes-stream` is NOT enough: iTunes-MATCHED tracks also carry that
  // flag but DO have real ctrp (CENC) assets — flagging those direct downloaded the ENCRYPTED ctrp URL
  // raw → garbage → ERROR_CODE_DECODING_FAILED → every matched song skipped. Only fall direct when the
  // asset selection landed on a flavorless blob (no ctrp existed).
  const isDirectUpload = asset.flavor == null;
  if (isDirectUpload) {
    console.log(`[stream] DIRECT upload (no CENC) ${songId} — serving the raw asset`);
    return { streamUrl: asset.URL, adamId, keyUri: "", direct: true };
  }

  const { url: mediaUrl, text: hlsText } = await resolveMediaPlaylist(asset.URL);
  console.log(`[stream] mediaUrl=${mediaUrl.substring(0, 80)}… hlsLen=${hlsText.length}`);

  // Try data: URI first (CENC/Widevine), then any URI="..." key
  const keyMatch = hlsText.match(/URI="(data:[^"]+)"/) ?? hlsText.match(/URI="([^"]+)"/);
  const keyUri = keyMatch?.[1];
  if (!keyUri) {
    console.error(`[stream] No key URI — first 300 chars of manifest:\n${hlsText.substring(0, 300)}`);
    throw new Error(`No key URI in HLS manifest`);
  }
  console.log(`[stream] keyUri type=${keyUri.startsWith("data:") ? "data" : "url"} len=${keyUri.length}`);

  return { streamUrl: mediaUrl, adamId, keyUri };
}

// ── Music video (decrypt Widevine → plain MP4) ───────────────────────────────
// On-device, MVs can only run through the SECURE Widevine video decoder, whose protected surface
// plane bleeds across tabs on this Fire TV. Decrypting server-side and serving a plain progressive
// MP4 lets the app use a NON-secure decoder, so the bleed is gone. mv_decrypt.py licenses + decrypts
// the chosen video variant AND the audio rendition and ffmpeg-muxes them to one +faststart MP4.
const mvInFlight = new Map<string, Promise<string>>();
function mvCachePath(id: string, h: number) {
  return path.join(CACHE_DIR, `mv_${id.replace(/[^a-zA-Z0-9._-]/g, "_")}_${h}.mp4`);
}

async function ensureMvDecrypted(mvId: string, mut: string, maxHeight: number): Promise<string> {
  const out = mvCachePath(mvId, maxHeight);
  if (fs.existsSync(out) && fs.statSync(out).size > 0) {
    const now = new Date();
    try { fs.utimesSync(out, now, now); } catch (_) {}
    return out;
  }
  const key = `${mvId}_${maxHeight}`;
  const existing = mvInFlight.get(key);
  if (existing) return existing;

  const p = (async () => {
    await ensureBearer();
    const tmpOut = out + ".tmp";
    try { if (fs.existsSync(tmpOut)) fs.unlinkSync(tmpOut); } catch (_) {}
    const args = JSON.stringify({ mvId, bearer: getBearerToken(), mut, outPath: tmpOut, maxHeight });
    const t0 = Date.now();
    console.log(`[mv] decrypt start ${mvId} ≤${maxHeight}p`);
    await new Promise<void>((resolve, reject) => {
      const child = spawn(PYTHON, [MV_DECRYPT_SCRIPT, args]);
      let stderr = "";
      child.stderr.on("data", (d) => { const s = d.toString(); stderr += s; process.stdout.write("[mv] " + s); });
      child.on("error", reject);
      child.on("close", (code) => {
        if (code === 0) resolve();
        else { try { if (fs.existsSync(tmpOut)) fs.unlinkSync(tmpOut); } catch (_) {} reject(new Error(`mv decrypt exited ${code}: ${stderr.slice(-400)}`)); }
      });
    });
    fs.renameSync(tmpOut, out);
    console.log(`[mv] decrypt done ${mvId} ${(fs.statSync(out).size / 1_048_576).toFixed(1)}MB in ${((Date.now() - t0) / 1000).toFixed(1)}s`);
    evictCache();
    return out;
  })();
  mvInFlight.set(key, p);
  try { return await p; } finally { mvInFlight.delete(key); }
}

// GET /api/stream/mv/:id?h=1080 — decrypted music video as a seekable MP4 with Range support.
stream.get("/mv/:id", async (c) => {
  const mut = c.req.header("X-Music-User-Token") || getMUT();
  if (!mut) return c.json({ error: "Music-User-Token not set" }, 401);
  const mvId = c.req.param("id");
  const maxHeight = Math.min(2160, Math.max(240, parseInt(c.req.query("h") || "1080", 10) || 1080));
  try {
    const filePath = await ensureMvDecrypted(mvId, mut, maxHeight);
    const size = fs.statSync(filePath).size;
    const rangeHeader = c.req.header("range");
    const common: Record<string, string> = { "Content-Type": "video/mp4", "Accept-Ranges": "bytes", "Cache-Control": "no-store" };
    const file = Bun.file(filePath);
    if (rangeHeader) {
      const m = rangeHeader.match(/bytes=(\d*)-(\d*)/);
      let start = m && m[1] ? parseInt(m[1], 10) : 0;
      let end = m && m[2] ? parseInt(m[2], 10) : size - 1;
      if (isNaN(start) || start < 0) start = 0;
      if (isNaN(end) || end >= size) end = size - 1;
      if (start > end) return new Response(null, { status: 416, headers: { ...common, "Content-Range": `bytes */${size}` } });
      return new Response(file.slice(start, end + 1), {
        status: 206,
        headers: { ...common, "Content-Range": `bytes ${start}-${end}/${size}`, "Content-Length": String(end - start + 1) },
      });
    }
    return new Response(file, { status: 200, headers: { ...common, "Content-Length": String(size) } });
  } catch (e: any) {
    console.error(`[mv] ${mvId}:`, e.message);
    return c.json({ error: e.message }, 500);
  }
});

// GET /api/stream/cached/:songId — quick check: is this song already in the cache file?
stream.get("/cached/:songId", (c) => {
  const out = cachePath(c.req.param("songId"));
  const cached = fs.existsSync(out) && fs.statSync(out).size > 0;
  const inFlight = inFlight_ref.has(c.req.param("songId"));
  return c.json({ cached, inFlight });
});

// GET /api/prefetch/:songId — kick off decrypt in background, return 200 immediately.
stream.get("/prefetch/:songId", async (c) => {
  const mut = c.req.header("X-Music-User-Token") || getMUT();
  if (!mut) { console.warn(`[prefetch] no MUT for ${c.req.param("songId")}`); return c.json({ ok: false, reason: "no_mut" }, 200); }
  const songId = c.req.param("songId");
  const out = cachePath(songId);
  if (fs.existsSync(out) && fs.statSync(out).size > 0) return c.json({ ok: true, cached: true });
  if (inFlight_ref.has(songId)) return c.json({ ok: true, inFlight: true });
  const pq = requestedQuality(c);
  const pprof = effectiveProfile(c);
  if (LOSSLESS_ENABLED && pq && pprof?.type === "device") {
    const dest = codecCachePath(songId, pq);
    if (fs.existsSync(dest) && fs.statSync(dest).size > 0) {
      return c.json({ ok: true, cached: true, codec: pq });
    }
    acquireHiro(songId, pq, dest)
      .then((r) => { if (r) evictCache(); })
      .catch(() => {});
    return c.json({ ok: true, started: true, codec: pq });
  }
  // One prefetch at a time, and never alongside a song the user is waiting on.
  // Dropping it is fine: the next song boundary re-requests N+1.
  for (const job of inFlight_ref.values()) {
    if (!job.background) {
      console.log(`[prefetch] deferred ${songId} — a foreground decrypt is running`);
      return c.json({ ok: true, deferred: "foreground_busy" });
    }
  }
  if ([...inFlight_ref.values()].some((j) => j.background)) {
    console.log(`[prefetch] deferred ${songId} — another prefetch is already running`);
    return c.json({ ok: true, deferred: "prefetch_busy" });
  }
  ensureDecrypted(songId, mut, true).catch((e) => console.error(`[prefetch] FAILED ${songId}:`, e.message));
  return c.json({ ok: true, started: true });
});

// GET /api/stream/:songId — decrypted audio, served from a seekable cache
// file with HTTP Range support so ExoPlayer can scrub instantly (clicking a
// lyric line seeks instead of restarting the track).
stream.get("/:songId", async (c) => {
  const mut = c.req.header("X-Music-User-Token") || getMUT();
  if (!mut) return c.json({ error: "Music-User-Token not set" }, 401);

  const songId = c.req.param("songId");
  // Lossless/Atmos via Hiro (device profiles only, opt-in).
  // Any miss/error falls through to the AAC path below.
  const hiroResp = await tryHiroServe(c, songId);
  if (hiroResp) return hiroResp;

  try {
    const filePath = await ensureDecrypted(songId, mut);
    const size = fs.statSync(filePath).size;
    const rangeHeader = c.req.header("range");

    const commonHeaders: Record<string, string> = {
      "Content-Type": "audio/mp4",
      "Accept-Ranges": "bytes",
      "Cache-Control": "no-store",
      "X-Served-Codec": "aac",
    };

    const file = Bun.file(filePath);
    console.log(`[stream] serve ${songId} size=${(size / 1_048_576).toFixed(1)}MB range=${rangeHeader ?? "full"}`);

    if (rangeHeader) {
      const m = rangeHeader.match(/bytes=(\d*)-(\d*)/);
      let start = m && m[1] ? parseInt(m[1], 10) : 0;
      let end = m && m[2] ? parseInt(m[2], 10) : size - 1;
      if (isNaN(start) || start < 0) start = 0;
      if (isNaN(end) || end >= size) end = size - 1;
      if (start > end) {
        return new Response(null, {
          status: 416,
          headers: { ...commonHeaders, "Content-Range": `bytes */${size}` },
        });
      }
      // Bun.file slice end is exclusive.
      return new Response(file.slice(start, end + 1), {
        status: 206,
        headers: {
          ...commonHeaders,
          "Content-Range": `bytes ${start}-${end}/${size}`,
          "Content-Length": String(end - start + 1),
        },
      });
    }

    return new Response(file, {
      status: 200,
      headers: { ...commonHeaders, "Content-Length": String(size) },
    });
  } catch (e: any) {
    console.error(`[stream] ${songId}:`, e.message);
    // Exit code 2 = Apple DRM refusal (failureType 3077). Return 404 so
    // ExoPlayer treats it as permanent and skips without retrying.
    const status = (e as any).exitCode === 2 ? 404 : 500;
    return c.json({ error: e.message }, status);
  }
});

export default stream;
