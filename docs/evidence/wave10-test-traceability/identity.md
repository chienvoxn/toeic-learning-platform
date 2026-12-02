# Truy vết Wave 10 — identity

[Mục lục và quy ước](index.md)

Mọi hàng ghi NOT_RUN. Cột lệnh/job chỉ nơi chạy hoặc tham chiếu đường CI.

| Khóa (tài liệu@phiên bản + ID + ca) | Yêu cầu | Nguồn (mục) | Test (file::method) | Mức | Ánh xạ (MAPPED/GAP) | Kết quả (PASS/FAIL/NOT_RUN/SKIPPED) | SHA | Lệnh/Job | Ghi chú |
|---|---|---|---|---|---|---|---|---|---|
| 10F@v4 · A-F2b-1 · identity / chính | DB trống migrate đủ chuỗi và khớp lịch sử/checksum baseline. | 10F-2b | [identity-service/src/test/java/com/toeic/identity/flyway/FlywayMigrationChainDatabaseIT.java](../../../identity-service/src/test/java/com/toeic/identity/flyway/FlywayMigrationChainDatabaseIT.java)::`emptyDatabaseMigratesFullChainAndMatchesBaseline` | I | MAPPED | NOT_RUN | ae7e18cd0ed03d6fae45fb2fd83eaa89d252fc8e | flyway-migration-matrix (identity) | — |
| 10F@v4 · A-F2b-3 · identity / checksum | Flyway validate từ chối checksum lệch trong tệp tạm. | 10F-2b | [identity-service/src/test/java/com/toeic/identity/flyway/FlywayMigrationChainDatabaseIT.java](../../../identity-service/src/test/java/com/toeic/identity/flyway/FlywayMigrationChainDatabaseIT.java)::`tamperedMigrationChecksumFailsValidation` | I | MAPPED | NOT_RUN | ae7e18cd0ed03d6fae45fb2fd83eaa89d252fc8e | flyway-migration-matrix (identity) | — |
| 10F@v4 · A-F2b-3 · identity / thiếu phiên bản | Flyway validate từ chối nguồn tạm thiếu phiên bản đã áp dụng. | 10F-2b | [identity-service/src/test/java/com/toeic/identity/flyway/FlywayMigrationChainDatabaseIT.java](../../../identity-service/src/test/java/com/toeic/identity/flyway/FlywayMigrationChainDatabaseIT.java)::`missingAppliedMigrationFailsValidation` | I | MAPPED | NOT_RUN | ae7e18cd0ed03d6fae45fb2fd83eaa89d252fc8e | flyway-migration-matrix (identity) | — |
| 10F@v4 · A-F2b-4 · identity / chính | Job chọn IT tường minh và kiểm báo cáo Skipped=0; yêu cầu fixture DB. | 10F-2b | [.github/workflows/microservices-ci.yml](../../../.github/workflows/microservices-ci.yml)::`flyway-migration-matrix` | CI | MAPPED | NOT_RUN | ae7e18cd0ed03d6fae45fb2fd83eaa89d252fc8e | flyway-migration-matrix (identity) | — |
| contract@v1 · PERM-V4 · chính | Migration V4 cấp listening:private:write cho Learner, Teacher và Admin. | §6.1 | [identity-service/src/test/java/com/toeic/identity/ListeningPermissionMigrationTest.java](../../../identity-service/src/test/java/com/toeic/identity/ListeningPermissionMigrationTest.java)::`v4OnlyAddsPrivateListeningPermissionAndGrantsItToThreeRoles` | U | MAPPED | NOT_RUN | ae7e18cd0ed03d6fae45fb2fd83eaa89d252fc8e | java-services (identity) | — |
