import { notice } from './components/notices';
import { dismissHint, hintDismissed, persistenceOnce, shouldHint, standalone, type KeysKnown } from './device-storage';
import { t } from './i18n';

/**
 * The thin part of R-DEVKEY-1: reads the real browser and hands it to the
 * rules of device-storage.ts. Nothing here is visible when it fails.
 */

/** Asks the browser to keep the data of this site, once per page load; call it where the account key was kept. */
export const askPersistence = persistenceOnce(() => (typeof navigator === 'undefined' ? undefined : navigator.storage));

function storage(): Storage | undefined {
  try {
    return window.localStorage;
  } catch {
    return undefined;
  }
}

/** Tells a person with chamber keys, once per device, that Rune works best as a home-screen app on iOS Safari. */
export function offerHomeScreenHint(keys: KeysKnown): void {
  const local = storage();
  const env = { userAgent: navigator.userAgent, platform: navigator.platform, maxTouchPoints: navigator.maxTouchPoints };
  const display = {
    navigatorStandalone: (navigator as Navigator & { standalone?: boolean }).standalone,
    displayModeStandalone: typeof window.matchMedia === 'function' && window.matchMedia('(display-mode: standalone)').matches,
  };
  if (!shouldHint({ env, standalone: standalone(display), keys, dismissed: hintDismissed(local) })) {
    return;
  }
  const remember = () => dismissHint(local);
  notice(
    t('Tip for iPhone and iPad: Safari may remove the stored data of a site that you did not open for a week. Rune may then ask for your recovery key again. Add Rune to your home screen (Share, then "Add to Home Screen") and this happens much less. The app on the home screen has its own storage: you enter the recovery key there once.'),
    [{ label: t('Don\'t show again'), run: remember }], 0, 'home-screen', remember);
}
