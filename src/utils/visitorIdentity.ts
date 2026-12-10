const VISITOR_STORAGE_KEY = 'animstream_visitor_id';

export interface VisitorIdentity {
  visitorId: string;
  visitorLabel: string;
}

function generateSecureVisitorId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `vis_${crypto.randomUUID().replace(/-/g, '')}`;
  }
  const randomPart = Array.from({ length: 24 }, () =>
    Math.floor(Math.random() * 16).toString(16)
  ).join('');
  return `vis_${randomPart}`;
}

export function formatVisitorLabel(visitorId: string): string {
  const clean = visitorId.replace(/[^a-zA-Z0-9]/g, '');
  const suffix = clean.slice(-4).toUpperCase().padStart(4, '0');
  return `Visiteur #${suffix}`;
}

export function getVisitorIdentity(): VisitorIdentity {
  try {
    const existing = localStorage.getItem(VISITOR_STORAGE_KEY)?.trim() || '';
    if (/^[a-zA-Z0-9_-]{16,128}$/.test(existing)) {
      return {
        visitorId: existing,
        visitorLabel: formatVisitorLabel(existing)
      };
    }
    const created = generateSecureVisitorId();
    localStorage.setItem(VISITOR_STORAGE_KEY, created);
    return {
      visitorId: created,
      visitorLabel: formatVisitorLabel(created)
    };
  } catch {
    const fallback = generateSecureVisitorId();
    return {
      visitorId: fallback,
      visitorLabel: formatVisitorLabel(fallback)
    };
  }
}
