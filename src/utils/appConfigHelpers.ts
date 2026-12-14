export interface MonetizationConfig {
  enabled: boolean;
  supportMessage: string;
  binancePayId: string;
  usdtAddress: string;
  usdtNetwork: string;
  donateLinkLabel: string;
  donateLinkUrl: string;
  updatedAt: number;
}

export interface AppUpdateConfig {
  latestVersionCode: number;
  latestVersionName: string;
  minSupportedVersionCode: number;
  apkUrl: string;
  changelog: string;
  forceUpdate: boolean;
  updatedAt: number;
}

export const DEFAULT_MONETIZATION_CONFIG: MonetizationConfig = {
  enabled: false,
  supportMessage: '',
  binancePayId: '',
  usdtAddress: '',
  usdtNetwork: 'TRC20 / BEP20',
  donateLinkLabel: 'Soutenir en ligne',
  donateLinkUrl: '',
  updatedAt: 0
};

export const DEFAULT_APP_UPDATE_CONFIG: AppUpdateConfig = {
  latestVersionCode: 1,
  latestVersionName: '1.0.0',
  minSupportedVersionCode: 1,
  apkUrl: '',
  changelog: '',
  forceUpdate: false,
  updatedAt: 0
};

/**
 * Le bouton cœur rouge / Soutenir dans l'en-tête n'apparaît que lorsque
 * les dons sont explicitement activés dans la configuration administrateur.
 */
export function hasDonateInfo(config: MonetizationConfig): boolean {
  return Boolean(config.enabled);
}

export function isAppUpdateAvailable(
  config: AppUpdateConfig,
  currentVersionCode: number
): boolean {
  return (
    config.latestVersionCode > currentVersionCode &&
    config.apkUrl.trim().startsWith('https://')
  );
}

/**
 * Une version est obsolète dès que son versionCode est inférieur à minSupportedVersionCode
 * OU que forceUpdate est activé avec une version cible supérieure (même sans lien APK).
 */
export function isAppObsolete(
  config: AppUpdateConfig,
  currentVersionCode: number
): boolean {
  return (
    config.minSupportedVersionCode > currentVersionCode ||
    (config.forceUpdate && config.latestVersionCode > currentVersionCode)
  );
}

/**
 * Normalise la configuration avant enregistrement Firestore sans jamais écraser
 * à la baisse minSupportedVersionCode par latestVersionCode.
 */
export function normalizeAdminUpdateConfig(
  config: AppUpdateConfig
): AppUpdateConfig {
  const safeMinCode = Math.min(1_000_000, Math.max(1, Math.trunc(config.minSupportedVersionCode || 1)));
  const safeLatestCode = Math.min(
    1_000_000,
    Math.max(safeMinCode, Math.trunc(config.latestVersionCode || 1))
  );
  const rawUrl = config.apkUrl.replace(/[\r\n]/g, '').trim().slice(0, 500);
  if (rawUrl && !rawUrl.startsWith('https://')) {
    throw new Error("L'URL de l'APK doit commencer par https://");
  }
  const safeName = config.latestVersionName.replace(/[\r\n]/g, '').trim().slice(0, 30) || '1.0.0';
  const safeChangelog = config.changelog.replace(/\r/g, '').trim().slice(0, 1000);

  return {
    latestVersionCode: safeLatestCode,
    latestVersionName: safeName,
    minSupportedVersionCode: safeMinCode,
    apkUrl: rawUrl,
    changelog: safeChangelog,
    forceUpdate: Boolean(config.forceUpdate),
    updatedAt: config.updatedAt
  };
}
