import React, { useEffect, useRef, useState } from 'react';
import QRCode from 'qrcode';
import {
  ArrowLeft,
  Camera,
  CheckCircle2,
  QrCode,
  Send,
  Download,
  Wifi,
  Radio,
  X,
  AlertCircle
} from 'lucide-react';
import { DownloadItem } from '../types';
import {
  TRANSFER_DEFAULT_PORT,
  TransferRole,
  decodeTransferQrPayload,
  encodeTransferQrPayload,
  generateSessionToken
} from '../utils/transferLogic';

interface TransferModalProps {
  downloads: DownloadItem[];
  onClose: () => void;
}

type ModalStep = 'role' | 'mode' | 'hotspot_qr' | 'wifi_scan';

export const TransferModal: React.FC<TransferModalProps> = ({ downloads, onClose }) => {
  const [step, setStep] = useState<ModalStep>('role');
  const [role, setRole] = useState<TransferRole | null>(null);
  const [qrDataUrl, setQrDataUrl] = useState<string>('');
  const [scanError, setScanError] = useState<string | null>(null);
  const [scannedInfo, setScannedInfo] = useState<string | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const streamRef = useRef<MediaStream | null>(null);

  const completedDownloads = downloads.filter(d => d.status === 'completed');

  const stopCamera = () => {
    if (streamRef.current) {
      streamRef.current.getTracks().forEach(t => t.stop());
      streamRef.current = null;
    }
  };

  useEffect(() => {
    return () => stopCamera();
  }, []);

  useEffect(() => {
    if (step !== 'hotspot_qr' || !role) return;
    const payload = encodeTransferQrPayload({
      v: 1,
      role,
      mode: 'HOTSPOT',
      ip: '192.168.43.1',
      port: TRANSFER_DEFAULT_PORT,
      token: generateSessionToken(),
      deviceName: 'Animstream Web'
    });
    QRCode.toDataURL(payload, { width: 320, margin: 2 })
      .then(setQrDataUrl)
      .catch(() => setQrDataUrl(''));
  }, [step, role]);

  useEffect(() => {
    if (step !== 'wifi_scan') {
      stopCamera();
      return;
    }
    let cancelled = false;
    setScanError(null);
    setScannedInfo(null);

    if (!navigator.mediaDevices?.getUserMedia) {
      setScanError("La caméra n'est pas disponible sur ce navigateur.");
      return;
    }

    navigator.mediaDevices
      .getUserMedia({ video: { facingMode: 'environment' } })
      .then(stream => {
        if (cancelled) {
          stream.getTracks().forEach(t => t.stop());
          return;
        }
        streamRef.current = stream;
        if (videoRef.current) {
          videoRef.current.srcObject = stream;
          void videoRef.current.play();
        }
        const BarcodeDetectorCtor = (
          window as unknown as {
            BarcodeDetector?: new (opts: { formats: string[] }) => {
              detect: (src: HTMLVideoElement) => Promise<Array<{ rawValue?: string }>>;
            };
          }
        ).BarcodeDetector;
        if (!BarcodeDetectorCtor) return;
        const detector = new BarcodeDetectorCtor({ formats: ['qr_code'] });
        const scanTick = async () => {
          if (cancelled || !videoRef.current) return;
          try {
            const codes = await detector.detect(videoRef.current);
            const raw = codes[0]?.rawValue;
            if (raw) {
              const parsed = decodeTransferQrPayload(raw);
              if (parsed) {
                setScannedInfo(`QR détecté : ${parsed.ip}:${parsed.port} (${parsed.role})`);
                stopCamera();
                return;
              }
            }
          } catch {
            // ignore transient frame errors
          }
          if (!cancelled) {
            window.setTimeout(scanTick, 350);
          }
        };
        window.setTimeout(scanTick, 400);
      })
      .catch(() => {
        if (!cancelled) {
          setScanError("Autorisez l'accès à la caméra pour scanner le QR code.");
        }
      });

    return () => {
      cancelled = true;
      stopCamera();
    };
  }, [step]);

  return (
    <div
      className="fixed inset-0 z-50 bg-black/75 backdrop-blur-sm flex items-center justify-center p-4"
      role="dialog"
      aria-modal="true"
      aria-label="Transférer des épisodes"
    >
      <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-[28px] w-full max-w-lg p-6 shadow-2xl space-y-5">
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            {step !== 'role' && (
              <button
                type="button"
                onClick={() => {
                  stopCamera();
                  setStep(step === 'mode' ? 'role' : 'mode');
                }}
                aria-label="Retour"
                className="w-9 h-9 rounded-full bg-white/10 hover:bg-white/20 flex items-center justify-center cursor-pointer"
              >
                <ArrowLeft className="w-4 h-4" />
              </button>
            )}
            <div>
              <h2 className="font-display text-lg font-extrabold">Transférer des épisodes</h2>
              <p className="text-xs opacity-75">Transfert direct rapide · Wi-Fi ou Point d’accès</p>
            </div>
          </div>
          <button
            type="button"
            onClick={() => {
              stopCamera();
              onClose();
            }}
            aria-label="Fermer"
            className="w-9 h-9 rounded-full bg-white/10 hover:bg-white/20 flex items-center justify-center cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {step === 'role' && (
          <div className="space-y-4">
            <div className="grid grid-cols-2 gap-3">
              <button
                type="button"
                onClick={() => {
                  setRole('SENDER');
                  setStep('mode');
                }}
                className="text-left p-5 rounded-2xl bg-[var(--as-surface-muted)] border border-[var(--as-gold)]/40 hover:border-[var(--as-gold)] transition-colors space-y-2 cursor-pointer"
              >
                <Send className="w-6 h-6 text-[var(--as-gold)]" />
                <p className="font-display font-extrabold text-base">Envoyer</p>
                <p className="text-xs opacity-75 tabular-nums">
                  {completedDownloads.length} épisode(s) prêt(s)
                </p>
              </button>
              <button
                type="button"
                onClick={() => {
                  setRole('RECEIVER');
                  setStep('mode');
                }}
                className="text-left p-5 rounded-2xl bg-[var(--as-surface-muted)] border border-emerald-400/40 hover:border-emerald-400 transition-colors space-y-2 cursor-pointer"
              >
                <Download className="w-6 h-6 text-emerald-400" />
                <p className="font-display font-extrabold text-base">Recevoir</p>
                <p className="text-xs opacity-75">Ajouter à Hors-ligne</p>
              </button>
            </div>

            <div className="rounded-2xl bg-black/25 border border-white/10 p-3.5 text-xs opacity-85 flex items-start gap-2.5">
              <AlertCircle className="w-4 h-4 text-[var(--as-gold)] shrink-0 mt-0.5" />
              <p>
                Le transfert ultra-rapide par Point d’accès / socket direct (avec activation Wi-Fi et
                autorisation de superposition) fonctionne pleinement sur l’application Android.
              </p>
            </div>
          </div>
        )}

        {step === 'mode' && (
          <div className="space-y-3">
            <button
              type="button"
              onClick={() => setStep('hotspot_qr')}
              className="w-full text-left p-4 rounded-2xl bg-[var(--as-surface-muted)] border border-[var(--as-gold)]/40 hover:border-[var(--as-gold)] flex items-center gap-3.5 cursor-pointer transition-colors"
            >
              <div className="w-11 h-11 rounded-xl bg-[var(--as-gold)]/20 text-[var(--as-gold)] flex items-center justify-center shrink-0">
                <Radio className="w-5 h-5" />
              </div>
              <div>
                <p className="font-display font-bold text-sm">Point d’accès</p>
                <p className="text-xs opacity-75">Génère et affiche automatiquement le QR code</p>
              </div>
            </button>

            <button
              type="button"
              onClick={() => setStep('wifi_scan')}
              className="w-full text-left p-4 rounded-2xl bg-[var(--as-surface-muted)] border border-sky-400/40 hover:border-sky-400 flex items-center gap-3.5 cursor-pointer transition-colors"
            >
              <div className="w-11 h-11 rounded-xl bg-sky-400/20 text-sky-400 flex items-center justify-center shrink-0">
                <Wifi className="w-5 h-5" />
              </div>
              <div>
                <p className="font-display font-bold text-sm">Wi-Fi</p>
                <p className="text-xs opacity-75">Active la caméra pour scanner le QR code</p>
              </div>
            </button>
          </div>
        )}

        {step === 'hotspot_qr' && (
          <div className="flex flex-col items-center gap-4 text-center">
            <div className="inline-flex items-center gap-1.5 text-xs font-semibold text-[var(--as-gold)]">
              <QrCode className="w-4 h-4" />
              <span>Scannez ce QR code sur l’autre téléphone Android</span>
            </div>
            <div className="bg-white rounded-3xl p-4 shadow-lg">
              {qrDataUrl ? (
                <img src={qrDataUrl} alt="QR code de transfert" className="w-56 h-56 block" />
              ) : (
                <div className="w-56 h-56 flex items-center justify-center text-black text-xs">
                  Génération du QR code…
                </div>
              )}
            </div>
            <p className="text-xs opacity-75 max-w-sm">
              Mode {role === 'SENDER' ? 'Envoyer' : 'Recevoir'} · Flux séquentiel direct sans
              revérification par tranche. Utilisez l’application Android pour le transfert binaire
              haute vitesse.
            </p>
          </div>
        )}

        {step === 'wifi_scan' && (
          <div className="space-y-3 text-center">
            <div className="inline-flex items-center gap-1.5 text-xs font-semibold text-sky-300">
              <Camera className="w-4 h-4" />
              <span>Alignez le QR code dans la caméra</span>
            </div>
            <div className="relative rounded-2xl overflow-hidden bg-black aspect-[4/3] border border-white/15">
              <video ref={videoRef} playsInline muted className="w-full h-full object-cover" />
              {scanError && (
                <div className="absolute inset-0 bg-black/80 flex items-center justify-center p-4 text-xs text-rose-300">
                  {scanError}
                </div>
              )}
              {scannedInfo && (
                <div className="absolute inset-0 bg-black/80 flex flex-col items-center justify-center gap-2 p-4 text-emerald-300">
                  <CheckCircle2 className="w-8 h-8" />
                  <p className="text-sm font-bold">{scannedInfo}</p>
                  <p className="text-xs text-white/80">
                    Ouvrez Animstream Android pour lancer le transfert direct haute vitesse.
                  </p>
                </div>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
