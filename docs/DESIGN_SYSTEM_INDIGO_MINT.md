# Design System — Indigo & Mint (`frontend/` & `play-app/`)

## 1. Tổng quan thay đổi

Giao diện Web React (`frontend/`) và ứng dụng di động (`play-app/`) sử dụng bảng màu **Indigo & Mint** thống nhất, thay thế phong cách Neo-Brutalism cũ (viền đen dày + bóng cứng) bằng:
- Viền mềm `1px` màu `#E2E8F0` (`border-border`).
- Bo góc vừa phải (`rounded-lg` / `rounded-xl`, `--radius: 0.75rem`).
- Bóng đổ nhẹ (`0 1px 2px rgba(30,41,59,0.05)` đến `0 10px 25px -5px rgba(30,41,59,0.10)`).

## 2. Bảng Design Tokens

| Token | Hex | Vai trò |
| --- | --- | --- |
| `primary` | `#4F46E5` | Primary Indigo — nút chính, tab active, thanh tiến trình, focus ring |
| `primary-hover` | `#4338CA` | Hover của nút chính (tối hơn ~10%) |
| `primary-light` | `#818CF8` | Nhấn nhẹ, trạng thái phụ |
| `primary-surface` | `#E8E7FF` | Nền nhấn nhẹ, tab active, card được chọn |
| `accent` | `#2DD4BF` | Accent Mint — điểm nhấn bổ trợ |
| `accent-surface` | `#CCFBF1` | Nền accent nhạt |
| `background` / `canvas` | `#F7F8FC` | Nền ứng dụng |
| `surface` / `card` | `#FFFFFF` | Nền card, khu nhập liệu, dialog |
| `text` / `foreground` | `#1E293B` | Chữ chính (Text Primary) |
| `text-muted` / `muted-foreground` | `#64748B` | Chữ phụ (Text Secondary) |
| `border` | `#E2E8F0` | Viền card, input, divider |
| `success` / `success-fg` | `#DCFCE7` / `#166534` | Trạng thái thành công |
| `warning` / `warning-fg` | `#FEF3C7` / `#92400E` | Trạng thái cảnh báo |
| `destructive` / `destructive-fg` | `#FEE2E2` / `#991B1B` | Trạng thái lỗi / xóa |

## 3. Quy tắc sử dụng & Tương phản (WCAG AA)

- **Nút chính (`primary`)**: Nền `#4F46E5`, chữ `#FFFFFF`, hover `#4338CA`.
- **Nút phụ (`secondary`)**: Nền `#FFFFFF`, viền `1px #E2E8F0`, chữ `#4F46E5`, hover nền `#E8E7FF`.
- **Tab / Nav active**: Nền `#E8E7FF` (`primary-surface`), chữ `#4F46E5`.
- **Cảnh báo tương phản trên Mint**: Chữ trắng trên `#2DD4BF` chỉ đạt `1.86:1` (không đạt WCAG AA). Luôn dùng chữ tối `#1E293B` trên nền `#2DD4BF` (`7.86:1`) và `#CCFBF1` (`12.98:1`).

| Cặp màu | Tỉ lệ tương phản | Kết quả WCAG AA (>= 4.5:1) |
| --- | --- | --- |
| `#1E293B` trên `#F7F8FC` | `13.78:1` | Đạt (AAA) |
| `#1E293B` trên `#FFFFFF` | `14.63:1` | Đạt (AAA) |
| `#64748B` trên `#FFFFFF` | `4.76:1` | Đạt (AA) |
| `#FFFFFF` trên `#4F46E5` | `6.29:1` | Đạt (AA) |
| `#FFFFFF` trên `#4338CA` | `7.90:1` | Đạt (AAA) |
| `#4F46E5` trên `#E8E7FF` | `5.18:1` | Đạt (AA) |
| `#1E293B` trên `#2DD4BF` | `7.86:1` | Đạt (AAA) |
| `#1E293B` trên `#CCFBF1` | `12.98:1` | Đạt (AAA) |
