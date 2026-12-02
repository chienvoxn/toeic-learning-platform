# Truy vết Wave 10 — vocabulary

[Mục lục và quy ước](index.md)

Bằng chứng T1-4 trên SHA **39ce1b8736a4d59771b9db3976c141bc0c79bbe6**. Các hàng có bằng chứng ghi SHA và lệnh hoặc job; lý do cho GAP và NOT_RUN ở cột Ghi chú.

| Khóa (tài liệu@phiên bản + ID + ca) | Yêu cầu | Nguồn (mục) | Test (file::method) | Mức | Ánh xạ (MAPPED/GAP) | Kết quả (PASS/FAIL/NOT_RUN/SKIPPED) | SHA | Lệnh/Job | Ghi chú |
|---|---|---|---|---|---|---|---|---|---|
| 10F@v4 · A-F2b-1 · vocabulary / chính | DB trống migrate đủ chuỗi và khớp lịch sử/checksum baseline. | 10F-2b | [vocabulary-service/src/test/java/com/toeic/vocabulary/flyway/FlywayMigrationChainDatabaseIT.java](../../../vocabulary-service/src/test/java/com/toeic/vocabulary/flyway/FlywayMigrationChainDatabaseIT.java)::`emptyDatabaseMigratesFullChainAndMatchesBaseline` | I | MAPPED | PASS | 39ce1b8736a4d59771b9db3976c141bc0c79bbe6 | vocabulary-service: mvn -B test '-Dtest=FlywayMigrationChain*IT' | — |
| 10F@v4 · A-F2b-3 · vocabulary / checksum | Flyway validate từ chối checksum lệch trong tệp tạm. | 10F-2b | [vocabulary-service/src/test/java/com/toeic/vocabulary/flyway/FlywayMigrationChainDatabaseIT.java](../../../vocabulary-service/src/test/java/com/toeic/vocabulary/flyway/FlywayMigrationChainDatabaseIT.java)::`tamperedMigrationChecksumFailsValidation` | I | MAPPED | PASS | 39ce1b8736a4d59771b9db3976c141bc0c79bbe6 | vocabulary-service: mvn -B test '-Dtest=FlywayMigrationChain*IT' | — |
| 10F@v4 · A-F2b-3 · vocabulary / thiếu phiên bản | Flyway validate từ chối nguồn tạm thiếu phiên bản đã áp dụng. | 10F-2b | [vocabulary-service/src/test/java/com/toeic/vocabulary/flyway/FlywayMigrationChainDatabaseIT.java](../../../vocabulary-service/src/test/java/com/toeic/vocabulary/flyway/FlywayMigrationChainDatabaseIT.java)::`missingAppliedMigrationFailsValidation` | I | MAPPED | PASS | 39ce1b8736a4d59771b9db3976c141bc0c79bbe6 | vocabulary-service: mvn -B test '-Dtest=FlywayMigrationChain*IT' | — |
| 10F@v4 · A-F2b-4 · vocabulary / chính | Job chọn IT tường minh và kiểm báo cáo Skipped=0; yêu cầu fixture DB. | 10F-2b | [.github/workflows/microservices-ci.yml](../../../.github/workflows/microservices-ci.yml)::`vocabulary-database-integration` | CI | MAPPED | PASS | 39ce1b8736a4d59771b9db3976c141bc0c79bbe6 | CI run 46930686947 — Vocabulary Database Integration Tests | — |
