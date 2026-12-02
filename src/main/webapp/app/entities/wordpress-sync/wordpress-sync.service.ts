import { HttpClient } from '@angular/common/http';
import { Service, inject } from '@angular/core';

import { Observable } from 'rxjs';

import { serverApiUrl } from 'app/config';

export type SyncState = 'IDLE' | 'RUNNING' | 'DONE' | 'FAILED';
export type PostAction = 'CREATED' | 'UPDATED' | 'UNCHANGED' | 'KEPT_LOCAL';

/** Một bài được thêm, cập nhật, hoặc giữ bản hệ thống mới. */
export interface PostChange {
  wpId: number;
  id: number | null;
  title: string | null;
  action: PostAction;
  wordPressModified: string | null;
  localUpdated: string | null;
}

/** GET/POST /api/admin/wordpress/sync-posts (WordPressPostSyncService.SyncStatus). */
export interface SyncStatus {
  state: SyncState;
  phase: string | null;
  categoriesCreated: number;
  categoriesExisting: number;
  tagsCreated: number;
  tagsExisting: number;
  postsCreated: number;
  postsUpdated: number;
  postsUnchanged: number;
  postsKeptLocal: number;
  postsTotalInWordPress: number;
  postsOnlyInProject: number;
  changes: PostChange[];
  changesTruncated: boolean;
  startedAt: string | null;
  finishedAt: string | null;
  error: string | null;
}

/** Sửa tay (2026-12-02): đồng bộ bài viết, danh mục, thẻ từ WordPress cũ (chỉ ROLE_ADMIN). */
@Service()
export class WordPressSyncService {
  private readonly http = inject(HttpClient);
  private readonly resourceUrl = `${serverApiUrl}api/admin/wordpress/sync-posts`;

  status(): Observable<SyncStatus> {
    return this.http.get<SyncStatus>(this.resourceUrl);
  }

  /** 202 khi bắt đầu; 409 kèm trạng thái job đang chạy. */
  start(): Observable<SyncStatus> {
    return this.http.post<SyncStatus>(this.resourceUrl, null);
  }
}
