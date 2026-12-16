# TOEIC Play App (`play-app/`)

Ứng dụng học tập gamified cho nền tảng TOEIC Microservices, xây dựng bằng **Expo (React Native)** + **TypeScript strict** + **expo-router**, tuân thủ kiến trúc **Atomic Design**.

## Chạy và kiểm thử

```bash
cd play-app
npm ci
npm run lint
npm run typecheck
npm test
npx expo export --platform web
```

## Cấu trúc Atomic Design (`src/`)

- `src/theme/`: Token thiết kế trích từ `frontend/src/index.css` (HSL → hex) kèm token gamified (`reward`, `streak`, `levelUp`).
- `src/components/atoms/`: `Button`, `Text`, `Icon`, `Badge`, `ProgressBar`, `Avatar`, `TextInput`, `Chip`, `Spinner`.
- `src/components/molecules/`: `XpChip`, `StreakCounter`, `DailyGoalRing`, `StatTile`, `LessonCardPlaceholder`, `FlashcardFace`, `RatingButtons`, `DeckSummaryCard`, `XpGainToast`.
- `src/components/organisms/`: `StudyHeader`, `BadgeShelf`, `FlashcardDeck`, `DeckList`.
- `src/components/templates/`: `DashboardTemplate`, `StudyTemplate`.
- `src/features/`: Container & React Query hooks (`auth/`, `game/`, `vocabulary/`).
- `src/api/`: HTTP client, DTOs, token storage, `vocabularyApi`.
- `src/lib/`: Tiện ích thuần (`reduceMotion`, `uuid` dùng `expo-crypto`).

### Quy tắc phụ thuộc

`atoms` ← `molecules` ← `organisms` ← `templates` ← `app/` & `features/`.
- Components không được gọi API hoặc dùng data hooks.
- Không hard-code màu sắc hoặc khoảng cách số ngoài `src/theme/`.
- Tất cả quy tắc trên được kiểm tra tự động bằng `src/test/architecture.test.ts`.

## Lưu trữ Token xác thực

- **Native (iOS/Android):** `expo-secure-store` với khóa `toeic_auth_token`.
- **Web (`/play/`):** `window.sessionStorage` + bộ nhớ đệm in-memory với cùng khóa `toeic_auth_token` như `frontend/src/lib/api-client.ts`, giúp `/play/` dùng chung phiên đăng nhập với ứng dụng web chính trên cùng origin.
