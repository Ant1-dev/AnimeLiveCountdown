import { HttpClient, HttpHeaders } from '@angular/common/http';
import { effect, inject, Injectable, signal, untracked } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AuthService } from '../../auth/auth.service';
import { FollowingService } from '../following.service';
import { ReleaseType } from '../../models/notification.model';
import { injectIsBrowser } from '../../shared/platform';

export const DEVICE_KEY = 'alc.deviceKey';

export interface GuestReminder {
  mediaId: number;
  leadMinutes: number;
  releaseType: ReleaseType;
}

/**
 * Phone (push) reminders without an account. The API issues this browser a secret device key the
 * first time it registers; it is kept in localStorage and sent as X-Device-Key. If storage is
 * blocked the key lives in memory for this visit, and the API re-issues one for the same browser
 * next time.
 */
@Injectable({ providedIn: 'root' })
export class GuestPushService {
  private http = inject(HttpClient);
  private isBrowser = injectIsBrowser();
  private url = environment.apiUrl + 'guest/push/';
  private memoryKey: string | null = null;
  private list = signal<GuestReminder[]>([]);

  readonly reminders = this.list.asReadonly();

  constructor() {
    if (!this.isBrowser) return;
    const auth = inject(AuthService);
    const following = inject(FollowingService);
    // Signing in moves this browser's reminders (and the shows they follow) into the account
    effect(() => {
      if (!auth.user() || !this.hasDevice()) return;
      untracked(() => {
        this.claim()
          .then(() => following.load().subscribe({ error: () => undefined }))
          .catch(() => undefined); // Kept for the next sign-in; the reminders still fire meanwhile
      });
    });
  }

  hasDevice(): boolean {
    return this.key() !== null;
  }

  has(mediaId: number): boolean {
    return this.list().some((r) => r.mediaId === mediaId);
  }

  /** Registers this browser's push subscription; stores the key when the API issues one. */
  async register(subscription: PushSubscriptionJSON): Promise<void> {
    const res = await firstValueFrom(
      this.http.post<{ key?: string }>(this.url + 'device', subscription, { headers: this.headers() })
    );
    if (res?.key) this.storeKey(res.key);
  }

  async loadReminders(): Promise<void> {
    if (!this.hasDevice()) return;
    const list = await firstValueFrom(this.http.get<GuestReminder[]>(this.url + 'reminders', { headers: this.headers() }));
    this.list.set(list ?? []);
  }

  async save(mediaId: number, body: { leadMinutes: number; releaseType: ReleaseType }): Promise<void> {
    const saved = await firstValueFrom(
      this.http.put<GuestReminder>(`${this.url}reminders/${mediaId}`, body, { headers: this.headers() })
    );
    this.list.update((list) => [saved, ...list.filter((r) => r.mediaId !== mediaId)]);
  }

  async remove(mediaId: number): Promise<void> {
    await firstValueFrom(this.http.delete(`${this.url}reminders/${mediaId}`, { headers: this.headers() }));
    this.list.update((list) => list.filter((r) => r.mediaId !== mediaId));
  }

  /** Moves this browser's reminders into the signed-in account. The key is forgotten only on success. */
  async claim(): Promise<void> {
    if (!this.hasDevice()) return;
    await firstValueFrom(this.http.post(environment.apiUrl + 'auth/push/claim-device', null, { headers: this.headers() }));
    this.forgetKey();
    this.list.set([]);
  }

  private headers(): HttpHeaders {
    const key = this.key();
    return key ? new HttpHeaders({ 'X-Device-Key': key }) : new HttpHeaders();
  }

  private key(): string | null {
    if (this.memoryKey) return this.memoryKey;
    if (!this.isBrowser) return null;
    try {
      return localStorage.getItem(DEVICE_KEY);
    } catch {
      return null;
    }
  }

  private storeKey(key: string): void {
    this.memoryKey = key;
    if (!this.isBrowser) return;
    try {
      localStorage.setItem(DEVICE_KEY, key);
    } catch {
      // Blocked or full: keep it in memory for this visit
    }
  }

  private forgetKey(): void {
    this.memoryKey = null;
    if (!this.isBrowser) return;
    try {
      localStorage.removeItem(DEVICE_KEY);
    } catch {
      // Nothing to do
    }
  }
}
