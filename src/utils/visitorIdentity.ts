const VISITOR_STORAGE_KEY = 'animstream_visitor_id';
const VISITOR_LABEL_KEY = 'animstream_visitor_label';
const NICKNAME_PROMPT_SEEN_KEY = 'animstream_nickname_prompt_seen_v1';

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

export function normalizeVisitorNickname(raw: string): string {
  return (raw || '').replace(/[\r\n]/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 30);
}

export function hasCompletedNicknamePrompt(): boolean {
  try {
    return localStorage.getItem(NICKNAME_PROMPT_SEEN_KEY) === '1';
  } catch {
    return true;
  }
}

export function markNicknamePromptSeen(): void {
  try {
    localStorage.setItem(NICKNAME_PROMPT_SEEN_KEY, '1');
  } catch {
    // Ignore storage errors
  }
}

export function updateVisitorLabel(rawLabel: string): VisitorIdentity {
  const clean = normalizeVisitorNickname(rawLabel);
  if (clean.length < 3) {
    throw new Error('Le pseudo doit contenir au moins 3 caractères.');
  }
  const current = getVisitorIdentity();
  try {
    localStorage.setItem(VISITOR_LABEL_KEY, clean);
    localStorage.setItem(NICKNAME_PROMPT_SEEN_KEY, '1');
  } catch {
    // Ignore storage errors
  }
  return {
    visitorId: current.visitorId,
    visitorLabel: clean
  };
}

export function getVisitorIdentity(): VisitorIdentity {
  try {
    const savedLabel = normalizeVisitorNickname(localStorage.getItem(VISITOR_LABEL_KEY) || '');
    const existing = localStorage.getItem(VISITOR_STORAGE_KEY)?.trim() || '';
    if (/^[a-zA-Z0-9_-]{16,128}$/.test(existing)) {
      return {
        visitorId: existing,
        visitorLabel: savedLabel.length >= 3 ? savedLabel : formatVisitorLabel(existing)
      };
    }
    const created = generateSecureVisitorId();
    localStorage.setItem(VISITOR_STORAGE_KEY, created);
    return {
      visitorId: created,
      visitorLabel: savedLabel.length >= 3 ? savedLabel : formatVisitorLabel(created)
    };
  } catch {
    const fallback = generateSecureVisitorId();
    return {
      visitorId: fallback,
      visitorLabel: formatVisitorLabel(fallback)
    };
  }
}
