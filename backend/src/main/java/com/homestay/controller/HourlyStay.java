package com.homestay.controller;

import com.homestay.api.*;
import java.time.*;
import java.time.temporal.ChronoUnit;

/** Local wall times are always in Vietnam; half-open intervals allow adjacent stays. */
// NOTE BACKEND: Xử lý thời gian lưu trú theo giờ Việt Nam; khoảng nhận/trả sát nhau được phép vì mốc trả không nằm trong khoảng ở.
final class HourlyStay {
    record Range(LocalDateTime start, LocalDateTime end) {
        long hours() { return billedHours(start,end); }
    }
    // NOTE BACKEND: Lấy số giây giữa nhận/trả và làm tròn lên giờ; ví dụ 1 giờ 1 phút tính 2 giờ, thời lượng không dương bị từ chối.
    static long billedHours(LocalDateTime start, LocalDateTime end) {
        Duration elapsed=Duration.between(start,end);
        if(elapsed.isNegative() || elapsed.isZero()) throw new ApiProblem(400,"INVALID_DATES","Giờ trả phòng phải sau giờ nhận phòng!");
        return elapsed.getSeconds()/3600+(elapsed.getSeconds()%3600!=0 || elapsed.getNano()!=0?1:0);
    }
    // NOTE BACKEND: Lấy ngày giờ hiện tại theo múi giờ Việt Nam từ Clock được truyền vào để có thể kiểm thử ổn định.
    static LocalDateTime now(Clock clock) { return LocalDateTime.now(clock.withZone(RoomSchedule.ZONE)).truncatedTo(ChronoUnit.SECONDS); }
    static LocalDateTime parse(String value) {
        try {
            LocalDateTime result;
            if(value!=null && value.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(:\\d{2})?")) result=LocalDateTime.parse(value);
            else result=OffsetDateTime.parse(value).atZoneSameInstant(RoomSchedule.ZONE).toLocalDateTime();
            if(result.getYear()<1 || result.getYear()>9998 || result.getNano()!=0) throw new IllegalArgumentException();
            return result;
        } catch(RuntimeException error) { throw new ApiProblem(400,"INVALID_DATES","Ngày giờ cần đúng ISO 8601; giờ không có offset được hiểu là giờ Việt Nam."); }
    }
    // NOTE BACKEND: Đọc giờ dạng YYYY-MM-DDTHH:mm, kiểm tra ngày thực và thời gian không nằm trong quá khứ; trả khoảng lưu trú hợp lệ.
    static Range range(String start,String end,Clock clock) {
        try {
            var a=parse(start);var b=parse(end);
            if(a.getYear()<1 || b.getYear()>9998) throw new IllegalArgumentException();
            var range=new Range(a,b);range.hours();
            if(a.isBefore(now(clock).truncatedTo(ChronoUnit.MINUTES)))
                throw new ApiProblem(400,"INVALID_DATES","Giờ nhận phòng không được trong quá khứ (giờ Việt Nam)!");
            return range;
        } catch(ApiProblem e) { throw e; }
        catch(RuntimeException e) { throw new ApiProblem(400,"INVALID_DATES","Chọn ngày và giờ nhận/trả hợp lệ!"); }
    }
}
