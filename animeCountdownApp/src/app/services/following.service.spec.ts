import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { of } from 'rxjs';
import { environment } from '../../environments/environment';
import { AuthService } from '../auth/auth.service';
import { Follow } from '../models/follow.model';
import { FollowingService } from './following.service';
import { GUEST_FOLLOWS_KEY, GuestFollowsStore } from './guest-follows.store';

const accountUrl = environment.apiUrl + 'auth/following';
const guestUrl = environment.apiUrl + 'following/guest';

function view(id: number, watched = 0, latest: number | null = 6): Follow {
  return {
    media: { id } as Follow['media'],
    watchedEpisode: watched,
    latestAiredEpisode: latest,
    behind: latest == null ? null : latest - watched,
    addedDate: '2026-12-01T00:00:00Z',
    progressUpdatedAt: null,
  };
}

describe('FollowingService', () => {
  let user: ReturnType<typeof signal<{ id: number } | null>>;
  let http: HttpTestingController;
  let service: FollowingService;
  let store: GuestFollowsStore;

  beforeEach(() => {
    localStorage.removeItem(GUEST_FOLLOWS_KEY);
    user = signal<{ id: number } | null>(null);
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: { user, whenSessionChecked: () => of(undefined) } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    store = TestBed.inject(GuestFollowsStore);
  });

  afterEach(() => {
    http.verify();
    localStorage.removeItem(GUEST_FOLLOWS_KEY);
  });

  const start = () => {
    service = TestBed.inject(FollowingService);
    TestBed.tick(); // run the load effect
  };

  it('a guest follows a show in the browser and gets its view from the server', () => {
    start();
    expect(service.loaded()).toBeTrue(); // nothing followed yet: no request

    service.follow(10).subscribe();
    const req = http.expectOne(guestUrl);
    expect(req.request.body.follows.map((f: { mediaId: number }) => f.mediaId)).toEqual([10]);
    req.flush([view(10)]);

    expect(service.isFollowing(10)).toBeTrue();
    expect(store.has(10)).toBeTrue();
  });

  it('a guest cannot mark an episode that has not aired', () => {
    start();
    service.follow(10).subscribe();
    http.expectOne(guestUrl).flush([view(10, 0, 6)]);

    let status = 0;
    service.setProgress(10, 7).subscribe({ error: (e) => (status = e.status) });
    service.setProgress(10, 6).subscribe();

    expect(status).toBe(400);
    expect(service.get(10)?.watchedEpisode).toBe(6);
    expect(service.get(10)?.behind).toBe(0);
    expect(store.entries()[0].watchedEpisode).toBe(6);
  });

  it('signing in moves guest follows into the account and clears the browser copy', () => {
    store.add(10);
    store.setProgress(10, 3);
    user.set({ id: 1 });
    start();

    const req = http.expectOne(`${accountUrl}/import`);
    expect(req.request.body.follows[0]).toEqual(jasmine.objectContaining({ mediaId: 10, watchedEpisode: 3 }));
    req.flush([view(10, 3), view(11, 1)]);

    expect(store.entries()).toEqual([]);
    expect(service.follows().map((f) => f.media.id)).toEqual([10, 11]);
  });

  it('if moving them fails, the browser copy is kept and the account still loads', () => {
    store.add(10);
    user.set({ id: 1 });
    start();

    http.expectOne(`${accountUrl}/import`).flush(null, { status: 500, statusText: 'Server Error' });
    http.expectOne(accountUrl).flush([view(11)]);

    expect(store.has(10)).toBeTrue();
    expect(service.follows().map((f) => f.media.id)).toEqual([11]);
  });
});
