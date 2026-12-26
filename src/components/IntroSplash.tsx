import React, { useEffect, useState } from 'react';

interface IntroSplashProps {
  onFinish: () => void;
}

/**
 * Official Animstream geometric "A" play-chevron app icon.
 * Uses the real launcher/menu icon (/favicon.png) with an exact inline SVG fallback.
 */
export const AnimstreamLogoMark: React.FC<{ className?: string; rounded?: string }> = ({
  className = 'w-9 h-9',
  rounded = 'rounded-xl'
}) => {
  const [imgFailed, setImgFailed] = useState(false);

  return (
    <span
      className={`relative inline-flex items-center justify-center overflow-hidden bg-[#0A0B0F] ring-1 ring-white/15 shadow-md shrink-0 ${rounded} ${className}`}
      aria-hidden="true"
    >
      {!imgFailed ? (
        <img
          src="/favicon.png"
          alt=""
          onError={() => setImgFailed(true)}
          className="w-full h-full object-cover scale-[1.06]"
        />
      ) : (
        <svg viewBox="0 0 108 108" fill="none" xmlns="http://www.w3.org/2000/svg" className="w-full h-full">
          <defs>
            <linearGradient id="as-mark-grad" x1="30" y1="24" x2="78" y2="80" gradientUnits="userSpaceOnUse">
              <stop offset="0%" stopColor="#FB7185" />
              <stop offset="55%" stopColor="#E11D48" />
              <stop offset="100%" stopColor="#BE123C" />
            </linearGradient>
          </defs>
          <path
            d="M54 24 L30 80 L39.5 80 L45 66.5 L53 66.5 L53 58.5 L48.2 58.5 L54 43.2 L61.8 56.5 L70.2 56.5 L54 24 Z"
            fill="url(#as-mark-grad)"
          />
          <path
            d="M55 58.5 L78 58.5 L55 73.5 L55 66.8 L65.5 60.8 L55 60.8 Z M66.5 67.5 L72.5 80 L63 80 L59.4 71.8 Z"
            fill="url(#as-mark-grad)"
          />
        </svg>
      )}
    </span>
  );
};

export const AnimstreamScriptWordmark: React.FC<{ className?: string }> = ({
  className = 'text-lg sm:text-xl'
}) => (
  <span
    className={`font-display font-extrabold tracking-[-0.02em] leading-none text-white whitespace-nowrap select-none ${className}`}
  >
    Anim<span className="text-[#FB7185]">stream</span>
  </span>
);

export const PopcornBucketIcon: React.FC<{ className?: string }> = ({ className = 'w-9 h-9' }) => (
  <AnimstreamLogoMark className={className} />
);

export const AnimstreamMark: React.FC<{ className?: string }> = ({ className = 'w-9 h-9' }) => (
  <AnimstreamLogoMark className={className} />
);

export const IntroSplash: React.FC<IntroSplashProps> = ({ onFinish }) => {
  useEffect(() => {
    const timer = window.setTimeout(onFinish, 1050);
    return () => window.clearTimeout(timer);
  }, [onFinish]);

  return (
    <div
      onClick={onFinish}
      role="presentation"
      className="fixed inset-0 z-50 bg-[#090A0F] flex flex-col items-center justify-center px-6 cursor-pointer select-none"
    >
      <div className="animstream-mark-enter flex flex-col items-center text-center">
        <div className="relative mb-5">
          <div className="absolute -inset-8 rounded-full bg-[#E11D48]/18 blur-3xl pointer-events-none" />
          <AnimstreamLogoMark className="relative w-20 h-20 shadow-2xl ring-white/20" rounded="rounded-2xl" />
        </div>
        <AnimstreamScriptWordmark className="text-3xl" />
        <p className="mt-2 text-xs text-white/55 tracking-wide">
          Streaming & hors-ligne
        </p>
        <div className="mt-6 w-32 h-[3px] rounded-full bg-white/10 overflow-hidden">
          <div className="animstream-bar-enter h-full w-full bg-gradient-to-r from-[#BE123C] via-[#E11D48] to-[#FB7185] rounded-full" />
        </div>
      </div>
    </div>
  );
};
