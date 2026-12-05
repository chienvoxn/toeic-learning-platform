
import { Link } from 'react-router-dom';
import { Button } from '@/components/atoms/Button';
import { ConfirmDialog } from '@/components/molecules/ConfirmDialog';
import { useAuth } from '@/features/auth/AuthContext';
import { catalogActionLinkClass } from '@/features/listening/catalog/CatalogLessonCard';

export function StudioPublishActions({
  title, draft, dirty, ready, disabled, busy, published, confirmOpen, onPreview, onOpenConfirm, onCloseConfirm, onPublish,
}: {
  title: string;
  draft: boolean;
  dirty: boolean;
  ready: boolean;
  disabled: boolean;
  busy: boolean;
  published: boolean;
  confirmOpen: boolean;
  onPreview: () => void;
  onOpenConfirm: () => void;
  onCloseConfirm: () => void;
  onPublish: () => void;
}) {
  const { isAuthenticated, user } = useAuth();
  const catalogHref = (isAuthenticated ?? Boolean(user))
    ? '/learner/listening?tab=catalog'
    : '/listening';

  return (
    <div className="space-y-3 rounded-lg border-2 border-border bg-surface p-4 shadow-brutal-sm">
      <div className="flex flex-wrap gap-3">
        <Button type="button" variant="outline" disabled={disabled} onClick={onPreview}>Xem trước như học viên</Button>
        {draft && <Button type="button" disabled={disabled || dirty || !ready}
          aria-describedby={dirty || !ready ? 'studio-publish-help' : undefined} onClick={onOpenConfirm}>
          Xuất bản
        </Button>}
      </div>
      {draft && (dirty || !ready) && <p id="studio-publish-help" className="text-sm text-ink-muted">
        {dirty ? 'Hãy lưu các thay đổi trước khi xuất bản.'
          : 'Cần có tiêu đề, chủ đề, trình độ, nguồn video hợp lệ và xác nhận quyền sử dụng.'}
      </p>}
      {published && <div className="space-y-2">
        <p role="status" className="text-sm font-extrabold">Đã xuất bản</p>
        <div className="flex flex-wrap gap-2">
          <Link className={catalogActionLinkClass} to={catalogHref}>Mở thư viện bài nghe</Link>
          <Link className={catalogActionLinkClass} to="/teacher/listening">Quản lý bài nghe</Link>
        </div>
      </div>}
      <ConfirmDialog isOpen={confirmOpen} onClose={onCloseConfirm} onConfirm={onPublish} isLoading={busy}
        title="Xác nhận xuất bản bài nghe"
        description={`Bài nghe “${title}” sẽ xuất hiện trong thư viện để học viên truy cập.`}
        confirmText="Xuất bản bài nghe" />
    </div>
  );
}
