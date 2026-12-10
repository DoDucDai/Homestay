# Mochi

Mochi tra cứu lịch và giá phòng qua API Java, đề xuất lịch gần nhất và trả lời các câu hỏi thường gặp. Khách có thể dùng chat công khai trên trang Mochi hoặc qua widget. Báo giá, đơn và yêu cầu hỗ trợ đi qua các trang yêu cầu đăng nhập.

## Chạy

Cần Python 3.10 trở lên và backend Java đang chạy. Từ thư mục gốc dự án:

```powershell
python ai-rag/app/server.py
```

Hoặc chạy `start-mochi.cmd`. Nếu backend dùng cổng khác:

```powershell
powershell -File ai-rag/start.ps1 -BackendUrl http://127.0.0.1:8082
```

Dịch vụ nghe tại `127.0.0.1:8091`. Giao diện đi qua Java tại `/pages/assistant.html`, `/pages/support.html` và `/pages/rag-documents.html`. Luồng chat công khai dùng `/api/assistant/public-chat` với CSRF và giới hạn lượt gọi theo phiên. Nó chạy được khi biến `OPENROUTER_API_KEY` để trống. Tuyến chat cũ `/api/assistant/chat` giữ hỗ trợ OpenRouter cho các tích hợp cũ đã cấu hình riêng.

## Dữ liệu và xác minh

- `app/server.py` xử lý truy vấn và quản lý tài liệu, ticket hỗ trợ.
- `knowledge/base.json` và `knowledge/published.json` chứa hướng dẫn đã duyệt.
- `data/assistant.sqlite3` giữ tài liệu và yêu cầu hỗ trợ phát sinh trên máy.
- Lịch, chính sách hiện hành và giá tạm tính lấy từ API Java. Trang Đặt phòng kiểm tra lại khi khách chọn lịch và lập báo giá.
- Lịch sử lưu trên từng trình duyệt đối với tài khoản đã đăng nhập. Thẻ phòng trong cuộc trò chuyện cũ cần tra lại.

```powershell
python -m unittest discover -s ai-rag/tests -v
```

Chỉ dùng `python ai-rag/check-model.py` khi kiểm tra tích hợp OpenRouter cũ. Quy trình kiến thức nằm trong [knowledge/README.md](knowledge/README.md).
