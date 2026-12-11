import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatSnackBar } from '@angular/material/snack-bar';
import { firstValueFrom } from 'rxjs';
import { LEAD_TIME_OPTIONS, NotificationConfig, RELEASE_TYPE_OPTIONS, ReleaseType, Reminder } from '../../models/notification.model';
import { ReleasesView } from '../../models/release.model';
import { ReleaseService } from '../../services/release.service';
import { NotificationService } from '../../services/notifications/notification.service';
import { PushService } from '../../services/notifications/push.service';
import { ReminderService } from '../../services/notifications/reminder.service';
import { PwaInstallService } from '../../services/notifications/pwa-install.service';
import { GuestPushService } from '../../services/notifications/guest-push.service';
import { FollowingService } from '../../services/following.service';
import { AnalyticsService } from '../../services/analytics.service';

export interface ReminderDialogData {
  mediaId: number;
  title: string;
  nextEpisode?: number | null;
  /** Signed out: phone (push) reminder only, stored for this browser without an account. */
  guest?: boolean;
}

const GUEST_PUSH_ERRORS: Record<string, string> = {
  denied: "Notifications are blocked for this site. Allow them in your browser's site settings, then save again.",
  off: 'Allow notifications when your browser asks, then save again.',
  unsupported: "This browser can't show notifications. Try Chrome, Edge or Firefox, or Safari on a Mac.",
  unavailable: "Phone notifications aren't available right now. Try again later.",
};

/** Set, change or remove the reminder for one show. */
@Component({
  selector: 'app-reminder-dialog',
  imports: [MatDialogModule, FormsModule, RouterLink, DatePipe],
  templateUrl: './reminder-dialog.component.html',
  styleUrl: './reminder-dialog.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ReminderDialogComponent implements OnInit {
  protected data = inject<ReminderDialogData>(MAT_DIALOG_DATA);
  private dialogRef = inject(MatDialogRef<ReminderDialogComponent>);
  private reminders = inject(ReminderService);
  private notifications = inject(NotificationService);
  private releaseService = inject(ReleaseService);
  private snackBar = inject(MatSnackBar);
  protected push = inject(PushService);
  protected install = inject(PwaInstallService);
  private guestPush = inject(GuestPushService);
  private following = inject(FollowingService);
  private analytics = inject(AnalyticsService);
  protected readonly guest = !!this.data.guest;

  protected readonly leadOptions = LEAD_TIME_OPTIONS;
  protected loading = signal(true);
  protected saving = signal(false);
  protected error = signal('');
  protected config = signal<NotificationConfig | null>(null);
  protected existing = signal<Reminder | null>(null);
  protected discordWebhookSet = signal(false);

  protected releases = signal<ReleasesView | null>(null);
  protected releaseType = signal<ReleaseType>('JAPAN');
  /** The release type of the reminder being edited, signed in or not. */
  private existingType = computed(() =>
    this.guest ? this.guestPush.reminders().find((r) => r.mediaId === this.data.mediaId)?.releaseType : this.existing()?.releaseType
  );
  protected hasReminder = computed(() => this.existingType() !== undefined);

  /** Japan always; sub and dub only when AnimeSchedule has times for this show (or already chosen). */
  protected typeOptions = computed(() => {
    const view = this.releases();
    return RELEASE_TYPE_OPTIONS.map((option) => {
      const release = option.type === 'JAPAN' ? undefined : view?.enabled ? view.releases[option.type] : undefined;
      const available = option.type === 'JAPAN' || !!release;
      let note = '';
      if (!available) {
        note = view?.enabled
          ? `No ${option.type === 'SUB' ? 'sub' : 'dub'} times for this show yet`
          : 'Sub and dub times aren’t available right now';
      }
      const at = release ? release.delayedUntil ?? release.releaseAt : null;
      return { ...option, release, at, available, note, disabled: !available && this.existingType() !== option.type };
    });
  });

  protected leadMinutes = signal(0);
  protected pushChosen = signal(true);
  protected discordChosen = signal(false);

  protected pushAvailable = computed(() => !!this.config()?.pushEnabled && this.push.supported);
  protected pushBlocked = computed(() => this.push.state() === 'denied');

  async ngOnInit(): Promise<void> {
    if (this.guest) {
      await this.initGuest();
      return;
    }
    try {
      const [config, existing, releases] = await Promise.all([
        firstValueFrom(this.notifications.config()),
        firstValueFrom(this.reminders.get(this.data.mediaId)),
        firstValueFrom(this.releaseService.get(this.data.mediaId)),
      ]);
      this.config.set(config);
      this.existing.set(existing);
      this.releases.set(releases);
      if (config.discordEnabled) {
        const settings = await firstValueFrom(this.reminders.settings());
        this.discordWebhookSet.set(settings.discordWebhookSet);
      }
      await this.push.refreshState();
      if (existing) {
        this.leadMinutes.set(existing.leadMinutes);
        this.releaseType.set(existing.releaseType ?? 'JAPAN');
        this.pushChosen.set(existing.push);
        this.discordChosen.set(existing.discord && this.discordWebhookSet());
      } else {
        this.pushChosen.set(this.pushAvailable() && !this.pushBlocked());
      }
    } catch {
      this.error.set("Couldn't load your reminder settings. Try again in a moment.");
    } finally {
      this.loading.set(false);
    }
  }

  private async initGuest(): Promise<void> {
    try {
      const [config, releases] = await Promise.all([
        firstValueFrom(this.notifications.config()),
        firstValueFrom(this.releaseService.get(this.data.mediaId)),
        this.guestPush.loadReminders(),
      ]);
      this.config.set(config);
      this.releases.set(releases);
      await this.push.refreshState();
      const existing = this.guestPush.reminders().find((r) => r.mediaId === this.data.mediaId);
      if (existing) {
        this.leadMinutes.set(existing.leadMinutes);
        this.releaseType.set(existing.releaseType);
      }
    } catch {
      this.error.set("Couldn't load your reminder. Try again in a moment.");
    } finally {
      this.loading.set(false);
    }
  }

  async save(): Promise<void> {
    if (this.guest) {
      await this.saveGuest();
      return;
    }
    this.saving.set(true);
    this.error.set('');
    let pushNote = '';
    try {
      if (this.pushChosen() && this.pushAvailable() && this.push.state() !== 'on') {
        const state = await this.push.enable().catch(() => 'off' as const);
        if (state !== 'on') {
          pushNote = state === 'denied'
            ? ' Browser notifications are blocked, so it will only show in the bell.'
            : ' Browser notifications are off, so it will only show in the bell.';
        }
      }
      await firstValueFrom(this.reminders.save(this.data.mediaId, {
        leadMinutes: Number(this.leadMinutes()),
        push: this.pushChosen(),
        discord: this.discordChosen(),
        releaseType: this.releaseType(),
      }));
      if (this.pushChosen() && !pushNote) {
        this.analytics.track('push_reminder_set', { media_id: this.data.mediaId, signed_in: true });
      }
      this.snackBar.open(`Reminder set for ${this.data.title}.${pushNote}`, 'Close', { duration: pushNote ? 6000 : 3000 });
      this.dialogRef.close(true);
    } catch {
      this.error.set("Couldn't save the reminder. Try again in a moment.");
    } finally {
      this.saving.set(false);
    }
  }

  /** No account: the browser must allow notifications, or nothing is saved. */
  private async saveGuest(): Promise<void> {
    this.saving.set(true);
    this.error.set('');
    try {
      // Always (re)register: it also refreshes this browser's push address with the API
      const state = await this.push.enable().catch(() => 'off' as const);
      if (state !== 'on') {
        this.error.set(GUEST_PUSH_ERRORS[state] ?? GUEST_PUSH_ERRORS['off']);
        return;
      }
      await this.guestPush.save(this.data.mediaId, {
        leadMinutes: Number(this.leadMinutes()),
        releaseType: this.releaseType(),
      });
      if (!this.following.isFollowing(this.data.mediaId)) {
        // Following is a bonus here; the reminder is already saved
        await firstValueFrom(this.following.follow(this.data.mediaId)).catch(() => undefined);
      }
      this.analytics.track('push_reminder_set', { media_id: this.data.mediaId, signed_in: false });
      this.snackBar.open(`Reminder set for ${this.data.title}.`, 'Close', { duration: 3000 });
      this.dialogRef.close(true);
    } catch {
      this.error.set("Couldn't save the reminder. Try again in a moment.");
    } finally {
      this.saving.set(false);
    }
  }

  async remove(): Promise<void> {
    this.saving.set(true);
    try {
      if (this.guest) {
        await this.guestPush.remove(this.data.mediaId);
        this.snackBar.open(`Reminder for ${this.data.title} removed.`, 'Close', { duration: 4000 });
        this.dialogRef.close(false);
        return;
      }
      await firstValueFrom(this.reminders.remove(this.data.mediaId));
      this.snackBar.open(`Reminder for ${this.data.title} removed. The show stays in your favorites.`, 'Close', { duration: 4000 });
      this.dialogRef.close(false);
    } catch {
      this.error.set("Couldn't remove the reminder. Try again in a moment.");
    } finally {
      this.saving.set(false);
    }
  }
}
