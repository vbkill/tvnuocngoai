# TV365 (Android TV)

Ứng dụng xem tivi **TV365** cho TV Box, tích hợp:
- Kênh truyền hình Việt Nam (từ `vietng228/m3u` và `All-In-One-IPTV`)
- Nhóm kênh quốc tế (từ `iptv-org`: Phim, Tài liệu, Tin tức, Thiếu nhi, Giải trí)
- Lịch phát sóng EPG từ `https://epg.io.vn/epg.xml`

## Điều khiển bằng Remote
- **Phím Trái (`◀`) lần 1:** Mở bảng **Nhóm kênh & Yêu thích** (kèm nút Giọng nói và Đặt làm mặc định).
- **Phím Trái (`◀`) lần 2:** Mở **Danh sách kênh** của nhóm đang chọn.
- **Giữ OK trên kênh:** Thêm / bỏ kênh khỏi **★ Yêu thích**.
- **Phím Phải (`▶`):** Mở **Thêm/Bỏ Yêu thích** & **Lịch phát sóng (EPG)** của kênh đang xem.
- **Phím Lên / Xuống (`▲` / `▼`):** Chuyển kênh trực tiếp.
- **Phím OK (khi đang xem):** Mở tìm kiếm bằng **giọng nói** (nói tên kênh như "VTV1", "HTV7"...).
- **Phím Home:** Thoát hoàn toàn ứng dụng (không chạy nền).
- **Phím Back:** Đóng bảng overlay đang mở.

## Cách Build APK tự động trên GitHub
1. Tải toàn bộ mã nguồn lên nhánh `main` của repository GitHub.
2. Vào tab **Actions** → chọn workflow **Build Android APK** → bấm **Run workflow** (hoặc tự chạy khi push).
3. Sau khi build xong, tải artifact **TV365-debug-apk** về và cài lên TV Box.
