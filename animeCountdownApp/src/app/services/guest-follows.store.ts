import { inject, Injectable, PLATFORM_ID, signal } from '@angular/core';
import { isPlatformBrowser } from '@angular/common';

/** A show a signed-out visitor follows, kept in their browser until they sign in. */
export interface GuestFollowEntry {
  mediaId: number;
  watchedEpisode: number;
  addedDate: string;
  progressUpdatedAt: string | null;
}

export const GUEST_FOLLOWS_KEY = 'alc.guestFollows';
export const MAX_GUEST_FOLLOWS = 200;
export const GUEST_LIMIT_MESSAGE = `You can follow up to ${MAX_GUEST_FOLLOWS} shows without an account. Sign in to follow more.`;
export const GUEST_FOLLOWED_MESSAGE = 'Following! Sign in to get notified when new episodes air';

/**
 * Signed-out follows and episode progress, saved in localStorage. If storage is unavailable (private
 * mode, blocked site data) it still works for the current visit. Never read during server rendering.
 */
@Injectable({ providedIn: 'root' })
export class GuestFollowsStore {
  private readonly browser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly state = signal<GuestFollowEntry[]>(this.browser ? readStored() : []);
  readonly entries = this.state.asReadonly();

  has(mediaId: number): boolean {
    return this.state().some((e) => e.mediaId === mediaId);
  }

  /** Follows a show. False if the list is full. Following a show twice changes nothing. */
  add(mediaId: number): boolean {
    if (this.has(mediaId)) return true;
    if (this.state().length >= MAX_GUEST_FOLLOWS) return false;
    this.write([
      ...this.state(),
      { mediaId, watchedEpisode: 0, addedDate: new Date().toISOString(), progressUpdatedAt: null },
    ]);
    return true;
  }

  remove(mediaId: number): void {
    this.write(this.state().filter((e) => e.mediaId !== mediaId));
  }

  setProgress(mediaId: number, watchedEpisode: number): void {
    const now = new Date().toISOString();
    this.write(
      this.state().map((e) => (e.mediaId === mediaId ? { ...e, watchedEpisode, progressUpdatedAt: now } : e))
    );
  }

  clear(): void {
    this.write([]);
  }

  private write(entries: GuestFollowEntry[]): void {
    this.state.set(entries);
    if (!this.browser) return;
    try {
      if (entries.length === 0) {
        localStorage.removeItem(GUEST_FOLLOWS_KEY);
      } else {
        localStorage.setItem(GUEST_FOLLOWS_KEY, JSON.stringify(entries));
      }
    } catch {
      // Storage unavailable; the list still lasts for this visit
    }
  }
}

/** The saved list, keeping only well-formed entries (the value may have been edited or corrupted). */
function readStored(): GuestFollowEntry[] {
  try {
    const parsed: unknown = JSON.parse(localStorage.getItem(GUEST_FOLLOWS_KEY) ?? '[]');
    if (!Array.isArray(parsed)) return [];
    const seen = new Set<number>();
    return parsed
      .filter((e): e is GuestFollowEntry =>
        !!e && Number.isInteger(e.mediaId) && e.mediaId > 0 &&
        Number.isInteger(e.watchedEpisode) && e.watchedEpisode >= 0 &&
        typeof e.addedDate === 'string' && !seen.has(e.mediaId) && !!seen.add(e.mediaId))
      .slice(0, MAX_GUEST_FOLLOWS)
      .map((e) => ({ ...e, progressUpdatedAt: typeof e.progressUpdatedAt === 'string' ? e.progressUpdatedAt : null }));
  } catch {
    return [];
  }
}
