import { useState } from 'react';
import { WithListeningQueryClient } from '@/features/listening/WithListeningQueryClient';
import { AdminLessonsSection } from '@/features/listening/admin/AdminLessonsSection';
import { AdminQuotaSection } from '@/features/listening/admin/AdminQuotaSection';
import { AdminStorageSection } from '@/features/listening/admin/AdminStorageSection';

type AdminTab = 'lessons' | 'quota' | 'storage';

const TABS: Array<{ id: AdminTab; label: string }> = [
  { id: 'lessons', label: 'Bài nghe' },
  { id: 'quota', label: 'Hạn mức người dùng' },
  { id: 'storage', label: 'Dung lượng lưu trữ' },
];

export function AdminListeningPage() {
  const [activeTab, setActiveTab] = useState<AdminTab>('lessons');

  return (
    <WithListeningQueryClient>
      <div className="space-y-6">
        <div>
          <h1 className="text-2xl font-extrabold text-foreground">
            Kiểm duyệt bài nghe
          </h1>
          <p className="mt-1 text-sm text-ink-muted">
            Quản lý metadata bài nghe, gỡ bài hoặc khôi phục nội dung, điều chỉnh hạn mức và theo dõi dung lượng lưu trữ.
          </p>
        </div>

        <div
          role="tablist"
          aria-label="Khu vực kiểm duyệt bài nghe"
          className="flex flex-wrap gap-2 border-b-2 border-border pb-2"
        >
          {TABS.map((tab) => {
            const isActive = activeTab === tab.id;
            return (
              <button
                key={tab.id}
                type="button"
                role="tab"
                aria-selected={isActive}
                onClick={() => setActiveTab(tab.id)}
                className={`rounded-sm border px-4 py-2 text-sm font-bold transition-colors ${
                  isActive
                    ? 'border-border bg-primary text-primary-foreground'
                    : 'border-transparent bg-surface text-foreground hover:border-border'
                }`}
              >
                {tab.label}
              </button>
            );
          })}
        </div>

        {activeTab === 'lessons' && <AdminLessonsSection />}
        {activeTab === 'quota' && <AdminQuotaSection />}
        {activeTab === 'storage' && <AdminStorageSection />}
      </div>
    </WithListeningQueryClient>
  );
}
