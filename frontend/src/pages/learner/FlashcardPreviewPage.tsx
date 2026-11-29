import { useState, useEffect } from 'react';
import { useParams, useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { getVocabularyDeckDetail } from '@/api/vocabulary';
import { DeckDetailView, FlashcardDetailView } from '@/types/vocabulary';
import { useAuth } from '@/features/auth/AuthContext';
import { Card } from '@/components/atoms/Card';
import { Badge } from '@/components/atoms/Badge';
import { Button } from '@/components/atoms/Button';
import { SkeletonLoader } from '@/components/atoms/SkeletonLoader';
import { EmptyState } from '@/components/molecules/EmptyState';
import {
  ArrowLeft,
  ChevronLeft,
  ChevronRight,
  Eye,
  EyeOff,
  Lightbulb,
  BookOpen,
} from 'lucide-react';

export function FlashcardPreviewPage() {
  const { deckId } = useParams<{ deckId: string }>();
  const navigate = useNavigate();
  const { user } = useAuth();

  const [currentIndex, setCurrentIndex] = useState<number>(0);
  const [isFlipped, setIsFlipped] = useState<boolean>(false);

  // Reset index and flipped state whenever deckId changes
  useEffect(() => {
    setCurrentIndex(0);
    setIsFlipped(false);
  }, [deckId]);

  const {
    data: detail,
    isLoading,
    isError,
  } = useQuery<DeckDetailView>({
    queryKey: ['vocabulary-deck-preview', user?.userId, deckId],
    queryFn: () => getVocabularyDeckDetail(deckId || ''),
    enabled: Boolean(deckId),
  });

  if (isLoading) {
    return (
      <div className="max-w-2xl mx-auto py-12 space-y-6" data-testid="flashcard-preview-loading">
        <SkeletonLoader className="h-10 w-48" />
        <SkeletonLoader className="h-96 w-full rounded-lg" />
      </div>
    );
  }

  if (isError || !detail || !detail.cards || detail.cards.length === 0) {
    return (
      <div className="max-w-2xl mx-auto py-12 space-y-6" data-testid="flashcard-preview-notfound">
        <Button variant="outline" size="sm" onClick={() => navigate('/learner/vocabulary')}>
          <ArrowLeft className="h-4 w-4 mr-2" /> Về thư viện từ vựng
        </Button>
        <EmptyState
          title="Không tìm thấy thẻ từ vựng"
          description="Bộ từ vựng này không tồn tại hoặc không có thẻ nào."
          actionText="Quay lại thư viện"
          onAction={() => navigate('/learner/vocabulary')}
        />
      </div>
    );
  }

  const { deck, cards } = detail;
  // Ensure safeIndex is strictly bounded within cards array
  const safeIndex = Math.min(currentIndex, cards.length - 1);
  const currentCard: FlashcardDetailView = cards[safeIndex];

  const handleNext = () => {
    setIsFlipped(false);
    setCurrentIndex((i) => (i + 1 < cards.length ? i + 1 : 0));
  };

  const handlePrev = () => {
    setIsFlipped(false);
    setCurrentIndex((i) => (i - 1 >= 0 ? i - 1 : cards.length - 1));
  };

  return (
    <div className="max-w-2xl mx-auto py-6 space-y-6" data-testid="flashcard-preview-page">
      {/* Top Bar Navigation */}
      <div className="flex items-center justify-between gap-4">
        <Button
          variant="outline"
          size="sm"
          className="gap-1.5"
          onClick={() => navigate(`/learner/vocabulary/decks/${deck.deckId}`)}
        >
          <ArrowLeft className="h-4 w-4" /> Chi tiết bộ đề
        </Button>

        <div className="flex items-center gap-2">
          <Badge variant="outline" className="text-xs font-mono">
            {deck.title}
          </Badge>
          <Badge variant="secondary" className="text-xs font-bold">
            Luyện tập tự do
          </Badge>
        </div>
      </div>

      {/* Safety Non-Mutating Banner */}
      <div className="p-3.5 rounded-lg bg-secondary/15 border-2 border-secondary/40 flex items-center justify-between gap-3 text-xs text-foreground">
        <span className="font-semibold flex items-center gap-2">
          <BookOpen className="h-4 w-4 text-secondary-dark shrink-0" />
          Chế độ luyện tập tự do — Không ghi nhận điểm số & không thay đổi lịch ôn tập SRS
        </span>
        <span className="font-mono font-bold shrink-0">
          {currentIndex + 1} / {cards.length}
        </span>
      </div>

      {/* Flashcard Canvas */}
      <Card
        className="p-8 sm:p-12 bg-surface border-2 border-border shadow-hard min-h-[360px] flex flex-col justify-between cursor-pointer select-none hover:border-primary transition-colors"
        onClick={() => setIsFlipped((f) => !f)}
        data-testid="preview-card-canvas"
      >
        {!isFlipped ? (
          /* Front Face */
          <div className="space-y-6 text-center my-auto">
            <span className="text-xs font-bold uppercase tracking-widest text-ink-muted block">
              {deck.category}
            </span>
            <h1 className="text-4xl sm:text-5xl font-black text-foreground tracking-tight">
              {currentCard.englishWord}
            </h1>
            <div className="flex items-center justify-center gap-3">
              <span className="font-serif text-xl italic text-ink-muted">
                /{currentCard.ipa}/
              </span>
              <Badge variant="default" className="text-xs font-bold">
                {currentCard.partOfSpeech}
              </Badge>
            </div>
            <div className="pt-6">
              <span className="inline-flex items-center gap-1.5 text-xs font-bold text-ink-muted">
                <Eye className="h-4 w-4" /> Nhấp vào thẻ hoặc nút bên dưới để lật mặt sau
              </span>
            </div>
          </div>
        ) : (
          /* Back Face */
          <div className="space-y-5 text-left my-auto animate-fadeIn">
            <div className="p-4 rounded-lg bg-primary/10 border-2 border-primary/40">
              <span className="text-xs font-bold text-ink-muted uppercase block">Ý nghĩa tiếng Việt</span>
              <p className="text-xl sm:text-2xl font-black text-foreground mt-0.5">
                {currentCard.vietnameseMeaning}
              </p>
            </div>

            <div className="space-y-2">
              <span className="text-xs font-bold text-ink-muted uppercase block">Ví dụ minh họa</span>
              <p className="text-sm sm:text-base font-semibold text-foreground italic">
                "{currentCard.exampleSentenceEn}"
              </p>
              <p className="text-xs sm:text-sm text-ink-muted">
                &rarr; {currentCard.exampleSentenceVi}
              </p>
            </div>

            {currentCard.toeicTip && (
              <div className="p-3 rounded bg-secondary/15 border border-secondary/40 flex items-start gap-2.5">
                <Lightbulb className="h-4 w-4 text-secondary-dark shrink-0 mt-0.5" />
                <div className="text-xs text-foreground">
                  <strong className="font-bold">Mẹo TOEIC:</strong> {currentCard.toeicTip}
                </div>
              </div>
            )}
          </div>
        )}

        <div className="pt-6 mt-6 border-t border-border flex items-center justify-between text-xs text-ink-muted">
          <span>Nhấn nút Lật thẻ hoặc chạm vào thẻ để đổi mặt</span>
          <Button
            variant="outline"
            size="sm"
            className="gap-1"
            onClick={(e) => {
              e.stopPropagation();
              setIsFlipped((f) => !f);
            }}
          >
            {isFlipped ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
            {isFlipped ? 'Xem mặt trước' : 'Xem đáp án'}
          </Button>
        </div>
      </Card>

      {/* Navigation Controls */}
      <div className="flex items-center justify-between gap-4">
        <Button
          variant="outline"
          size="lg"
          className="flex-1 gap-2"
          onClick={handlePrev}
          data-testid="preview-prev-button"
        >
          <ChevronLeft className="h-5 w-5" /> Thẻ trước
        </Button>
        <span className="text-sm font-bold font-mono text-ink-muted">
          {currentIndex + 1} / {cards.length}
        </span>
        <Button
          variant="primary"
          size="lg"
          className="flex-1 gap-2"
          onClick={handleNext}
          data-testid="preview-next-button"
        >
          Thẻ kế tiếp <ChevronRight className="h-5 w-5" />
        </Button>
      </div>
    </div>
  );
}
