import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { getVocabularyDecks, getLearnerVocabularyProgress, getReviewHistory } from '@/api/vocabulary';
import { DeckSummaryView, LearnerVocabularyProgressView, ReviewHistoryPageView, ReviewRating } from '@/types/vocabulary';
import { useAuth } from '@/features/auth/AuthContext';
import { Card } from '@/components/atoms/Card';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Progress } from '@/components/atoms/Progress';
import { SkeletonLoader } from '@/components/atoms/SkeletonLoader';
import { Alert } from '@/components/molecules/Alert';
import { EmptyState } from '@/components/molecules/EmptyState';
import { MetricCard } from '@/components/molecules/MetricCard';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import {
  Layers,
  Sparkles,
  BookOpen,
  Clock,
  History,
  RotateCcw,
  CheckCircle2,
  RefreshCw,
  TrendingUp,
  BrainCircuit,
  Eye,
  GraduationCap,
  Play,
} from 'lucide-react';

function formatRatingBadge(rating: ReviewRating) {
  switch (rating) {
    case 'AGAIN':
      return <Badge variant="destructive">Again (Học lại)</Badge>;
    case 'HARD':
      return <Badge variant="warning">Hard (Khó)</Badge>;
    case 'GOOD':
      return <Badge variant="default">Good (Tốt)</Badge>;
    case 'EASY':
      return <Badge variant="success">Easy (Dễ)</Badge>;
    default:
      return <Badge variant="outline">{rating}</Badge>;
  }
}

function formatUtcTimestamp(isoString?: string | null): string {
  if (!isoString) return '—';
  const d = new Date(isoString);
  if (Number.isNaN(d.getTime())) return '—';
  return `${d.toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' })} · ${d.toLocaleDateString('vi-VN')}`;
}

export function VocabularyLibraryPage() {
  const { user } = useAuth();
  const navigate = useNavigate();
  const [historyPage, setHistoryPage] = useState<number>(0);

  // 1. Fetch Learner Progress
  const {
    data: progress,
    isLoading: isProgressLoading,
    isError: isProgressError,
    refetch: refetchProgress,
  } = useQuery<LearnerVocabularyProgressView>({
    queryKey: ['vocabulary-progress', user?.userId],
    queryFn: getLearnerVocabularyProgress,
    staleTime: 1000 * 30,
  });

  // 2. Fetch Decks
  const {
    data: decks = [],
    isLoading: isDecksLoading,
    isError: isDecksError,
    refetch: refetchDecks,
  } = useQuery<DeckSummaryView[]>({
    queryKey: ['vocabulary-decks', user?.userId],
    queryFn: getVocabularyDecks,
    staleTime: 1000 * 60,
  });

  // 3. Fetch History
  const {
    data: historyData,
    isLoading: isHistoryLoading,
    isError: isHistoryError,
    refetch: refetchHistory,
  } = useQuery<ReviewHistoryPageView>({
    queryKey: ['vocabulary-history', user?.userId, historyPage],
    queryFn: () => getReviewHistory(historyPage, 10),
    staleTime: 1000 * 30,
  });

  const dueCount = progress?.dueNowCards ?? 0;
  const newCount = progress?.newCards ?? 0;
  const reviewedToday = progress?.reviewedTodayCards ?? 0;

  return (
    <div className="space-y-8" data-testid="vocabulary-library-page">
      {/* 1. Header Banner */}
      <PageHeroBanner
        badgeText="Không gian học từ vựng TOEIC"
        title="Thư viện từ vựng Flashcards"
        description="Ứng dụng thuật toán Spaced Repetition (SM2-TOEIC-v1) tính toán chu kỳ lặp lại ngắt quãng thông minh, giúp bạn ghi nhớ từ vựng kinh doanh và công sở nhanh gấp 3 lần và duy trì trí nhớ dài hạn."
        actions={
          <div className="flex flex-wrap items-center gap-3">
            <Button
              variant="primary"
              size="lg"
              className="gap-2"
              onClick={() => navigate('/learner/vocabulary/study')}
            >
              <BrainCircuit className="h-5 w-5 fill-current" /> Ôn tập ngay ({dueCount} đến hạn)
            </Button>
          </div>
        }
      />

      {/* Global Error Banner if API fails */}
      {(isProgressError || isDecksError) && (
        <Alert type="error" title="Không thể đồng bộ dữ liệu từ vựng">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
            <span>Đã xảy ra lỗi khi kết nối với Vocabulary Service. Vui lòng thử lại.</span>
            <Button
              variant="outline"
              size="sm"
              className="shrink-0 gap-1.5"
              onClick={() => {
                refetchProgress();
                refetchDecks();
                refetchHistory();
              }}
            >
              <RefreshCw className="h-3.5 w-3.5" /> Thử lại
            </Button>
          </div>
        </Alert>
      )}

      {/* 2. Daily Review Hero Card */}
      <Card className="p-6 bg-surface border-2 border-border shadow-hard">
        <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-6">
          <div className="space-y-2">
            <div className="flex items-center gap-2">
              <Badge variant="default" className="gap-1.5">
                <Sparkles className="h-3.5 w-3.5" /> Mục tiêu hôm nay
              </Badge>
              <span className="text-xs font-semibold text-ink-muted">Chu kỳ ôn tập tự động</span>
            </div>
            <h2 className="text-xl sm:text-2xl font-black text-foreground">
              {dueCount > 0
                ? `Bạn có ${dueCount} thẻ từ vựng cần ôn tập ngay!`
                : newCount > 0
                  ? `Không có thẻ đến hạn. Bạn có ${newCount} thẻ từ mới sẵn sàng học!`
                  : 'Tuyệt vời! Bạn đã hoàn thành toàn bộ mục tiêu ôn tập hiện tại.'}
            </h2>
            <p className="text-sm text-ink-muted">
              Đã ôn luyện thành công <strong className="text-foreground">{reviewedToday} thẻ</strong> trong ngày hôm nay.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-3 shrink-0">
            <Button
              variant="primary"
              size="lg"
              className="gap-2"
              onClick={() => navigate('/learner/vocabulary/study')}
              disabled={isProgressLoading}
            >
              <Play className="h-4 w-4" /> Bắt đầu ôn tập (Batch 20 thẻ)
            </Button>
          </div>
        </div>
      </Card>

      {/* 3. Learning Metrics Strip */}
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-6 gap-4">
        <MetricCard
          title="Tổng số từ vựng"
          icon={Layers}
          colorScheme="blue"
          isLoading={isProgressLoading}
          value={progress ? progress.totalCards : '—'}
        >
          <p className="text-[11px] font-medium text-ink-muted">5 bộ đề TOEIC chuẩn hóa</p>
        </MetricCard>

        <MetricCard
          title="Từ mới chưa học"
          icon={BookOpen}
          colorScheme="amber"
          isLoading={isProgressLoading}
          value={progress ? progress.newCards : '—'}
        >
          <p className="text-[11px] font-medium text-ink-muted">Sẵn sàng nạp vào bộ nhớ</p>
        </MetricCard>

        <MetricCard
          title="Đang ghi nhớ"
          icon={Clock}
          colorScheme="indigo"
          isLoading={isProgressLoading}
          value={progress ? progress.learningCards : '—'}
        >
          <p className="text-[11px] font-medium text-ink-muted">Giai đoạn học bước đầu (1-2 lượt)</p>
        </MetricCard>

        <MetricCard
          title="Đang ôn định kỳ"
          icon={RotateCcw}
          colorScheme="amber"
          isLoading={isProgressLoading}
          value={progress ? progress.reviewCards : '—'}
        >
          <p className="text-[11px] font-medium text-ink-muted">Lịch ôn lặp lại ngắt quãng</p>
        </MetricCard>

        <MetricCard
          title="Ghi nhớ dài hạn"
          icon={CheckCircle2}
          colorScheme="emerald"
          isLoading={isProgressLoading}
          value={progress ? progress.longTermCards : '—'}
        >
          <p className="text-[11px] font-medium text-ink-muted">Khoảng cách ôn &gt;= 21 ngày</p>
        </MetricCard>

        <MetricCard
          title="Tỷ lệ nhớ tự đánh giá"
          icon={TrendingUp}
          colorScheme="blue"
          isLoading={isProgressLoading}
          value={
            progress?.recallRatingRatePercent != null
              ? `${progress.recallRatingRatePercent}%`
              : '—'
          }
        >
          <p className="text-[11px] font-medium text-ink-muted">Dựa trên đánh giá Good/Easy</p>
        </MetricCard>
      </div>

      {/* 4. Vocabulary Decks Grid */}
      <div className="space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2">
          <div>
            <h3 className="text-xl font-black text-foreground flex items-center gap-2">
              <GraduationCap className="h-5 w-5 text-primary-dark" /> Bộ từ vựng theo chủ đề TOEIC
            </h3>
            <p className="text-sm text-ink-muted">
              Chọn chủ đề bạn muốn tập trung ôn luyện hoặc luyện tập tự do
            </p>
          </div>
        </div>

        {isDecksLoading ? (
          <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-5">
            {[1, 2, 3, 4, 5].map((i) => (
              <Card key={i} className="p-6 space-y-4">
                <SkeletonLoader className="h-4 w-1/3" />
                <SkeletonLoader className="h-6 w-2/3" />
                <SkeletonLoader className="h-12 w-full" />
                <SkeletonLoader className="h-10 w-full" />
              </Card>
            ))}
          </div>
        ) : decks.length === 0 ? (
          <EmptyState
            title="Chưa có bộ từ vựng nào"
            description="Hệ thống đang chuẩn bị dữ liệu từ vựng mới. Vui lòng quay lại sau."
          />
        ) : (
          <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-5">
            {decks.map((deck) => {
              const masteredPercent = deck.totalCards > 0
                ? Math.round((deck.longTermCards / deck.totalCards) * 100)
                : 0;

              return (
                <Card
                  key={deck.deckId}
                  className="p-6 bg-surface border-2 border-border flex flex-col justify-between hover:shadow-hard transition-shadow"
                >
                  <div className="space-y-4">
                    <div className="flex items-center justify-between gap-2">
                      <Badge variant="outline" className="font-mono text-xs">
                        {deck.category}
                      </Badge>
                      <Badge variant="default" className="font-bold text-xs">
                        CEFR {deck.cefrLevel}
                      </Badge>
                    </div>

                    <div>
                      <h4 className="text-lg font-bold text-foreground hover:text-primary-dark transition-colors">
                        <Link to={`/learner/vocabulary/decks/${deck.deckId}`}>{deck.title}</Link>
                      </h4>
                      <p className="text-sm text-ink-muted line-clamp-2 mt-1">{deck.description}</p>
                    </div>

                    {/* Progress details */}
                    <div className="space-y-2 pt-2 border-t border-border/60">
                      <div className="flex justify-between text-xs font-semibold text-ink-muted">
                        <span>Ghi nhớ dài hạn:</span>
                        <span className="font-mono font-bold text-foreground">
                          {deck.longTermCards}/{deck.totalCards} ({masteredPercent}%)
                        </span>
                      </div>
                      <Progress value={masteredPercent} className="h-2" aria-label={`Tiến độ ${deck.title}`} />

                      <div className="grid grid-cols-3 gap-2 pt-2 text-center text-xs">
                        <div className="p-2 rounded bg-background border border-border/40">
                          <span className="block text-[10px] text-ink-muted uppercase font-bold">Từ mới</span>
                          <span className="font-mono font-bold text-foreground">{deck.newCards}</span>
                        </div>
                        <div className="p-2 rounded bg-background border border-border/40">
                          <span className="block text-[10px] text-ink-muted uppercase font-bold">Đến hạn</span>
                          <span className="font-mono font-bold text-error">{deck.dueNowCards}</span>
                        </div>
                        <div className="p-2 rounded bg-background border border-border/40">
                          <span className="block text-[10px] text-ink-muted uppercase font-bold">Ôn tập</span>
                          <span className="font-mono font-bold text-foreground">{deck.reviewCards}</span>
                        </div>
                      </div>
                    </div>
                  </div>

                  {/* Actions */}
                  <div className="flex items-center gap-2 pt-5 mt-4 border-t border-border">
                    <Button
                      variant="outline"
                      size="sm"
                      className="flex-1 gap-1"
                      onClick={() => navigate(`/learner/vocabulary/decks/${deck.deckId}`)}
                    >
                      <Eye className="h-3.5 w-3.5" /> Chi tiết
                    </Button>
                    <Button
                      variant="primary"
                      size="sm"
                      className="flex-1 gap-1"
                      onClick={() => navigate(`/learner/vocabulary/study?deckId=${deck.deckId}`)}
                    >
                      <BrainCircuit className="h-3.5 w-3.5" /> Học ngay
                    </Button>
                  </div>
                </Card>
              );
            })}
          </div>
        )}
      </div>

      {/* 5. Review History Section */}
      <Card className="p-6 bg-surface border-2 border-border space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <History className="h-5 w-5 text-ink-muted" />
            <h3 className="text-lg font-bold text-foreground">Lịch sử đánh giá gần đây</h3>
          </div>
          <span className="text-xs font-semibold text-ink-muted">
            {historyData ? `Tổng số ${historyData.total} lượt đánh giá` : 'Đang tải...'}
          </span>
        </div>

        {isHistoryLoading ? (
          <div className="space-y-2">
            {[1, 2, 3, 4].map((i) => (
              <SkeletonLoader key={i} className="h-12 w-full" />
            ))}
          </div>
        ) : isHistoryError ? (
          <Alert type="warning" title="Không thể tải lịch sử đánh giá">
            Vui lòng thử lại sau.
          </Alert>
        ) : !historyData || historyData.items.length === 0 ? (
          <EmptyState
            title="Chưa có lượt ôn tập nào"
            description="Hãy bắt đầu một phiên học flashcard để hệ thống ghi nhận lịch sử và kích hoạt thuật toán lặp lại ngắt quãng."
          />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm border-collapse">
              <thead>
                <tr className="border-b-2 border-border text-xs uppercase font-bold text-ink-muted bg-background/50">
                  <th className="py-2.5 px-3">Từ vựng</th>
                  <th className="py-2.5 px-3">Chủ đề</th>
                  <th className="py-2.5 px-3">Đánh giá</th>
                  <th className="py-2.5 px-3">Chu kỳ ôn</th>
                  <th className="py-2.5 px-3">Thời điểm đánh giá</th>
                  <th className="py-2.5 px-3">Hạn ôn kế tiếp</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border/60">
                {historyData.items.map((item) => (
                  <tr key={item.reviewId} className="hover:bg-background/80 transition-colors">
                    <td className="py-2.5 px-3 font-bold text-foreground">{item.englishWord}</td>
                    <td className="py-2.5 px-3 text-xs text-ink-muted">{item.deckTitle}</td>
                    <td className="py-2.5 px-3">{formatRatingBadge(item.rating)}</td>
                    <td className="py-2.5 px-3 font-mono text-xs">
                      {item.previousIntervalDays}d &rarr;{' '}
                      <strong className="text-foreground">{item.newIntervalDays}d</strong>
                    </td>
                    <td className="py-2.5 px-3 text-xs text-ink-muted">
                      {formatUtcTimestamp(item.reviewedAt)}
                    </td>
                    <td className="py-2.5 px-3 text-xs font-semibold text-foreground">
                      {formatUtcTimestamp(item.dueAt)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>

            {/* Pagination Controls */}
            {historyData.total > 10 && (
              <div className="flex items-center justify-between pt-4 mt-2 border-t border-border">
                <Button
                  variant="outline"
                  size="sm"
                  disabled={historyPage === 0}
                  onClick={() => setHistoryPage((p) => Math.max(0, p - 1))}
                >
                  Trang trước
                </Button>
                <span className="text-xs font-bold text-ink-muted">
                  Trang {historyPage + 1} / {Math.ceil(historyData.total / 10)}
                </span>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={(historyPage + 1) * 10 >= historyData.total}
                  onClick={() => setHistoryPage((p) => p + 1)}
                >
                  Trang sau
                </Button>
              </div>
            )}
          </div>
        )}
      </Card>
    </div>
  );
}
