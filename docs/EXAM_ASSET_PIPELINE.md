# Dựng media và seed ba bộ đề TOEIC demo

Ba manifest nguồn nằm trong `content-service/exam-seed/`. Mỗi bộ cần 54
MP3 (6/25/13/10 clip cho Part 1/2/3/4) và 6 PNG Part 1. Giữ media
và các index `assets.json` ngoài Git.

## Công cụ và giấy phép

Pipeline dùng giọng en-US tích hợp trong Windows. System.Speech chọn
Microsoft David Desktop cho M1/M2 và Microsoft Zira Desktop cho W1/W2.
Mỗi vai có cấu hình pitch và tốc độ riêng. Chưa xác minh điều khoản của
Microsoft về phân phối audio tổng hợp từ hai giọng này. Chỉ dùng các MP3
cho demo nội bộ, không dùng trong bản phát hành thương mại hoặc phân phối ra ngoài.

Part 1 đọc bốn phát biểu có nhãn A–D. Part 2 ngắt 1,05 giây sau lời dẫn rồi
đọc ba phương án. Part 3/4 đọc lời thoại và ba câu hỏi của nhóm. PCM nguồn
được cân mức RMS về mục tiêu −20 dBFS với giới hạn đỉnh mẫu −2 dBFS.
WinRT MediaTranscoder tạo MP3 mono 80 kbps. TTS và encoding chạy offline
bằng các thành phần Windows có sẵn.

18 cảnh SVG tự vẽ trong `part1_art.py` dùng CC0-1.0. Pillow raster hóa
chúng thành PNG 1200 × 800. Các cảnh theo thứ tự `p1-g01` đến `p1-g06`.

| Bộ | Chi tiết đối chiếu với câu đúng |
| --- | --- |
| Office HR | Đặt thẻ tên lên quầy, kéo dây rèm, ba cốc treo dưới kệ, hai người nhìn cùng một tờ giấy, hai chồng ghế dựa tường, nối dây dưới bàn. |
| Retail Logistics | Gỡ biên lai khỏi thùng, ba xe đẩy tay xếp hàng, đo vòng kim loại bằng thước cặp, đặt lọ lên kệ, một cửa tủ mở, quấn màng quanh các thùng. |
| Hotel Travel | Trao thẻ ở quầy, ghế xếp thành hàng, đầu bếp cắt chanh, đưa vali vào khoang sau xe, chỉ tay lên bản đồ, ký giấy trên quầy. |

Alt text hiện có trong manifest mô tả bối cảnh để người dùng tiếp cận ảnh.
Sáu `assetRef` của bộ Hotel Travel mang đuôi `.png` theo định dạng đầu ra.

## Dựng và kiểm tra

Dùng Python 3.11+, Pillow đã có sẵn để raster ảnh và Windows PowerShell 5.1
với System.Speech, hai voice Desktop và bộ mã hóa MP3 WinRT tích hợp. Chạy từ
repo trong phiên Windows có quyền gọi SAPI. Trên máy dựng, tiến trình sandbox
liệt kê được voice nhưng Windows từ chối tổng hợp. Tiến trình được cấp quyền
có thể tổng hợp và mã hóa.

```powershell
$assets = 'D:/Orchestrator/data/artifacts/toeic-learning-platform-micro-1/exam-assets'
python scripts/exam_seed/build_assets.py --output $assets
python scripts/exam_seed/build_assets.py --output $assets --check
```

Dùng `--only demo-01-office-hr` để dựng thử một bộ hoặc `--images-only` để
chỉ dựng ảnh. `--check` chạy bằng Python, đọc từng frame MPEG Layer III,
kiểm tra mono, bitrate 64–96 kbps, độ dài 4–180 giây, checksum và kích
thước ảnh. Báo cáo in tổng, trung bình, min và max theo giây. Kết hợp
`--check --images-only` khi chỉ có gói ảnh. Generator dừng với lỗi rõ ràng
nếu SAPI hoặc WinRT không hoạt động.

Mỗi thư mục `<slug>` chứa media và `assets.json` với `assetRef`,
`sha256`, `bytes`, `durationSec` (null với PNG), `contentType`, `tool`,
`license` và `inputHash`. Bản ghi MP3 còn có bitrate, sample rate,
số kênh và mức RMS/peak PCM trước khi mã hóa. Generator tái sử dụng byte đã dựng khi input
và checksum trùng. Khi đổi giọng hoặc encoder khiến byte thay đổi
sau khi đã import, tạo revision đề mới trước khi seed lại.

## Seed qua Content API

Trỏ Gateway đến stack đã triển khai [hợp đồng đề cấu trúc](EXAM_STRUCTURED_CONTRACT.md).
Chuẩn bị `EXAM_SEED_EMAIL` và `EXAM_SEED_PASSWORD` cho Admin hoặc
Teacher có `content:write`, hoặc cung cấp `--credentials-file` trỏ đến
tệp JSON ngoài repo chứa `email` và `password`. Dùng cùng tài khoản
Teacher cho các lần thử lại của một bộ do tài khoản đó sở hữu.

```powershell
python scripts/exam_seed/seed_exams.py --assets-dir $assets --resolve-only
python scripts/exam_seed/seed_exams.py --assets-dir $assets --dry-run
python scripts/exam_seed/seed_exams.py --assets-dir $assets --only demo-01-office-hr
python scripts/exam_seed/seed_exams.py --assets-dir $assets
```

Gateway mặc định là `http://127.0.0.1:18088`. Client kiểm tra gói media,
tính SHA-256 từ file và bổ sung nguồn cùng giấy phép cho bộ đề lẫn tài liệu
media. Bản đã xử lý được lưu ở `<slug>/manifest.resolved.json` ngoài repo.
`--resolve-only` chỉ ghi các bản này. `--dry-run` gửi cùng payload tới
Content sau khi đăng nhập. Lệnh seed thật tiếp tục import, upload
multipart theo `assetRef` và publish. API quyết định idempotency bằng
slug/revision/hash. Nếu một lần upload dừng giữa chừng, chạy lại cùng
manifest và gói media để tiếp tục. Đề đã active ở revision yêu cầu
được báo `already published` sau khi Content xác nhận cùng hash.
HTTP 409 ở bước import thường yêu cầu kiểm tra revision và hash.

## Revision 2 của bộ ảnh Part 1

Dựng và kiểm tra offline. `--revision 2 --images-only` dùng lại MP3 đã
kiểm tra checksum từ revision nguồn và ghi các gói riêng ở `<slug>/r2/`.

```powershell
python scripts/exam_seed/build_assets.py --output $assets --revision 2 --images-only
python scripts/exam_seed/build_assets.py --output $assets --revision 2 --check
python scripts/exam_seed/seed_exams.py --assets-dir $assets --revision 2 --resolve-only
```

Khi triển khai, truyền `--revision 2` và `--gateway` của môi trường đích
cho lệnh seed. API tạo media cho revision mới và tiếp tục phục vụ các ID
media mà lượt thi revision 1 đã snapshot.

Các nhóm dưới đây theo đúng thứ tự câu 1–6 trong từng bộ. Đánh giá r1
xét khả năng nhận ra cảnh ở kích thước thường gặp trong phòng thi.

| Bộ | Nhóm | Đáp án | Ảnh r1 | Đối chiếu ảnh r2 với bốn phát biểu |
| --- | --- | --- | --- | --- |
| Office HR | p1-g01 | A | Chi tiết mơ hồ | A xấp thẻ màu ở tay người phụ nữ trên quầy; B màn hình đứng yên trên quầy; C người đàn ông đứng, quầy đóng; D phía sau quầy trống ghế. |
| Office HR | p1-g02 | C | Khớp, dây mảnh | C tay người đàn ông nắm dây rèm hạ một phần; A sổ đóng trên bàn; B bàn đứng yên; D bảng trắng trống. |
| Office HR | p1-g03 | D | Khớp | D ba cốc có quai treo dưới kệ; A cửa tủ đóng; B khay trống; C khay nằm cạnh lò đóng. |
| Office HR | p1-g04 | D | Khớp, giấy nhỏ | D một người ngồi và một người đứng cùng nhìn tờ giấy, người đứng chỉ xuống; A người bên phải đứng; B tường trống; C máy in nằm riêng. |
| Office HR | p1-g05 | B | Khớp, chồng ghế nhỏ | B hai chồng ghế sát chân tường; A phòng trống; C đèn đứng cạnh bục; D phòng trống bàn. |
| Office HR | p1-g06 | B | Chi tiết mơ hồ | B tay người đang quỳ giữ phích ở ổ sàn dưới bàn; A mặt bàn trống; C dây nằm trên sàn; D hộp đóng trên sàn. |
| Retail Logistics | p1-g01 | A | Chi tiết mơ hồ | A biên lai dài đang được bóc khỏi thùng; B khách đứng tay không; C kệ còn đầy; D khu vực trên quầy trống bảng giá. |
| Retail Logistics | p1-g02 | B | Khớp | B ba xe đẩy tay trống đứng thành hàng; A cửa cuốn đóng; C xe trống; D khu vực trống người. |
| Retail Logistics | p1-g03 | A | Chi tiết mơ hồ | A hai mỏ thước cặp ôm vòng kim loại; B hộp dụng cụ đóng trên bàn; C vòng dự phòng nằm trên bàn; D tay giữ thước. |
| Retail Logistics | p1-g04 | B | Chi tiết mơ hồ | B tay người đang quỳ chạm lọ có nắp và nhãn ở kệ thấp; A lối đi trống xe đẩy; C tay vươn ngang tới kệ; D khu vực quanh lọ trống giỏ. |
| Retail Logistics | p1-g05 | C | Chi tiết mơ hồ | C một cánh cửa vàng mở ra khỏi ô tối; A xe đạp đứng cạnh tủ; B cạnh tủ trống kiện hàng; D ô tối còn mở. |
| Retail Logistics | p1-g06 | D | Khớp | D hai người kéo màng quanh thùng trên pallet; A xe nâng đỗ rỗng; B khu vực trống xe tải; C pallet nằm ngang đỡ thùng. |
| Hotel Travel | p1-g01 | D | Chi tiết mơ hồ | D hai tay hướng tới thẻ ở giữa quầy; A vali đứng trên sàn; B tay nhân viên đưa về phía khách; C khách đứng. |
| Hotel Travel | p1-g02 | C | Khớp | C ghế xếp thành các hàng hướng về bục; A bục trống; B phòng trống người và bàn; D mỗi ghế có chân riêng. |
| Hotel Travel | p1-g03 | B | Chi tiết mơ hồ | B lưỡi dao chạm chanh trên thớt; A bát nằm riêng; C bếp trống nồi; D thớt nằm trên bàn. |
| Hotel Travel | p1-g04 | A | Khớp | A vali ở tay người đưa vào khoang xe mở; B cửa khoang vẫn mở; C khách đứng sát xe; D khu vực trống dụng cụ rửa. |
| Hotel Travel | p1-g05 | B | Khớp | B người đứng chỉ vào bản đồ treo tường; A người thứ hai ngồi; C bản đồ trải phẳng; D ghế có người ngồi. |
| Hotel Travel | p1-g06 | A | Chi tiết mơ hồ | A nét bút nằm trên tờ giấy dưới tay khách; B nhân viên tay không; C giấy nằm trên quầy để ký; D quầy đứng yên. |

## Kiểm chứng tại workspace

- 18 PNG đã dựng ở thư mục `$assets` trên, 6 ảnh mỗi bộ. Chạy
  `build_assets.py --images-only` hai lần giữ nguyên SHA-256 và thời
  điểm sửa của 18 ảnh và 3 index. Đã đối chiếu bản ghép 18 cảnh với
  mô tả và câu đúng.
- `python -m unittest discover -s scripts/exam_seed -v` dùng thư viện chuẩn
  và stub HTTP. Dry-run không tạo dữ liệu. Hai lần seed trên stub chỉ stage
  một revision, upload một asset và publish một lần.
- Content #191 đã merge. Seed thật do Orchestrator thực hiện sau khi
  rebuild stack trên cổng 18088.
