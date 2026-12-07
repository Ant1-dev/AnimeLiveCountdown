import { Component, ChangeDetectionStrategy, computed, inject } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { ActivatedRoute, Router } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { map } from 'rxjs';
import { AiringSoonComponent } from '../weekly-schedule/airing-soon/airing-soon.component';
import { WeeklyScheduleComponent } from '../weekly-schedule/weekly-schedule.component';
import { MediaSkeletonComponent } from '../shared-home/media-skeleton/media-skeleton.component';
import { SeasonPopComponent } from '../weekly-schedule/season-pop/season-pop.component';
import { ContinueWatchingComponent } from '../../shared-components/continue-watching/continue-watching.component';
import { MostHypedComponent } from '../most-hyped/most-hyped.component';
import { AuthService } from '../../auth/auth.service';
import { FollowingService } from '../../services/following.service';
import { MyServicesToggleComponent } from '../../shared-components/my-services-toggle/my-services-toggle.component';

export type ScheduleView = 'mine' | 'all';
const VIEW_STORAGE_KEY = 'alc.scheduleView';

/**
 * The home page body: "All shows" for everyone, or "My Schedule" for signed-in visitors who pick it.
 *
 * The server never knows who is signed in, so it always renders "All shows" (what crawlers see).
 * Signed-out visitors hydrate that HTML as-is. For a returning signed-in visitor the browser picks a
 * different @if branch, and Angular replaces the server-rendered branch with it.
 */
@Component({
  selector: 'app-home-feed',
  imports: [AiringSoonComponent, WeeklyScheduleComponent, MediaSkeletonComponent, SeasonPopComponent,
    ContinueWatchingComponent, NgTemplateOutlet, MostHypedComponent, MyServicesToggleComponent],
  templateUrl: './home-feed.component.html',
  styleUrl: './home-feed.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HomeFeedComponent {
  private auth = inject(AuthService);
  private route = inject(ActivatedRoute);
  private router = inject(Router);

  private following = inject(FollowingService);

  protected signedIn = this.auth.isAuthenticated;
  /** Signed in, or a guest who follows at least one show (kept in their browser). */
  protected canPickView = computed(() => this.signedIn() || this.following.hasFollows());
  private viewParam = toSignal(this.route.queryParamMap.pipe(map((params) => params.get('view'))), {
    initialValue: null,
  });
  /** The view the visitor asked for: the URL first, then their saved choice. Null means the default. */
  private requestedView = computed<ScheduleView | null>(() => {
    const param = this.viewParam();
    return param === 'mine' || param === 'all' ? param : readSavedView();
  });
  // Only a visitor who chose "My shows" waits for their follows to load (so "All shows" doesn't flash
  // before it); everyone else gets "All shows" straight away, matching the server-rendered page (no
  // skeleton swap, no layout shift).
  protected sessionChecked = computed(
    () => this.requestedView() !== 'mine' || this.following.loaded() || this.following.loadError()
  );

  /**
   * All shows by default, so nobody lands on an empty "My shows". Visitors who pick "My shows" keep
   * it (saved in the browser and carried in the URL) while they have shows to put in it.
   */
  protected view = computed<ScheduleView>(() => {
    if (!this.canPickView()) return 'all';
    return this.requestedView() ?? 'all';
  });

  setView(view: ScheduleView): void {
    saveView(view);
    this.router.navigate([], { queryParams: { view }, queryParamsHandling: 'merge', replaceUrl: true });
  }
}

function readSavedView(): ScheduleView | null {
  try {
    const saved = localStorage.getItem(VIEW_STORAGE_KEY);
    return saved === 'mine' || saved === 'all' ? saved : null;
  } catch {
    return null;
  }
}

function saveView(view: ScheduleView): void {
  try {
    localStorage.setItem(VIEW_STORAGE_KEY, view);
  } catch {
    // Storage unavailable (private mode, blocked site data, server render); the URL still carries the choice
  }
}
