import type { UserProfile } from "./types";

export const LEGACY_PROFILE_STORAGE_KEY = "aidlink.profile.v1";
const GUEST_PROFILE_STORAGE_KEY = "aidlink.guest-profile.v1";

export function loadGuestProfile(): UserProfile | null {
  try {
    const value = window.localStorage.getItem(GUEST_PROFILE_STORAGE_KEY);
    if (!value) return null;
    return JSON.parse(value) as UserProfile;
  } catch {
    return null;
  }
}

export function saveGuestProfile(profile: UserProfile): boolean {
  try {
    window.localStorage.setItem(GUEST_PROFILE_STORAGE_KEY, JSON.stringify(profile));
    return true;
  } catch {
    return false;
  }
}

