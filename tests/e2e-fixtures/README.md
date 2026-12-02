# Fixtures Listening Studio E2E

- container-bytes.mp4 là dữ liệu tự sinh bằng Python stdlib theo cấu trúc
  ftyp/moov/mdat của smoke. Dùng để kiểm cấu trúc container và truyền byte.
- playable.mp4 là pattern tự sinh của DataBrighten, H.264 640×360, 5 giây,
  không có audio, phát hành theo CC0. Tệp tải nguyên bản từ
  [DataBrighten](https://databrighten.com/sample-files/mp4/), 206.154 byte.
  SHA-256: 78f2807eed2da044dafa9d3a69c08a31f4109432858eff155f62025b93531ea4.
- truncated.mp4 giữ 12 byte đầu của container-bytes.mp4 để kiểm từ chối file cụt.
- valid.srt chứa hai cue tự viết. invalid.srt chứa timestamp lỗi.
