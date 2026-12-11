import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { AuthService } from '../../auth/auth.service';
import { FollowingService } from '../following.service';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { DEVICE_KEY, GuestPushService } from './guest-push.service';

describe('GuestPushService', () => {
  const sub = { endpoint: 'https://fcm.googleapis.com/fcm/send/abc', keys: { p256dh: 'p', auth: 'a' } } as PushSubscriptionJSON;
  let service: GuestPushService;
  let http: HttpTestingController;
  let user: ReturnType<typeof signal<object | null>>;
  let following: { load: jasmine.Spy };

  beforeEach(() => {
    localStorage.removeItem(DEVICE_KEY);
    user = signal<object | null>(null);
    following = { load: jasmine.createSpy('load').and.returnValue(of([])) };
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: { user } },
        { provide: FollowingService, useValue: following },
      ],
    });
    service = TestBed.inject(GuestPushService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
    localStorage.removeItem(DEVICE_KEY);
  });

  it('storesIssuedKey', async () => {
    const done = service.register(sub);
    const req = http.expectOne(environment.apiUrl + 'guest/push/device');
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.has('X-Device-Key')).toBeFalse();
    req.flush({ key: 'k1' });
    await done;
    expect(localStorage.getItem(DEVICE_KEY)).toBe('k1');
    expect(service.hasDevice()).toBeTrue();
  });

  it('sendsKeyHeaderOnLaterCalls', async () => {
    localStorage.setItem(DEVICE_KEY, 'k1');
    const saved = service.save(10, { leadMinutes: 0, releaseType: 'JAPAN' });
    const req = http.expectOne(environment.apiUrl + 'guest/push/reminders/10');
    expect(req.request.method).toBe('PUT');
    expect(req.request.headers.get('X-Device-Key')).toBe('k1');
    req.flush({ mediaId: 10, leadMinutes: 0, releaseType: 'JAPAN' });
    await saved;
    expect(service.has(10)).toBeTrue();

    const loaded = service.loadReminders();
    http.expectOne(environment.apiUrl + 'guest/push/reminders').flush([{ mediaId: 11, leadMinutes: 5, releaseType: 'SUB' }]);
    await loaded;
    expect(service.has(10)).toBeFalse();
    expect(service.has(11)).toBeTrue();
  });

  it('loadsNothingWithoutAKey', async () => {
    await service.loadReminders();
    http.expectNone(environment.apiUrl + 'guest/push/reminders');
    expect(service.reminders()).toEqual([]);
  });

  it('claimForgetsKeyOnlyOnSuccess', async () => {
    localStorage.setItem(DEVICE_KEY, 'k1');
    const failed = service.claim();
    http.expectOne(environment.apiUrl + 'auth/push/claim-device').flush('no', { status: 500, statusText: 'Server Error' });
    await failed.catch(() => undefined);
    expect(localStorage.getItem(DEVICE_KEY)).toBe('k1');

    const ok = service.claim();
    const req = http.expectOne(environment.apiUrl + 'auth/push/claim-device');
    expect(req.request.headers.get('X-Device-Key')).toBe('k1');
    req.flush({ claimed: 1 });
    await ok;
    expect(localStorage.getItem(DEVICE_KEY)).toBeNull();
    expect(service.hasDevice()).toBeFalse();
  });

  it('survivesStorageThatThrows', async () => {
    spyOn(localStorage, 'getItem').and.throwError('blocked');
    spyOn(localStorage, 'setItem').and.throwError('blocked');
    const done = service.register(sub);
    http.expectOne(environment.apiUrl + 'guest/push/device').flush({ key: 'k2' });
    await done;
    // Kept in memory for this visit, so the reminder can still be saved
    expect(service.hasDevice()).toBeTrue();
    const saved = service.save(10, { leadMinutes: 0, releaseType: 'JAPAN' });
    const req = http.expectOne(environment.apiUrl + 'guest/push/reminders/10');
    expect(req.request.headers.get('X-Device-Key')).toBe('k2');
    req.flush({ mediaId: 10, leadMinutes: 0, releaseType: 'JAPAN' });
    await saved;
  });
  it('claimsOnSignIn', async () => {
    localStorage.setItem(DEVICE_KEY, 'k1');
    TestBed.tick();
    http.expectNone(environment.apiUrl + 'auth/push/claim-device');

    user.set({ id: 1 });
    TestBed.tick();
    http.expectOne(environment.apiUrl + 'auth/push/claim-device').flush({ claimed: 2 });
    await new Promise((resolve) => setTimeout(resolve));
    expect(localStorage.getItem(DEVICE_KEY)).toBeNull();
    expect(following.load).toHaveBeenCalled();
  });
});
