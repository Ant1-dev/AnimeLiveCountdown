import { computed, effect, inject, Injectable, signal, untracked } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { toSignal } from '@angular/core/rxjs-interop';
import { Observable, catchError, map, of, switchMap, tap, throwError } from 'rxjs';
import { environment } from '../../environments/environment';
import { AuthService } from '../auth/auth.service';
import { Follow } from '../models/follow.model';
import { Media } from '../models/schedule.model';
import { GuestFollowEntry, GuestFollowsStore } from './guest-follows.store';

/**
 * The viewer's followed shows and episode progress, shared by every card on the page.
 *
 * Signed in: stored in the account. Signed out: kept in the browser (GuestFollowsStore), with the
 * backend working out the views. On sign-in the guest follows are moved into the account, then the
 * browser copy is cleared; if that fails the copy is kept and tried again on the next load.
 */
@Injectable({ providedIn: 'root' })
export class FollowingService {
  private http = inject(HttpClient);
  private auth = inject(AuthService);
  private guest = inject(GuestFollowsStore);
  private readonly url = environment.apiUrl + 'auth/following';
  private readonly guestUrl = environment.apiUrl + 'following/guest';

  private byId = signal<ReadonlyMap<number, Follow>>(new Map());
  readonly loaded = signal(false);
  readonly loadError = signal(false);

  /** Signed out: follows live in this browser only. */
  readonly isGuest = computed(() => !this.auth.user());
  // Wait for the session restore, so a signed-in visitor never sees the guest list flash first
  private sessionChecked = toSignal(this.auth.whenSessionChecked().pipe(map(() => true)), { initialValue: false });

  readonly follows = computed(() => [...this.byId().values()]);
  readonly hasFollows = computed(() => this.byId().size > 0);

  /** Followed shows with aired episodes left to watch: next to air first, then the rest. */
  readonly continueWatching = computed(() =>
    this.follows()
      .filter((f) => (f.behind ?? 0) > 0)
      .sort((a, b) => airingTime(a) - airingTime(b))
  );

  constructor() {
    effect(() => {
      if (!this.sessionChecked()) return;
      const signedIn = this.auth.user() !== null;
      untracked(() => {
        this.byId.set(new Map());
        this.loaded.set(false);
        (signedIn ? this.importGuestFollows() : this.load()).subscribe({
          error: () => this.loadError.set(true),
        });
      });
    });
  }

  /** The user's follow for a show, or undefined. Reactive when read inside computed()/templates. */
  get(mediaId: number | undefined): Follow | undefined {
    return mediaId == null ? undefined : this.byId().get(mediaId);
  }

  isFollowing(mediaId: number | undefined): boolean {
    return this.get(mediaId) !== undefined;
  }

  load(): Observable<Follow[]> {
    const request = this.isGuest()
      ? this.guestViews(this.guest.entries())
      : this.http.get<Follow[]>(this.url);
    return request.pipe(tap((follows) => this.setAll(follows)));
  }

  follow(mediaId: number): Observable<Follow> {
    if (!this.isGuest()) {
      return this.http.post<Follow>(`${this.url}/${mediaId}`, {}).pipe(tap((f) => this.put(f)));
    }
    if (!this.guest.add(mediaId)) {
      return throwError(() => new HttpErrorResponse({ status: 409, statusText: 'Too many follows' }));
    }
    const entry = this.guest.entries().find((e) => e.mediaId === mediaId)!;
    return this.guestViews([entry]).pipe(
      switchMap(([view]) => {
        if (view) return of(view);
        // The show isn't in the schedule (yet); don't keep a follow that can't be shown
        this.guest.remove(mediaId);
        return throwError(() => new HttpErrorResponse({ status: 404, statusText: 'Show not found' }));
      }),
      tap((f) => this.put(f)),
      catchError((e) => {
        if (e.status !== 404) this.guest.remove(mediaId);
        return throwError(() => e);
      })
    );
  }

  unfollow(mediaId: number): Observable<void> {
    const request = this.isGuest()
      ? of(this.guest.remove(mediaId))
      : this.http.delete<void>(`${this.url}/${mediaId}`);
    return request.pipe(
      map(() => undefined),
      tap(() => {
        const next = new Map(this.byId());
        next.delete(mediaId);
        this.byId.set(next);
      })
    );
  }

  setProgress(mediaId: number, watchedEpisode: number): Observable<Follow> {
    if (!this.isGuest()) {
      return this.http
        .put<Follow>(`${this.url}/${mediaId}/progress`, { watchedEpisode })
        .pipe(tap((f) => this.put(f)));
    }
    // Same rules as the server: only shows you follow, only episodes that have aired
    const current = this.get(mediaId);
    const latest = current?.latestAiredEpisode;
    if (!current || watchedEpisode < 0 || (latest != null && watchedEpisode > latest)) {
      return throwError(() => new HttpErrorResponse({ status: current ? 400 : 404 }));
    }
    this.guest.setProgress(mediaId, watchedEpisode);
    const updated: Follow = {
      ...current,
      watchedEpisode,
      behind: latest == null ? null : latest - watchedEpisode,
      progressUpdatedAt: new Date().toISOString(),
    };
    this.put(updated);
    return of(updated);
  }

  /** Marks the next unwatched episode as watched. */
  markNextWatched(mediaId: number): Observable<Follow> {
    const current = this.get(mediaId)?.watchedEpisode ?? 0;
    return this.setProgress(mediaId, current + 1);
  }

  /** My Schedule: followed shows airing on a weekday in the viewer's timezone. */
  airingOn(weekDay: string): Observable<Media[]> {
    const tz = viewerTimeZone();
    const params = tz ? new HttpParams().set('tz', tz) : undefined;
    const day = weekDay.toUpperCase();
    const request = this.isGuest()
      ? this.http.post<Follow[]>(`${this.guestUrl}/airing/${day}`, guestBody(this.guest.entries()), { params })
      : this.http.get<Follow[]>(`${this.url}/airing/${day}`, { params });
    return request.pipe(map((follows) => follows.map((f) => f.media)));
  }

  /** Signed in with follows from before: move them into the account, then clear the browser copy. */
  private importGuestFollows(): Observable<Follow[]> {
    const entries = this.guest.entries();
    if (entries.length === 0) return this.load();
    return this.http.post<Follow[]>(`${this.url}/import`, guestBody(entries)).pipe(
      tap((follows) => {
        this.guest.clear();
        this.setAll(follows);
      }),
      // Keep the browser copy and show the account as it is; the next load tries again
      catchError(() => this.load())
    );
  }

  private guestViews(entries: readonly GuestFollowEntry[]): Observable<Follow[]> {
    if (entries.length === 0) return of([]);
    return this.http.post<Follow[]>(this.guestUrl, guestBody(entries)).pipe(
      map((views) => {
        // The browser's dates and progress times are the record for guests
        const byId = new Map(entries.map((e) => [e.mediaId, e]));
        return views.map((v) => ({
          ...v,
          addedDate: byId.get(v.media.id)?.addedDate ?? v.addedDate,
          progressUpdatedAt: byId.get(v.media.id)?.progressUpdatedAt ?? v.progressUpdatedAt,
        }));
      })
    );
  }

  private setAll(follows: Follow[]): void {
    this.byId.set(new Map(follows.map((f) => [f.media.id, f])));
    this.loaded.set(true);
    this.loadError.set(false);
  }

  private put(follow: Follow): void {
    const next = new Map(this.byId());
    next.set(follow.media.id, follow);
    this.byId.set(next);
  }
}

function guestBody(entries: readonly GuestFollowEntry[]) {
  return {
    follows: entries.map((e) => ({ mediaId: e.mediaId, watchedEpisode: e.watchedEpisode, addedDate: e.addedDate })),
  };
}

function airingTime(f: Follow): number {
  return f.media.next_Airing_At ? new Date(f.media.next_Airing_At).getTime() : Number.MAX_SAFE_INTEGER;
}

function viewerTimeZone(): string | undefined {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || undefined;
  } catch {
    return undefined;
  }
}
