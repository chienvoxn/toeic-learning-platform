import { ConfirmDialog } from '@/components/molecules/ConfirmDialog';

export type ConfirmedCatalogAction = 'archive' | 'delete';

export function CatalogLifecycleDialog({ action, title, isPending, onClose, onConfirm }: {
  action?: ConfirmedCatalogAction;
  title?: string;
  isPending: boolean;
  onClose: () => void;
  onConfirm: () => void;
}) {
  const isDelete = action === 'delete';
  return (
    <ConfirmDialog
      isOpen={Boolean(action)}
      title={isDelete ? 'Xác nhận xóa bài nghe' : 'Xác nhận lưu trữ bài nghe'}
      description={isDelete
        ? `Bài nghe “${title}” và bản chép lời sẽ bị xóa. Thao tác này không thể hoàn tác.`
        : `Bài nghe “${title}” sẽ ẩn khỏi thư viện công khai cho đến khi bạn khôi phục.`}
      confirmText={isDelete ? 'Xóa bài nghe' : 'Lưu trữ bài nghe'}
      variant={isDelete ? 'destructive' : 'primary'}
      isLoading={isPending}
      onClose={onClose}
      onConfirm={onConfirm}
    />
  );
}
