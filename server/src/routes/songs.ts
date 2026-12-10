import { Hono } from "hono"
import axios from "axios"
import { music } from "../index"
import { normaliseSong } from "./search"
import { ensureBearer, getBearerToken, getMUT, getStorefront } from "../auth"

export const songRoutes = new Hono()

songRoutes.get("/", async (c) => {
  const ids = (c.req.query("ids") ?? "").split(",").filter(Boolean).slice(0, 25)
  if (!ids.length) return c.json({ error: "ids is required" }, 400)
  const results = await Promise.allSettled(ids.map((id) => music.Songs.get({ id })))
  const songs = results
    .filter((r): r is PromiseFulfilledResult<any> => r.status === "fulfilled")
    .flatMap((r) => r.value.data)
    .map(normaliseSong)
  return c.json({ songs })
})

songRoutes.get("/:id", async (c) => {
  const id  = c.req.param("id")
  const res = await music.Songs.get({ id })
  const song = res.data[0]
  if (!song) return c.json({ error: "Song not found" }, 404)
  return c.json(normaliseSong(song))
})

songRoutes.get("/:id/related", async (c) => {
  const id = c.req.param("id")
  const sf = getStorefront() || "us"
  const h = {
    Authorization: `Bearer ${getBearerToken()}`,
    Origin: "https://music.apple.com",
    "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15",
  }
  try {
    // Get the song to find artistId + genre
    const songRes = await music.Songs.get({ id })
    const song = songRes.data[0]
    const artistId = song?.relationships?.artists?.data?.[0]?.id
    const genreName: string = song?.attributes?.genreNames?.[0] ?? ""
    const artistName: string = song?.attributes?.artistName ?? ""

    if (artistId) {
      // Get artist's top songs via catalog endpoint
      const res = await axios.get(
        `https://amp-api-edge.music.apple.com/v1/catalog/${sf}/artists/${artistId}/view/top-songs`,
        { headers: h, params: { limit: 25 } }
      )
      const songs = (res.data?.data ?? []).map(normaliseSong).filter((s: any) => s.id !== id)
      if (songs.length >= 5) return c.json({ songs })
    }

    // Fallback: search by genre + artist
    const term = genreName || artistName
    const searchRes = await axios.get(
      `https://amp-api-edge.music.apple.com/v1/catalog/${sf}/search`,
      { headers: h, params: { term, types: "songs", limit: 25 } }
    )
    const songs = (searchRes.data?.results?.songs?.data ?? [])
      .map(normaliseSong)
      .filter((s: any) => s.id !== id)
    return c.json({ songs })
  } catch { return c.json({ songs: [] }) }
})

// Extra track metadata for the Android "Get Info" dialog. Every field is nullable;
// on ANY failure this returns all-nulls with a 200 — the dialog renders whatever is present.
songRoutes.get("/:id/info", async (c) => {
  const empty = { composer: null, copyright: null, recordLabel: null, releaseDate: null, isrc: null, contentRating: null }
  try {
    const id = c.req.param("id")
    let songAttrs: any = null
    let fallbackAttrs: any = null
    let albumAttrs: any = null

    if (id.startsWith("i.")) {
      // Library song: library attributes are thin, so read the catalog relationship
      // (same approach as normaliseLibrarySong in library.ts), with the stored MUT.
      await ensureBearer()
      const mut = c.req.header("X-Music-User-Token") || getMUT()
      const res = await axios.get(
        `https://amp-api-edge.music.apple.com/v1/me/library/songs/${id}`,
        {
          params: { include: "catalog,albums" },
          headers: {
            Authorization: `Bearer ${getBearerToken()}`,
            "Media-User-Token": mut,
            Origin: "https://music.apple.com",
            "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15",
          },
        }
      )
      const song = res.data?.data?.[0]
      fallbackAttrs = song?.attributes ?? null
      const catalog = song?.relationships?.catalog?.data?.[0]
      songAttrs = catalog?.attributes ?? null
      albumAttrs = catalog?.relationships?.albums?.data?.[0]?.attributes
        ?? song?.relationships?.albums?.data?.[0]?.attributes
        ?? null
    } else {
      const sf = getStorefront() || "us"
      const h = {
        Authorization: `Bearer ${getBearerToken()}`,
        Origin: "https://music.apple.com",
        "User-Agent": "Mozilla/5.0 (Macintosh; Intel MacOS X 10_15_7) AppleWebKit/605.1.15",
      }
      const res = await axios.get(
        `https://amp-api-edge.music.apple.com/v1/catalog/${sf}/songs/${id}`,
        { headers: h, params: { include: "albums" } }
      )
      const song = res.data?.data?.[0]
      songAttrs = song?.attributes ?? null
      albumAttrs = song?.relationships?.albums?.data?.[0]?.attributes ?? null
    }

    // copyright/recordLabel live on the album, the rest on the song (catalog copy
    // preferred for library songs, library attributes as the fallback).
    const pick = (key: string) => songAttrs?.[key] ?? fallbackAttrs?.[key] ?? null
    return c.json({
      composer:      pick("composerName"),
      copyright:     albumAttrs?.copyright ?? null,
      recordLabel:   albumAttrs?.recordLabel ?? null,
      releaseDate:   pick("releaseDate"),
      isrc:          pick("isrc"),
      contentRating: pick("contentRating"),
    })
  } catch { return c.json(empty) }
})
