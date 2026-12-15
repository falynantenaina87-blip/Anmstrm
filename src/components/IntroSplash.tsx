import React, { useEffect } from 'react';

interface IntroSplashProps {
  onFinish: () => void;
}

export const PopcornBucketIcon: React.FC<{ className?: string }> = ({ className = 'w-10 h-10' }) => (
  <svg
    viewBox="0 0 64 64"
    fill="none"
    xmlns="http://www.w3.org/2000/svg"
    className={className}
    aria-hidden="true"
  >
    {/* Overflowing popcorn puffs */}
    <circle cx="22" cy="18" r="6" fill="#FDE047" />
    <circle cx="31" cy="14" r="7" fill="#FEF08A" />
    <circle cx="40" cy="17" r="6" fill="#FACC15" />
    <circle cx="26" cy="22" r="5.5" fill="#FDE047" />
    <circle cx="36" cy="22" r="5.5" fill="#FEF08A" />
    <circle cx="17" cy="23" r="4.5" fill="#FACC15" />
    <circle cx="45" cy="23" r="4.5" fill="#FDE047" />
    {/* Bucket body */}
    <path d="M16 25H48L43 56H21L16 25Z" fill="#F8FAFC" stroke="#2D192B" strokeWidth="1.5" />
    {/* Red stripes */}
    <path d="M22.5 25L25 56H30L28.5 25H22.5Z" fill="#DC2626" />
    <path d="M35.5 25L34 56H39L41.5 25H35.5Z" fill="#DC2626" />
    {/* Bucket rim */}
    <rect x="14.5" y="23" width="35" height="4.5" rx="2" fill="#EF4444" />
    {/* Floating kernels */}
    <circle cx="11" cy="31" r="2.2" fill="#FDE047" />
    <circle cx="52" cy="28" r="2" fill="#FEF08A" />
    <circle cx="53" cy="38" r="2.3" fill="#FACC15" />
    <circle cx="12" cy="43" r="2" fill="#FEF08A" />
  </svg>
);

export const AnimstreamScriptWordmark: React.FC<{ className?: string }> = ({
  className = 'h-7 w-auto'
}) => (
  <svg
    viewBox="0 0 210 38"
    fill="none"
    xmlns="http://www.w3.org/2000/svg"
    className={className}
    aria-label="ANIMESTREAM"
  >
    <text
      x="2"
      y="28"
      fill="var(--as-gold, #EAB84B)"
      fontFamily="Outfit, 'Plus Jakarta Sans', sans-serif"
      fontSize="24"
      fontWeight="900"
      fontStyle="italic"
      letterSpacing="1.8"
    >
      ANIMESTREAM
    </text>
  </svg>
);

export const AnimstreamMark: React.FC<{ className?: string }> = ({ className = 'w-9 h-9' }) => (
  <PopcornBucketIcon className={className} />
);

export const IntroSplash: React.FC<IntroSplashProps> = ({ onFinish }) => {
  useEffect(() => {
    const timer = window.setTimeout(onFinish, 1200);
    return () => window.clearTimeout(timer);
  }, [onFinish]);

  return (
    <div
      onClick={onFinish}
      role="presentation"
      className="fixed inset-0 z-50 bg-[var(--as-surface)] flex flex-col items-center justify-center px-6 cursor-pointer select-none"
    >
      <div className="animstream-mark-enter flex flex-col items-center text-center">
        <div className="relative mb-4">
          <div className="absolute -inset-6 rounded-full bg-[var(--as-gold)]/20 blur-2xl pointer-events-none" />
          <PopcornBucketIcon className="relative w-20 h-20 drop-shadow-2xl" />
        </div>
        <AnimstreamScriptWordmark className="h-9 w-auto" />
        <p className="mt-2 text-xs text-white/75 tracking-wide">
          Streaming & hors-ligne animés
        </p>
        <div className="mt-6 w-36 h-1 rounded-full bg-white/15 overflow-hidden">
          <div className="animstream-bar-enter h-full w-full bg-gradient-to-r from-[#DC2626] via-[var(--as-gold)] to-[#FEF08A] rounded-full" />
        </div>
      </div>
    </div>
  );
};
