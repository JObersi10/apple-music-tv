import { Hono } from "hono";
import axios from "axios";
import { getMUT, getBearerToken, ensureBearer, invalidateBearer, getStorefront } from "../auth";

// Play reporting to Apple listening history (captured from the web player,
// temp/play_reporting_spec.md): POST universal-activity-service/play with a
// JSPLAY envelope. START (event-type 1) on play, STOP (event-type 0, with
// end-position) on end/skip. The proxy injects the live bearer + MUT — the
// client sends only ids/positions, and tokens are never logged.

export const reportRoutes = new Hono();

const UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36";
const ACTIVITY_URL = "https://universal-activity-service.itunes.apple.com/play";

reportRoutes.post("/play", async (c) => {
  const mut = c.req.header("X-Music-User-Token") || getMUT();
  if (!mut) return c.json({ error: "no MUT — sign in first" }, 401);

  const body = await c.req.json().catch(() => null);
  const songId: string | undefined = body?.songId;
  const event: string = body?.event === "stop" ? "stop" : "start";
  if (!songId) return c.json({ error: "songId required" }, 400);

  await ensureBearer();
  const bearer = getBearerToken();
  if (!bearer) return c.json({ error: "no developer token" }, 502);

  const isCloud = songId.startsWith("i.") || !!body?.cloudId;
  const ids: Record<string, string> = isCloud
    ? { "cloud-id": body?.cloudId ?? songId }
    : { "subscription-adam-id": String(body?.catalogId ?? songId) };

  const durationMs = Number(body?.durationMs) || 0;
  const data: Record<string, any> = {
    "build-version": "AppleMusic/1.0 macOS/10.15.7 model/MacIntel build/2646.9.0-external",
    "developer-token": bearer,
    "user-token": mut,
    ids,
    "media-type": 0,
    "media-duration-in-milliseconds": Math.round(durationMs),
    "event-type": event === "stop" ? 0 : 1,
    "start-position-in-milliseconds": 0,
    "store-front": getStorefront() || "us",
    type: 1,
    "source-type": 16,
    "internal-build": false,
    "offline": false,
    "private-enabled": false,
    "sb-enabled": true,
    "siri-initiated": false,
    "play-mode": { "auto-play-mode": 1, "repeat-play-mode": 1, "shuffle-play-mode": 1 },
    "persistent-id": Math.floor(Math.random() * 0xffffffffffffffff).toString(16).padStart(16, "0"),
    "user-agent": UA,
    "utc-offset-in-seconds": Number(body?.utcOffsetSeconds) || -new Date().getTimezoneOffset() * 60,
    "milliseconds-since-play": event === "stop" ? Math.round(Number(body?.endPositionMs) || 0) : 1,
  };
  if (event === "stop") {
    data["end-position-in-milliseconds"] = Math.round(Number(body?.endPositionMs) || 0);
    data["event-reason-hint-type"] = 1;
  } else {
    data["event-reason-hint-type"] = 1;
  }
  // Playlist context (web-player spec: container-ids + container-type + feature-name) —
  // without these Apple history doesn't know WHICH playlist the play came from.
  const containerIds: Record<string, string> = {};
  if (body?.containerGlobalId) containerIds["global-playlist-id"] = String(body.containerGlobalId);
  if (body?.containerLibraryId) containerIds["universal-library-id"] = String(body.containerLibraryId);
  if (Object.keys(containerIds).length) data["container-ids"] = containerIds;
  if (body?.containerType != null) data["container-type"] = Number(body.containerType);
  if (body?.featureName) data["feature-name"] = String(body.featureName);
  // Album context (fresh HAR 2026-12-13, album play from home/grouping): container-ids
  // {"album-adam-id": "<album adam id>"}, container-type 3. Playlist container wins when both.
  if (!Object.keys(containerIds).length && body?.albumAdamId) {
    data["container-ids"] = { "album-adam-id": String(body.albumAdamId) };
    if (body?.containerType == null) data["container-type"] = 3;
  }

  const post = (token: string) => axios.post(ACTIVITY_URL, { client_id: "JSCLIENT", event_type: "JSPLAY", data: [{ ...data, "developer-token": token }] }, {
    headers: {
      "Content-Type": "application/json",
      "media-user-token": mut,
      "x-apple-music-user-token": mut,
      Authorization: `Bearer ${token}`,
      Origin: "https://music.apple.com",
      Referer: "https://music.apple.com/",
      "User-Agent": UA,
    },
    timeout: 10_000,
    validateStatus: () => true,
  });
  try {
    let res = await post(bearer);
    if (res.status === 401 || res.status === 403) {
      // One retry with a freshly scraped bearer (ratings.ts pattern).
      invalidateBearer(); await ensureBearer();
      res = await post(getBearerToken());
    }
    if (res.status >= 200 && res.status < 300) {
      console.log(`[report] ${event} ${songId} container=${containerIds["global-playlist-id"] ?? containerIds["universal-library-id"] ?? "-"} -> HTTP ${res.status}`);
      return c.json({ status: res.status, event, songId });
    }
    const detail = typeof res.data === "string" ? res.data.slice(0, 200) : JSON.stringify(res.data ?? "").slice(0, 200);
    console.warn(`[report] ${event} ${songId} failed: HTTP ${res.status} body=${detail}`);
    return c.json({ error: "activity service rejected", status: res.status }, 502);
  } catch (e: any) {
    console.warn(`[report] ${event} ${songId} failed: ${e?.message ?? e}`);
    return c.json({ error: "activity service rejected", status: 0 }, 502);
  }
});
