import { Hono } from "hono";
import axios from "axios";
import { getMUT, getBearerToken, ensureBearer, invalidateBearer } from "../auth";

// Love / Dislike (Apple "ratings"): value 1 = loved, -1 = disliked, 0 = cleared.
// amp-api: PUT /v1/me/ratings/{type}/{id} body {type:"rating",attributes:{value}}, DELETE to clear,
// GET to read. Dislikes also tune Apple's recommendations. `type` is songs|albums|playlists|...
const appleHeaders = (mut: string) => ({
  Authorization: `Bearer ${getBearerToken()}`,
  "Media-User-Token": mut,
  Origin: "https://music.apple.com",
  "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15",
});
const resolveMUT = (c: any): string => c.req.header("X-Music-User-Token") || getMUT();
const AMP = "https://amp-api.music.apple.com/v1/me/ratings";

async function withBearerRetry<T>(fn: () => Promise<T>): Promise<T> {
  await ensureBearer();
  try {
    return await fn();
  } catch (e: any) {
    const s = e?.response?.status;
    if (s === 401 || s === 403) { invalidateBearer(); await ensureBearer(); return fn(); }
    throw e;
  }
}

export const ratingsRoutes = new Hono();

// Apple's ratings endpoint is split catalog vs library. A LIBRARY id (i./l./p.) must go to the
// library-* type; a CATALOG id is numeric and must go to the plain type. Callers aren't always
// consistent, so normalise here (this is what fixed loving a library track — it was being sent to
// the catalog `songs` endpoint and Apple 400'd it). Returns the (type,id) pair to actually use,
// plus the OTHER pair to retry on failure when a numeric catalog id is embedded.
function normalize(type: string, id: string): { type: string; id: string; alt?: { type: string; id: string } } {
  const base = type.replace(/^library-/, "");                // songs | albums | playlists
  const isLibraryId = /^[ilp]\./.test(id);                   // i.xxx / l.xxx / p.xxx
  if (isLibraryId) return { type: `library-${base}`, id };    // library id → library-* always
  const numeric = id.replace(/\D/g, "");                     // catalog ids are numeric
  return { type: base, id: numeric || id };
}

// GET current rating → { value: 1 | -1 | 0 }
ratingsRoutes.get("/:type/:id", async (c) => {
  const mut = resolveMUT(c);
  if (!mut) return c.json({ error: "Music-User-Token not set" }, 401);
  const p = c.req.param();
  const { type, id } = normalize(p.type, p.id);
  try {
    const r = await withBearerRetry(() =>
      axios.get(`${AMP}/${type}/${id}`, { headers: appleHeaders(mut) }));
    return c.json({ value: r.data?.data?.[0]?.attributes?.value ?? 0 });
  } catch (e: any) {
    // 404 = no rating set for this item — that's value 0, not an error.
    return c.json({ value: 0 });
  }
});

// PUT set rating. body { value: 1 | -1 | 0 }; 0 clears it (DELETE).
ratingsRoutes.put("/:type/:id", async (c) => {
  const mut = resolveMUT(c);
  if (!mut) return c.json({ error: "Music-User-Token not set" }, 401);
  const p = c.req.param();
  const value = Number((await c.req.json().catch(() => ({})))?.value ?? 0);
  const { type, id, alt } = normalize(p.type, p.id);
  const send = (t: string, i: string) => {
    const url = `${AMP}/${t}/${i}`;
    return value === 0
      ? axios.delete(url, { headers: appleHeaders(mut) })
      : axios.put(url, { type: "rating", attributes: { value } },
          { headers: { ...appleHeaders(mut), "Content-Type": "application/json" } });
  };
  const t0 = Date.now();
  try {
    await withBearerRetry(() => send(type, id));
    console.log(`✓ ${value === 0 ? "DELETE" : "PUT"} /v1/me/ratings/${type}/${id} (value=${value}) → ok (${Date.now() - t0}ms)`);
    return c.json({ ok: true, value, type, id });
  } catch (e: any) {
    const s = e?.response?.status;
    // Fall back to the other id form (catalog↔library) when one shape is rejected but a usable
    // alternate exists — covers matched/uploaded rows where only one side is accepted.
    if (alt && (s === 400 || s === 404)) {
      try {
        await withBearerRetry(() => send(alt.type, alt.id));
        console.log(`✓ PUT /v1/me/ratings/${alt.type}/${alt.id} (value=${value}, fallback) → ok`);
        return c.json({ ok: true, value, type: alt.type, id: alt.id });
      } catch (e2: any) {
        console.error(`✗ ratings ${alt.type}/${alt.id} = ${value}:`, e2?.response?.status, e2?.response?.data ?? e2?.message);
      }
    }
    console.error(`✗ ratings ${type}/${id} = ${value}:`, s, e?.response?.data ?? e?.message);
    return c.json({ error: e?.message ?? "failed", status: s }, 500);
  }
});

export default ratingsRoutes;
