import { Hono } from "hono";
import axios from "axios";
import { getMUT, getBearerToken, ensureBearer, getStorefront } from "../auth";
import { spotifyToken, resolveSpotifyIds } from "../lib/spicy";

// External BPM/metadata for AutoMix tempo-lock + Get Info. On-device
// bass-onset BPM is an estimate; Spotify's analysed tempo is the real
// thing. Reuses the Spicy lyrics Apple→Spotify match (same anon web
// token). Proxy-mode only; every failure path returns {} — never throw.

export const audioFeaturesRoutes = new Hono();

const TTL_HIT_MS = 24 * 60 * 60 * 1000;
const TTL_MISS_MS = 60 * 60 * 1000;
const cache = new Map<string, { at: number; val: Record<string, any> }>();

async function fetchSongMeta(songId: string, headers: Record<string, string>) {
  const sf = getStorefront() || "us";
  let catalogId = songId;
  if (songId.startsWith("i.")) {
    try {
      const rel = await axios.get(
        `https://amp-api-edge.music.apple.com/v1/me/library/songs/${songId}?include=catalog`,
        { headers, timeout: 10_000 }
      );
      catalogId = rel.data?.data?.[0]?.relationships?.catalog?.data?.[0]?.id ?? "";
      if (!catalogId) return null;
    } catch { return null; }
  }
  try {
    const res = await axios.get(
      `https://amp-api-edge.music.apple.com/v1/catalog/${sf}/songs/${catalogId}`,
      { headers, timeout: 10_000 }
    );
    const a = res.data?.data?.[0]?.attributes;
    if (!a?.name || !a?.artistName) return null;
    return {
      title: a.name, artist: a.artistName, album: a.albumName ?? "",
      durationSec: Math.round((a.durationInMillis ?? 0) / 1000),
    };
  } catch { return null; }
}

async function fetchAnalysis(spotifyId: string): Promise<Record<string, any> | null> {
  const url = `https://spclient.wg.spotify.com/audio-attributes/v1/audio-analysis/${spotifyId}?format=json`;
  const run = (token: string) => axios.get(url, {
    timeout: 12_000,
    headers: { Authorization: `Bearer ${token}` },
    validateStatus: () => true,
  });
  let res = await run(await spotifyToken());
  if (res.status === 401) res = await run(await spotifyToken(true));
  if (res.status !== 200) return null;
  const t = res.data?.track;
  if (!t || typeof t.tempo !== "number") return null;
  return {
    bpm: t.tempo,
    key: t.key ?? null,
    timeSignature: t.time_signature ?? null,
    loudnessDb: t.loudness ?? null,
    ...(typeof t.danceability === "number" ? { danceability: t.danceability } : {}),
    ...(typeof t.energy === "number" ? { energy: t.energy } : {}),
  };
}

audioFeaturesRoutes.get("/:songId", async (c) => {
  const songId = c.req.param("songId");
  const hit = cache.get(songId);
  if (hit && Date.now() - hit.at < (hit.val.bpm ? TTL_HIT_MS : TTL_MISS_MS)) {
    return c.json(hit.val);
  }
  let val: Record<string, any> = {};
  try {
    await ensureBearer();
    const headers: Record<string, string> = {
      Authorization: `Bearer ${getBearerToken()}`,
      Origin: "https://music.apple.com",
      "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15",
    };
    const mut = c.req.header("X-Music-User-Token") || getMUT();
    if (mut) headers["Music-User-Token"] = mut;
    const meta = await fetchSongMeta(songId, headers);
    if (meta) {
      const ids = await resolveSpotifyIds(meta).catch(() => []);
      for (const id of ids) {
        const feats = await fetchAnalysis(id).catch(() => null);
        if (feats) { val = feats; break; }
      }
    }
  } catch (e: any) {
    console.warn(`[audiofeats] ${songId} failed: ${e?.message ?? e}`);
  }
  cache.set(songId, { at: Date.now(), val });
  if (cache.size > 500) cache.clear();
  return c.json(val);
});
