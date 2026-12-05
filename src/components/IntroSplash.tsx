import React, { useEffect } from 'react';

interface IntroSplashProps {
  onFinish: () => void;
}

export const AnimstreamMark: React.FC<{ className?: string }> = ({ className = 'w-8 h-8' }) => (
  <svg
    viewBox="0 0 108 108"
    fill="none"
    xmlns="http://www.w3.org/2000/svg"
    className={className}
    aria-hidden="true"
  >
    <defs>
      <linearGradient id="animstreamGradA" x1="28" y1="20" x2="80" y2="86" gradientUnits="userSpaceOnUse">
        <stop offset="0%" stopColor="#FB7185" />
        <stop offset="55%" stopColor="#E11D48" />
        <stop offset="100%" stopColor="#BE123C" />
      </linearGradient>
    </defs>
    <rect width="108" height="108" rx="24" fill="#0D0F16" />
    <path
      d="M54 22L28 84H38.5L44.5 69H53V60.5H48L54 44L62.5 58.5H72L54 22Z"
      fill="url(#animstreamGradA)"
    />
    <path
      d="M55 60.5H79.5L55 76.5V69.2L66.5 62.5H55V60.5Z"
      fill="url(#animstreamGradA)"
    />
    <path
      d="M67 70L73.5 84H63.5L59.5 75L67 70Z"
      fill="url(#animstreamGradA)"
    />
  </svg>
);

export const IntroSplash: React.FC<IntroSplashProps> = ({ onFinish }) => {
  useEffect(() => {
    const timer = window.setTimeout(onFinish, 1350);
    return () => window.clearTimeout(timer);
  }, [onFinish]);

  return (
    <div
      onClick={onFinish}
      role="presentation"
      className="fixed inset-0 z-50 bg-[#08090C] flex flex-col items-center justify-center px-6 cursor-pointer select-none"
    >
      <div className="animstream-mark-enter flex flex-col items-center text-center">
        <div className="relative mb-5">
          <div className="absolute -inset-6 rounded-full bg-rose-600/20 blur-2xl pointer-events-none" />
          <AnimstreamMark className="relative w-20 h-20 shadow-2xl shadow-rose-950/60" />
        </div>
        <h1 className="font-display text-3xl sm:text-4xl font-black tracking-tight text-white">
          Anim<span className="text-rose-500">stream</span>
        </h1>
        <p className="mt-1.5 text-xs text-zinc-400 tracking-wide">
          Streaming & hors-ligne animés
        </p>
        <div className="mt-6 w-36 h-0.5 rounded-full bg-zinc-800 overflow-hidden">
          <div className="animstream-bar-enter h-full w-full bg-gradient-to-r from-rose-500 to-rose-300 rounded-full" />
        </div>
      </div>
    </div>
  );
};
