import { GroupedWork } from '../types';

const DB_NAME = 'cineflow_catalog_cache_db';
const DB_VERSION = 3;
const STORE_NAME = 'catalog_state';
const RECORD_KEY = 'full_catalog_v3';
export const CATALOG_CACHE_SCHEMA_VERSION = 3;

export interface CachedCatalogSnapshot {
  works: GroupedWork[];
  synced: boolean;
  syncedAt: number;
  schemaVersion?: number;
  lastSyncedFilmId?: number;
  lastSyncedDateAjout?: string;
  supabaseUrl?: string;
}

export function isCatalogCacheSnapshotCompatible(
  snapshot: Partial<CachedCatalogSnapshot> | null | undefined
): boolean {
  return Boolean(
    snapshot &&
      Array.isArray(snapshot.works) &&
      snapshot.schemaVersion === CATALOG_CACHE_SCHEMA_VERSION
  );
}

export interface CatalogWatermark {
  lastSyncedFilmId?: number;
  lastSyncedDateAjout?: string;
  supabaseUrl?: string;
}

export function sortWorksAtoZ(works: GroupedWork[]): GroupedWork[] {
  return [...works].sort((a, b) =>
    a.titre_serie.localeCompare(b.titre_serie, 'fr', { sensitivity: 'base', numeric: true })
  );
}

export function stripVisualAssetsForHome(work: GroupedWork): GroupedWork {
  return {
    ...work,
    poster_url: '',
    backdrop_url: ''
  };
}

function openCacheDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === 'undefined') {
      reject(new Error('IndexedDB unavailable'));
      return;
    }
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(STORE_NAME)) {
        db.createObjectStore(STORE_NAME);
      } else if (req.transaction) {
        req.transaction.objectStore(STORE_NAME).clear();
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error('IndexedDB open error'));
  });
}

export async function loadCachedCatalog(): Promise<CachedCatalogSnapshot | null> {
  try {
    const db = await openCacheDb();
    return await new Promise<CachedCatalogSnapshot | null>((resolve, reject) => {
      const tx = db.transaction(STORE_NAME, 'readonly');
      const store = tx.objectStore(STORE_NAME);
      const getReq = store.get(RECORD_KEY);
      getReq.onsuccess = () => {
        const val = getReq.result as CachedCatalogSnapshot | undefined;
        if (val && isCatalogCacheSnapshotCompatible(val)) {
          resolve({
            ...val,
            works: sortWorksAtoZ(val.works.map(stripVisualAssetsForHome))
          });
        } else {
          resolve(null);
        }
      };
      getReq.onerror = () => reject(getReq.error);
    });
  } catch {
    return null;
  }
}

export async function saveCachedCatalog(
  works: GroupedWork[],
  synced: boolean,
  watermark?: CatalogWatermark
): Promise<void> {
  try {
    const cleanWorks = sortWorksAtoZ(works.map(stripVisualAssetsForHome));
    const db = await openCacheDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(STORE_NAME, 'readwrite');
      const store = tx.objectStore(STORE_NAME);
      store.put(
        {
          works: cleanWorks,
          synced,
          syncedAt: Date.now(),
          schemaVersion: CATALOG_CACHE_SCHEMA_VERSION,
          lastSyncedFilmId: watermark?.lastSyncedFilmId,
          lastSyncedDateAjout: watermark?.lastSyncedDateAjout,
          supabaseUrl: watermark?.supabaseUrl
        } satisfies CachedCatalogSnapshot,
        RECORD_KEY
      );
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  } catch {
    // Ignorer si IndexedDB indisponible
  }
}

export async function updateCachedWorkEpisodes(work: GroupedWork): Promise<void> {
  try {
    const existing = await loadCachedCatalog();
    if (!existing) return;
    const cleanTarget = stripVisualAssetsForHome({
      ...work,
      episodesCached: true
    });
    const found = existing.works.some(w => w.id === cleanTarget.id);
    const updatedWorks = found
      ? existing.works.map(w => (w.id === cleanTarget.id ? cleanTarget : w))
      : [...existing.works, cleanTarget];
    await saveCachedCatalog(updatedWorks, existing.synced, {
      lastSyncedFilmId: existing.lastSyncedFilmId,
      lastSyncedDateAjout: existing.lastSyncedDateAjout,
      supabaseUrl: existing.supabaseUrl
    });
  } catch {
    // Ignorer
  }
}

export async function clearCachedCatalog(): Promise<void> {
  try {
    const db = await openCacheDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(STORE_NAME, 'readwrite');
      tx.objectStore(STORE_NAME).delete(RECORD_KEY);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  } catch {
    // Ignorer
  }
}
