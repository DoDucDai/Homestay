SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF (SELECT seeded FROM dbo.HomestayInstallerState WITH(UPDLOCK,HOLDLOCK) WHERE id=1)=0
BEGIN
    INSERT dbo.Users(username,password,password_scheme,full_name,role) VALUES
      ('admin',@admin,'pbkdf2-v58',N'Quản trị viên local','admin'),
      ('khach',@guest,'pbkdf2-v58',N'Khách demo local','customer');
    DECLARE @actor INT=(SELECT user_id FROM dbo.Users WHERE username='admin');
    UPDATE dbo.Properties SET property_name=N'Homestay Local · DEMO',address=N'Địa chỉ minh họa, dữ liệu cục bộ' WHERE property_id=1;
    INSERT dbo.Rooms(room_code,room_name,room_type,price,hourly_price,status,description,
      guest_details,guest_details_source,guest_details_revision,guest_details_verified_at_utc,guest_details_updated_by) VALUES
      ('Room 101',N'Phòng Vườn · DEMO','Double',400000,80000,N'Trống',N'Phòng mẫu để thử đặt phòng local.',N'{"maxGuests":2,"bedCount":1,"bedType":"Giường đôi","amenities":["wifi","air_conditioning"],"evidenceNote":"Dữ liệu DEMO, không mô tả phòng thực."}','confirmed',1,SYSUTCDATETIME(),@actor),
      ('Room 102',N'Phòng Nắng · DEMO','Double',420000,85000,N'Trống',N'Phòng mẫu để thử đặt phòng local.',N'{"maxGuests":2,"bedCount":1,"bedType":"Giường đôi","amenities":["wifi","balcony"],"evidenceNote":"Dữ liệu DEMO, không mô tả phòng thực."}','confirmed',1,SYSUTCDATETIME(),@actor),
      ('Room 201',N'Phòng Lá · DEMO','Family',600000,100000,N'Trống',N'Phòng mẫu để thử đặt phòng local.',N'{"maxGuests":4,"bedCount":2,"bedType":"Giường đôi","amenities":["wifi","private_bathroom"],"evidenceNote":"Dữ liệu DEMO, không mô tả phòng thực."}','confirmed',1,SYSUTCDATETIME(),@actor),
      ('Room 202',N'Phòng Trúc · DEMO','Single',350000,70000,N'Trống',N'Phòng mẫu để thử đặt phòng local.',N'{"maxGuests":2,"bedCount":1,"bedType":"Giường đơn","amenities":["wifi"],"evidenceNote":"Dữ liệu DEMO, không mô tả phòng thực."}','confirmed',1,SYSUTCDATETIME(),@actor),
      ('Room 301',N'Phòng Mây · DEMO','Double',450000,90000,N'Trống',N'Phòng mẫu để thử đặt phòng local.',N'{"maxGuests":2,"bedCount":1,"bedType":"Giường đôi","amenities":["wifi","air_conditioning"],"evidenceNote":"Dữ liệu DEMO, không mô tả phòng thực."}','confirmed',1,SYSUTCDATETIME(),@actor);
    INSERT dbo.RoomHousekeeping(room_id,status,revision,updated_by,updated_at_utc)
      SELECT room_id,'Ready',1,@actor,SYSUTCDATETIME() FROM dbo.Rooms;
    INSERT dbo.Services(service_name,unit_price) VALUES(N'Suất ăn nhẹ · DEMO',30000),(N'Giặt đồ · DEMO',50000);
    INSERT dbo.ServiceGuestPolicies(service_id,revision,details_json,updated_by,updated_at_utc)
      SELECT service_id,1,N'{"enabled":true,"propertyIds":[1],"group":"Tiện ích","icon":"laundry","description":"Dịch vụ mẫu local","unit":"use","maxQuantity":10,"weekdays":[1,2,3,4,5,6,7],"opensAt":"00:00","closesAt":"23:59","requiresConfirmation":false}',@actor,SYSUTCDATETIME() FROM dbo.Services;
    UPDATE dbo.HomestayInstallerState SET seeded=1 WHERE id=1;
END;
COMMIT;
