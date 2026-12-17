# Hướng dẫn demo TOEIC Web và Play

Chạy từ thư mục gốc repo, với stack E2E đầy đủ đang phục vụ tại cổng 18088.

```powershell
python scripts/e2e/compose.py seed-demo --dry-run
python scripts/e2e/compose.py seed-demo
```

Lệnh cần một tài khoản Admin E2E còn hoạt động trong `%LOCALAPPDATA%\toeic-e2e\accounts.json`
(POSIX dùng `~/.toeic-e2e/accounts.json`). Khi cần tạo media, script đọc các tệp demo có sẵn
`demo-listening-video.mp4`, `demo-listening-audio.mp4`, `demo-part1-audio.wav` và
`demo-part1-photo.png` từ thư mục
`demo/assets` của dự án Orchestrator. Đặt `TOEIC_DEMO_ASSETS` trỏ tới thư mục chứa các tệp
nếu dùng đường dẫn khác. Seed dùng `valid_demo_package_v5.zip` trong cùng thư mục khi cần
chuẩn bị bản xem trước cho Teacher A.

Lệnh ghi mật khẩu vào `accounts.json` và `DEMO-ACCOUNTS-LOCAL.md` trong thư mục demo
cục bộ của Orchestrator. Nếu thư mục demo chưa có, bản Markdown nằm trong thư mục E2E riêng.
Có thể truyền `--account-sheet` cho `python scripts/e2e/seed_demo.py` để chọn đường dẫn
tuyệt đối ngoài checkout. Giữ tệp này riêng tư.

| Tài khoản | Vai trò | Điểm bắt đầu |
| --- | --- | --- |
| `vg-demo-admin@example.test` | ADMIN | Kiểm duyệt và audit |
| `vg-demo-teacher-a@example.test` | TEACHER | Tạo bộ từ, kho lưu trữ, thùng rác, Listening |
| `vg-demo-teacher-b@example.test` | TEACHER | Bộ công khai và luồng kiểm duyệt |
| `vg-demo-fresh@example.test` | LEARNER | 0 XP khi chưa luyện tập |
| `vg-demo-active@example.test` | LEARNER | Có kết quả, tiến độ và huy hiệu |

## Dữ liệu để trình diễn

| Chức năng | Mở dữ liệu |
| --- | --- |
| Sáu chủ đề hệ thống, 120 thẻ | Office & Operations, Demo Meeting, Business & Contracts, Travel & Hospitality, Finance & Banking, Demo HR |
| Teacher và vòng đời | Demo Teacher Office, Demo Teacher Travel, Demo Teacher Private, Demo Teacher Archive, Demo Teacher Trash |
| Kiểm duyệt | Demo Moderation Removed và Demo Moderation Restored, có audit gỡ và khôi phục tương ứng |
| Learner đang học | Demo Learner Copy có nguồn Demo Meeting, Demo Learner Notebook, ba thẻ trong Từ đã lưu |
| Listening | Demo Listening Meeting, Demo Listening HR, Demo Listening Lookup và Demo Listening Audio, mỗi bài có transcript và hai câu hỏi |
| Tra từ | `agenda`, `applicant` có trong kho. `xenolith`, `axolotl` dùng để mở trạng thái chưa có trong kho |
| Quiz | Part 1 có ảnh, Part 2 có audio, kết quả Part 1 trong lịch sử của Learner Active |
| CSV bộ từ | `scripts/e2e/demo-data/vocabulary-valid.csv` và `vocabulary-invalid.csv` |
| Gói đề thi | Một bản xem trước hợp lệ của Teacher A, ID in cuối quá trình seed |

## Web · khoảng 10 phút

1. **Teacher A · 4 phút.** Mở `/teacher/vocabulary` trên cổng 18088. Xem bộ công khai,
   riêng tư, lưu trữ và thùng rác. Tạo một bộ thử riêng để nhập CSV hợp lệ, thử CSV sai header
   rồi xuất CSV. Mở Listening Studio để xem transcript và hai câu hỏi của Demo Listening Meeting.
   Mở màn hình nhập gói và dùng ZIP mẫu để trình diễn thao tác tải lên và mở bản xem trước.
   Có thể mở thẳng URL bản xem trước của Teacher A mà seed in ra.
2. **Admin · 2 phút.** Mở `/admin/vocabulary`, chọn bộ đã gỡ và mở audit của Demo Moderation
   Removed. Mở Demo Moderation Restored để chỉ ra cả sự kiện gỡ lẫn khôi phục.
3. **Learner Active · 4 phút.** Mở thư viện và lịch sử. Xem kết quả quiz Part 1, đề Part 2 có
   audio, lịch sử Listening, bộ sao chép riêng tư và Từ đã lưu. Mở trang tiến độ để xem các
   lượt ôn và thẻ đến hạn.

## Play · khoảng 6 phút

1. Đăng nhập Learner Fresh tại `http://127.0.0.1:18088/play/`. Xem 0 XP và thư viện bộ công khai.
2. Mở Demo Meeting, học một thẻ và chọn **Tốt**. Chờ XP và streak cập nhật.
3. Mở Demo Listening Lookup. Chạm `agenda` rồi lưu thẻ. Chạm `xenolith` để xem thông báo
   chưa có trong kho. Vào Từ đã lưu để xem thẻ vừa lưu.
4. Mở Demo Listening Audio để nghe clip audio-only trong trình phát. Mở Demo Listening
   Meeting, chọn A cho hai câu hỏi và nộp. Bài nghe đạt yêu cầu lần đầu cộng 30 XP.
   Đăng nhập Learner Active để xem cấp 2 và huy hiệu đã có.

## Lặp lại demo và giới hạn dữ liệu

- Chạy lại seed để bổ sung fixture còn thiếu. Tiến độ học thật được giữ lại. Để trình diễn
  lại từ 0 XP sau khi đã học bằng Learner Fresh, đăng ký một Learner mới bằng giao diện Play.
- Trạng thái thùng rác tuân theo cửa sổ khôi phục 30 ngày. Dùng một bộ thử riêng cho thao tác
  thay đổi trạng thái trong buổi demo nếu cần giữ bộ minh họa cho lượt sau.
- Sau lần seed đầu, đợi khoảng 10 phút để thẻ đã được đánh giá **Again** đến hạn theo lịch SRS.
- Ba bài Listening dùng chung clip video MP4. Demo Listening Audio dùng AAC trong container
  MP4, chuyển mã từ WAV demo. Transcript mẫu phục vụ thao tác tra từ và phần bài tập.
- Bản xem trước gói nhập tuân theo thời hạn của dịch vụ. Seed lưu ID cục bộ và tạo bản xem
  trước mới khi job cũ hết hạn. Seed giữ lại kết quả nếu Teacher đã commit gói.
