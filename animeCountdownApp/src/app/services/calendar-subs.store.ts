import { Injectable, signal } from '@angular/core';
import { injectIsBrowser } from '../shared/platform';

export const CALENDAR_SUBS_KEY = 'alc.calendarSubs';

/**
 * Shows a signed-out visitor added to their calendar from this browser, so the show page can say
 * "Reminder set". Browser only: on the server it is always empty and never touches storage.
 */
@Injectable({ providedIn: 'root' })
export class CalendarSubsStore {
  private isBrowser = injectIsBrowser();
  private ids = signal<number[]>(this.read());

  has(mediaId: number): boolean {
    return this.ids().includes(mediaId);
  }

  add(mediaId: number): void {
    if (this.has(mediaId)) return;
    this.ids.update((ids) => [...ids, mediaId]);
    if (!this.isBrowser) return;
    try {
      localStorage.setItem(CALENDAR_SUBS_KEY, JSON.stringify(this.ids()));
    } catch {
      // Storage full or blocked: the state just won't survive a reload
    }
  }

  private read(): number[] {
    if (!this.isBrowser) return [];
    try {
      const parsed: unknown = JSON.parse(localStorage.getItem(CALENDAR_SUBS_KEY) ?? '[]');
      return Array.isArray(parsed) ? parsed.filter((id): id is number => Number.isInteger(id)) : [];
    } catch {
      return [];
    }
  }
}
