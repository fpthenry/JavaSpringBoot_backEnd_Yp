import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FaIconLibrary } from '@fortawesome/angular-fontawesome';
import { provideTranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';

import { fontAwesomeIcons } from 'app/config/font-awesome-icons';

import { POLL_MS, WordPressSync } from './wordpress-sync';
import { SyncStatus, WordPressSyncService } from './wordpress-sync.service';

const status = (patch: Partial<SyncStatus>): SyncStatus => ({
  state: 'IDLE',
  phase: null,
  categoriesCreated: 0,
  categoriesExisting: 0,
  tagsCreated: 0,
  tagsExisting: 0,
  postsCreated: 0,
  postsUpdated: 0,
  postsUnchanged: 0,
  postsKeptLocal: 0,
  postsTotalInWordPress: 0,
  postsOnlyInProject: 0,
  changes: [],
  changesTruncated: false,
  startedAt: null,
  finishedAt: null,
  error: null,
  ...patch,
});

const DONE = status({
  state: 'DONE',
  phase: 'done',
  postsCreated: 1,
  postsUpdated: 1,
  postsKeptLocal: 1,
  postsUnchanged: 2400,
  changes: [
    { wpId: 1, id: 10, title: 'Bài mới', action: 'CREATED', wordPressModified: '2026-11-30T07:10:17Z', localUpdated: null },
    {
      wpId: 2,
      id: 11,
      title: 'Sửa trên WP',
      action: 'UPDATED',
      wordPressModified: '2026-11-29T07:00:00Z',
      localUpdated: '2026-10-05T06:00:00Z',
    },
    {
      wpId: 3,
      id: 12,
      title: 'Sửa ở đây',
      action: 'KEPT_LOCAL',
      wordPressModified: '2026-11-01T07:00:00Z',
      localUpdated: '2026-12-01T03:00:00Z',
    },
  ],
});

describe('WordPressSync (trang Đồng bộ WordPress)', () => {
  let comp: WordPressSync;
  let fixture: ComponentFixture<WordPressSync>;
  let service: WordPressSyncService;

  beforeEach(() => {
    vi.useFakeTimers();
    TestBed.configureTestingModule({
      providers: [provideTranslateService(), provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    TestBed.inject(FaIconLibrary).addIcons(...fontAwesomeIcons);
    service = TestBed.inject(WordPressSyncService);
  });

  afterEach(() => vi.useRealTimers());

  const create = (initial: SyncStatus): void => {
    vi.spyOn(service, 'status').mockReturnValue(of(initial));
    fixture = TestBed.createComponent(WordPressSync);
    comp = fixture.componentInstance;
    fixture.detectChanges();
  };

  it('shows the last result and filters the changed posts', () => {
    create(DONE);
    expect(comp.finished()).toBe(true);
    expect(comp.changes().map(change => change.wpId)).toEqual([1, 2, 3]);
    comp.setFilter('KEPT_LOCAL');
    expect(comp.changes().map(change => change.wpId)).toEqual([3]);
    comp.setFilter('KEPT_LOCAL');
    expect(comp.changes()).toHaveLength(3);
  });

  it('starts a run and polls until it finishes', () => {
    create(status({}));
    vi.spyOn(service, 'start').mockReturnValue(of(status({ state: 'RUNNING', phase: 'posts' })));
    const poll = vi.spyOn(service, 'status').mockReturnValue(of(DONE));
    poll.mockClear(); // bỏ lần đọc trạng thái khi mở trang

    comp.run();
    expect(comp.running()).toBe(true);
    vi.advanceTimersByTime(POLL_MS);

    expect(poll).toHaveBeenCalledTimes(1);
    expect(comp.status()?.state).toBe('DONE');
    vi.advanceTimersByTime(POLL_MS * 3);
    expect(poll).toHaveBeenCalledTimes(1);
  });

  it('follows the job someone else already started (409)', () => {
    create(status({}));
    const running = status({ state: 'RUNNING', phase: 'tags' });
    vi.spyOn(service, 'start').mockReturnValue(throwError(() => new HttpErrorResponse({ status: 409, error: running })));
    comp.run();
    expect(comp.status()).toEqual(running);
  });

  it('cannot start twice while running', () => {
    create(status({ state: 'RUNNING', phase: 'posts' }));
    const start = vi.spyOn(service, 'start');
    comp.run();
    expect(start).not.toHaveBeenCalled();
  });
});
