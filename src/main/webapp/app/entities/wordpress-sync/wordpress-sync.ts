import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { FontAwesomeModule } from '@fortawesome/angular-fontawesome';
import { TranslatePipe } from '@ngx-translate/core';
import dayjs from 'dayjs/esm';
import { finalize } from 'rxjs';

import { AlertError } from 'app/shared/alert';
import { TranslateDirective } from 'app/shared/language';

import { PostAction, SyncStatus, WordPressSyncService } from './wordpress-sync.service';

/** Hỏi lại trạng thái mỗi chừng ấy mili giây khi đang chạy. */
export const POLL_MS = 2000;

/**
 * Sửa tay (2026-12-02): trang "Đồng bộ WordPress": một nút chạy, theo dõi tiến độ, xem kết quả.
 * Quy tắc an toàn ở backend (WordPressPostSyncService): bài mới thì thêm; bài đã có chỉ cập nhật khi WordPress sửa sau hệ
 * thống mới; danh mục, thẻ chỉ thêm mới. Kết quả chỉ giữ trong bộ nhớ backend: khởi động lại backend là mất.
 */
@Component({
  selector: 'jhi-wordpress-sync',
  templateUrl: './wordpress-sync.html',
  imports: [FontAwesomeModule, TranslatePipe, TranslateDirective, AlertError, RouterLink],
})
export class WordPressSync implements OnInit {
  readonly status = signal<SyncStatus | null>(null);
  readonly starting = signal(false);
  readonly actionFilter = signal<PostAction | null>(null);

  readonly running = computed(() => this.status()?.state === 'RUNNING');
  readonly finished = computed(() => {
    const state = this.status()?.state;
    return state === 'DONE' || state === 'FAILED';
  });
  readonly changes = computed(() => {
    const filter = this.actionFilter();
    const changes = this.status()?.changes ?? [];
    return filter ? changes.filter(change => change.action === filter) : changes;
  });

  private readonly service = inject(WordPressSyncService);
  private timer: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.stopPolling());
  }

  ngOnInit(): void {
    this.refresh();
  }

  run(): void {
    if (this.running() || this.starting()) {
      return;
    }
    this.starting.set(true);
    this.actionFilter.set(null);
    this.service
      .start()
      .pipe(finalize(() => this.starting.set(false)))
      .subscribe({
        next: status => this.show(status),
        // 409: người khác vừa bấm chạy; theo dõi job đó
        error: (err: HttpErrorResponse) => (err.status === 409 && err.error ? this.show(err.error as SyncStatus) : this.refresh()),
      });
  }

  refresh(): void {
    this.service.status().subscribe(status => this.show(status));
  }

  setFilter(action: PostAction | null): void {
    this.actionFilter.set(this.actionFilter() === action ? null : action);
  }

  time(value: string | null | undefined): string {
    return value ? dayjs(value).format('HH:mm DD/MM/YYYY') : '';
  }

  private show(status: SyncStatus): void {
    this.status.set(status);
    this.stopPolling();
    if (status.state === 'RUNNING') {
      this.timer = setTimeout(() => this.refresh(), POLL_MS);
    }
  }

  private stopPolling(): void {
    if (this.timer) {
      clearTimeout(this.timer);
      this.timer = null;
    }
  }
}
