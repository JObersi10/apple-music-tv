import { spawn } from "child_process";
import fs from "fs";
import path from "path";

// Hiro sidecar provider: invokes the local Hiro CLI (separate
// Python venv, AGPL boundary kept by subprocess) to acquire a
// cleared ALAC/Atmos file for a catalog song. Any failure
// returns null and the caller falls back to the AAC path.
export const HIRO_BIN =
  process.env.HIRO_BIN || "/Volumes/DockerVM/recon/hiro-venv/bin/hiro";
export const HIRO_STATE =
  process.env.HIRO_STATE || "/Volumes/DockerVM/recon/hiro-live/state";
const FFPROBE = process.env.FFPROBE_BIN || "ffprobe";
const TIMEOUT_MS = 300_000;

export type HiroQuality = "atmos" | "hi-res" | "alac";

// Hiro session/lease is stateful: serialize acquisitions.
let queue: Promise<unknown> = Promise.resolve();

// Qualities already proven absent for a song this run (e.g. no Atmos
// or no 192k master): skip re-dispatching them on every play/prefetch.
const failedQualities = new Map<string, Set<HiroQuality>>();

function transcodeToFlac(src: string, dest: string): Promise<void> {
  // The TV's bundled FFmpeg build has no ALAC decoder (verified in
  // logcat: "No alac decoder available") and MediaCodec has none
  // either, but FLAC decodes natively. ALAC -> FLAC is bit-perfect
  // lossless (same PCM, same bit depth), so serve FLAC instead.
  return new Promise((resolve, reject) => {
    const child = spawn("ffmpeg", ["-y", "-i", src, "-vn", "-c:a", "flac", "-f", "flac", dest]);
    let tail = "";
    const timer = setTimeout(() => {
      try { child.kill("SIGKILL"); } catch (_) {}
      reject(new Error("ffmpeg transcode timeout"));
    }, TIMEOUT_MS);
    child.stderr.on("data", (d) => { tail = (tail + d.toString()).slice(-1500); });
    child.on("error", (e) => { clearTimeout(timer); reject(e); });
    child.on("close", (code) => {
      clearTimeout(timer);
      if (code === 0) resolve();
      else reject(new Error(`ffmpeg exited ${code}: ${tail.slice(-400)}`));
    });
  });
}

function runHiro(songId: string, quality: HiroQuality, dest: string): Promise<void> {
  return new Promise((resolve, reject) => {
    if (!fs.existsSync(HIRO_BIN)) {
      reject(new Error(`hiro binary not found at ${HIRO_BIN}`));
      return;
    }
    const url = `https://music.apple.com/us/song/track/${songId}`;
    const args = [
      "run", url,
      "--state", HIRO_STATE,
      "--quality", quality,
      "--no-artwork", "--no-lyrics",
      "-o", dest,
    ];
    const child = spawn(HIRO_BIN, args, { cwd: path.dirname(HIRO_STATE) });
    let tail = "";
    const timer = setTimeout(() => {
      try { child.kill("SIGKILL"); } catch (_) {}
      reject(new Error(`hiro timeout after ${TIMEOUT_MS}ms`));
    }, TIMEOUT_MS);
    child.stdout.on("data", (d) => { tail = (tail + d.toString()).slice(-3000); });
    child.stderr.on("data", (d) => { tail = (tail + d.toString()).slice(-3000); });
    child.on("error", (e) => { clearTimeout(timer); reject(e); });
    child.on("close", (code) => {
      clearTimeout(timer);
      if (code === 0) resolve();
      else reject(new Error(`hiro exited ${code}: ${tail.slice(-600)}`));
    });
  });
}

async function probeCodec(file: string): Promise<string> {
  // Returns e.g. "eac3:768000:48000" or "" when probe unavailable.
  return new Promise((resolve) => {
    const child = spawn(FFPROBE, [
      "-v", "error", "-select_streams", "a:0",
      "-show_entries", "stream=codec_name,bit_rate,sample_rate",
      "-of", "csv=p=0", file,
    ]);
    let out = "";
    child.stdout.on("data", (d) => { out += d.toString(); });
    child.on("error", () => resolve(""));
    child.on("close", () => resolve(out.trim()));
  });
}

export async function acquireHiro(
  songId: string,
  quality: HiroQuality,
  destPath: string,
): Promise<{ servedCodec: string } | null> {
  const task = queue.then(async () => {
    if (fs.existsSync(destPath) && fs.statSync(destPath).size > 1_000_000) {
      const probe = await probeCodec(destPath);
      const parts = probe.split(",");
      const served = parts[0] === "eac3" ? "atmos"
        : (parts[0] === "alac" || parts[0] === "flac") ? ((parseInt(parts[1] || "0", 10) > 48000) ? "hi-res" : "alac")
        : quality;
      return { servedCodec: served };
    }
    // Quality ladder: a track without a 192k master makes Hiro's
    // hi-res selection exit (no internal fallback), and a track
    // without Atmos likewise. Walk down atmos -> hi-res -> alac
    // before giving up to the caller's AAC path.
    const ladder: HiroQuality[] = quality === "atmos"
      ? ["atmos", "hi-res", "alac"]
      : quality === "hi-res" ? ["hi-res", "alac"] : ["alac"];
    let lastErr = "no attempt made";
    for (const q of ladder) {
      if (failedQualities.get(songId)?.has(q)) continue;
      const tmp = destPath + ".hirotmp.m4a";
      try { if (fs.existsSync(tmp)) fs.unlinkSync(tmp); } catch (_) {}
      console.log(`[hiro] acquire ${songId} quality=${q} (requested ${quality})`);
      try {
        await runHiro(songId, q, tmp);
        if (!fs.existsSync(tmp) || fs.statSync(tmp).size < 1_000_000) {
          throw new Error("hiro output missing/too small");
        }
        const probe = await probeCodec(tmp);
        const expect = q === "atmos" ? "eac3" : "alac";
        if (probe && !probe.startsWith(expect)) {
          throw new Error(`hiro probe mismatch: got ${probe}, want ${expect}`);
        }
        const parts = probe.split(",");
        const served = parts[0] === "eac3" ? "atmos"
          : (parts[0] === "alac" || parts[0] === "flac") ? ((parseInt(parts[1] || "0", 10) > 48000) ? "hi-res" : "alac")
          : q;
        if (parts[0] === "alac") {
          await transcodeToFlac(tmp, destPath);
          try { fs.unlinkSync(tmp); } catch (_) {}
        } else {
          fs.renameSync(tmp, destPath);
        }
        const sizeMb = (fs.statSync(destPath).size / 1_048_576).toFixed(1);
        console.log(`[hiro] acquired ${songId} via ${q} served=${served} ${sizeMb}MB probe=${probe}`);
        return { servedCodec: served };
      } catch (e: any) {
        lastErr = e.message;
        if (!failedQualities.has(songId)) failedQualities.set(songId, new Set());
        failedQualities.get(songId)!.add(q);
        console.warn(`[hiro] ${q} failed ${songId}: ${e.message}`);
        try { fs.unlinkSync(tmp); } catch (_) {}
      }
    }
    throw new Error(lastErr);
  });
  queue = task.catch(() => {});
  try {
    return await task;
  } catch (e: any) {
    console.warn(`[hiro] acquire failed ${songId} ${quality}: ${e.message}`);
    try { fs.unlinkSync(destPath + ".hirotmp.m4a"); } catch (_) {}
    return null;
  }
}

export function hiroAvailable(): boolean {
  return fs.existsSync(HIRO_BIN);
}
