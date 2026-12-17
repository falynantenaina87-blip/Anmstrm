import React, { useEffect, useRef, useState } from 'react';
import { FastForward, Rewind } from 'lucide-react';
import {
  computeSwipeSeekTarget,
  formatPlaybackTime,
  SwipeSeekPreview
} from '../utils/streamAndQueueLogic';

interface ActiveSwipeState extends SwipeSeekPreview {
  durationSec: number;
}

interface UseVideoSwipeSeekOptions {
  videoRef: React.RefObject<HTMLVideoElement | null>;
  enabled: boolean;
  onSeekCommitted?: (targetSec: number, durationSec: number) => void;
}

export function useVideoSwipeSeek({
  videoRef,
  enabled,
  onSeekCommitted
}: UseVideoSwipeSeekOptions) {
  const [swipePreview, setSwipePreview] = useState<ActiveSwipeState | null>(null);
  const dragRef = useRef<{
    pointerId: number;
    startX: number;
    startY: number;
    startSec: number;
    durationSec: number;
    width: number;
    isSeeking: boolean;
  } | null>(null);
  const suppressClickRef = useRef(false);
  const hideTimerRef = useRef<number | null>(null);

  useEffect(() => {
    return () => {
      if (hideTimerRef.current !== null) {
        window.clearTimeout(hideTimerRef.current);
      }
    };
  }, []);

  const clearHideTimer = () => {
    if (hideTimerRef.current !== null) {
      window.clearTimeout(hideTimerRef.current);
      hideTimerRef.current = null;
    }
  };

  const onPointerDown = (e: React.PointerEvent<HTMLElement>) => {
    if (!enabled) return;
    if (e.pointerType === 'mouse' && e.button !== 0) return;
    const video = videoRef.current;
    if (!video || !Number.isFinite(video.duration) || video.duration <= 0) return;

    const rect = e.currentTarget.getBoundingClientRect();
    // Laisser la barre de contrôles inférieure native libre (timeline, pause, plein écran)
    if (e.clientY > rect.bottom - 52) return;

    clearHideTimer();
    dragRef.current = {
      pointerId: e.pointerId,
      startX: e.clientX,
      startY: e.clientY,
      startSec: Number.isFinite(video.currentTime) ? video.currentTime : 0,
      durationSec: video.duration,
      width: Math.max(1, rect.width),
      isSeeking: false
    };
  };

  const onPointerMove = (e: React.PointerEvent<HTMLElement>) => {
    const drag = dragRef.current;
    if (!drag || drag.pointerId !== e.pointerId) return;

    const dx = e.clientX - drag.startX;
    const dy = e.clientY - drag.startY;

    if (!drag.isSeeking) {
      if (Math.abs(dx) > 14 && Math.abs(dx) > Math.abs(dy) * 1.15) {
        drag.isSeeking = true;
        try {
          e.currentTarget.setPointerCapture?.(e.pointerId);
        } catch {
          // Ignorer si non supporté
        }
      } else if (Math.abs(dy) > 16 && Math.abs(dy) > Math.abs(dx)) {
        dragRef.current = null;
        return;
      } else {
        return;
      }
    }

    const preview = computeSwipeSeekTarget(
      drag.startSec,
      drag.durationSec,
      dx,
      drag.width,
      90
    );
    setSwipePreview({ ...preview, durationSec: drag.durationSec });
  };

  const finishDrag = (e: React.PointerEvent<HTMLElement>, commitSeek: boolean) => {
    const drag = dragRef.current;
    if (!drag || drag.pointerId !== e.pointerId) return;
    dragRef.current = null;

    if (!drag.isSeeking) return;

    if (commitSeek) {
      const dx = e.clientX - drag.startX;
      const finalPreview = computeSwipeSeekTarget(
        drag.startSec,
        drag.durationSec,
        dx,
        drag.width,
        90
      );
      const video = videoRef.current;
      if (video && Number.isFinite(video.duration) && video.duration > 0) {
        video.currentTime = finalPreview.targetSec;
        onSeekCommitted?.(finalPreview.targetSec, video.duration);
      }
      setSwipePreview({ ...finalPreview, durationSec: drag.durationSec });
      suppressClickRef.current = true;
      window.setTimeout(() => {
        suppressClickRef.current = false;
      }, 160);
    }

    clearHideTimer();
    hideTimerRef.current = window.setTimeout(() => {
      setSwipePreview(null);
    }, 650);
  };

  const onClickCapture = (e: React.MouseEvent<HTMLElement>) => {
    if (suppressClickRef.current) {
      e.stopPropagation();
      e.preventDefault();
      suppressClickRef.current = false;
    }
  };

  return {
    swipePreview,
    swipeHandlers: {
      onPointerDown,
      onPointerMove,
      onPointerUp: (e: React.PointerEvent<HTMLElement>) => finishDrag(e, true),
      onPointerCancel: (e: React.PointerEvent<HTMLElement>) => finishDrag(e, false),
      onClickCapture
    }
  };
}

export const SwipeSeekHud: React.FC<{ preview: ActiveSwipeState | null }> = ({ preview }) => {
  if (!preview) return null;
  const isForward = preview.deltaSec >= 0;
  const sign = isForward ? '+' : '';

  return (
    <div
      data-testid="video-swipe-seek-hud"
      className="pointer-events-none absolute inset-0 flex items-center justify-center z-20"
    >
      <div className="bg-black/80 backdrop-blur-md border border-white/20 rounded-2xl px-4 py-3 min-w-[168px] flex flex-col items-center gap-1.5 shadow-2xl">
        <div className="flex items-center gap-1.5 text-white font-bold text-sm tabular-nums">
          {isForward ? (
            <FastForward className="w-4 h-4 text-[var(--as-gold,#FBBF24)]" />
          ) : (
            <Rewind className="w-4 h-4 text-rose-400" />
          )}
          <span>
            {sign}
            {preview.deltaSec}s
          </span>
        </div>
        <div className="text-[11px] font-semibold text-zinc-300 tabular-nums">
          {formatPlaybackTime(preview.targetSec)} / {formatPlaybackTime(preview.durationSec)}
        </div>
        <div className="w-full h-1 rounded-full bg-white/20 overflow-hidden mt-0.5">
          <div
            className="h-full bg-[var(--as-accent,#E11D48)] transition-all duration-75"
            style={{ width: `${Math.round(preview.progressRatio * 100)}%` }}
          />
        </div>
      </div>
    </div>
  );
};
