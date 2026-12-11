import { PLATFORM_ID, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { EMPTY, of } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AuthService } from '../../auth/auth.service';
import { AnalyticsService } from '../../services/analytics.service';
import { CALENDAR_SUBS_KEY } from '../../services/calendar-subs.store';
import { GuestPushService } from '../../services/notifications/guest-push.service';
import { ReminderDialogService } from '../../services/notifications/reminder-dialog.service';
import { ReminderService } from '../../services/notifications/reminder.service';
import { RemindMeComponent } from './remind-me.component';

describe('RemindMeComponent', () => {
  let signedIn: ReturnType<typeof signal<boolean>>;
  let analytics: jasmine.SpyObj<AnalyticsService>;
  let reminderDialog: jasmine.SpyObj<ReminderDialogService>;
  let reminders: jasmine.SpyObj<ReminderService>;
  let guestPush: jasmine.SpyObj<GuestPushService>;

  function setUp(options: { signedIn?: boolean; platform?: string; guestReminderFor?: number } = {}): ComponentFixture<RemindMeComponent> {
    signedIn = signal(options.signedIn ?? false);
    analytics = jasmine.createSpyObj('AnalyticsService', ['track']);
    reminderDialog = jasmine.createSpyObj('ReminderDialogService', ['open']);
    reminderDialog.open.and.returnValue(EMPTY);
    reminders = jasmine.createSpyObj('ReminderService', ['get']);
    reminders.get.and.returnValue(of(null));
    guestPush = jasmine.createSpyObj('GuestPushService', ['has', 'hasDevice', 'loadReminders']);
    guestPush.has.and.callFake((id: number) => id === options.guestReminderFor);
    guestPush.hasDevice.and.returnValue(options.guestReminderFor !== undefined);
    guestPush.loadReminders.and.resolveTo();
    TestBed.configureTestingModule({
      imports: [RemindMeComponent],
      providers: [
        { provide: AuthService, useValue: { isAuthenticated: signedIn } },
        { provide: AnalyticsService, useValue: analytics },
        { provide: ReminderDialogService, useValue: reminderDialog },
        { provide: ReminderService, useValue: reminders },
        { provide: GuestPushService, useValue: guestPush },
        { provide: MatDialog, useValue: jasmine.createSpyObj('MatDialog', ['open']) },
        ...(options.platform ? [{ provide: PLATFORM_ID, useValue: options.platform }] : []),
      ],
    });
    const fixture = TestBed.createComponent(RemindMeComponent);
    fixture.componentRef.setInput('mediaId', 5);
    fixture.componentRef.setInput('title', 'T');
    fixture.componentRef.setInput('episode', 10);
    fixture.detectChanges();
    return fixture;
  }

  const button = (f: ComponentFixture<RemindMeComponent>) =>
    f.nativeElement.querySelector('button.remind-button') as HTMLButtonElement | null;
  const menuItems = () => Array.from(document.querySelectorAll<HTMLElement>('.mat-mdc-menu-item'));

  beforeEach(() => localStorage.removeItem(CALENDAR_SUBS_KEY));
  afterEach(() => localStorage.removeItem(CALENDAR_SUBS_KEY));

  it('says which episode it reminds about, with the no-account hint for guests', () => {
    const f = setUp();
    expect(button(f)!.textContent).toContain('Remind me when Ep 10 airs');
    expect(f.nativeElement.textContent).toContain('Get an alert for every new episode. No account needed.');
  });

  it('hides without an upcoming episode', () => {
    const f = setUp();
    f.componentRef.setInput('episode', null);
    f.detectChanges();
    expect(button(f)).toBeNull();
  });

  it('offers guests Google, Apple/Outlook and phone', () => {
    const f = setUp();
    button(f)!.click();
    f.detectChanges();
    const items = menuItems();
    expect(items.map((i) => i.querySelector('.item-title')?.textContent?.trim())).toEqual([
      'Google Calendar',
      'Apple or Outlook calendar',
      'Phone notifications',
    ]);
    expect(items[2].querySelector('.item-sub')!.textContent!.trim()).toBe('No account needed');
    // Styled panel with a heading naming the episode
    const panel = document.querySelector('.remind-menu')!;
    expect(panel).not.toBeNull();
    expect(panel.querySelector('.menu-heading')!.textContent).toContain('Remind me about Ep 10');
    // Tests build with the production environment: api.animelivecountdown.com
    const feed = environment.apiUrl.replace(/^https?:\/\//, '') + 'calendar/anime/5.ics';
    expect(feed).toMatch(/^[a-z0-9.:-]+\/api\/calendar\/anime\/5\.ics$/);
    expect(items[0].getAttribute('href')).toBe('https://calendar.google.com/calendar/render?cid=webcal://' + feed);
    expect(items[1].getAttribute('href')).toBe('webcal://' + feed);
    expect(analytics.track).toHaveBeenCalledWith('reminder_open', { media_id: 5, signed_in: false });
  });

  it('marks the show as set once a guest subscribes', () => {
    const f = setUp();
    button(f)!.click();
    f.detectChanges();
    const apple = menuItems()[1];
    apple.addEventListener('click', (e) => e.preventDefault()); // don't follow webcal:// in the test browser
    apple.click();
    f.detectChanges();
    expect(button(f)!.textContent).toContain('Reminder set ✓');
    expect(analytics.track).toHaveBeenCalledWith('calendar_subscribe', { media_id: 5, calendar: 'apple_outlook' });
  });

  it('phoneOptionOpensReminderDialog', () => {
    const f = setUp();
    button(f)!.click();
    f.detectChanges();
    guestPush.hasDevice.and.returnValue(true); // saving in the dialog registered this browser
    menuItems()[2].click();
    expect(reminderDialog.open).toHaveBeenCalledWith({ mediaId: 5, title: 'T', nextEpisode: 10 });
    // EMPTY completes at once, like a closed dialog: the guest's reminders are re-read
    expect(guestPush.loadReminders).toHaveBeenCalled();
  });

  it('guestReminderShowsReminderSet', () => {
    const f = setUp({ guestReminderFor: 5 });
    expect(button(f)!.textContent).toContain('Reminder set ✓');
    expect(guestPush.loadReminders).toHaveBeenCalled();
  });

  it('opens the reminder dialog for signed-in users', () => {
    const f = setUp({ signedIn: true });
    button(f)!.click();
    expect(reminderDialog.open).toHaveBeenCalledWith({ mediaId: 5, title: 'T', nextEpisode: 10 });
    expect(f.nativeElement.textContent).toContain('Get a notification when each new episode airs.');
  });

  it('shows a signed-in user their existing reminder', () => {
    TestBed.resetTestingModule();
    const f = setUp({ signedIn: true });
    reminders.get.and.returnValue(of({} as never));
    f.componentRef.setInput('mediaId', 6);
    f.detectChanges();
    TestBed.tick();
    f.detectChanges();
    expect(button(f)!.textContent).toContain('Reminder set ✓');
  });

  it('renders on the server without touching storage or the API', () => {
    const getItem = spyOn(Storage.prototype, 'getItem').and.callThrough();
    const f = setUp({ platform: 'server' });
    expect(button(f)!.textContent).toContain('Remind me when Ep 10 airs');
    expect(getItem).not.toHaveBeenCalledWith(CALENDAR_SUBS_KEY);
    expect(reminders.get).not.toHaveBeenCalled();
    expect(guestPush.loadReminders).not.toHaveBeenCalled();
  });
});
