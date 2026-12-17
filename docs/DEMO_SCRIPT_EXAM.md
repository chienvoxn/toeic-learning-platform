# Kịch bản bảo vệ TOEIC Microservices — 9 phút

## Checklist trước giờ thi

- [ ] Ghim SHA bản thi từ [`develop-micro`](https://github.com/chienvoxn/toeic-learning-platform/tree/develop-micro) và lưu SHA/digest image, cổng, fixture, cờ demo và kết quả readiness. Mốc đối chiếu DEF-A là `6d3a216`. Xem [trạng thái kiểm chứng](VALIDATION_STATUS.md#def-a-verification-at-6d3a216).
- [ ] Xác nhận target và Gateway trước khi thao tác. Base Compose có 16 container theo cấu hình (**source-verified**). DEF-A quan sát 14 container trên 18088 (**runtime-verified**, thiếu cặp Chatbot, đang chờ truy vết image). Kiểm tra lại wrapper Full và readiness ở SHA bản thi. [Hướng dẫn khởi động](../README.md#2-khởi-động-từ-repository-root).
- [ ] Mở phiên riêng cho Admin, Learner nhận quyền Teacher và Learner luyện thi ở gói FREE. Chuẩn bị đề PRO, [CSV Part 5](../web/quiz-import-template.csv), bài Listening đã duyệt với media phát được, gói synthetic khớp registry, bộ thẻ công khai và thẻ chưa review. Bật các cờ demo cần thiết trên target và giữ thông tin đăng nhập ngoài màn hình chia sẻ.
- [ ] Mở trước [C4](EXAM_ARCHITECTURE.md), [ADR](ADR_MVP.md), [bằng chứng QA](SUBMISSION_EVIDENCE.md#qa-0104), React và `/play/`. Chụp trạng thái XP trước review. Các bước dưới đây là kịch bản cần diễn tập trên target đã ghim.
- [ ] Chatbot **tùy chọn, xác nhận sau**. Chờ Owner chốt đưa vào demo và kiểm tra đường dẫn, DB, knowledge ingest và smoke trên target mới.

## Trình tự bảo vệ

| Thời gian | Thao tác và điểm cần trình bày |
|---|---|
| 0:00–0:50 | **Kiến trúc.** Chỉ ba vai trò ở L1, hai web entrypoint và bảy app/DB ở L2, aggregate `Attempt` cùng persistence ports ở L3. Nêu UUID qua API/event, FK nằm trong từng DB. |
| 0:50–2:00 | **RBAC và Teacher.** Admin cấp Teacher cho Learner đã chuẩn bị. Đăng nhập lại để nhận claims mới, nhập CSV Part 5, lưu nháp rồi xuất bản. Nêu kiểm tra `rbac:manage`, `content:write` và quyền sở hữu nháp. |
| 2:00–3:35 | **Assessment và FREE/PRO.** Learner làm đề FREE, nộp và mở điểm `GRADED`, lời giải và lịch sử. Giữ một attempt đã mở khi Admin ẩn đề để chứng minh nộp từ snapshot. Mở đề PRO với phiên FREE để thấy từ chối rồi bật PRO demo và thử lại. |
| 3:35–4:30 | **Listening.** Mở một bài đã được duyệt, phát và tua đoạn media đã rehearsal. Lưu tiến độ hoặc nộp bài tập đã chuẩn bị rồi mở lại. Content sở hữu lesson và media. Interaction lưu tiến độ và kết quả. |
| 4:30–5:30 | **Import và Source Registry.** Với Teacher, mở preview gói synthetic, đối chiếu khai báo nguồn với registry rồi commit bản hợp lệ. Chỉ bản ghi provenance và media tương ứng trong bằng chứng đã chuẩn bị. Dùng cặp fixture chấp thuận/từ chối để giải thích bước kiểm chính sách. |
| 5:30–7:05 | **Track V, Play và XP.** Trên web, mở Vocabulary để chỉ danh sách bộ thẻ và quyền với bộ của Teacher. Sang `/play/`, đăng nhập Learner, mở bộ thẻ công khai và review một thẻ mới. Đọc lại XP/streak ở Interaction sau khi sự kiện tới. Chỉ hai luồng outbox: `attempt.graded` cho activity và `vocabulary.review.completed` cho XP, cùng cơ chế dedup và Game DLQ. |
| 7:05–8:30 | **QA và bằng chứng.** Mở [Validation status](VALIDATION_STATUS.md) với CI đúng SHA. QA-02/03 dùng kết quả CI DEF-A. QA-01 và QA-04 cần phép đo mới. Khi dùng log lịch sử, đọc SHA và điều kiện đi kèm. Giữ phép thử đồng thời, fault injection và k6 trên fixture cô lập. |
| 8:30–9:00 | **Kết thúc.** Nêu chi phí vận hành bảy DB và tính nhất quán cuối của XP. K08 · chờ Owner cung cấp boilerplate chính thức và xác nhận mức độ khớp. K01 · chờ Owner lưu nguồn chấp thuận đề tài. |

## Màn hình dự phòng

- Dùng ảnh đã chụp trong lần diễn tập đúng target cho Listening, import, Play và XP. [Checklist ảnh và diễn tập](SUBMISSION_EVIDENCE.md#ảnh-và-diễn-tập-demo).
- Khi cần minh họa lịch sử, dùng [log smoke](evidence/exam-upgrade-20261124-122302-smoke.txt), [log RBAC/Profile](evidence/exam-upgrade-20261124-122302-rbac-profile.txt) và [log Admin API/Edge](evidence/exam-upgrade-20261124-122302-live-admin-edge.txt) theo revision của từng log.
- Dùng [biểu đồ lịch sử QA-04](SUBMISSION_EVIDENCE.md#biểu-đồ-qa-04) cùng điều kiện đo và revision đi kèm.
