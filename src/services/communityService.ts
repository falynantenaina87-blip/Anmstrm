import {
  collection,
  deleteDoc,
  doc,
  getDoc,
  getDocs,
  increment,
  limit,
  onSnapshot,
  query,
  runTransaction,
  serverTimestamp,
  setDoc,
  Timestamp,
  updateDoc,
  where,
  writeBatch
} from 'firebase/firestore';
import { db, handleFirestoreError, OperationType } from '../firebase';
import { getVisitorIdentity } from '../utils/visitorIdentity';
import {
  AppUpdateConfig,
  DEFAULT_APP_UPDATE_CONFIG,
  DEFAULT_MONETIZATION_CONFIG,
  MonetizationConfig,
  normalizeAdminUpdateConfig
} from '../utils/appConfigHelpers';

export type ReportReason = 'indisponible' | 'lecture' | 'langue' | 'autre';
export type ReportStatus = 'open' | 'resolved';

export interface AnimeComment {
  id: string;
  workId: string;
  workTitle: string;
  visitorId: string;
  visitorLabel: string;
  content: string;
  adminReply: string;
  adminRepliedAt: number | null;
  createdAt: number;
}

export interface AnimeReport {
  id: string;
  workId: string;
  workTitle: string;
  episodeLabel: string;
  visitorId: string;
  visitorLabel: string;
  reason: ReportReason;
  details: string;
  status: ReportStatus;
  adminNote: string;
  createdAt: number;
  resolvedAt: number | null;
}

export interface VisitorNotification {
  id: string;
  visitorId: string;
  reportId: string;
  workId: string;
  workTitle: string;
  episodeLabel: string;
  message: string;
  read: boolean;
  createdAt: number;
}

const COMMUNITY_TTL_MS = 10 * 24 * 60 * 60 * 1000;

function computeTenDayExpiryTimestamp(nowMs = Date.now()): Timestamp {
  return Timestamp.fromMillis(nowMs + COMMUNITY_TTL_MS);
}

function isNotExpired(createdAtMs: number, expiresAtMs: number | null, nowMs = Date.now()): boolean {
  const effectiveExpiry = expiresAtMs && expiresAtMs > 0 ? expiresAtMs : createdAtMs + COMMUNITY_TTL_MS;
  return effectiveExpiry > nowMs;
}

function toMillis(value: unknown): number {
  if (value instanceof Timestamp) {
    return value.toMillis();
  }
  if (typeof value === 'number' && Number.isFinite(value)) {
    return value;
  }
  return Date.now();
}

function toNullableMillis(value: unknown): number | null {
  if (value == null) return null;
  if (value instanceof Timestamp) return value.toMillis();
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  return null;
}

export function sanitizeId(raw: string, maxLen = 128): string {
  const cleaned = raw.trim().replace(/[^a-zA-Z0-9_-]/g, '-').slice(0, maxLen);
  return cleaned || 'unknown';
}

function makeDocId(prefix: string): string {
  const core =
    typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
      ? crypto.randomUUID().replace(/-/g, '').slice(0, 20)
      : `${Date.now().toString(36)}${Math.random().toString(36).slice(2, 10)}`;
  return `${prefix}_${core}`;
}

function cleanSingleLine(raw: string, maxLen: number): string {
  return raw.replace(/\r/g, ' ').replace(/\n/g, ' ').trim().slice(0, maxLen);
}

function cleanHttpsUrl(raw: string): string {
  const cleaned = raw.replace(/\r/g, '').replace(/\n/g, '').trim().slice(0, 500);
  return cleaned.startsWith('https://') ? cleaned : '';
}

export async function fetchCommentsForWork(workId: string): Promise<AnimeComment[]> {
  const safeWorkId = sanitizeId(workId);
  const path = 'comments';
  try {
    const q = query(collection(db, path), where('workId', '==', safeWorkId), limit(50));
    const snap = await getDocs(q);
    const items: AnimeComment[] = snap.docs.map(d => {
      const data = d.data();
      return {
        id: d.id,
        workId: String(data.workId || safeWorkId),
        workTitle: String(data.workTitle || ''),
        visitorId: String(data.visitorId || ''),
        visitorLabel: String(data.visitorLabel || 'Visiteur'),
        content: String(data.content || ''),
        adminReply: String(data.adminReply || ''),
        adminRepliedAt: data.adminRepliedAt ? toMillis(data.adminRepliedAt) : null,
        createdAt: toMillis(data.createdAt)
      };
    });
    return items.sort((a, b) => b.createdAt - a.createdAt);
  } catch (error) {
    handleFirestoreError(error, OperationType.LIST, path);
  }
}

export async function createComment(input: {
  workId: string;
  workTitle: string;
  content: string;
}): Promise<AnimeComment> {
  const identity = getVisitorIdentity();
  const commentId = makeDocId('c');
  const safeWorkId = sanitizeId(input.workId);
  const safeTitle = input.workTitle.trim().slice(0, 180) || 'Animé';
  const safeContent = input.content.trim().slice(0, 1000);
  if (!safeContent) {
    throw new Error('Le commentaire ne peut pas être vide.');
  }

  const path = `comments/${commentId}`;
  try {
    await setDoc(doc(db, 'comments', commentId), {
      workId: safeWorkId,
      workTitle: safeTitle,
      visitorId: identity.visitorId,
      visitorLabel: identity.visitorLabel,
      content: safeContent,
      adminReply: '',
      adminRepliedAt: null,
      createdAt: serverTimestamp(),
      expiresAt: computeTenDayExpiryTimestamp()
    });
    return {
      id: commentId,
      workId: safeWorkId,
      workTitle: safeTitle,
      visitorId: identity.visitorId,
      visitorLabel: identity.visitorLabel,
      content: safeContent,
      adminReply: '',
      adminRepliedAt: null,
      createdAt: Date.now()
    };
  } catch (error) {
    handleFirestoreError(error, OperationType.CREATE, path);
  }
}

export async function createReport(input: {
  workId: string;
  workTitle: string;
  episodeLabel?: string;
  reason: ReportReason;
  details: string;
}): Promise<AnimeReport> {
  const identity = getVisitorIdentity();
  const reportId = makeDocId('r');
  const safeWorkId = sanitizeId(input.workId);
  const safeTitle = input.workTitle.trim().slice(0, 180) || 'Animé';
  const safeEpisode = (input.episodeLabel || '').trim().slice(0, 120);
  const safeDetails = input.details.trim().slice(0, 1000);

  const path = `reports/${reportId}`;
  try {
    await setDoc(doc(db, 'reports', reportId), {
      workId: safeWorkId,
      workTitle: safeTitle,
      episodeLabel: safeEpisode,
      visitorId: identity.visitorId,
      visitorLabel: identity.visitorLabel,
      reason: input.reason,
      details: safeDetails,
      status: 'open',
      adminNote: '',
      createdAt: serverTimestamp(),
      resolvedAt: null,
      expiresAt: computeTenDayExpiryTimestamp()
    });
    return {
      id: reportId,
      workId: safeWorkId,
      workTitle: safeTitle,
      episodeLabel: safeEpisode,
      visitorId: identity.visitorId,
      visitorLabel: identity.visitorLabel,
      reason: input.reason,
      details: safeDetails,
      status: 'open',
      adminNote: '',
      createdAt: Date.now(),
      resolvedAt: null
    };
  } catch (error) {
    handleFirestoreError(error, OperationType.CREATE, path);
  }
}

export function subscribeToVisitorNotifications(
  visitorId: string,
  onUpdate: (items: VisitorNotification[]) => void,
  onError?: (error: Error) => void
): () => void {
  const path = `visitors/${visitorId}/notifications`;
  const q = query(
    collection(db, 'visitors', visitorId, 'notifications'),
    where('visitorId', '==', visitorId),
    limit(25)
  );
  return onSnapshot(
    q,
    snap => {
      const items: VisitorNotification[] = snap.docs
        .map(d => {
          const data = d.data();
          return {
            id: d.id,
            visitorId: String(data.visitorId || visitorId),
            reportId: String(data.reportId || ''),
            workId: String(data.workId || ''),
            workTitle: String(data.workTitle || ''),
            episodeLabel: String(data.episodeLabel || ''),
            message: String(data.message || ''),
            read: Boolean(data.read),
            createdAt: toMillis(data.createdAt)
          };
        })
        .sort((a, b) => b.createdAt - a.createdAt);
      onUpdate(items);
    },
    err => {
      try {
        handleFirestoreError(err, OperationType.LIST, path);
      } catch (wrapped) {
        if (onError && wrapped instanceof Error) {
          onError(wrapped);
        }
      }
    }
  );
}

export async function markVisitorNotificationRead(
  visitorId: string,
  notificationId: string
): Promise<void> {
  const path = `visitors/${visitorId}/notifications/${notificationId}`;
  try {
    await updateDoc(doc(db, 'visitors', visitorId, 'notifications', notificationId), {
      read: true
    });
  } catch (error) {
    handleFirestoreError(error, OperationType.UPDATE, path);
  }
}

export async function deleteVisitorNotification(
  visitorId: string,
  notificationId: string
): Promise<void> {
  const path = `visitors/${visitorId}/notifications/${notificationId}`;
  try {
    await deleteDoc(doc(db, 'visitors', visitorId, 'notifications', notificationId));
  } catch (error) {
    handleFirestoreError(error, OperationType.DELETE, path);
  }
}

export async function fetchAllReportsForAdmin(): Promise<AnimeReport[]> {
  const path = 'reports';
  try {
    const q = query(
      collection(db, path),
      where('status', 'in', ['open', 'resolved']),
      limit(100)
    );
    const snap = await getDocs(q);
    const items: AnimeReport[] = snap.docs.map(d => {
      const data = d.data();
      return {
        id: d.id,
        workId: String(data.workId || ''),
        workTitle: String(data.workTitle || ''),
        episodeLabel: String(data.episodeLabel || ''),
        visitorId: String(data.visitorId || ''),
        visitorLabel: String(data.visitorLabel || 'Visiteur'),
        reason: (data.reason as ReportReason) || 'autre',
        details: String(data.details || ''),
        status: (data.status as ReportStatus) || 'open',
        adminNote: String(data.adminNote || ''),
        createdAt: toMillis(data.createdAt),
        resolvedAt: data.resolvedAt ? toMillis(data.resolvedAt) : null
      };
    });
    return items.sort((a, b) => {
      if (a.status !== b.status) return a.status === 'open' ? -1 : 1;
      return b.createdAt - a.createdAt;
    });
  } catch (error) {
    handleFirestoreError(error, OperationType.LIST, path);
  }
}

export async function resolveReportAndNotify(
  report: AnimeReport,
  adminNote: string
): Promise<void> {
  const cleanNote = adminNote.trim().slice(0, 500);
  const epPart = report.episodeLabel ? ` (${report.episodeLabel})` : '';
  const baseMessage = `Votre signalement concernant « ${report.workTitle} »${epPart} a été réglé.`;
  const fullMessage = (cleanNote ? `${baseMessage} Note : ${cleanNote}` : baseMessage).slice(0, 500);

  const notifId = sanitizeId(`n_${report.id}`);
  const batch = writeBatch(db);

  batch.update(doc(db, 'reports', report.id), {
    status: 'resolved',
    adminNote: cleanNote,
    resolvedAt: serverTimestamp()
  });

  batch.set(doc(db, 'visitors', report.visitorId, 'notifications', notifId), {
    visitorId: report.visitorId,
    reportId: report.id,
    workId: sanitizeId(report.workId),
    workTitle: report.workTitle.slice(0, 180),
    episodeLabel: report.episodeLabel.slice(0, 120),
    message: fullMessage,
    read: false,
    createdAt: serverTimestamp(),
    expiresAt: computeTenDayExpiryTimestamp()
  });

  try {
    await batch.commit();
  } catch (error) {
    handleFirestoreError(error, OperationType.WRITE, `reports/${report.id}`);
  }
}

export async function sendDirectMessageToVisitor(
  rawVisitorId: string,
  rawTitle: string,
  rawMessage: string
): Promise<void> {
  const visitorId = rawVisitorId.trim();
  if (!/^[a-zA-Z0-9_-]{16,128}$/.test(visitorId)) {
    throw new Error('Identifiant visiteur (visitorId) invalide.');
  }
  const title = rawTitle.replace(/[\r\n]/g, ' ').trim().slice(0, 180) || 'Message de l’administrateur';
  const message = rawMessage.replace(/\r/g, '').trim().slice(0, 500);
  if (!message) {
    throw new Error('Veuillez saisir un message avant d’envoyer.');
  }
  const rand = Math.random().toString(36).slice(2, 8);
  const notifId = `dm_${Date.now()}_${rand}`.slice(0, 48);
  const expiresAt = Timestamp.fromMillis(Date.now() + 30 * 24 * 60 * 60 * 1000);
  const path = `visitors/${visitorId}/notifications/${notifId}`;
  try {
    await setDoc(doc(db, 'visitors', visitorId, 'notifications', notifId), {
      visitorId,
      reportId: notifId,
      workId: 'direct_message',
      workTitle: title,
      episodeLabel: 'Message privé',
      message,
      read: false,
      createdAt: serverTimestamp(),
      expiresAt
    });
  } catch (error) {
    handleFirestoreError(error, OperationType.WRITE, path);
  }
}

export async function fetchRecentCommentsForAdmin(): Promise<AnimeComment[]> {
  const path = 'comments';
  try {
    const q = query(collection(db, path), where('workId', '!=', ''), limit(100));
    const snap = await getDocs(q);
    const items: AnimeComment[] = snap.docs.map(d => {
      const data = d.data();
      return {
        id: d.id,
        workId: String(data.workId || ''),
        workTitle: String(data.workTitle || ''),
        visitorId: String(data.visitorId || ''),
        visitorLabel: String(data.visitorLabel || 'Visiteur'),
        content: String(data.content || ''),
        adminReply: String(data.adminReply || ''),
        adminRepliedAt: data.adminRepliedAt ? toMillis(data.adminRepliedAt) : null,
        createdAt: toMillis(data.createdAt)
      };
    });
    return items.sort((a, b) => b.createdAt - a.createdAt);
  } catch (error) {
    handleFirestoreError(error, OperationType.LIST, path);
  }
}

export async function replyToCommentAsAdmin(
  commentId: string,
  adminReply: string
): Promise<void> {
  const cleanReply = adminReply.trim().slice(0, 1000);
  if (!cleanReply) {
    throw new Error('La réponse ne peut pas être vide.');
  }
  const path = `comments/${commentId}`;
  try {
    await updateDoc(doc(db, 'comments', commentId), {
      adminReply: cleanReply,
      adminRepliedAt: serverTimestamp()
    });
  } catch (error) {
    handleFirestoreError(error, OperationType.UPDATE, path);
  }
}

export async function deleteCommentAsAdmin(commentId: string): Promise<void> {
  const path = `comments/${commentId}`;
  try {
    await deleteDoc(doc(db, 'comments', commentId));
  } catch (error) {
    handleFirestoreError(error, OperationType.DELETE, path);
  }
}

// ---------------- Social Feed & Requests (aligned with Android & firestore.rules) ----------------

export type SocialPostType =
  | 'announcement'
  | 'anime_release'
  | 'poll'
  | 'quiz'
  | 'video'
  | 'suggestion';

export type AnimeRequestCategory = 'anime' | 'feature' | 'other';
export type AnimeRequestStatus = 'pending' | 'planned' | 'added' | 'rejected';

export interface SocialPost {
  id: string;
  postType: SocialPostType;
  title: string;
  content: string;
  imageUrl: string;
  videoUrl: string;
  linkedWorkId: string;
  linkedWorkTitle: string;
  allowDownloadButton: boolean;
  actionLabel: string;
  actionUrl: string;
  pinned: boolean;
  authorName: string;
  pollOptions: string[];
  pollCounts: number[];
  quizCorrectIndex: number;
  quizExplanation: string;
  likeCount: number;
  commentCount: number;
  createdAt: number;
  updatedAt: number;
}

export interface SocialComment {
  id: string;
  postId: string;
  visitorId: string;
  visitorLabel: string;
  content: string;
  replyToLabel: string;
  adminReply: string;
  adminRepliedAt: number | null;
  createdAt: number;
  expiresAt: number;
}

export interface AnimeRequest {
  id: string;
  visitorId: string;
  visitorLabel: string;
  title: string;
  category: AnimeRequestCategory;
  details: string;
  status: AnimeRequestStatus;
  adminNote: string;
  upvoteCount: number;
  createdAt: number;
  expiresAt: number;
}

export interface AboutContactConfig {
  appTitle: string;
  aboutDescription: string;
  developerNote: string;
  contactEmail: string;
  contactLabel: string;
  contactUrl: string;
  availabilityNote: string;
  updatedAt: number;
}

export type { AppUpdateConfig, MonetizationConfig };

export const DEFAULT_ABOUT_CONTACT: AboutContactConfig = {
  appTitle: 'Animstream',
  aboutDescription:
    "Animstream est une application dédiée au streaming et au téléchargement hors-ligne d'animés en VOSTFR et VF, pensée pour offrir une lecture fluide, rapide et sans publicité.",
  developerNote: 'Développée avec passion pour la communauté animé.',
  contactEmail: '',
  contactLabel: 'Nous contacter',
  contactUrl: '',
  availabilityNote: 'Réponse généralement sous 24 à 48 heures.',
  updatedAt: 0
};

export const DEFAULT_MONETIZATION: MonetizationConfig = DEFAULT_MONETIZATION_CONFIG;
export const DEFAULT_APP_UPDATE: AppUpdateConfig = DEFAULT_APP_UPDATE_CONFIG;

const ALL_POST_TYPES: SocialPostType[] = [
  'announcement',
  'anime_release',
  'poll',
  'quiz',
  'video',
  'suggestion'
];

const ALL_REQUEST_STATUSES: AnimeRequestStatus[] = ['pending', 'planned', 'added', 'rejected'];

const SOCIAL_LIKES_KEY = 'animstream_social_likes_v1';
const SOCIAL_VOTES_KEY = 'animstream_social_votes_v1';
const REQUEST_UPVOTES_KEY = 'animstream_request_upvotes_v1';

export function getLocalLikedPostIds(): Set<string> {
  try {
    const raw = localStorage.getItem(SOCIAL_LIKES_KEY);
    const parsed = raw ? (JSON.parse(raw) as unknown) : [];
    return new Set(Array.isArray(parsed) ? parsed.filter((x): x is string => typeof x === 'string') : []);
  } catch {
    return new Set();
  }
}

function saveLocalPostLiked(postId: string, liked: boolean): void {
  const set = getLocalLikedPostIds();
  if (liked) set.add(postId);
  else set.delete(postId);
  try {
    localStorage.setItem(SOCIAL_LIKES_KEY, JSON.stringify(Array.from(set)));
  } catch {
    // Ignorer
  }
}

export function getLocalVotedOptions(): Record<string, number> {
  try {
    const raw = localStorage.getItem(SOCIAL_VOTES_KEY);
    const parsed = raw ? (JSON.parse(raw) as unknown) : {};
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {};
    return parsed as Record<string, number>;
  } catch {
    return {};
  }
}

function saveLocalVotedOption(postId: string, optionIndex: number): void {
  const next = { ...getLocalVotedOptions(), [postId]: optionIndex };
  try {
    localStorage.setItem(SOCIAL_VOTES_KEY, JSON.stringify(next));
  } catch {
    // Ignorer
  }
}

export function getLocalUpvotedRequestIds(): Set<string> {
  try {
    const raw = localStorage.getItem(REQUEST_UPVOTES_KEY);
    const parsed = raw ? (JSON.parse(raw) as unknown) : [];
    return new Set(Array.isArray(parsed) ? parsed.filter((x): x is string => typeof x === 'string') : []);
  } catch {
    return new Set();
  }
}

function saveLocalRequestUpvoted(requestId: string, upvoted: boolean): void {
  const set = getLocalUpvotedRequestIds();
  if (upvoted) set.add(requestId);
  else set.delete(requestId);
  try {
    localStorage.setItem(REQUEST_UPVOTES_KEY, JSON.stringify(Array.from(set)));
  } catch {
    // Ignorer
  }
}

function normalizePostType(raw: unknown): SocialPostType {
  const val = String(raw || '').trim().toLowerCase();
  if (ALL_POST_TYPES.includes(val as SocialPostType)) return val as SocialPostType;
  return 'announcement';
}

function normalizeReqCategory(raw: unknown): AnimeRequestCategory {
  const val = String(raw || '').trim().toLowerCase();
  if (val === 'anime' || val === 'feature' || val === 'other') return val;
  return 'anime';
}

function normalizeReqStatus(raw: unknown): AnimeRequestStatus {
  const val = String(raw || '').trim().toLowerCase();
  if (ALL_REQUEST_STATUSES.includes(val as AnimeRequestStatus)) return val as AnimeRequestStatus;
  return 'pending';
}

export async function fetchSocialPosts(): Promise<SocialPost[]> {
  const path = 'social_posts';
  try {
    const q = query(collection(db, path), where('postType', 'in', ALL_POST_TYPES), limit(100));
    const snap = await getDocs(q);
    const posts: SocialPost[] = snap.docs.map(d => {
      const data = d.data();
      const pollOptions = Array.isArray(data.pollOptions)
        ? data.pollOptions.filter((x): x is string => typeof x === 'string')
        : [];
      const rawCounts = Array.isArray(data.pollCounts)
        ? data.pollCounts.map(c => (typeof c === 'number' && Number.isFinite(c) ? Math.max(0, Math.floor(c)) : 0))
        : [];
      const pollCounts =
        rawCounts.length === pollOptions.length
          ? rawCounts
          : pollOptions.map((_, idx) => rawCounts[idx] ?? 0);

      return {
        id: d.id,
        postType: normalizePostType(data.postType),
        title: String(data.title || ''),
        content: String(data.content || ''),
        imageUrl: cleanHttpsUrl(String(data.imageUrl || '')),
        videoUrl: cleanHttpsUrl(String(data.videoUrl || '')),
        linkedWorkId: String(data.linkedWorkId || ''),
        linkedWorkTitle: String(data.linkedWorkTitle || ''),
        allowDownloadButton: Boolean(data.allowDownloadButton),
        actionLabel: String(data.actionLabel || ''),
        actionUrl: cleanHttpsUrl(String(data.actionUrl || '')),
        pinned: Boolean(data.pinned),
        authorName: String(data.authorName || 'Admin Animstream'),
        pollOptions,
        pollCounts,
        quizCorrectIndex: typeof data.quizCorrectIndex === 'number' ? data.quizCorrectIndex : -1,
        quizExplanation: String(data.quizExplanation || ''),
        likeCount: typeof data.likeCount === 'number' ? Math.max(0, data.likeCount) : 0,
        commentCount: typeof data.commentCount === 'number' ? Math.max(0, data.commentCount) : 0,
        createdAt: toMillis(data.createdAt),
        updatedAt: toMillis(data.updatedAt)
      };
    });

    return posts.sort((a, b) => {
      if (a.pinned !== b.pinned) return a.pinned ? -1 : 1;
      return b.createdAt - a.createdAt;
    });
  } catch (error) {
    handleFirestoreError(error, OperationType.LIST, path);
  }
}

export async function toggleSocialPostLike(
  postId: string
): Promise<{ liked: boolean; likeCount: number }> {
  const identity = getVisitorIdentity();
  const safePostId = sanitizeId(postId);
  const postRef = doc(db, 'social_posts', safePostId);
  const likeRef = doc(db, 'social_posts', safePostId, 'likes', identity.visitorId);

  try {
    const result = await runTransaction(db, async tx => {
      const postSnap = await tx.get(postRef);
      if (!postSnap.exists()) {
        throw new Error('Cette publication n’existe plus.');
      }
      const currentLikes = Math.max(0, Number(postSnap.data().likeCount || 0));
      const likeSnap = await tx.get(likeRef);

      if (likeSnap.exists()) {
        const nextCount = Math.max(0, currentLikes - 1);
        tx.delete(likeRef);
        tx.update(postRef, {
          likeCount: nextCount,
          lastActorId: identity.visitorId
        });
        return { liked: false, likeCount: nextCount };
      }

      const nextCount = currentLikes + 1;
      tx.set(likeRef, {
        visitorId: identity.visitorId,
        createdAt: serverTimestamp()
      });
      tx.update(postRef, {
        likeCount: nextCount,
        lastActorId: identity.visitorId
      });
      return { liked: true, likeCount: nextCount };
    });

    saveLocalPostLiked(safePostId, result.liked);
    return result;
  } catch (error) {
    handleFirestoreError(error, OperationType.WRITE, `social_posts/${safePostId}`);
  }
}

export async function voteOnSocialPost(
  postId: string,
  optionIndex: number
): Promise<{ chosenIndex: number; pollCounts: number[] }> {
  const identity = getVisitorIdentity();
  const safePostId = sanitizeId(postId);
  const postRef = doc(db, 'social_posts', safePostId);
  const voteRef = doc(db, 'social_posts', safePostId, 'votes', identity.visitorId);

  try {
    const outcome = await runTransaction(db, async tx => {
      const postSnap = await tx.get(postRef);
      if (!postSnap.exists()) {
        throw new Error('Cette publication n’existe plus.');
      }
      const rawCounts = Array.isArray(postSnap.data().pollCounts)
        ? (postSnap.data().pollCounts as unknown[]).map(c => Math.max(0, Number(c || 0)))
        : [];
      const existingVote = await tx.get(voteRef);
      if (existingVote.exists()) {
        const chosen = Number(existingVote.data().optionIndex ?? optionIndex);
        return { chosenIndex: chosen, pollCounts: rawCounts };
      }
      if (optionIndex < 0 || optionIndex >= rawCounts.length || rawCounts.length < 2 || rawCounts.length > 5) {
        throw new Error('Option de vote invalide.');
      }
      const updatedCounts = rawCounts.map((count, idx) => (idx === optionIndex ? count + 1 : count));
      tx.set(voteRef, {
        visitorId: identity.visitorId,
        optionIndex,
        createdAt: serverTimestamp()
      });
      tx.update(postRef, {
        pollCounts: updatedCounts,
        lastActorId: identity.visitorId
      });
      return { chosenIndex: optionIndex, pollCounts: updatedCounts };
    });

    saveLocalVotedOption(safePostId, outcome.chosenIndex);
    return outcome;
  } catch (error) {
    handleFirestoreError(error, OperationType.WRITE, `social_posts/${safePostId}`);
  }
}

export async function fetchSocialPostComments(postId: string): Promise<SocialComment[]> {
  const safePostId = sanitizeId(postId);
  const path = `social_posts/${safePostId}/comments`;
  try {
    const q = query(
      collection(db, 'social_posts', safePostId, 'comments'),
      where('postId', '==', safePostId),
      limit(100)
    );
    const snap = await getDocs(q);
    const nowMs = Date.now();
    const list: SocialComment[] = [];
    for (const d of snap.docs) {
      const data = d.data();
      const createdAt = toMillis(data.createdAt);
      const rawExpiry = toNullableMillis(data.expiresAt);
      if (!isNotExpired(createdAt, rawExpiry, nowMs)) continue;
      list.push({
        id: d.id,
        postId: String(data.postId || safePostId),
        visitorId: String(data.visitorId || ''),
        visitorLabel: String(data.visitorLabel || 'Visiteur'),
        content: String(data.content || ''),
        replyToLabel: String(data.replyToLabel || ''),
        adminReply: String(data.adminReply || ''),
        adminRepliedAt: toNullableMillis(data.adminRepliedAt),
        createdAt,
        expiresAt: rawExpiry ?? createdAt + COMMUNITY_TTL_MS
      });
    }
    return list.sort((a, b) => b.createdAt - a.createdAt);
  } catch (error) {
    handleFirestoreError(error, OperationType.LIST, path);
  }
}

export async function addSocialPostComment(
  postId: string,
  content: string,
  replyToLabel = ''
): Promise<SocialComment> {
  const identity = getVisitorIdentity();
  const safePostId = sanitizeId(postId);
  const commentId = makeDocId('sc');
  const safeContent = content.trim().slice(0, 1000);
  if (!safeContent) {
    throw new Error('Le message ne peut pas être vide.');
  }
  const safeReplyTo = cleanSingleLine(replyToLabel, 40);
  const nowMs = Date.now();

  const postRef = doc(db, 'social_posts', safePostId);
  const commentRef = doc(db, 'social_posts', safePostId, 'comments', commentId);

  try {
    const batch = writeBatch(db);
    batch.set(commentRef, {
      postId: safePostId,
      visitorId: identity.visitorId,
      visitorLabel: identity.visitorLabel,
      content: safeContent,
      replyToLabel: safeReplyTo,
      adminReply: '',
      adminRepliedAt: null,
      createdAt: serverTimestamp(),
      expiresAt: computeTenDayExpiryTimestamp(nowMs)
    });
    batch.update(postRef, {
      commentCount: increment(1),
      lastActorId: identity.visitorId,
      lastActionRef: commentId
    });
    await batch.commit();

    return {
      id: commentId,
      postId: safePostId,
      visitorId: identity.visitorId,
      visitorLabel: identity.visitorLabel,
      content: safeContent,
      replyToLabel: safeReplyTo,
      adminReply: '',
      adminRepliedAt: null,
      createdAt: nowMs,
      expiresAt: nowMs + COMMUNITY_TTL_MS
    };
  } catch (error) {
    handleFirestoreError(error, OperationType.WRITE, `social_posts/${safePostId}/comments/${commentId}`);
  }
}

export async function fetchAnimeRequests(): Promise<AnimeRequest[]> {
  const path = 'anime_requests';
  try {
    const q = query(collection(db, path), where('status', 'in', ALL_REQUEST_STATUSES), limit(100));
    const snap = await getDocs(q);
    const nowMs = Date.now();
    const list: AnimeRequest[] = [];
    for (const d of snap.docs) {
      const data = d.data();
      const createdAt = toMillis(data.createdAt);
      const rawExpiry = toNullableMillis(data.expiresAt);
      if (!isNotExpired(createdAt, rawExpiry, nowMs)) continue;
      list.push({
        id: d.id,
        visitorId: String(data.visitorId || ''),
        visitorLabel: String(data.visitorLabel || 'Visiteur'),
        title: String(data.title || ''),
        category: normalizeReqCategory(data.category),
        details: String(data.details || ''),
        status: normalizeReqStatus(data.status),
        adminNote: String(data.adminNote || ''),
        upvoteCount: Math.max(0, Number(data.upvoteCount || 0)),
        createdAt,
        expiresAt: rawExpiry ?? createdAt + COMMUNITY_TTL_MS
      });
    }
    const order: Record<AnimeRequestStatus, number> = {
      planned: 0,
      pending: 1,
      added: 2,
      rejected: 3
    };
    return list.sort((a, b) => {
      const sDiff = order[a.status] - order[b.status];
      if (sDiff !== 0) return sDiff;
      if (b.upvoteCount !== a.upvoteCount) return b.upvoteCount - a.upvoteCount;
      return b.createdAt - a.createdAt;
    });
  } catch (error) {
    handleFirestoreError(error, OperationType.LIST, path);
  }
}

export async function createAnimeRequest(input: {
  title: string;
  category: AnimeRequestCategory;
  details: string;
}): Promise<AnimeRequest> {
  const identity = getVisitorIdentity();
  const requestId = makeDocId('req');
  const safeTitle = cleanSingleLine(input.title, 150);
  if (safeTitle.length < 2) {
    throw new Error('Indiquez un titre d’au moins 2 caractères.');
  }
  const safeDetails = input.details.trim().slice(0, 600);
  const nowMs = Date.now();

  const reqRef = doc(db, 'anime_requests', requestId);
  const upvoteRef = doc(db, 'anime_requests', requestId, 'upvotes', identity.visitorId);

  try {
    const batch = writeBatch(db);
    batch.set(reqRef, {
      visitorId: identity.visitorId,
      visitorLabel: identity.visitorLabel,
      title: safeTitle,
      category: input.category,
      details: safeDetails,
      status: 'pending',
      adminNote: '',
      upvoteCount: 1,
      lastActorId: identity.visitorId,
      createdAt: serverTimestamp(),
      expiresAt: computeTenDayExpiryTimestamp(nowMs)
    });
    batch.set(upvoteRef, {
      visitorId: identity.visitorId,
      createdAt: serverTimestamp()
    });
    await batch.commit();
    saveLocalRequestUpvoted(requestId, true);

    return {
      id: requestId,
      visitorId: identity.visitorId,
      visitorLabel: identity.visitorLabel,
      title: safeTitle,
      category: input.category,
      details: safeDetails,
      status: 'pending',
      adminNote: '',
      upvoteCount: 1,
      createdAt: nowMs,
      expiresAt: nowMs + COMMUNITY_TTL_MS
    };
  } catch (error) {
    handleFirestoreError(error, OperationType.CREATE, `anime_requests/${requestId}`);
  }
}

export async function toggleAnimeRequestUpvote(
  requestId: string
): Promise<{ upvoted: boolean; upvoteCount: number }> {
  const identity = getVisitorIdentity();
  const safeReqId = sanitizeId(requestId);
  const reqRef = doc(db, 'anime_requests', safeReqId);
  const upvoteRef = doc(db, 'anime_requests', safeReqId, 'upvotes', identity.visitorId);

  try {
    const result = await runTransaction(db, async tx => {
      const reqSnap = await tx.get(reqRef);
      if (!reqSnap.exists()) {
        throw new Error('Cette suggestion n’existe plus.');
      }
      const currentVotes = Math.max(0, Number(reqSnap.data().upvoteCount || 0));
      const upSnap = await tx.get(upvoteRef);

      if (upSnap.exists()) {
        const nextCount = Math.max(0, currentVotes - 1);
        tx.delete(upvoteRef);
        tx.update(reqRef, {
          upvoteCount: nextCount,
          lastActorId: identity.visitorId
        });
        return { upvoted: false, upvoteCount: nextCount };
      }

      const nextCount = currentVotes + 1;
      tx.set(upvoteRef, {
        visitorId: identity.visitorId,
        createdAt: serverTimestamp()
      });
      tx.update(reqRef, {
        upvoteCount: nextCount,
        lastActorId: identity.visitorId
      });
      return { upvoted: true, upvoteCount: nextCount };
    });

    saveLocalRequestUpvoted(safeReqId, result.upvoted);
    return result;
  } catch (error) {
    handleFirestoreError(error, OperationType.WRITE, `anime_requests/${safeReqId}`);
  }
}

const APP_CONFIG_TTL_MS = 30 * 60 * 1000;
let cachedAboutContact: { value: AboutContactConfig; at: number } | null = null;
let cachedMonetization: { value: MonetizationConfig; at: number } | null = null;
let cachedAppUpdate: { value: AppUpdateConfig; at: number } | null = null;

export async function fetchAboutContactConfig(forceRefresh = false): Promise<AboutContactConfig> {
  if (!forceRefresh && cachedAboutContact && Date.now() - cachedAboutContact.at < APP_CONFIG_TTL_MS) {
    return cachedAboutContact.value;
  }
  try {
    const snap = await getDoc(doc(db, 'app_config', 'about_contact'));
    if (!snap.exists()) {
      cachedAboutContact = { value: DEFAULT_ABOUT_CONTACT, at: Date.now() };
      return DEFAULT_ABOUT_CONTACT;
    }
    const data = snap.data();
    const emailRaw = cleanSingleLine(String(data.contactEmail || ''), 120);
    const validEmail = /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(emailRaw) ? emailRaw : '';
    const cfg: AboutContactConfig = {
      appTitle: cleanSingleLine(String(data.appTitle || ''), 80) || DEFAULT_ABOUT_CONTACT.appTitle,
      aboutDescription:
        String(data.aboutDescription || '').trim().slice(0, 1200) ||
        DEFAULT_ABOUT_CONTACT.aboutDescription,
      developerNote: String(data.developerNote || '').trim().slice(0, 300),
      contactEmail: validEmail,
      contactLabel:
        cleanSingleLine(String(data.contactLabel || ''), 60) || DEFAULT_ABOUT_CONTACT.contactLabel,
      contactUrl: cleanHttpsUrl(String(data.contactUrl || '')),
      availabilityNote: cleanSingleLine(String(data.availabilityNote || ''), 120),
      updatedAt: toNullableMillis(data.updatedAt) || 0
    };
    cachedAboutContact = { value: cfg, at: Date.now() };
    return cfg;
  } catch {
    return cachedAboutContact?.value ?? DEFAULT_ABOUT_CONTACT;
  }
}

export async function fetchMonetizationConfig(forceRefresh = false): Promise<MonetizationConfig> {
  if (!forceRefresh && cachedMonetization && Date.now() - cachedMonetization.at < APP_CONFIG_TTL_MS) {
    return cachedMonetization.value;
  }
  try {
    const ref = doc(db, 'app_config', 'monetization');
    const snap = await getDoc(ref);
    if (!snap.exists()) {
      cachedMonetization = { value: DEFAULT_MONETIZATION, at: Date.now() };
      return DEFAULT_MONETIZATION;
    }
    const data = snap.data();
    const cfg: MonetizationConfig = {
      enabled: Boolean(data.enabled ?? data.donateEnabled),
      supportMessage: cleanSingleLine(String(data.supportMessage || ''), 280),
      binancePayId: cleanSingleLine(String(data.binancePayId || ''), 80),
      usdtAddress: cleanSingleLine(String(data.usdtAddress || ''), 140),
      usdtNetwork: cleanSingleLine(String(data.usdtNetwork || ''), 40) || 'TRC20 / BEP20',
      donateLinkLabel:
        cleanSingleLine(String(data.donateLinkLabel || ''), 40) || 'Soutenir en ligne',
      donateLinkUrl: cleanHttpsUrl(String(data.donateLinkUrl || '')),
      updatedAt: toNullableMillis(data.updatedAt) || 0
    };
    cachedMonetization = { value: cfg, at: Date.now() };
    return cfg;
  } catch {
    return cachedMonetization?.value ?? DEFAULT_MONETIZATION;
  }
}

export async function saveMonetizationConfigAsAdmin(
  config: MonetizationConfig
): Promise<MonetizationConfig> {
  const rawDonateUrl = config.donateLinkUrl.replace(/[\r\n]/g, '').trim().slice(0, 500);
  if (rawDonateUrl && !rawDonateUrl.startsWith('https://')) {
    throw new Error('Le lien de don doit commencer par https://');
  }
  const safe: MonetizationConfig = {
    enabled: Boolean(config.enabled),
    supportMessage: cleanSingleLine(config.supportMessage, 280),
    binancePayId: cleanSingleLine(config.binancePayId, 80),
    usdtAddress: cleanSingleLine(config.usdtAddress, 140),
    usdtNetwork: cleanSingleLine(config.usdtNetwork, 40) || 'TRC20 / BEP20',
    donateLinkLabel: cleanSingleLine(config.donateLinkLabel, 40) || 'Soutenir en ligne',
    donateLinkUrl: rawDonateUrl,
    updatedAt: Date.now()
  };

  try {
    await setDoc(doc(db, 'app_config', 'monetization'), {
      enabled: safe.enabled,
      supportMessage: safe.supportMessage,
      binancePayId: safe.binancePayId,
      usdtAddress: safe.usdtAddress,
      usdtNetwork: safe.usdtNetwork,
      donateLinkLabel: safe.donateLinkLabel,
      donateLinkUrl: safe.donateLinkUrl,
      updatedAt: serverTimestamp()
    });
    cachedMonetization = { value: safe, at: Date.now() };
    return safe;
  } catch (err) {
    handleFirestoreError(err, OperationType.WRITE, 'app_config/monetization');
  }
}

export async function fetchAppUpdateConfig(forceRefresh = false): Promise<AppUpdateConfig> {
  if (!forceRefresh && cachedAppUpdate && Date.now() - cachedAppUpdate.at < APP_CONFIG_TTL_MS) {
    return cachedAppUpdate.value;
  }
  try {
    const ref = doc(db, 'app_config', 'app_update');
    const snap = await getDoc(ref);
    if (!snap.exists()) {
      cachedAppUpdate = { value: DEFAULT_APP_UPDATE, at: Date.now() };
      return DEFAULT_APP_UPDATE;
    }
    const data = snap.data();
    const cfg: AppUpdateConfig = {
      latestVersionCode: Math.max(1, Number(data.latestVersionCode || 1)),
      latestVersionName: cleanSingleLine(String(data.latestVersionName || ''), 30) || '1.0.0',
      minSupportedVersionCode: Math.max(1, Number(data.minSupportedVersionCode || 1)),
      apkUrl: cleanHttpsUrl(String(data.apkUrl || '')),
      changelog: String(data.changelog || '').replace(/\r/g, '').trim().slice(0, 1000),
      forceUpdate: Boolean(data.forceUpdate),
      updatedAt: toNullableMillis(data.updatedAt) || 0
    };
    cachedAppUpdate = { value: cfg, at: Date.now() };
    return cfg;
  } catch {
    return cachedAppUpdate?.value ?? DEFAULT_APP_UPDATE;
  }
}

export async function saveAppUpdateConfigAsAdmin(
  config: AppUpdateConfig
): Promise<AppUpdateConfig> {
  const safe = normalizeAdminUpdateConfig(config);
  try {
    await setDoc(doc(db, 'app_config', 'app_update'), {
      latestVersionCode: safe.latestVersionCode,
      latestVersionName: safe.latestVersionName,
      minSupportedVersionCode: safe.minSupportedVersionCode,
      apkUrl: safe.apkUrl,
      changelog: safe.changelog,
      forceUpdate: safe.forceUpdate,
      updatedAt: serverTimestamp()
    });
    const saved = { ...safe, updatedAt: Date.now() };
    cachedAppUpdate = { value: saved, at: Date.now() };
    return saved;
  } catch (err) {
    handleFirestoreError(err, OperationType.WRITE, 'app_config/app_update');
  }
}

export interface CachedAnimePosterEntry {
  workId: string;
  posterUrl: string;
  backdropUrl: string;
  releaseYear: number;
  rating: number;
}

const POSTER_CACHE_KEY = 'animstream_fs_poster_cache_v1';
const POSTER_HIT_TTL_MS = 7 * 24 * 60 * 60 * 1000;
const POSTER_MISS_TTL_MS = 24 * 60 * 60 * 1000;
const POSTER_CACHE_MAX_ENTRIES = 500;

type PosterCacheRecord = { v: CachedAnimePosterEntry | null; at: number };
let posterCacheMem: Record<string, PosterCacheRecord> | null = null;

function loadPosterCache(): Record<string, PosterCacheRecord> {
  if (posterCacheMem) return posterCacheMem;
  try {
    const raw = localStorage.getItem(POSTER_CACHE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw) as Record<string, PosterCacheRecord>;
      if (parsed && typeof parsed === 'object') {
        posterCacheMem = parsed;
        return posterCacheMem;
      }
    }
  } catch {
    // Ignore storage errors
  }
  posterCacheMem = {};
  return posterCacheMem;
}

function savePosterCache(cache: Record<string, PosterCacheRecord>): void {
  try {
    const keys = Object.keys(cache);
    if (keys.length > POSTER_CACHE_MAX_ENTRIES) {
      keys
        .sort((a, b) => (cache[b]?.at || 0) - (cache[a]?.at || 0))
        .slice(POSTER_CACHE_MAX_ENTRIES)
        .forEach(k => {
          delete cache[k];
        });
    }
    localStorage.setItem(POSTER_CACHE_KEY, JSON.stringify(cache));
  } catch {
    // Ignore storage errors
  }
}

export async function fetchAnimePosterFromFirestore(
  workId: string
): Promise<CachedAnimePosterEntry | null> {
  const safeId = sanitizeId(workId, 128);
  if (!safeId) return null;
  const cache = loadPosterCache();
  const cached = cache[safeId];
  const now = Date.now();
  if (cached) {
    const ttl = cached.v ? POSTER_HIT_TTL_MS : POSTER_MISS_TTL_MS;
    if (now - cached.at >= 0 && now - cached.at < ttl) {
      return cached.v;
    }
  }
  try {
    const snap = await getDoc(doc(db, 'anime_posters', safeId));
    if (!snap.exists()) {
      cache[safeId] = { v: null, at: now };
      savePosterCache(cache);
      return null;
    }
    const data = snap.data();
    const posterUrl = cleanHttpsUrl(String(data.posterUrl || ''));
    if (!posterUrl) {
      cache[safeId] = { v: null, at: now };
      savePosterCache(cache);
      return null;
    }
    const entry: CachedAnimePosterEntry = {
      workId: safeId,
      posterUrl,
      backdropUrl: cleanHttpsUrl(String(data.backdropUrl || '')) || posterUrl,
      releaseYear: Number(data.releaseYear || 0),
      rating: Number(data.rating || 0)
    };
    cache[safeId] = { v: entry, at: now };
    savePosterCache(cache);
    return entry;
  } catch {
    return cached?.v ?? null;
  }
}
