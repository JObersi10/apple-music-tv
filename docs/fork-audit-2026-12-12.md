# Fork audit — 2026-12-12

**Status: BLOCKED / PARTIAL — live GitHub data could not be fetched from this
session.** Do not treat this as a complete audit of every fork. No code was
changed and nothing was pushed; this report is the only file added.

## What was attempted

1. `gh api repos/JObersi10/apple-music-tv/forks --paginate` (list forks)
2. `gh api repos/JObersi10/apple-music-tv/compare/main...<owner>:<branch>`
   (per active fork)
3. Fallbacks: unauthenticated `curl` to `api.github.com`, local git remotes/refs,
   and a search of this workspace (including `CLAUDE.md`) for prior fork notes.

All network paths failed in this session:

- Escalated (outside-sandbox) execution was refused — no terminal is available
  in this environment to approve it.
- Sandboxed `gh api …` → `error connecting to api.github.com`.
- Sandboxed `curl https://api.github.com/…` → `Could not resolve host: api.github.com`.
- `gh auth status` also reports the stored token for `JObersi10` as **invalid**,
  so even a networked rerun needs `gh auth login -h github.com` first
  (or use unauthenticated/public reads for the forks list + compare API).

Because of that, **no fork's `pushed_at`, ahead/behind counts, or diffs were
verified live on 2026-12-12.** The two rows below are the only forks for which
this workspace already contains notes; everything else is explicitly unknown.

## Baseline: already on `feat/radio-artist-shazam-v2` (skip if a fork only re-does these)

Per the audit brief, already present and therefore **not** adoption candidates:

- Spicy lyrics + v2 Canvas renderer, translation + romanization (Kuromoji)
- AutoMix beat-match crossfade, Radio tab + internet radio + Shazam song-ID
- Uploaded / iTunes-Match + music-video-via-proxy playback
- Motion artwork, QR guest queue, standalone (no-PC) playback
- Play reporting, settings split-view

Local branch state at audit time: `feat/radio-artist-shazam-v2` is 192 commits
ahead of local `main`, 0 behind (`git rev-list --left-right --count`).

## Findings (only forks with local evidence)

| Fork | What they changed | Worth adopting? | Why / which files |
|---|---|---|---|
| `passs0/Apple-Music-TV` | Bundles **SF Pro fonts** (per brief; not live-verified this session — no diff obtained). | **skip** (fonts) / **maybe** (any other diff — unknown) | SF Pro is Apple's proprietary font; it cannot legally be redistributed in this GPL repo, bundling it is a licensing risk regardless of visual benefit. If the fork ships an SF-like look, adopt the *idea* only with a redistributable substitute (e.g. Inter) — check their font-loading code paths, not the font binaries. Any non-font changes in this fork are **unverified** — needs the compare call below before judging. |
| AK9810 fork, v1.5 (exact `full_name` not recorded locally — find via the forks list) | Streaming/performance work: 256k tier, parallel cold-start, range slicing, codec-based lossless selection — **already have all of these**. One idea recorded as not-yet-built: **quit-on-exit** (end the process on leaving the app to free the Widevine CDM / decoders / artwork caches on 1.5–2 GB boxes), suggested as a Low Power toggle rather than forced. (Source: `CLAUDE.md`, "IDEA (from AK9810 fork v1.5, not yet built)".) | **maybe** (quit-on-exit only) / **skip** (rest) | Quit-on-exit is the only recorded AK9810 item not already in our branch, and it targets exactly the low-RAM Fire TV class we ship to. If adopted, gate it behind a default-off Low Power setting (cold start pays the DRM/decrypt cost again, so it should never be forced). Their streaming wins duplicate existing work (byte-range ctrp download, codec-probe remux, tier preference) — re-adopting would be churn. Exact files unverified — confirm from their diff before implementing. |

All other forks of `JObersi10/apple-music-tv`: **unknown — not enumerated**
(the forks-list call never returned). No verdict (yes/maybe/skip) can be given
for them from this session, and no rows have been invented for them.

## Explicitly ignored categories (per brief), whenever the rerun happens

Branding/rebrand, README/docs-only changes, version bumps, and token/secret
changes are recorded as *skip* without further analysis. Note the upstream
repo itself also carries licensing hygiene in this area (`LICENSE` GPL-3.0 +
`THIRD_PARTY_NOTICES.md` on `main`), so any fork diff touching those files
should be checked for license-notice removal before anything else.

## To finish this audit (exact rerun, ~5 minutes once network + auth work)

```bash
# 0. Fix auth if needed:  gh auth login -h github.com   (current token invalid)
# 1. Enumerate every fork:
gh api repos/JObersi10/apple-music-tv/forks --paginate \
  --jq '.[] | [.full_name, .owner.login, .pushed_at, .default_branch, .html_url] | @tsv'

# 2. For each fork pushed recently or ahead of main, diff against main
#    (use that fork's default_branch from step 1):
gh api "repos/JObersi10/apple-music-tv/compare/main...<owner>:<branch>" \
  --jq '{status, ahead_by, behind_by, total_commits, files: [.files[] | .filename]}'

# 3. For promising forks only, read the actual commits/patches:
gh api "repos/JObersi10/apple-music-tv/compare/main...<owner>:<branch>" \
  --jq '.commits[] | [.sha[0:7], .commit.message | split("\n")[0]] | @tsv'
```

Suggested activity filter before step 2: `pushed_at` within ~6 months **or**
`ahead_by > 0` vs `main`. Then re-judge each fork against the baseline list
above (anything duplicating Spicy/v2 lyrics, Radio/Shazam, AutoMix, guest
queue, standalone, play reporting, motion art, MV-via-proxy, or settings
split-view is a skip), and replace the two provisional rows above with
live-verified `pushed_at` / ahead-behind / changed-file lists.

## Bottom line

- **Adopt candidate (1, conditional):** AK9810's quit-on-exit as an optional
  Low Power toggle — pending confirmation from their actual diff.
- **Do not adopt:** SF Pro font binaries from `passs0/Apple-Music-TV`
  (redistribution not permitted).
- **Everything else:** genuinely unknown until the two `gh api` calls above
  can run with network access and a valid token. This report should be
  superseded by a completed version, not treated as the audit itself.
