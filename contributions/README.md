# Dữ liệu nhập demo cục bộ

Các CSV đóng góp và `demo-manifest.json` được giữ trên máy, không đưa lên Git.
Công cụ `backend/scripts/import-demo.ps1` cần bộ dữ liệu cục bộ này nếu muốn
nhập lại bộ demo cũ. File `long/queries_check.sql` là mã kiểm tra SQL.

Bộ cài Windows tạo sẵn dữ liệu mẫu bằng `installer/windows/seed-local.sql`,
không cần các CSV đóng góp. Schema và migration nằm trong `database/`.
