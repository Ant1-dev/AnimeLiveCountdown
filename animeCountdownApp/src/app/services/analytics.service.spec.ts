import { TestBed } from '@angular/core/testing';
import { AnalyticsService } from './analytics.service';

describe('AnalyticsService', () => {
  const w = window as unknown as { gtag?: unknown };
  let saved: unknown;

  beforeEach(() => (saved = w.gtag));
  afterEach(() => (w.gtag = saved));

  it('sends the event to gtag', () => {
    const gtag = jasmine.createSpy('gtag');
    w.gtag = gtag;
    TestBed.inject(AnalyticsService).track('follow', { media_id: 1, signed_in: false });
    expect(gtag).toHaveBeenCalledWith('event', 'follow', { media_id: 1, signed_in: false });
  });

  it('does nothing when gtag is missing (blocked by an ad blocker)', () => {
    delete w.gtag;
    expect(() => TestBed.inject(AnalyticsService).track('follow', { media_id: 1 })).not.toThrow();
  });

  it('never lets a gtag error break the click', () => {
    w.gtag = () => { throw new Error('boom'); };
    expect(() => TestBed.inject(AnalyticsService).track('follow')).not.toThrow();
  });
});
