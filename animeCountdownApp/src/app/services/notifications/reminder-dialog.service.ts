import { inject, Injectable } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Observable } from 'rxjs';
import { AuthService } from '../../auth/auth.service';
import { ReminderDialogComponent, ReminderDialogData } from '../../shared-components/reminder-dialog/reminder-dialog.component';

/** Opens the reminder dialog for a show; signed-out visitors get it in no-account (phone only) mode. */
@Injectable({ providedIn: 'root' })
export class ReminderDialogService {
  private dialog = inject(MatDialog);
  private auth = inject(AuthService);

  /** Emits and completes when the reminder dialog closes. */
  open(data: ReminderDialogData): Observable<unknown> {
    const guest = !this.auth.user();
    return this.dialog
      .open(ReminderDialogComponent, {
        data: guest ? { ...data, guest: true } : data,
        width: 'min(440px, calc(100vw - 32px))',
        autoFocus: 'dialog',
      })
      .afterClosed();
  }
}
