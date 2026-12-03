import type { ImportJob, ValidationReport } from '@/types/examImport';
import { importItemMessage } from './examImportMessages';

export function ExamValidationReport({ job, report }: { job: ImportJob; report?: ValidationReport }) {
  const counts = report?.counts;
  return (
    <section aria-labelledby="exam-validation-title" className="space-y-3">
      <h2 id="exam-validation-title" className="text-lg font-semibold">Báo cáo kiểm tra gói</h2>
      <p>{counts?.errors ?? job.summary.errors} lỗi · {counts?.warnings ?? job.summary.warnings} cảnh báo</p>
      <ul>
        {Object.entries(counts?.byPart ?? job.summary.countsByPart).map(([part, count]) => (
          <li key={part}>Part {part} — {count} câu hỏi</li>
        ))}
      </ul>
      {report && (
        <>
          <p>Nguồn {report.source.name ?? report.source.sourceId} · Bản {report.source.revision} — {report.source.approved ? 'Đã duyệt' : 'Chưa duyệt'}</p>
          <p>{report.counts.quizzes} đề · {report.counts.questions} câu · {report.counts.groups} nhóm · {report.counts.missingExplanation} câu thiếu giải thích</p>
          {report.truncated && <p>Danh sách mục đã được rút gọn. Số liệu trên tính theo toàn bộ gói.</p>}
          <ul className="space-y-2">
            {report.items.map((item, index) => (
              <li key={index}>
                <strong>{item.severity === 'ERROR' ? 'Lỗi' : 'Cảnh báo'}</strong>
                {' — '}{item.sourceItemId ?? 'Cấp gói'}{item.field && ` (${item.field})`}{' — '}
                {importItemMessage(item.code)}
              </li>
            ))}
          </ul>
          {report.quarantined.length > 0 && (
            <section aria-labelledby="exam-quarantine-title">
              <h3 id="exam-quarantine-title" className="font-semibold">Mục bị cách ly</h3>
              <ul>
                {report.quarantined.map((item, index) => (
                  <li key={index}>{item.sourceItemId} — {importItemMessage(item.reason)}</li>
                ))}
              </ul>
            </section>
          )}
        </>
      )}
    </section>
  );
}
