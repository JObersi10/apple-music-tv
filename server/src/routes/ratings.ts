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

// GET current rating → { value: 1 | -1 | 0 }
ratingsRoutes.get("/:type/:id", async (c) => {
  const mut = resolveMUT(c);
  if (!mut) return c.json({ error: "Music-User-Token not set" }, 401);
  const { type, id } = c.req.param();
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
  const { type, id } = c.req.param();
  const value = Number((await c.req.json().catch(() => ({})))?.value ?? 0);
  const url = `${AMP}/${type}/${id}`;
  try {
    await withBearerRetry(() =>
      value === 0
        ? axios.delete(url, { headers: appleHeaders(mut) })
        : axios.put(url, { type: "rating", attributes: { value } },
            { headers: { ...appleHeaders(mut), "Content-Type": "application/json" } }));
    return c.json({ ok: true, value });
  } catch (e: any) {
    console.error(`[ratings] ${type}/${id} = ${value} failed:`, e?.response?.status, e?.response?.data ?? e?.message);
    return c.json({ error: e?.message ?? "failed" }, 500);
  }
});

export default ratingsRoutes;
