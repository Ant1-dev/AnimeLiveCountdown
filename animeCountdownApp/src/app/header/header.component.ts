import { Component, inject, signal, ChangeDetectionStrategy } from '@angular/core';
import { SearchbarComponent } from './searchbar/searchbar.component';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { SelectButtonModule } from 'primeng/selectbutton';
import { ReactiveFormsModule } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import { MatDialog } from '@angular/material/dialog';
import { SignInComponent } from './sign-in/sign-in.component';
import { AuthService } from '../auth/auth.service';
import { FollowingService } from '../services/following.service';
import { ProfileDropdownComponent } from "./profile-dropdown/profile-dropdown.component";
import { HeaderExtrasComponent } from '../theme/header-extras.component';
import { NotificationBellComponent } from './notification-bell/notification-bell.component';

@Component({
  selector: 'app-header',
  imports: [
    SearchbarComponent,
    RouterLink,
    RouterLinkActive,
    SelectButtonModule,
    ReactiveFormsModule,
    MatIcon,
    ProfileDropdownComponent,
    HeaderExtrasComponent,
    NotificationBellComponent
],
  templateUrl: './header.component.html',
  styleUrl: './header.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(document:click)': 'closeDropdownOnOutsideClick($event)'
  }
})
export class HeaderComponent {
  dropdownVisible = signal<boolean>(false);
  private dialog = inject(MatDialog);
  protected user = inject(AuthService).user;
  // Guests who follow shows get the same links; their follows are kept in the browser
  protected hasFollows = inject(FollowingService).hasFollows;

  openSignIn(): void {
    const dialogRef = this.dialog.open(SignInComponent, {
      panelClass: 'sign-in-panel',
    });
    console.log('dialog was opened');

    dialogRef.afterClosed().subscribe(() => {
      console.log('Action has been finished');
    });
  }

  closeDropdownOnOutsideClick(event: MouseEvent): void {
    if (!this.dropdownVisible()) return;

    const dropdown = document.querySelector('.profile-dropdown');
    const profileButton = document.querySelector('.profile button');

    if (dropdown && profileButton &&
        !dropdown.contains(event.target as Node) &&
        !profileButton.contains(event.target as Node)) {
      this.dropdownVisible.set(false);
    }
  }

  setVisible(): void {
    this.dropdownVisible.set(!this.dropdownVisible());
  }

  closeDropdown(): void {
    this.dropdownVisible.set(false);
  }
}
