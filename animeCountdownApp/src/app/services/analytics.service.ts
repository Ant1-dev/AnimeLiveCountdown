import { Injectable } from '@angular/core';
import { injectIsBrowser } from '../shared/platform';

type EventParams = Record<string, string | number | boolean>;

/**
 * Sends events to Google Analytics through the gtag loaded in index.html. Does nothing on the
 * server or when gtag is missing (ad blockers), and never throws, so tracking can't break a click.
 * Events carry show ids and flags only, never personal data.
 */
@Injectable({ providedIn: 'root' })
export class AnalyticsService {
  private isBrowser = injectIsBrowser();

  track(name: string, params?: EventParams): void {
    if (!this.isBrowser) return;
    const gtag = (window as unknown as { gtag?: (...args: unknown[]) => void }).gtag;
    if (typeof gtag !== 'function') return;
    try {
      gtag('event', name, params ?? {});
    } catch {
      // Tracking is best effort
    }
  }
}
