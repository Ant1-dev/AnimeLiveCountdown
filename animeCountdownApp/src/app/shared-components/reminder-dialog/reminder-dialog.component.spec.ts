import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { MatSnackBar } from '@angular/material/snack-bar';
import { of } from 'rxjs';
import { AuthService } from '../../auth/auth.service';
import { AnalyticsService } from '../../services/analytics.service';
import { FollowingService } from '../../services/following.service';
import { GuestPushService } from '../../services/notifications/guest-push.service';
import { NotificationService } from '../../services/notifications/notification.service';
import { PushService, PushState } from '../../services/notifications/push.service';
import { PwaInstallService } from '../../services/notifications/pwa-install.service';
import { ReminderDialogService } from '../../services/notifications/reminder-dialog.service';
import { ReminderService } from '../../services/notifications/reminder.service';
import { ReleaseService } from '../../services/release.service';
import { ReminderDialogComponent } from './reminder-dialog.component';

describe('ReminderDialogComponent (no account)', () => {
  let push: { supported: boolean; state: ReturnType<typeof signal<PushState>>; enable: jasmine.Spy; refreshState: jasmine.Spy };
  let guestPush: jasmine.SpyObj<GuestPushService>;
  let following: { isFollowing: jasmine.Spy; follow: jasmine.Spy };
  let analytics: jasmine.SpyObj<AnalyticsService>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<ReminderDialogComponent>>;

  async function setUp(): Promise<ComponentFixture<ReminderDialogComponent>> {
    push = {
      supported: true,
      state: signal<PushState>('off'),
      enable: jasmine.createSpy('enable').and.resolveTo('on'),
      refreshState: jasmine.createSpy('refreshState').and.resolveTo(undefined),
    };
    guestPush = jasmine.createSpyObj('GuestPushService', ['loadReminders', 'save', 'remove', 'has'], {
      reminders: signal([]),
    });
    guestPush.loadReminders.and.resolveTo();
    guestPush.save.and.resolveTo();
    following = {
      isFollowing: jasmine.createSpy('isFollowing').and.returnValue(false),
      follow: jasmine.createSpy('follow').and.returnValue(of({})),
    };
    analytics = jasmine.createSpyObj('AnalyticsService', ['track']);
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    const reminders = jasmine.createSpyObj('ReminderService', ['get', 'save', 'remove', 'settings']);
    TestBed.configureTestingModule({
      imports: [ReminderDialogComponent],
      providers: [
        provideRouter([]),
        { provide: MAT_DIALOG_DATA, useValue: { mediaId: 10, title: 'Frieren', nextEpisode: 5, guest: true } },
        { provide: MatDialogRef, useValue: dialogRef },
        { provide: MatSnackBar, useValue: jasmine.createSpyObj('MatSnackBar', ['open']) },
        { provide: NotificationService, useValue: { config: () => of({ pushEnabled: true, vapidPublicKey: 'k', discordEnabled: true }) } },
        { provide: ReleaseService, useValue: { get: () => of(null) } },
        { provide: ReminderService, useValue: reminders },
        { provide: PushService, useValue: push },
        { provide: PwaInstallService, useValue: { showIosHint: () => false } },
        { provide: GuestPushService, useValue: guestPush },
        { provide: FollowingService, useValue: following },
        { provide: AnalyticsService, useValue: analytics },
      ],
    });
    const fixture = TestBed.createComponent(ReminderDialogComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(reminders.get).not.toHaveBeenCalled();
    return fixture;
  }

  function save(fixture: ComponentFixture<ReminderDialogComponent>): Promise<void> {
    return (fixture.componentInstance as unknown as { save(): Promise<void> }).save();
  }

  it('guestModeHidesBellAndDiscord', async () => {
    const fixture = await setUp();
    const text = (fixture.nativeElement as HTMLElement).textContent!;
    expect(text).not.toContain('Notification bell on this site');
    expect(text).not.toContain('Discord');
    expect(text).toContain('Browser notification');
  });

  it('guestSaveWithoutPermissionSavesNothing', async () => {
    const fixture = await setUp();
    push.enable.and.resolveTo('denied');
    await save(fixture);
    fixture.detectChanges();
    expect(guestPush.save).not.toHaveBeenCalled();
    expect(dialogRef.close).not.toHaveBeenCalled();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Notifications are blocked for this site');
  });

  it('guestSaveSavesFollowsAndTracks', async () => {
    const fixture = await setUp();
    await save(fixture);
    expect(push.enable).toHaveBeenCalled();
    expect(guestPush.save).toHaveBeenCalledWith(10, { leadMinutes: 0, releaseType: 'JAPAN' });
    expect(following.follow).toHaveBeenCalledWith(10);
    expect(analytics.track).toHaveBeenCalledWith('push_reminder_set', { media_id: 10, signed_in: false });
    expect(dialogRef.close).toHaveBeenCalledWith(true);
  });
});

describe('ReminderDialogService', () => {
  it('guestOpensReminderDialogNotSignIn', () => {
    const dialog = jasmine.createSpyObj('MatDialog', ['open']);
    dialog.open.and.returnValue({ afterClosed: () => of(undefined) });
    TestBed.configureTestingModule({
      providers: [
        { provide: MatDialog, useValue: dialog },
        { provide: AuthService, useValue: { user: signal(null) } },
      ],
    });
    TestBed.inject(ReminderDialogService).open({ mediaId: 10, title: 'Frieren' });
    expect(dialog.open).toHaveBeenCalledWith(ReminderDialogComponent, jasmine.objectContaining({
      data: { mediaId: 10, title: 'Frieren', guest: true },
    }));
  });
});
