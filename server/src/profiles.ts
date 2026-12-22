import { existsSync, readFileSync, writeFileSync } from "fs";
import { randomUUID } from "crypto";

// Multi-profile store: MUT profiles (token paste, AAC fallback)
// and device profiles (login via a device identity on this
// server, e.g. the Hiro sidecar session). Lives next to
// auth-state.json; never commit this file (tokens inside).
const FILE = "./profiles.json";

export type ProfileType = "mut" | "device";

export interface Profile {
  id: string;
  label: string;
  type: ProfileType;
  mut?: string;
  email?: string;
  storefront?: string;
  createdAt: number;
}

interface ProfilesState {
  profiles: Profile[];
  activeId: string | null;
}

let state: ProfilesState = { profiles: [], activeId: null };

if (existsSync(FILE)) {
  try {
    const raw = JSON.parse(readFileSync(FILE, "utf8"));
    if (Array.isArray(raw.profiles)) state = raw;
  } catch {}
}

function save() {
  try { writeFileSync(FILE, JSON.stringify(state, null, 2)); } catch {}
}

/** One-time migration from the legacy single MUT in auth-state.json. */
export function ensureMigrated(legacyMut: string) {
  if (state.profiles.length > 0) return;
  if (!legacyMut) return;
  const p: Profile = {
    id: "mut-default",
    label: "Default (MUT)",
    type: "mut",
    mut: legacyMut,
    createdAt: Date.now(),
  };
  state.profiles.push(p);
  state.activeId = p.id;
  save();
}

export function listProfiles() {
  return state.profiles;
}

export function getActiveProfile(): Profile | null {
  return state.profiles.find((p) => p.id === state.activeId) ?? state.profiles[0] ?? null;
}

export function getProfile(id: string | null | undefined): Profile | null {
  if (!id) return getActiveProfile();
  return state.profiles.find((p) => p.id === id) ?? null;
}

/** Catalog/playback MUT: active MUT profile, else any MUT profile. */
export function getCatalogMUT(): string {
  const active = getActiveProfile();
  if (active?.type === "mut" && active.mut) return active.mut;
  const anyMut = state.profiles.find((p) => p.type === "mut" && p.mut);
  return anyMut?.mut ?? "";
}

export function sanitize(p: Profile) {
  return {
    id: p.id,
    label: p.label,
    type: p.type,
    email: p.email ?? null,
    storefront: p.storefront ?? null,
    hasMut: !!p.mut,
    createdAt: p.createdAt,
  };
}

export function addMutProfile(label: string, mut: string): Profile {
  const existing = state.profiles.find((p) => p.type === "mut" && p.mut === mut);
  if (existing) {
    state.activeId = existing.id;
    save();
    return existing;
  }
  const p: Profile = {
    id: randomUUID(),
    label: label?.trim() || "MUT account",
    type: "mut",
    mut,
    createdAt: Date.now(),
  };
  state.profiles.push(p);
  state.activeId = p.id;
  save();
  return p;
}

/** Legacy POST /auth/token: update the active MUT profile in place. */
export function upsertLegacyMut(mut: string) {
  const same = state.profiles.find((p) => p.type === "mut" && p.mut === mut);
  if (same) {
    // A token sync (the TV syncs its local MUT on every app start)
    // is not a profile switch: never steal the active selection
    // from a device profile.
    return;
  }
  const active = getActiveProfile();
  const target =
    active?.type === "mut" ? active : state.profiles.find((p) => p.type === "mut");
  if (target) {
    target.mut = mut;
  } else {
    const p: Profile = {
      id: "mut-default",
      label: "Default (MUT)",
      type: "mut",
      mut,
      createdAt: Date.now(),
    };
    state.profiles.push(p);
    if (!getActiveProfile()) state.activeId = p.id;
  }
  save();
}

export function addDeviceProfile(label: string, email: string): Profile {
  const existing = state.profiles.find(
    (p) => p.type === "device" && p.email?.toLowerCase() === email.toLowerCase(),
  );
  if (existing) return existing;
  const p: Profile = {
    id: randomUUID(),
    label: label?.trim() || email,
    type: "device",
    email,
    createdAt: Date.now(),
  };
  state.profiles.push(p);
  save();
  return p;
}

export function activateProfile(id: string): boolean {
  const p = state.profiles.find((x) => x.id === id);
  if (!p) return false;
  state.activeId = id;
  save();
  return true;
}

export function deleteProfile(id: string): { ok: boolean; error?: string } {
  const p = state.profiles.find((x) => x.id === id);
  if (!p) return { ok: false, error: "not_found" };
  // MUT is the universal fallback: never delete the last one.
  if (p.type === "mut" && state.profiles.filter((x) => x.type === "mut").length <= 1) {
    return { ok: false, error: "last_mut_profile" };
  }
  state.profiles = state.profiles.filter((x) => x.id !== id);
  if (state.activeId === id) {
    const next = state.profiles.find((x) => x.type === "mut") ?? state.profiles[0];
    state.activeId = next?.id ?? null;
  }
  save();
  return { ok: true };
}
