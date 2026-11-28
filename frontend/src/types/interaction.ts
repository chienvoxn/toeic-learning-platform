export interface ContentReview {
  reviewId: string;
  userId: string;
  contentId: string;
  stars: number;
  comment: string;
  createdAt: string;
  updatedAt?: string;
}

export interface LearningActivity {
  eventId: string;
  userId: string;
  attemptId: string;
  kind: string;
  recordedAt: string;
}
