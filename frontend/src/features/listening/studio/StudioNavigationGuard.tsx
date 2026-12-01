
import { useContext } from 'react';
import type { RefObject } from 'react';
import { UNSAFE_DataRouterStateContext, useBeforeUnload, useBlocker } from 'react-router-dom';
import { ConfirmDialog } from '@/components/molecules/ConfirmDialog';

type GuardProps = { dirty: boolean; allowNavigation: RefObject<boolean> };

function InternalGuard({ dirty, allowNavigation }: GuardProps) {
  const blocker = useBlocker(({ currentLocation, nextLocation }) =>
    dirty && !allowNavigation.current && currentLocation.pathname !== nextLocation.pathname
  );
  return <ConfirmDialog isOpen={blocker.state === 'blocked'} onClose={() => blocker.reset?.()}
    onConfirm={() => blocker.proceed?.()} title="Rời khỏi trình soạn bài?"
    description="Thay đổi chưa lưu sẽ bị mất nếu bạn rời khỏi trang."
    confirmText="Rời khỏi trang" cancelText="Ở lại soạn bài" variant="destructive" />;
}

export function StudioNavigationGuard({ dirty, allowNavigation }: GuardProps) {
  const dataRouter = useContext(UNSAFE_DataRouterStateContext);
  useBeforeUnload((event) => {
    if (dirty && !allowNavigation.current) {
      event.preventDefault();
      event.returnValue = '';
    }
  });
  return dataRouter ? <InternalGuard dirty={dirty} allowNavigation={allowNavigation} /> : null;
}
