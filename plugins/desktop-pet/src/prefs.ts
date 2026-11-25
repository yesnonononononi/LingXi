/**
 * 桌宠插件偏好持久化（基于宿主 `ctx.storage`）。
 */

export interface PetPrefs {
  readonly follow: boolean;
  readonly roam: boolean;
}

export const DEFAULT_PET_PREFS: PetPrefs = Object.freeze({
  follow: false,
  roam: true,
});

const PREFS_STORAGE_KEY = 'prefs';

export interface StoragePort {
  get<T>(key: string, fallback: T): T;
  set(key: string, value: unknown): void;
}

export function normalizePetPrefs(raw: unknown): PetPrefs {
  const src = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : {};
  return {
    follow: src.follow === true,
    roam: src.roam !== false,
  };
}

export function loadPetPrefs(storage: StoragePort): PetPrefs {
  return normalizePetPrefs(storage.get(PREFS_STORAGE_KEY, DEFAULT_PET_PREFS));
}

export function savePetPrefs(storage: StoragePort, patch: Partial<PetPrefs>): PetPrefs {
  const current = loadPetPrefs(storage);
  const next: PetPrefs = {
    follow: typeof patch.follow === 'boolean' ? patch.follow : current.follow,
    roam: typeof patch.roam === 'boolean' ? patch.roam : current.roam,
  };
  storage.set(PREFS_STORAGE_KEY, next);
  return next;
}
