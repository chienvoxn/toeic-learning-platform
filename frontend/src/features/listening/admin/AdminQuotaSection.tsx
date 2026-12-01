import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { adminGetUserUsage, adminUpdateUserQuota } from '@/api/listening';
import { Button } from '@/components/atoms/Button';
import { getListeningErrorMessage } from '@/features/listening/errors';
import { UpdateUserQuotaRequest, UserUsageResponse } from '@/types/listening';
import { bytesToMbInput, formatBytes, isValidUuid } from './formatters';

interface QuotaFormState {
  maxVideos: string;
  clearMaxVideos: boolean;
  maxFileMb: string;
  clearMaxFileBytes: boolean;
  maxTotalMb: string;
  clearMaxTotalBytes: boolean;
}

function initFormFromUsage(data: UserUsageResponse): QuotaFormState {
  return {
    maxVideos:
      data.overrides.maxVideos !== null ? String(data.overrides.maxVideos) : '',
    clearMaxVideos: false,
    maxFileMb: bytesToMbInput(data.overrides.maxFileBytes),
    clearMaxFileBytes: false,
    maxTotalMb: bytesToMbInput(data.overrides.maxTotalBytes),
    clearMaxTotalBytes: false,
  };
}

export function AdminQuotaSection() {
  const [userIdInput, setUserIdInput] = useState('');
  const [lookupError, setLookupError] = useState<string | null>(null);
  const [usageData, setUsageData] = useState<UserUsageResponse | null>(null);
  const [form, setForm] = useState<QuotaFormState>({
    maxVideos: '',
    clearMaxVideos: false,
    maxFileMb: '',
    clearMaxFileBytes: false,
    maxTotalMb: '',
    clearMaxTotalBytes: false,
  });
  const [formError, setFormError] = useState<string | null>(null);
  const [saveMessage, setSaveMessage] = useState<string | null>(null);

  const lookupMutation = useMutation({
    mutationFn: (userId: string) => adminGetUserUsage(userId),
    onSuccess: (data) => {
      setUsageData(data);
      setForm(initFormFromUsage(data));
      setLookupError(null);
      setFormError(null);
      setSaveMessage(null);
    },
    onError: (err) => {
      setLookupError(getListeningErrorMessage(err));
    },
  });

  const updateMutation = useMutation({
    mutationFn: ({
      userId,
      body,
    }: {
      userId: string;
      body: UpdateUserQuotaRequest;
    }) => adminUpdateUserQuota(userId, body),
    onSuccess: (updated) => {
      setUsageData(updated);
      setForm(initFormFromUsage(updated));
      setFormError(null);
      setSaveMessage('Đã cập nhật hạn mức người dùng.');
    },
    onError: (err) => {
      setFormError(getListeningErrorMessage(err));
      setSaveMessage(null);
    },
  });

  const handleLookup = (e: React.FormEvent) => {
    e.preventDefault();
    const trimmed = userIdInput.trim();
    if (!isValidUuid(trimmed)) {
      setLookupError('Mã người dùng phải đúng định dạng UUID.');
      return;
    }
    setLookupError(null);
    lookupMutation.mutate(trimmed);
  };

  const handleSave = (e: React.FormEvent) => {
    e.preventDefault();
    if (!usageData) {
      return;
    }

    const payload: UpdateUserQuotaRequest = {};
    const orig = usageData.overrides;

    if (form.clearMaxVideos) {
      if (orig.maxVideos !== null) {
        payload.maxVideos = null;
      }
    } else if (form.maxVideos.trim() !== '') {
      const parsed = Number(form.maxVideos.trim());
      if (!Number.isInteger(parsed) || parsed < 0) {
        setFormError('Số video tối đa phải là số nguyên không âm.');
        return;
      }
      if (parsed !== orig.maxVideos) {
        payload.maxVideos = parsed;
      }
    }

    if (form.clearMaxFileBytes) {
      if (orig.maxFileBytes !== null) {
        payload.maxFileBytes = null;
      }
    } else if (
      form.maxFileMb.trim() !== '' &&
      form.maxFileMb.trim() !== bytesToMbInput(orig.maxFileBytes)
    ) {
      const mb = Number(form.maxFileMb.trim());
      if (!Number.isFinite(mb) || mb <= 0) {
        setFormError('Dung lượng tối đa mỗi tệp (MB) phải lớn hơn 0.');
        return;
      }
      const bytes = Math.round(mb * 1024 * 1024);
      if (bytes <= 0) {
        setFormError('Dung lượng tối đa mỗi tệp phải lớn hơn 0 byte.');
        return;
      }
      if (bytes !== orig.maxFileBytes) {
        payload.maxFileBytes = bytes;
      }
    }

    if (form.clearMaxTotalBytes) {
      if (orig.maxTotalBytes !== null) {
        payload.maxTotalBytes = null;
      }
    } else if (
      form.maxTotalMb.trim() !== '' &&
      form.maxTotalMb.trim() !== bytesToMbInput(orig.maxTotalBytes)
    ) {
      const mb = Number(form.maxTotalMb.trim());
      if (!Number.isFinite(mb) || mb <= 0) {
        setFormError('Tổng dung lượng tối đa (MB) phải lớn hơn 0.');
        return;
      }
      const bytes = Math.round(mb * 1024 * 1024);
      if (bytes <= 0) {
        setFormError('Tổng dung lượng tối đa phải lớn hơn 0 byte.');
        return;
      }
      if (bytes !== orig.maxTotalBytes) {
        payload.maxTotalBytes = bytes;
      }
    }

    if (Object.keys(payload).length === 0) {
      setFormError('Chưa có thay đổi nào để lưu.');
      return;
    }

    setFormError(null);
    setSaveMessage(null);
    updateMutation.mutate({ userId: usageData.userId, body: payload });
  };

  return (
    <section aria-label="Hạn mức người dùng" className="space-y-4">
      <form
        onSubmit={handleLookup}
        className="flex flex-col gap-3 rounded-md border-2 border-border bg-surface p-4 sm:flex-row sm:items-end"
      >
        <div className="flex-1">
          <label
            htmlFor="quota-user-id"
            className="block text-xs font-bold text-ink-muted"
          >
            Mã người dùng (UUID)
          </label>
          <input
            id="quota-user-id"
            type="text"
            value={userIdInput}
            onChange={(e) => setUserIdInput(e.target.value)}
            placeholder="Nhập UUID người dùng cần tra cứu..."
            className="mt-1 w-full rounded-sm border border-border bg-background px-3 py-2 text-sm text-foreground"
          />
        </div>
        <Button
          type="submit"
          variant="primary"
          size="sm"
          disabled={lookupMutation.isPending}
        >
          {lookupMutation.isPending ? 'Đang tra cứu...' : 'Tra cứu'}
        </Button>
      </form>

      {lookupError && (
        <p
          role="alert"
          className="rounded-md border border-destructive bg-destructive/10 px-4 py-3 text-sm font-semibold text-destructive"
        >
          {lookupError}
        </p>
      )}

      {usageData && (
        <div className="space-y-4">
          <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
            <div className="rounded-md border-2 border-border bg-surface p-4">
              <h3 className="text-xs font-bold uppercase text-ink-muted">
                Mức sử dụng hiện tại
              </h3>
              <p className="mt-2 text-sm text-foreground">
                Số video: <strong>{usageData.usage.videoCount}</strong>
              </p>
              <p className="mt-1 text-sm text-foreground">
                Dung lượng đã dùng:{' '}
                <strong>{formatBytes(usageData.usage.usedBytes)}</strong>
              </p>
            </div>

            <div className="rounded-md border-2 border-border bg-surface p-4">
              <h3 className="text-xs font-bold uppercase text-ink-muted">
                Hạn mức hiệu lực — LEARNER
              </h3>
              <p className="mt-2 text-sm text-foreground">
                Tối đa video:{' '}
                <strong>{usageData.effectiveLimits.LEARNER.maxVideos}</strong>
              </p>
              <p className="mt-1 text-sm text-foreground">
                Tối đa mỗi tệp:{' '}
                <strong>
                  {formatBytes(usageData.effectiveLimits.LEARNER.maxFileBytes)}
                </strong>
              </p>
              <p className="mt-1 text-sm text-foreground">
                Tổng dung lượng:{' '}
                <strong>
                  {formatBytes(usageData.effectiveLimits.LEARNER.maxTotalBytes)}
                </strong>
              </p>
            </div>

            <div className="rounded-md border-2 border-border bg-surface p-4">
              <h3 className="text-xs font-bold uppercase text-ink-muted">
                Hạn mức hiệu lực — TEACHER
              </h3>
              <p className="mt-2 text-sm text-foreground">
                Tối đa video:{' '}
                <strong>{usageData.effectiveLimits.TEACHER.maxVideos}</strong>
              </p>
              <p className="mt-1 text-sm text-foreground">
                Tối đa mỗi tệp:{' '}
                <strong>
                  {formatBytes(usageData.effectiveLimits.TEACHER.maxFileBytes)}
                </strong>
              </p>
              <p className="mt-1 text-sm text-foreground">
                Tổng dung lượng:{' '}
                <strong>
                  {formatBytes(usageData.effectiveLimits.TEACHER.maxTotalBytes)}
                </strong>
              </p>
            </div>
          </div>

          <form
            onSubmit={handleSave}
            className="space-y-4 rounded-md border-2 border-border bg-surface p-4"
          >
            <h3 className="text-base font-extrabold text-foreground">
              Ghi đè hạn mức người dùng
            </h3>

            <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
              <div>
                <div className="flex items-center justify-between">
                  <label
                    htmlFor="override-max-videos"
                    className="text-xs font-bold text-foreground"
                  >
                    Số video tối đa
                  </label>
                  <button
                    type="button"
                    onClick={() =>
                      setForm((prev) => ({
                        ...prev,
                        maxVideos: '',
                        clearMaxVideos: true,
                      }))
                    }
                    className="text-xs font-semibold text-link underline"
                  >
                    Xóa ghi đè
                  </button>
                </div>
                <p className="mt-0.5 text-xs text-ink-muted">
                  Hiện tại:{' '}
                  {usageData.overrides.maxVideos !== null
                    ? usageData.overrides.maxVideos
                    : 'Mặc định'}
                </p>
                <input
                  id="override-max-videos"
                  type="number"
                  min={0}
                  step={1}
                  value={form.maxVideos}
                  onChange={(e) =>
                    setForm((prev) => ({
                      ...prev,
                      maxVideos: e.target.value,
                      clearMaxVideos: false,
                    }))
                  }
                  placeholder={
                    form.clearMaxVideos ? 'Sẽ xóa ghi đè (Mặc định)' : 'Mặc định'
                  }
                  className="mt-1 w-full rounded-sm border border-border bg-background px-3 py-2 text-sm text-foreground"
                />
              </div>

              <div>
                <div className="flex items-center justify-between">
                  <label
                    htmlFor="override-max-file-mb"
                    className="text-xs font-bold text-foreground"
                  >
                    Dung lượng mỗi tệp (MB)
                  </label>
                  <button
                    type="button"
                    onClick={() =>
                      setForm((prev) => ({
                        ...prev,
                        maxFileMb: '',
                        clearMaxFileBytes: true,
                      }))
                    }
                    className="text-xs font-semibold text-link underline"
                  >
                    Xóa ghi đè
                  </button>
                </div>
                <p className="mt-0.5 text-xs text-ink-muted">
                  Hiện tại:{' '}
                  {usageData.overrides.maxFileBytes !== null
                    ? formatBytes(usageData.overrides.maxFileBytes)
                    : 'Mặc định'}
                </p>
                <input
                  id="override-max-file-mb"
                  type="number"
                  min={0.01}
                  step="any"
                  value={form.maxFileMb}
                  onChange={(e) =>
                    setForm((prev) => ({
                      ...prev,
                      maxFileMb: e.target.value,
                      clearMaxFileBytes: false,
                    }))
                  }
                  placeholder={
                    form.clearMaxFileBytes ? 'Sẽ xóa ghi đè (Mặc định)' : 'Mặc định'
                  }
                  className="mt-1 w-full rounded-sm border border-border bg-background px-3 py-2 text-sm text-foreground"
                />
              </div>

              <div>
                <div className="flex items-center justify-between">
                  <label
                    htmlFor="override-max-total-mb"
                    className="text-xs font-bold text-foreground"
                  >
                    Tổng dung lượng (MB)
                  </label>
                  <button
                    type="button"
                    onClick={() =>
                      setForm((prev) => ({
                        ...prev,
                        maxTotalMb: '',
                        clearMaxTotalBytes: true,
                      }))
                    }
                    className="text-xs font-semibold text-link underline"
                  >
                    Xóa ghi đè
                  </button>
                </div>
                <p className="mt-0.5 text-xs text-ink-muted">
                  Hiện tại:{' '}
                  {usageData.overrides.maxTotalBytes !== null
                    ? formatBytes(usageData.overrides.maxTotalBytes)
                    : 'Mặc định'}
                </p>
                <input
                  id="override-max-total-mb"
                  type="number"
                  min={0.01}
                  step="any"
                  value={form.maxTotalMb}
                  onChange={(e) =>
                    setForm((prev) => ({
                      ...prev,
                      maxTotalMb: e.target.value,
                      clearMaxTotalBytes: false,
                    }))
                  }
                  placeholder={
                    form.clearMaxTotalBytes ? 'Sẽ xóa ghi đè (Mặc định)' : 'Mặc định'
                  }
                  className="mt-1 w-full rounded-sm border border-border bg-background px-3 py-2 text-sm text-foreground"
                />
              </div>
            </div>

            {formError && (
              <p role="alert" className="text-sm font-semibold text-destructive">
                {formError}
              </p>
            )}

            {saveMessage && (
              <p role="status" className="text-sm font-semibold text-foreground">
                {saveMessage}
              </p>
            )}

            <div className="flex justify-end">
              <Button
                type="submit"
                variant="primary"
                size="sm"
                disabled={updateMutation.isPending}
              >
                {updateMutation.isPending ? 'Đang lưu...' : 'Lưu hạn mức'}
              </Button>
            </div>
          </form>
        </div>
      )}
    </section>
  );
}
