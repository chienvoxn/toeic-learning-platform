# Fixture kiểm thử T1

Cần Python 3, Docker Compose v2 với Docker context local `default`, và image
`postgres:17-alpine` đã có local. F02 còn cần
`rabbitmq:3.13-management-alpine`, Java 21 và `mvn` trên PATH.
Chạy theo thứ tự P1a rồi P1b, giữ khóa fixture của T1 trong suốt các lượt test.
Wrapper từ chối tạo nếu một trong hai project fixture đã có tài nguyên.

## P1a — PostgreSQL

PowerShell

```powershell
./scripts/t1/pg.ps1 up
# Thay bằng đường dẫn "Password file" do lệnh up in ra.
$env:TOEIC_CONTENT_TEST_DB_PASSWORD = [IO.File]::ReadAllText('<password-file>')
$env:TOEIC_CONTENT_TEST_DB_USER = 't1'
$env:TOEIC_CONTENT_TEST_DB_URL = 'jdbc:postgresql://127.0.0.1:55433/phase3b_listening'
# Chạy test tại đây.
Remove-Item Env:TOEIC_CONTENT_TEST_DB_PASSWORD
./scripts/t1/pg.ps1 down
```

POSIX dùng `sh scripts/t1/pg.sh up` và `sh scripts/t1/pg.sh down`.
Nạp mật khẩu bằng `export TOEIC_CONTENT_TEST_DB_PASSWORD="$(cat '<password-file>')"`
và bỏ biến sau test. Dùng cấu hình riêng cho từng DB, với user `t1` và URL
`jdbc:postgresql://127.0.0.1:55433/<db>`.

| Test | DB |
| --- | --- |
| Content Quiz | `phase3b_test` |
| Content Listening | `phase3b_listening` |
| Interaction | `phase3b_listening_interaction` |
| Vocabulary | `vocab_test` |
| Identity | `phase3b_identity` |
| Assessment | `phase3b_assessment` |
| Membership | `phase3b_membership` |

Interaction và Vocabulary dùng tiền tố biến `TOEIC_INTERACTION_TEST_DB_`
và `TOEIC_VOCAB_TEST_DB_`. Đặt `LISTENING_REQUIRE_DB_TESTS=true` cho lượt
Listening. Gọi `down` từ cùng checkout sau khi test kết thúc. Dữ liệu tmpfs
mất khi dừng container. Mật khẩu ngẫu nhiên nằm trong tệp trạng thái ngoài repo
và được xóa khi `down` thành công. Giữ kín nội dung tệp.

## P1b — F02

PowerShell dùng `./scripts/t1/f02.ps1 run`. POSIX dùng
`sh scripts/t1/f02.sh run`. Wrapper chạy tuần tự ba nhóm trong
`tests/f02_integration.md`, tạo lại fixture giữa các nhóm và in tổng kiểm thử.
Điều kiện chạy gồm cổng loopback 55432 và 55672 rảnh.

Kiểm thử an toàn của wrapper chạy độc lập với Docker bằng
`python -B -m unittest discover -s scripts/t1 -v`.
