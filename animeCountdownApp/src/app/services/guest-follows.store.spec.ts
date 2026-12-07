import { TestBed } from '@angular/core/testing';
import { GUEST_FOLLOWS_KEY, GuestFollowsStore, MAX_GUEST_FOLLOWS } from './guest-follows.store';

describe('GuestFollowsStore', () => {
  const fresh = () => {
    TestBed.resetTestingModule();
    return TestBed.inject(GuestFollowsStore);
  };

  beforeEach(() => localStorage.removeItem(GUEST_FOLLOWS_KEY));
  afterEach(() => localStorage.removeItem(GUEST_FOLLOWS_KEY));

  it('keeps follows and progress across visits', () => {
    const store = fresh();
    store.add(10);
    store.add(11);
    store.setProgress(10, 3);
    store.remove(11);

    const next = fresh();
    expect(next.entries().map((e) => e.mediaId)).toEqual([10]);
    expect(next.entries()[0].watchedEpisode).toBe(3);
    expect(next.entries()[0].progressUpdatedAt).not.toBeNull();
  });

  it('following a show twice keeps one entry', () => {
    const store = fresh();
    store.add(10);
    store.add(10);
    expect(store.entries().length).toBe(1);
  });

  it(`stops at ${MAX_GUEST_FOLLOWS} shows`, () => {
    const store = fresh();
    for (let id = 1; id <= MAX_GUEST_FOLLOWS; id++) store.add(id);
    expect(store.add(MAX_GUEST_FOLLOWS + 1)).toBeFalse();
    expect(store.entries().length).toBe(MAX_GUEST_FOLLOWS);
  });

  it('drops malformed saved entries', () => {
    localStorage.setItem(GUEST_FOLLOWS_KEY, JSON.stringify([
      { mediaId: 10, watchedEpisode: 2, addedDate: '2026-12-01T00:00:00Z', progressUpdatedAt: null },
      { mediaId: 10, watchedEpisode: 5, addedDate: '2026-12-01T00:00:00Z' },
      { mediaId: -1, watchedEpisode: 0, addedDate: 'x' },
      'junk',
    ]));
    expect(fresh().entries().map((e) => [e.mediaId, e.watchedEpisode])).toEqual([[10, 2]]);
  });

  it('still works for the visit when storage is blocked', () => {
    spyOn(Storage.prototype, 'setItem').and.throwError('blocked');
    const store = fresh();
    store.add(10);
    expect(store.entries().map((e) => e.mediaId)).toEqual([10]);
  });

  it('clear empties the list and the saved copy', () => {
    const store = fresh();
    store.add(10);
    store.clear();
    expect(store.entries()).toEqual([]);
    expect(localStorage.getItem(GUEST_FOLLOWS_KEY)).toBeNull();
  });
});
