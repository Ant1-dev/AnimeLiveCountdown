import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { MatMenuModule } from '@angular/material/menu';
import { environment } from '../../../environments/environment';
import { AuthService } from '../../auth/auth.service';
import { SignInComponent } from '../../header/sign-in/sign-in.component';
import { AnalyticsService } from '../../services/analytics.service';
import { CalendarSubsStore } from '../../services/calendar-subs.store';
import { ReminderDialogService } from '../../services/notifications/reminder-dialog.service';
import { ReminderService } from '../../services/notifications/reminder.service';
import { IconComponent } from '../../shared-components/icon/icon.component';
import { injectIsBrowser } from '../../shared/platform';

/** The show's calendar feed without the scheme, e.g. "api.animelivecountdown.com/api/calendar/anime/5.ics". */
function feedAddress(mediaId: number): string {
  return environment.apiUrl.replace(/^https?:\/\//, '') + `calendar/anime/${mediaId}.ics`;
}

/**
 * The page's main call to action under the countdown. Signed-out visitors get a calendar
 * subscription for the show (no account needed) or a sign-in prompt; signed-in users get the
 * reminder dialog (push / Discord).
 */
@Component({
  selector: 'app-remind-me',
  imports: [MatMenuModule, IconComponent],
  templateUrl: './remind-me.component.html',
  styleUrl: './remind-me.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RemindMeComponent {
  mediaId = input.required<number>();
  title = input.required<string>();
  episode = input<number | null | undefined>();

  private auth = inject(AuthService);
  private reminders = inject(ReminderService);
  private reminderDialog = inject(ReminderDialogService);
  private dialog = inject(MatDialog);
  private analytics = inject(AnalyticsService);
  private calendarSubs = inject(CalendarSubsStore);
  private isBrowser = injectIsBrowser();

  protected signedIn = this.auth.isAuthenticated;
  private hasReminder = signal(false);
  private subscribedHere = signal(0); // bumps when a guest subscribes, so isSet re-reads the store

  protected isSet = computed(() => {
    this.subscribedHere();
    return this.signedIn() ? this.hasReminder() : this.calendarSubs.has(this.mediaId());
  });
  protected label = computed(() => (this.isSet() ? 'Reminder set ✓' : `Remind me when Ep ${this.episode()} airs`));
  protected webcalUrl = computed(() => 'webcal://' + feedAddress(this.mediaId()));
  protected googleUrl = computed(() => 'https://calendar.google.com/calendar/render?cid=' + this.webcalUrl());

  constructor() {
    // A signed-in user's existing reminder for this show
    effect(() => {
      const id = this.mediaId();
      if (!this.isBrowser || !this.signedIn()) return;
      untracked(() => this.loadReminder(id));
    });
  }

  protected openReminder(): void {
    this.trackOpen();
    const id = this.mediaId();
    this.reminderDialog
      .open({ mediaId: id, title: this.title(), nextEpisode: this.episode() })
      .subscribe({ complete: () => this.loadReminder(id) });
  }

  protected trackOpen(): void {
    this.analytics.track('reminder_open', { media_id: this.mediaId(), signed_in: this.signedIn() });
  }

  protected subscribed(calendar: 'google' | 'apple_outlook'): void {
    this.calendarSubs.add(this.mediaId());
    this.subscribedHere.update((n) => n + 1);
    this.analytics.track('calendar_subscribe', { media_id: this.mediaId(), calendar });
  }

  protected signIn(): void {
    this.analytics.track('sign_in_prompt', { source: 'reminder_menu' });
    this.dialog.open(SignInComponent, { panelClass: 'sign-in-panel' });
  }

  private loadReminder(id: number): void {
    this.reminders.get(id).subscribe({
      next: (reminder) => this.hasReminder.set(reminder !== null),
      error: () => this.hasReminder.set(false),
    });
  }
}
