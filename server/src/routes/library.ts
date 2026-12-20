import { Hono } from "hono";
import axios from "axios";
import { getMUT, getBearerToken, ensureBearer, invalidateBearer } from "../auth";
import { logAppleStatusOnError } from "../apple-status";
import { normaliseAlbum, normaliseArtist, normaliseSong, normalisePlaylist } from "./search";

// Library songs have minimal attributes; pull real catalog data from the relationship.
function normaliseLibrarySong(s: any) {
  const cat = s.relationships?.catalog?.data?.[0];
  if (cat) {
    const song = normaliseSong(cat);
    return {
      ...song,
      artistId: song.artistId ?? s.relationships?.artists?.data?.[0]?.id ?? null,
      albumId:  song.albumId  ?? s.relationships?.albums?.data?.[0]?.id  ?? null,
    };
  }
  return normaliseSong(s);
}

function normaliseLibraryPlaylist(p: any) {
  const attr = p.attributes ?? {};
  // Artwork: prefer direct, then catalog relationship, then catalog attributes
  const cat = p.relationships?.catalog?.data?.[0];
  const artworkUrl =
    attr.artwork?.url?.replace("{w}", "500").replace("{h}", "500").replace("{f}", "jpg")
    ?? cat?.attributes?.artwork?.url?.replace("{w}", "500").replace("{h}", "500").replace("{f}", "jpg")
    ?? null;
  return {
    id:          p.id,
    name:        attr.name ?? cat?.attributes?.name ?? "Unknown",
    curatorName: attr.curatorName ?? cat?.attributes?.curatorName ?? "",
    artworkUrl,
    artworkBgColor: attr.artwork?.bgColor ?? cat?.attributes?.artwork?.bgColor ?? null,
    description: attr.description?.short ?? cat?.attributes?.description?.short ?? null,
    playlistType: attr.playlistType ?? null,
  };
}

/** axios.get wrapper: on 401/403, invalidate bearer, re-scrape, then retry once. On 500, logs Apple status. */
async function appleGet(url: string, params: any, mut: string): Promise<any> {
  await ensureBearer();
  try {
    return await axios.get(url, { params, headers: appleHeaders(mut) });
  } catch (e: any) {
    const status = e?.response?.status;
    if (status === 401 || status === 403) {
      console.warn(`[library] Apple returned ${status} — refreshing bearer and retrying`);
      invalidateBearer();
      await ensureBearer();
      return axios.get(url, { params, headers: appleHeaders(mut) });
    }
    if (status === 500) logAppleStatusOnError().catch(() => {});
    throw e;
  }
}

const library = new Hono();

const appleHeaders = (mut: string) => ({
  Authorization: `Bearer ${getBearerToken()}`,
  "Media-User-Token": mut,
  Origin: "https://music.apple.com",
  "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15",
});

// Prefer the per-request header sent by the Android app, fall back to stored MUT
const resolveMUT = (c: any): string => c.req.header("X-Music-User-Token") || getMUT();

const guard = (c: any): string | null => {
  const mut = resolveMUT(c);
  if (!mut) { c.json({ error: "Music-User-Token not set" }, 401); return null; }
  return mut;
};

library.get("/songs", async (c) => {
  const mut = guard(c); if (!mut) return;
  try {
    const all: any[] = [];
    let url: string | null = "https://amp-api-edge.music.apple.com/v1/me/library/songs";
    while (url && all.length < 2000) {
      const res = await (all.length === 0
        ? appleGet(url, { limit: 100, include: "catalog" }, mut)
        : axios.get(url, { headers: appleHeaders(mut) }));
      all.push(...(res.data?.data ?? []));
      url = res.data?.next ? `https://amp-api-edge.music.apple.com${res.data.next}` : null;
    }
    return c.json({ songs: all.map((s: any) => normaliseSong(s)) });
  } catch (e: any) {
    console.error("[library/songs]", e?.response?.data ?? e.message);
    return c.json({ error: e.message }, 500);
  }
});

// Music videos in the user's library — same shape as /songs, typed so the client plays them as MVs.
library.get("/music-videos", async (c) => {
  const mut = guard(c); if (!mut) return;
  try {
    const all: any[] = [];
    let url: string | null = "https://amp-api-edge.music.apple.com/v1/me/library/music-videos";
    while (url && all.length < 2000) {
      const res = await (all.length === 0
        ? appleGet(url, { limit: 100, include: "catalog" }, mut)
        : axios.get(url, { headers: appleHeaders(mut) }));
      all.push(...(res.data?.data ?? []));
      url = res.data?.next ? `https://amp-api-edge.music.apple.com${res.data.next}` : null;
    }
    const videos = all.map((s: any) => ({ ...normaliseSong(s), type: "music-videos" }));
    return c.json({ songs: videos });
  } catch (e: any) {
    console.error("[library/music-videos]", e?.response?.data ?? e.message);
    return c.json({ error: e.message }, 500);
  }
});

library.get("/albums", async (c) => {
  const mut = guard(c); if (!mut) return;
  try {
    const all: any[] = [];
    let url: string | null = "https://amp-api-edge.music.apple.com/v1/me/library/albums";
    while (url && all.length < 2000) {
      const res = await (all.length === 0
        ? appleGet(url, { limit: 100, include: "catalog" }, mut)
        : axios.get(url, { headers: appleHeaders(mut) }));
      all.push(...(res.data?.data ?? []));
      url = res.data?.next ? `https://amp-api-edge.music.apple.com${res.data.next}` : null;
    }
    return c.json({ albums: all.map((a: any) => normaliseAlbum(a)) });
  } catch (e: any) {
    console.error("[library/albums]", e?.response?.data ?? e.message);
    return c.json({ error: e.message }, 500);
  }
});

library.get("/playlists", async (c) => {
  const mut = guard(c); if (!mut) return;
  const limit = Number(c.req.query("limit") ?? "100");
  try {
    const all: any[] = [];
    let url: string | null = "https://amp-api-edge.music.apple.com/v1/me/library/playlists";
    while (url && all.length < 500) {
      const res = await (all.length === 0
        ? appleGet(url, { limit: Math.min(limit, 100), include: "catalog" }, mut)
        : axios.get(url, { headers: appleHeaders(mut) }));
      all.push(...(res.data?.data ?? []));
      url = res.data?.next ? `https://amp-api-edge.music.apple.com${res.data.next}` : null;
    }
    const playlists = all.map((p: any) => normaliseLibraryPlaylist(p));
    return c.json({ playlists });
  } catch (e: any) {
    console.error("[library/playlists]", e?.response?.data ?? e.message);
    return c.json({ error: e.message }, 500);
  }
});

library.get("/artists", async (c) => {
  const mut = guard(c); if (!mut) return;
  try {
    const all: any[] = [];
    let url: string | null = "https://amp-api-edge.music.apple.com/v1/me/library/artists";
    while (url && all.length < 2000) {
      const res = await (all.length === 0
        ? appleGet(url, { limit: 100 }, mut)
        : axios.get(url, { headers: appleHeaders(mut) }));
      all.push(...(res.data?.data ?? []));
      url = res.data?.next ? `https://amp-api-edge.music.apple.com${res.data.next}` : null;
    }
    return c.json({ artists: all.map((a: any) => normaliseArtist(a)) });
  } catch (e: any) {
    console.error("[library/artists]", e?.response?.data ?? e.message);
    return c.json({ error: e.message }, 500);
  }
});

// The official app's own "Pins" folder (Library sidebar) — confirmed real via a live network
// capture of music.apple.com: GET /v1/me/library/pins with format[resources]=map, which comes
// back as a JSON:API "included resources" map rather than a flat data[] array of full objects —
// data[] items are stubs {id, type, meta:{libraryPin:{...}}}, and the real object for each one
// lives in `included` (or `resources`, depending on the exact amp-api build) keyed by type+id.
// This mirrors that shape defensively: a lookup table built from `included`/`resources`, used to
// resolve each pin stub to its real song/album/playlist/artist/music-video, normalised the same
// way the matching /library/* route above does. Unexpected or missing data per item is skipped,
// not thrown — a format drift here should degrade to fewer pins, not break the whole shelf.
library.get("/pins", async (c) => {
  const mut = guard(c); if (!mut) return;
  try {
    const res = await appleGet(
      "https://amp-api.music.apple.com/v1/me/library/pins",
      {
        "art[url]": "f",
        "fields[artists]": "artwork",
        "format[resources]": "map",
        "include[library-artists]": "catalog",
        "include[library-music-videos]": "albums,playlists,artists",
        "include[library-songs]": "albums,playlists,artists",
        l: "en-US",
        limit: 30,
        meta: "libraryPin",
        platform: "web",
      },
      mut,
    );
    const body = res.data ?? {};
    const stubs: any[] = Array.isArray(body.data) ? body.data : [];
    // `format[resources]=map` can come back as included[] (classic JSON:API list) OR as a
    // resources map keyed "type:id" / nested {type: {id: obj}} — build a single id->object
    // lookup that covers either shape.
    const byId = new Map<string, any>();
    const indexResource = (r: any) => {
      if (r && typeof r === "object" && r.id) byId.set(`${r.type}:${r.id}`, r);
    };
    if (Array.isArray(body.included)) body.included.forEach(indexResource);
    if (body.resources && typeof body.resources === "object") {
      for (const typeKey of Object.keys(body.resources)) {
        const byIdForType = body.resources[typeKey];
        if (byIdForType && typeof byIdForType === "object") {
          for (const id of Object.keys(byIdForType)) {
            const r = byIdForType[id];
            indexResource({ ...r, id: r.id ?? id, type: r.type ?? typeKey });
          }
        }
      }
    }
    const pins = stubs
      .map((stub: any) => {
        const resolved = byId.get(`${stub.type}:${stub.id}`) ?? stub;
        if (!resolved?.attributes && !resolved?.relationships) return null;
        const base = (() => {
          switch (resolved.type) {
            case "library-songs":        return { kind: "song",     ...normaliseLibrarySong(resolved) };
            case "library-albums":       return { kind: "album",    ...normaliseAlbum(resolved) };
            case "library-playlists":    return { kind: "playlist", ...normaliseLibraryPlaylist(resolved) };
            case "library-artists":      return { kind: "artist",   ...normaliseArtist(resolved) };
            case "library-music-videos": return { kind: "song",     ...normaliseLibrarySong(resolved), type: "music-videos" };
            default: return null;
          }
        })();
        return base ? { ...base, pinId: stub.id, pinType: stub.type } : null;
      })
      .filter((p: any) => p !== null);
    return c.json({ pins });
  } catch (e: any) {
    console.error("[library/pins]", e?.response?.data ?? e.message);
    return c.json({ error: e.message, pins: [] }, 500);
  }
});

library.get("/recent", async (c) => {
  const mut = guard(c); if (!mut) return;
  try {
    const res = await appleGet("https://amp-api-edge.music.apple.com/v1/me/recent/played", { limit: 20 }, mut);
    const items = (res.data?.data ?? []).map((item: any) => {
      if (item.type === "albums") return { type: "album", ...normaliseAlbum(item) };
      if (item.type === "playlists") return { type: "playlist", ...normalisePlaylist(item) };
      return { type: "song", ...normaliseSong(item) };
    });
    return c.json({ items });
  } catch (e: any) {
    console.error("[library/recent]", e?.response?.data ?? e.message);
    return c.json({ error: e.message }, 500);
  }
});

library.get("/playlists/:id/tracks", async (c) => {
  const mut = guard(c); if (!mut) return;
  const id = c.req.param("id");
  try {
    const { normaliseSong } = await import("./search");
    const { getStorefront } = await import("../auth");
    const songs: any[] = [];

    if (id.startsWith("pl.")) {
      // Catalog/editorial and personal playlists — no include, artistId/albumId fetched lazily by client
      const sf = getStorefront() || "us";
      let offset = 0;
      while (songs.length < 2000) {
        // Do NOT add include=artists,albums here — Apple's catalog playlist-tracks
        // endpoint HANGS (never responds) for editorial playlists when that include is
        // present (verified: 0.7s without, 20s+ timeout with). It made the whole playlist
        // show "no songs". Artist/album ids are resolved lazily by the client instead.
        const res = await axios.get(`https://amp-api-edge.music.apple.com/v1/catalog/${sf}/playlists/${id}/tracks`, {
          params: { limit: 100, offset },
          headers: appleHeaders(mut),
          timeout: 15000,
        });
        const batch = res.data?.data ?? [];
        songs.push(...batch.map((s: any) => normaliseSong(s)));
        if (!res.data?.next || batch.length === 0) break;
        offset += 100;
      }
    } else {
      // User/personal/library playlists — library endpoint with catalog lookup
      let offset = 0;
      while (songs.length < 2000) {
        const res = await axios.get(`https://amp-api-edge.music.apple.com/v1/me/library/playlists/${id}/tracks`, {
          params: { limit: 100, offset, include: "catalog" },
          headers: appleHeaders(mut),
        });
        const batch = res.data?.data ?? [];
        songs.push(...batch.map((s: any) => normaliseLibrarySong(s)));
        if (!res.data?.next || batch.length === 0) break;
        offset += 100;
      }
    }

    return c.json({ songs });
  } catch (e: any) { return c.json({ error: e.message }, 500); }
});

// ── Writes ────────────────────────────────────────────────────────────────
// Add a catalog item (song / album / music-video / playlist) to the user's library.
// Apple: POST /v1/me/library?ids[<type>]=<id>  (empty body, 202 on success).
library.post("/add", async (c) => {
  const mut = resolveMUT(c);
  const { id, type } = await c.req.json().catch(() => ({} as any));
  if (!mut) return c.json({ error: "no MUT" }, 401);
  if (!id || !type) return c.json({ error: "id and type required" }, 400);
  try {
    await ensureBearer();
    const res = await axios.post(
      `https://amp-api-edge.music.apple.com/v1/me/library`,
      null,
      { params: { [`ids[${type}]`]: id }, headers: appleHeaders(mut) },
    );
    return c.json({ ok: true, status: res.status });
  } catch (e: any) {
    if (e?.response?.status === 401 || e?.response?.status === 403) invalidateBearer();
    console.warn("[library/add] failed:", e?.response?.status, e?.message);
    return c.json({ error: e?.response?.data ?? e.message }, e?.response?.status ?? 500);
  }
});

// Append a song to one of the user's editable library playlists.
// Apple: POST /v1/me/library/playlists/{id}/tracks  body { data:[{ id, type }] }.
library.post("/playlists/:id/tracks/add", async (c) => {
  const mut = resolveMUT(c);
  const playlistId = c.req.param("id");
  const { id, type } = await c.req.json().catch(() => ({} as any));
  if (!mut) return c.json({ error: "no MUT" }, 401);
  if (!id) return c.json({ error: "song id required" }, 400);
  // Apple's playlist-add needs the item's type to match the id namespace: a LIBRARY song id
  // (`i.…`) must be added as `library-songs`, a catalog id (numeric) as `songs`. Sending a plain
  // `songs` for an `i.` id 500s — which is why adding a regular (already-in-library) song failed.
  const resolvedType = id.startsWith("i.") ? "library-songs" : (type ?? "songs");
  console.log(`[library/playlist-add] pl=${playlistId} id=${id} type=${resolvedType}`);
  try {
    await ensureBearer();
    const res = await axios.post(
      `https://amp-api-edge.music.apple.com/v1/me/library/playlists/${playlistId}/tracks`,
      { data: [{ id, type: resolvedType }] },
      { headers: { ...appleHeaders(mut), "Content-Type": "application/json" } },
    );
    return c.json({ ok: true, status: res.status });
  } catch (e: any) {
    if (e?.response?.status === 401 || e?.response?.status === 403) invalidateBearer();
    console.warn(`[library/playlist-add] FAILED id=${id} type=${type ?? "songs"} status=${e?.response?.status} body=`,
      JSON.stringify(e?.response?.data)?.slice(0, 400) ?? e?.message);
    return c.json({ error: e?.response?.data ?? e.message }, e?.response?.status ?? 500);
  }
});

export default library;
