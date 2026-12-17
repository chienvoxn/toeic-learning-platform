# Dựng media và seed ba bộ đề TOEIC demo

Ba manifest nguồn nằm trong `content-service/exam-seed/`. Mỗi bộ cần 54
MP3 (6/25/13/10 clip cho Part 1/2/3/4) và 6 PNG Part 1. Giữ media
và các index `assets.json` ngoài Git.

## Công cụ và giấy phép

| Phương án | Kết quả khảo sát |
| --- | --- |
| Windows System.Speech / SAPI | Máy có Microsoft David Desktop và Zira Desktop (en-US). Chưa xác minh được điều khoản cho phép phân phối bản ghi của hai giọng này. |
| [Piper gốc](https://github.com/rhasspy/piper) | Mã nguồn MIT, đã lưu trữ. Giấy phép giọng và các thành phần runtime cần được xét riêng. |
| [Piper hiện hành](https://github.com/OHF-Voice/piper1-gpl) | Chọn engine GPL-3.0-or-later với giọng LJSpeech. [Điều khoản của Piper](https://github.com/OHF-Voice/piper1-gpl/blob/main/docs/LICENSING.md) không áp thêm hạn chế lên model hoặc audio đầu ra. |
| [Giọng en_US-ljspeech-medium](https://huggingface.co/rhasspy/piper-voices/tree/217ddc79818708b078d0d14a8fae9608b9d77141/en/en_US/ljspeech/medium) | Dùng cặp ONNX/JSON tại revision đã ghim. [Tác giả Piper xác nhận](https://github.com/OHF-Voice/piper1-gpl/issues/355) model được huấn luyện từ đầu và áp dụng giấy phép public domain của LJSpeech. |

Audio dùng transcript tự soạn của dự án. Piper chạy offline trên máy
dựng. M1/M2/W1/W2 có cấu hình pitch và tốc độ riêng trên cùng model.
Part 1 đọc bốn phát biểu có nhãn A–D. Part 2 ngắt 1,05 giây sau lời dẫn,
rồi đọc ba phương án. Part 3/4 đọc lời thoại và ba câu hỏi của nhóm.
FFmpeg chuẩn hóa về mục tiêu −19 LUFS/−2 dBTP và mã hóa MP3 mono 80 kbps.
Độ tự nhiên, cách phát âm tên riêng và độ dễ phân biệt vai cần được nghe duyệt.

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

Sử dụng Python 3.11+, Pillow 12.2.0 và Piper có API `PiperVoice.synthesize`
với tham số `SynthesisConfig` (mục tiêu `piper-tts==1.9.0`). Dùng
FFmpeg có `libmp3lame` và `ffprobe` cùng bộ cài. Nếu máy cần thêm
dependency, dùng venv riêng trong thư mục tạm theo quyền đã được cấp.
Chạy lệnh từ repo. Đặt model và tệp cấu hình `.onnx.json` cùng thư mục.

```powershell
$assets = 'D:/Orchestrator/data/artifacts/toeic-learning-platform-micro-1/exam-assets'
python scripts/exam_seed/build_assets.py --output $assets --model 'D:/tts/en_US-ljspeech-medium.onnx'
python scripts/exam_seed/build_assets.py --output $assets --check
```

Các tùy chọn `--ffmpeg` và `--ffprobe` nhận đường dẫn executable nếu
chúng nằm ngoài `PATH`. Dùng `--only demo-01-office-hr` để dựng thử một
bộ hoặc `--images-only` để chỉ dựng ảnh. `--check` thống kê tổng, trung
bình, min và max theo giây, kiểm tra SHA-256, file rỗng, ảnh và cả 54
clip MP3 mỗi bộ (mono, 64–96 kbps, 4–180 giây). Kết hợp `--check --images-only`
để kiểm tra gói ảnh khi chưa có MP3.

Mỗi thư mục `<slug>` chứa media và `assets.json` với `assetRef`,
`sha256`, `bytes`, `durationSec` (null với PNG), `contentType`, `tool`,
`license` và `inputHash`. Generator tái sử dụng byte đã dựng khi input
và checksum trùng. Khi đổi giọng hoặc encoder khiến byte thay đổi
sau khi đã import, tạo revision đề mới trước khi seed lại.

## Seed qua Content API

Trỏ Gateway đến stack đã triển khai [hợp đồng đề cấu trúc](EXAM_STRUCTURED_CONTRACT.md).
Chuẩn bị `EXAM_SEED_EMAIL` và `EXAM_SEED_PASSWORD` cho Admin hoặc
Teacher có `content:write`, hoặc cung cấp `--credentials-file` trỏ đến
tệp JSON ngoài repo chứa `email` và `password`. Dùng cùng tài khoản
Teacher cho các lần thử lại của một bộ do tài khoản đó sở hữu.

```powershell
python scripts/exam_seed/seed_exams.py --assets-dir $assets --dry-run
python scripts/exam_seed/seed_exams.py --assets-dir $assets --only demo-01-office-hr
python scripts/exam_seed/seed_exams.py --assets-dir $assets
```

Gateway mặc định là `http://127.0.0.1:18088`. Client kiểm tra gói media
đầy đủ trước khi đăng nhập, thêm SHA-256 và provenance vào payload theo
schema rồi gọi API dry-run. Lệnh seed thật tiếp tục import, upload
multipart theo `assetRef` và publish. API quyết định idempotency bằng
slug/revision/hash. Nếu một lần upload dừng giữa chừng, chạy lại cùng
manifest và gói media để tiếp tục. Đề đã active ở revision yêu cầu
được báo `already published` sau khi Content xác nhận cùng hash.
HTTP 409 ở bước import thường yêu cầu kiểm tra revision và hash.

## Kiểm chứng tại workspace

- 18 PNG đã dựng ở thư mục `$assets` trên, 6 ảnh mỗi bộ. Chạy
  `build_assets.py --images-only` hai lần giữ nguyên SHA-256 và thời
  điểm sửa của 18 ảnh và 3 index. Đã đối chiếu bản ghép 18 cảnh với
  mô tả và câu đúng.
- `python -m unittest discover -s scripts/exam_seed -v` chạy bốn test
  dùng stub HTTP và kiểm tra cấu trúc cả 162 transcript. Dry-run không
  tạo dữ liệu. Hai lần seed trên stub chỉ stage một revision, upload
  một asset và publish một lần. `pytest scripts/exam_seed` cũng thu
  thập được các lớp `unittest` khi pytest có sẵn.
- Lần dựng tại workspace này có 0/162 MP3 do cài công cụ audio trong
  venv tạm bị chặn. Kiểm tra ffprobe, số liệu thời lượng, spectrogram
  và nghe duyệt vẫn chờ bản dựng audio.
- Content PR #191 đã merge. Catalog của gateway đang chạy trả HTTP
  400. Lần seed thật và phép đếm bản ghi qua hai lượt chạy cần stack
  đã cập nhật và gói media đầy đủ.
