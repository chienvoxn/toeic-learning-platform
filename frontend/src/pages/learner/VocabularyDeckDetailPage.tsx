import { useParams, useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { getVocabularyDeckDetail } from '@/api/vocabulary';
import { DeckDetailView, CardLearningState } from '@/types/vocabulary';
import { useAuth } from '@/features/auth/AuthContext';
import { Card } from '@/components/atoms/Card';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { Progress } from '@/components/atoms/Progress';
import { SkeletonLoader } from '@/components/atoms/SkeletonLoader';
import { EmptyState } from '@/components/molecules/EmptyState';
import { MetricCard } from '@/components/molecules/MetricCard';
import { PageHeroBanner } from '@/components/organisms/PageHeroBanner';
import {
  ArrowLeft,
  BrainCircuit,
  Eye,
  Layers,
  BookOpen,
  Clock,
  RotateCcw,
  CheckCircle2,
  Calendar,
} from 'lucide-react';

function formatStateBadge(state: CardLearningState) {
  switch (state) {
    case 'NEW':
      return <Badge variant="outline">Mới (Chưa học)</Badge>;
    case 'LEARNING':
      return <Badge variant="warning">Đang học bước đầu</Badge>;
    case 'REVIEW':
      return <Badge variant="default">Đang ôn định kỳ</Badge>;
    case 'RELEARNING':
      return <Badge variant="destructive">Học lại (Quên)</Badge>;
    default:
      return <Badge variant="outline">{state}</Badge>;
  }
}

function formatUtcTimestamp(isoString?: string | null): string {
  if (!isoString) return 'Chưa học';
  const d = new Date(isoString);
  if (Number.isNaN(d.getTime())) return 'Chưa học';
  return `${d.toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' })} · ${d.toLocaleDateString('vi-VN')}`;
}

export function VocabularyDeckDetailPage() {
  const { deckId } = useParams<{ deckId: string }>();
  const { user } = useAuth();
  const navigate = useNavigate();

  const {
    data: detail,
    isLoading,
    isError,
  } = useQuery<DeckDetailView>({
    queryKey: ['vocabulary-deck-detail', user?.userId, deckId],
    queryFn: () => getVocabularyDeckDetail(deckId || ''),
    enabled: Boolean(deckId),
  });

  if (isLoading) {
    return (
      <div className="space-y-6" data-testid="vocabulary-deck-detail-loading">
        <SkeletonLoader className="h-40 w-full" />
        <div className="grid grid-cols-2 md:grid-cols-4 gap-4">
          {[1, 2, 3, 4].map((i) => (
            <SkeletonLoader key={i} className="h-24" />
          ))}
        </div>
        <SkeletonLoader className="h-96 w-full" />
      </div>
    );
  }

  if (isError || !detail || !detail.deck) {
    return (
      <div className="space-y-6" data-testid="vocabulary-deck-detail-notfound">
        <Button variant="outline" size="sm" className="gap-2" onClick={() => navigate('/learner/vocabulary')}>
          <ArrowLeft className="h-4 w-4" /> Quay lại thư viện từ vựng
        </Button>
        <EmptyState
          title="Không tìm thấy bộ từ vựng"
          description="Bộ từ vựng này không tồn tại hoặc chưa được xuất bản công khai. Vui lòng kiểm tra lại."
          actionText="Về danh sách từ vựng"
          onAction={() => navigate('/learner/vocabulary')}
        />
      </div>
    );
  }

  const { deck, cards } = detail;
  const longTermRatio = deck.totalCards > 0
    ? Math.round((deck.longTermCards / deck.totalCards) * 100)
    : 0;

  return (
    <div className="space-y-8" data-testid="vocabulary-deck-detail-page">
      {/* Back button */}
      <div>
        <Button
          variant="outline"
          size="sm"
          className="gap-2"
          onClick={() => navigate('/learner/vocabulary')}
        >
          <ArrowLeft className="h-4 w-4" /> Thư viện từ vựng
        </Button>
      </div>

      {/* Hero Header */}
      <PageHeroBanner
        badgeText={`CHỦ ĐỀ: ${deck.category} · CEFR ${deck.cefrLevel}`}
        title={deck.title}
        description={deck.description}
        actions={
          <div className="flex flex-wrap items-center gap-3">
            <Button
              variant="primary"
              size="lg"
              className="gap-2"
              onClick={() => navigate(`/learner/vocabulary/study?deckId=${deck.deckId}`)}
            >
              <BrainCircuit className="h-5 w-5 fill-current" /> Bắt đầu học bộ thẻ này
            </Button>
            <Button
              variant="outline"
              size="lg"
              className="gap-2"
              onClick={() => navigate(`/learner/vocabulary/preview/${deck.deckId}`)}
            >
              <Eye className="h-5 w-5" /> Luyện tập tự do
            </Button>
          </div>
        }
      />

      {/* Progress & State Counters */}
      <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-6 gap-4">
        <MetricCard
          title="Tổng số từ"
          icon={Layers}
          colorScheme="blue"
          value={deck.totalCards}
        />
        <MetricCard
          title="Từ mới"
          icon={BookOpen}
          colorScheme="amber"
          value={deck.newCards}
        />
        <MetricCard
          title="Đến hạn ôn"
          icon={Clock}
          colorScheme="amber"
          value={deck.dueNowCards}
        />
        <MetricCard
          title="Đang học"
          icon={RotateCcw}
          colorScheme="indigo"
          value={deck.learningCards}
        />
        <MetricCard
          title="Đang ôn định kỳ"
          icon={Calendar}
          colorScheme="blue"
          value={deck.reviewCards}
        />
        <MetricCard
          title="Nhớ dài hạn (>=7d)"
          icon={CheckCircle2}
          colorScheme="emerald"
          value={deck.longTermCards}
        />
      </div>

      {/* Long-term Retention Progress Bar Card */}
      <Card className="p-6 bg-surface border-2 border-border shadow-hard">
        <div className="space-y-3">
          <div className="flex items-center justify-between">
            <span className="text-sm font-bold text-foreground">
              Tiến độ ghi nhớ dài hạn (Chu kỳ ôn tập &ge; 7 ngày)
            </span>
            <span className="font-mono font-bold text-foreground">
              {deck.longTermCards} / {deck.totalCards} từ ({longTermRatio}%)
            </span>
          </div>
          <Progress value={longTermRatio} className="h-3" aria-label="Tiến độ ghi nhớ dài hạn" />
          <p className="text-xs text-ink-muted">
            Một từ vựng được công nhận ghi nhớ bền vững khi đạt trạng thái REVIEW và chu kỳ lặp lại ngắt quãng &ge; 7 ngày.
          </p>
        </div>
      </Card>

      {/* Ordered Flashcards List Table */}
      <Card className="p-6 bg-surface border-2 border-border space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div>
            <h3 className="text-lg font-bold text-foreground">
              Danh sách từ vựng trong bộ đề ({cards.length} từ)
            </h3>
            <p className="text-xs text-ink-muted">
              Sắp xếp theo thứ tự tối ưu hóa lộ trình học
            </p>
          </div>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm border-collapse">
            <thead>
              <tr className="border-b-2 border-border text-xs uppercase font-bold text-ink-muted bg-background/50">
                <th className="py-2.5 px-3 w-12 text-center">#</th>
                <th className="py-2.5 px-3">Từ vựng & Phát âm</th>
                <th className="py-2.5 px-3">Nghĩa tiếng Việt</th>
                <th className="py-2.5 px-3">Trạng thái học</th>
                <th className="py-2.5 px-3">Lịch ôn kế tiếp</th>
                <th className="py-2.5 px-3 text-right">Chu kỳ / Lặp lại</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-border/60">
              {cards.map((card) => (
                <tr key={card.cardId} className="hover:bg-background/80 transition-colors">
                  <td className="py-3 px-3 text-center font-mono text-xs text-ink-muted">
                    {card.position}
                  </td>
                  <td className="py-3 px-3">
                    <div className="font-bold text-base text-foreground flex items-baseline gap-2">
                      <span>{card.englishWord}</span>
                      <span className="font-serif italic text-xs font-normal text-ink-muted">
                        /{card.ipa}/
                      </span>
                    </div>
                    <span className="text-xs font-semibold text-primary-dark">
                      ({card.partOfSpeech})
                    </span>
                  </td>
                  <td className="py-3 px-3">
                    <p className="font-semibold text-foreground">{card.vietnameseMeaning}</p>
                    <p className="text-xs text-ink-muted italic line-clamp-1 mt-0.5">
                      "{card.exampleSentenceEn}"
                    </p>
                  </td>
                  <td className="py-3 px-3">
                    {formatStateBadge(card.state)}
                  </td>
                  <td className="py-3 px-3 text-xs">
                    {formatUtcTimestamp(card.dueAt)}
                  </td>
                  <td className="py-3 px-3 text-right font-mono text-xs">
                    <span className="font-bold text-foreground">{card.intervalDays}d</span>
                    <span className="text-ink-muted"> · {card.repetitions}x</span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>
    </div>
  );
}
