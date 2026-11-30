import { ExternalLink } from 'lucide-react';

export function YoutubeFooter() {
  return (
    <footer
      className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2 rounded-md border border-border bg-muted/60 px-4 py-3 text-xs text-ink-muted"
      aria-label="Thông tin pháp lý YouTube"
    >
      <span>
        Video được phát qua trình phát nhúng chính thức của YouTube.
      </span>
      <div className="flex flex-wrap items-center gap-4 font-bold text-foreground">
        <a
          href="https://www.youtube.com/t/terms"
          target="_blank"
          rel="noopener"
          className="inline-flex items-center gap-1 underline underline-offset-2 hover:text-primary-hover focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring rounded-sm"
        >
          Điều khoản dịch vụ YouTube
          <ExternalLink className="h-3 w-3" aria-hidden="true" />
        </a>
        <a
          href="https://policies.google.com/privacy"
          target="_blank"
          rel="noopener"
          className="inline-flex items-center gap-1 underline underline-offset-2 hover:text-primary-hover focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring rounded-sm"
        >
          Chính sách quyền riêng tư của Google
          <ExternalLink className="h-3 w-3" aria-hidden="true" />
        </a>
      </div>
    </footer>
  );
}
