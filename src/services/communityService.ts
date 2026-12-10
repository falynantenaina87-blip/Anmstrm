import {
  collection,
  deleteDoc,
  doc,
  getDocs,
  limit,
  onSnapshot,
  query,
  serverTimestamp,
  setDoc,
  Timestamp,
  updateDoc,
  where,
  writeBatch
} from 'firebase/firestore';
import { db, handleFirestoreError, OperationType } from '../firebase';
import { getVisitorIdentity } from '../utils/visitorIdentity';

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

function toMillis(value: unknown): number {
  if (value instanceof Timestamp) {
    return value.toMillis();
  }
  if (typeof value === 'number' && Number.isFinite(value)) {
    return value;
  }
  return Date.now();
}

function sanitizeId(raw: string, maxLen = 128): string {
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
      createdAt: serverTimestamp()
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
      resolvedAt: null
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
    createdAt: serverTimestamp()
  });

  try {
    await batch.commit();
  } catch (error) {
    handleFirestoreError(error, OperationType.WRITE, `reports/${report.id}`);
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
