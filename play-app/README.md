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

## Luyện nghe Video (VG-G5)

- **Thư viện & Chi tiết bài nghe:** Chỉ phát các bài đã xuất bản (`PUBLISHED`) qua `/ms/v1/contents/listening/lessons` (không gọi endpoint preview/bản nháp).
- **YouTube:** Nhúng chính thức qua `iframe` (web) và `react-native-youtube-iframe` + `react-native-webview` (native), không gọi `/playback`.
- **MP4 (UPLOAD):** Gọi `POST /ms/v1/contents/listening/lessons/{id}/playback` để lấy stream URL; trên web dùng `<video>` cùng origin, trên native dùng `expo-video` kèm header `Cookie` nếu có.
- **Bài tập & XP:** Chấm điểm hoàn toàn ở server (`/api/v1/interactions/listening/exercises/...`); XP lấy từ `GET /api/v1/interactions/game/me`. Dictation để chờ `Sắp có (0 XP)`.
- **Dependencies mới:** `expo-video`, `react-native-youtube-iframe`, `react-native-webview`.
- **Giới hạn:**
  - Chọn dòng transcript hiện chỉ tô sáng dòng tương ứng (chưa seek trình phát theo thời gian).
  - Query `playback` dùng `staleTime` mặc định `0` (có thể gọi lại `POST /playback` khi remount để tránh dùng cookie hết hạn).

## Ghi chú phiên bản Expo SDK 52

- **`expo-font` (`~13.0.4`, bắt buộc major 13):** Không được để `expo-font` trôi về bản mới hơn (ví dụ `58.x`) vì sẽ gọi API `registerWebModule` không tương thích với `expo-modules-core` `2.2.3` của SDK 52, gây lỗi trắng trang trên web (`/play/`).
- **`query-string` (`^7.1.3`, bắt buộc major 7):** `expo-router` `4.0.x` yêu cầu `query-string` dạng CommonJS (v7); bản `>= 8` (ESM-only) gây lỗi `TypeError: o.stringify is not a function` trên Metro web bundle.
- Các ràng buộc trên được kiểm tra tự động trong `src/test/sdkCompatibility.test.ts`.
