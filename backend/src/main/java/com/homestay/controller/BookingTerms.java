package com.homestay.controller;

import java.util.Map;

final class BookingTerms {
    private BookingTerms() {}

    static final String RETAIN_ROOM_CHARGE = "room-charge-up-to-net-received";
    static final Map<String, String> CURRENT = Map.of(
        "version", "quote-terms-v3-20261118",
        "cancellation", "Hủy trực tiếp giữ chỗ chưa thanh toán. Với đơn đã xác nhận, gửi yêu cầu trong Đặt phòng của tôi. Cơ sở báo phí và khoản hoàn dự kiến để bạn chấp thuận. Tiền được hoàn khi sổ thanh toán ghi nhận giao dịch hoàn.",
        "deposit", "Giữ phòng tối đa 15 phút để thanh toán toàn bộ tổng báo giá. Hết hạn giữ chỗ, phòng được mở lại. Hệ thống xác minh giao dịch thanh toán.",
        "noShow", "Có thể nhận phòng từ giờ nhận dự kiến đến trước giờ trả dự kiến. Sau mốc này, lễ tân có thể đóng đơn vì khách không đến, giữ tối đa tiền phòng trong số tiền thực thu và chuyển phần còn lại sang xử lý hoàn.",
        "noShowRule", RETAIN_ROOM_CHARGE,
        "scope", "Tổng tiền gồm phòng và dịch vụ đã chọn. Phát sinh ngoài lựa chọn cần xác nhận riêng.",
        "services", "Dịch vụ theo đơn vị và giờ đã chọn. Dịch vụ cần cơ sở xác nhận được chốt chi phí khi đã cung cấp.",
        "receiveNow", "Nhận ngay dùng giờ máy chủ. Hệ thống kiểm tra lại lịch khi giữ phòng.",
        "inventory", "Phòng được giữ sau khi bạn bấm Giữ phòng và hệ thống xác nhận."
    );
}
