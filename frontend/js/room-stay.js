// NOTE FRONTEND: Thao tác lưu trú trực tiếp trên thẻ phòng: đặt giờ, nhận/hủy, xem preview và thanh toán.
// Luồng chung: sự kiện người dùng → kiểm tra dữ liệu/trạng thái → gọi API hoặc dựng giao diện → cập nhật kết quả.
let stayRoom = null, stayVersion = 0, stayBusy = false, stayReady = false, stayPreview = null;
let roomBookings = [], stayCustomers = [];
const stayEl = id => document.getElementById('stay-'+id);
// NOTE FRONTEND: Chọn các booking liên quan đến phòng đang mở để hiển thị lịch và thao tác.
function roomStayBookings(roomId) {
    const now = vietnamNow();
    return roomBookings.filter(b => b.roomId === roomId && (b.status === 'CheckedIn'
        || (b.status === 'Confirmed' && Date.parse(b.scheduledEndAt || (b.checkoutAt || b.checkoutDate+'T00:00')+'+07:00') > Date.parse(now+'+07:00'))))
        .sort((a,b) => (a.status === 'CheckedIn' ? -1 : b.status === 'CheckedIn' ? 1
            : (a.checkinAt || a.checkinDate).localeCompare(b.checkinAt || b.checkinDate)));
}
// Tình trạng lịch lưu trú tách riêng khỏi tình trạng vệ sinh.
function roomCardStatus(room) {
    if (room.status === 'Bảo trì') return ['Bảo trì','badge-maintenance','Bảo trì'];
    const bookings = roomStayBookings(room.roomId);
    if (bookings.some(b => b.status === 'CheckedIn') || room.status === 'Đang sử dụng') return ['Có khách đang ở','badge-occupied','Đang sử dụng'];
    if (bookings.length || room.status === 'Đã đặt') return ['Đã đặt · Chưa nhận phòng','badge-booked','Đã đặt'];
    return ['Trống theo lịch','badge-available','Trống'];
}
// NOTE FRONTEND: Đóng vùng thao tác khi không bận và vô hiệu dữ liệu/yêu cầu còn chờ của lần mở cũ.
function closeRoomStay() {
    if (stayBusy) return;
    stayVersion++; stayReady = false; stayRoom = null; stayPreview = null;
    document.getElementById('room-stay-modal').classList.remove('show');
}
// NOTE FRONTEND: Hiện thông báo thành công/lỗi ngay tại vùng thao tác lưu trú.
function stayMessage(message, error = false) {
    stayEl('message').textContent = message;
    stayEl('message').className = error ? 'form-error' : 'text-muted';
}
// NOTE FRONTEND: Khóa các điều khiển khi thao tác đang ghi để không tạo nhiều yêu cầu chồng nhau.
function lockStay(locked) {
    stayBusy = locked;
    if (locked) stayEl('title').focus();
    document.querySelectorAll('#room-stay-modal button, #room-stay-modal input, #room-stay-modal select, #room-stay-modal textarea').forEach(el => { el.disabled = locked; });
    stayEl('save').disabled = locked || !stayReady || !stayRoom?.hourlyPrice || stayRoom?.status === 'Bảo trì' || !!stayRoom?.propertyPaused;
    stayEl('close').disabled = locked;
    stayEl('save').setAttribute('aria-busy',String(locked));
    if (!locked && stayReady && stayRoom) renderStayBookings();
    stayEl('checkout-confirm').disabled = locked || !stayPreview || stayPreview.ledger?.balanceDue !== 0 || Number(stayPreview.pendingServiceRequests)>0;
    if (!locked) stayEl('close').focus();
}
// NOTE FRONTEND: Mở đúng phòng, tải lịch/khách và dựng lại các lựa chọn dựa trên trạng thái mới nhất.
async function openRoomStay(room) {
    if (stayBusy) return;
    const version = ++stayVersion; stayRoom = room; stayReady = false; stayPreview = null;
    stayEl('title').textContent = room.roomCode+' · '+room.roomName;
    stayEl('summary').textContent = room.roomType+' · '+hourlyPriceLabel(room);
    const photo=RoomPhotos.create(room);stayEl('photo').replaceChildren();stayEl('photo').hidden=!photo;
    if(photo)stayEl('photo').append(photo);
    stayEl('bookings').replaceChildren(); stayEl('invoice').hidden = true;
    stayEl('customer').replaceChildren(); stayEl('note').value = '';
    const start = new Date(Date.now()+7*3600000+5*60000).toISOString().slice(0,16);
    stayEl('checkin').value = start; stayEl('checkin').min = vietnamNow().slice(0,16);
    stayEl('checkout').value = new Date(Date.parse(start+'+07:00')+7*3600000+2*3600000).toISOString().slice(0,16);
    stayEl('estimate').textContent = '';stayEl('form').hidden = false;
    openModal('room-stay-modal');lockStay(true);stayMessage('Đang tải lịch phòng và khách hàng…');
    try {
        const [fresh, bookings, customers] = await Promise.all([apiGet('/rooms/'+room.roomId),apiGetBookingPages({includeActive:true}),apiGet('/customers')]);
        if (version !== stayVersion) return;
        if (fresh.roomId !== room.roomId) throw new Error('Chưa xác nhận được thông tin phòng.');
        roomBookings = expectList(bookings);stayCustomers = expectList(customers);stayRoom = fresh;stayReady = true;
        const gallery=RoomPhotos.create(fresh,{gallery:true});
        stayEl('photo').replaceChildren();
        stayEl('photo').hidden=!gallery;
        if(gallery)stayEl('photo').append(gallery);
        stayEl('summary').textContent = [fresh.propertyName,fresh.propertyAddress,fresh.roomType,roomCardStatus(fresh)[0],
            fresh.status==='Bảo trì'?'':roomHousekeepingLabel(fresh),fresh.description || 'Chưa có mô tả'].filter(Boolean).join(' · ');
        const placeholder = textNode('option','Chọn khách hàng');placeholder.value = '';stayEl('customer').appendChild(placeholder);
        stayCustomers.forEach(c => { const option=textNode('option',c.fullName+' · '+(c.phone || c.cccd || ''));option.value=String(c.customerId);stayEl('customer').appendChild(option); });
        renderStayBookings();renderTable(currentRooms);
        stayMessage(fresh.hourlyPrice ? 'Giờ Việt Nam · '+hourlyPriceLabel(fresh)+'. Làm tròn lên mỗi giờ.'+(fresh.hourlyPackages?' Tối thiểu gói 2 giờ; tự chọn gói có tổng tiền thấp nhất.':'')
            : 'Chưa khai báo giá giờ. Quản lý chọn “Sửa thông tin phòng” để nhập giá trước khi đặt.');
        stayEl('form').hidden = fresh.status === 'Bảo trì' || !!fresh.propertyPaused;
        if(fresh.propertyPaused)stayMessage('Cơ sở đang tạm dừng nhận đơn mới. Vẫn có thể xử lý các đơn đã đặt.');
        stayEl('edit').hidden = !roomAdmin();
        const admin=stayEl('admin-extra');admin.replaceChildren();
        if(roomAdmin()) {
            if(typeof openRoomPhotos==='function')admin.appendChild(actionButton('Quản lý ảnh phòng','btn btn-secondary',()=>{closeRoomStay();openRoomPhotos(fresh);}));
            if(typeof openGuestDetails==='function')admin.appendChild(actionButton('Sức chứa & tiện nghi cho khách','btn btn-secondary',()=>{const selected=stayRoom;closeRoomStay();openGuestDetails(selected);}));
            admin.appendChild(actionButton(fresh.status==='Bảo trì'?'Kích hoạt':'Bảo trì','btn btn-secondary',async()=>{closeRoomStay();await changeRoomStatus(fresh);}));
            admin.appendChild(actionButton('Xóa phòng','btn btn-danger',async()=>{closeRoomStay();await deleteRoom(fresh.roomId,fresh.roomCode);}));
        }
        updateStayEstimate();
    } catch (err) { if (version === stayVersion) {stayReady = false;stayMessage(err.message || 'Không tải được lịch phòng. Hãy đóng và mở lại.',true);} }
    finally { if (version === stayVersion) lockStay(false); }
}
// NOTE FRONTEND: Liệt kê booking đang hiệu lực và các nút nhận/hủy/trả theo trạng thái, thời gian.
function renderStayBookings() {
    const target=stayEl('bookings');target.replaceChildren();
    const list=roomStayBookings(stayRoom.roomId);
    if (!list.length) {target.appendChild(textNode('p','Chưa có lịch đặt sắp tới.','text-muted'));return;}
    list.forEach(b => {
        const item=textNode('article','','stay-booking');
        item.appendChild(textNode('strong','BK'+b.bookingId+' · '+b.customerName));
        item.appendChild(textNode('p',bookingTime(b,'checkin')+' → '+bookingTime(b,'checkout'),'text-muted'));
        item.appendChild(textNode('span',b.status === 'CheckedIn' ? 'Có khách đang ở' : 'Đã đặt · Chưa nhận phòng','badge '+(b.status === 'CheckedIn' ? 'badge-occupied' : 'badge-booked')));
        const actions=textNode('div','','room-actions');
        if (b.status === 'Confirmed') {
            const check=actionButton('Nhận phòng','btn btn-primary',() => stayTransition(b,'checkin'));
            const now=Date.parse(vietnamNow()+'+07:00');
            check.disabled=now<Date.parse(b.scheduledStartAt || (b.checkinAt || b.checkinDate+'T00:00')+'+07:00') || now>=Date.parse(b.scheduledEndAt || (b.checkoutAt || b.checkoutDate+'T00:00')+'+07:00');
            if(check.disabled) check.title='Chỉ nhận trong khung ngày/giờ đã đặt.';
            actions.appendChild(check);
            actions.appendChild(actionButton('Hủy đặt','btn btn-secondary',() => stayTransition(b,'cancel')));
        } else actions.appendChild(actionButton('Xem bảng kê / trả phòng','btn btn-primary',() => previewStayCheckout(b)));
        item.appendChild(actions);target.appendChild(item);
    });
}
// NOTE FRONTEND: Tính và hiển thị tiền gói giờ tạm tính từ các ô nhận/trả; chưa gồm dịch vụ.
function updateStayEstimate() {
    stayEl('estimate').textContent='';
    try {
        const {hours,total,quote}=stayInput();
        stayEl('estimate').textContent=hourlyChargeLabel(quote,hours)+' = '+formatMoney(total)+' tiền phòng. Dịch vụ tính riêng khi trả phòng.';
    } catch (_) { /* Inline validation is shown on submission. */ }
}
// NOTE FRONTEND: Kiểm tra thời gian Việt Nam, giá giờ đã tải và thời lượng; làm tròn giờ và chọn báo giá gói.
function stayInput() {
    if (!stayReady || !stayRoom?.hourlyPrice) throw new Error('Phòng chưa có giá giờ hoặc chưa tải xong.');
    const start=stayEl('checkin').value,end=stayEl('checkout').value;
    const parse=value => {
        if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(value)) throw new Error('Chọn đủ ngày và giờ nhận/trả phòng.');
        const time=Date.parse(value+'+07:00');
        if (!Number.isFinite(time) || new Date(time+7*3600000).toISOString().slice(0,16)!==value) throw new Error('Ngày giờ không hợp lệ.');
        return time;
    };
    const a=parse(start),b=parse(end);
    if (start<vietnamNow().slice(0,16) || b<=a) throw new Error('Giờ nhận không trong quá khứ; giờ trả phải sau giờ nhận.');
    const hours=Math.ceil((b-a)/3600000),quote=quoteHourly(stayRoom.hourlyPrice,stayRoom.hourlyPackages,hours),total=quote.total;
    return {start,end,hours,total,quote};
}
// NOTE FRONTEND: Gửi booking giờ với phòng/khách đã chọn; nếu kết quả mạng không chắc chắn thì bắt tải lại trạng thái trước khi đặt tiếp.
async function saveRoomStay() {
    if (stayBusy || !stayReady || stayRoom?.status === 'Bảo trì' || stayRoom?.propertyPaused) return;
    let data;
    try {
        const range=stayInput(),customerId=Number(stayEl('customer').value);
        if (!stayCustomers.some(c => c.customerId===customerId)) throw new Error('Hãy chọn khách hàng. Nếu chưa có, thêm tại mục Khách hàng.');
        data={billingUnit:'Hour',roomId:stayRoom.roomId,customerId,checkinAt:range.start,checkoutAt:range.end,note:validText(stayEl('note').value,'Ghi chú',500,false),expectedRoomTotal:range.total};
    } catch(err) {stayMessage(err.message,true);return;}
    lockStay(true);stayMessage('Đang ghi nhận đặt phòng…');
    try {
        const result=await apiPost('/bookings',data);
        if(result.success!==true) throw new Error(result.message || 'Chưa xác nhận được đặt phòng.');
        showAlert(result.message || 'Đã đặt phòng.','success');
        stayBusy=false;await openRoomStay(stayRoom);await loadRooms();
    } catch(err) {
        // Do not repeat a write after an uncertain network result. Reload authoritative state first.
        stayReady=false;stayMessage((err.message || 'Chưa xác nhận kết quả.')+' Đóng và mở lại phòng để kiểm tra lịch trước khi đặt lại.',true);
        lockStay(false);await loadRooms();
    }
}
// NOTE FRONTEND: Thực hiện chuyển trạng thái như nhận hoặc hủy booking sau xác nhận và làm mới dữ liệu.
async function stayTransition(booking, action) {
    if(stayBusy || !stayReady) return;
    if(!await askConfirmation((action==='checkin'?'Nhận phòng cho ':'Hủy đặt phòng của ')+booking.customerName+' (BK'+booking.bookingId+')?')) return;
    if(stayBusy || !stayReady) return;
    lockStay(true);
    try {
        const res=await apiPut(action==='checkin'?'/checkin/'+booking.bookingId:'/bookings/'+booking.bookingId+'/cancel',action==='checkin'?{expectedRevision:booking.stayRevision}:{});
        if(res.success!==true) throw new Error(res.message || 'Chưa xác nhận kết quả.');
        showAlert(res.message,'success');stayBusy=false;await openRoomStay(stayRoom);await loadRooms();
    } catch(err) {stayReady=false;stayMessage(err.message+' Hãy đóng và mở lại để kiểm tra trạng thái.',true);lockStay(false);await loadRooms();}
}
// NOTE FRONTEND: Tải hóa đơn tạm tính cho booking từ thẻ phòng trước khi yêu cầu thanh toán.
async function previewStayCheckout(booking) {
    if(stayBusy || !stayReady) return;
    lockStay(true);stayPreview=null;stayEl('invoice').hidden=true;
    try {
        const p=await apiGet('/checkout/preview/'+booking.bookingId);
        if(p.success!==true || !validStayInvoice(p,booking.bookingId)) throw new Error('Không tải được hóa đơn hợp lệ. Hãy tải lại.');
        stayPreview=p;stayEl('invoice').hidden=false;
        stayEl('invoice-summary').textContent='BK'+p.bookingId+' · '+p.customerName+' · Tiền phòng '+formatMoney(p.roomTotal)+' + dịch vụ '+formatMoney(p.serviceTotal)+' = '+formatMoney(p.grandTotal);
        const lines=stayEl('invoice-lines');lines.replaceChildren();
        lines.appendChild(textNode('p',p.billingUnit==='Hour' ? hourlyChargeLabel(quoteHourly(p.pricePerHour,p.hourlyPackages,p.billedHours),p.billedHours)+' (giá đã chốt).' : nightlyChargeLabel(quoteNightly(p.pricePerNight,p.nightlyPricing,p.checkinDate,p.checkoutDate),p.nightlyPricing)));
        if(p.stayPolicy)lines.appendChild(textNode('p','Nhận thực tế '+stayTimeLabel(p.actualCheckinAt)+' · Trả dự kiến '+stayTimeLabel(p.scheduledEndAt)+' · Miễn '+p.stayPolicy.graceMinutes+' phút · Gia hạn '+formatMoney(p.extensionTotal)+' · Quá giờ '+formatMoney(p.overstayTotal)+'. Trả sớm không giảm tiền.'));
        p.services.forEach(s=>lines.appendChild(textNode('p',s.serviceName+' × '+s.quantity+' · '+formatMoney(s.totalPrice))));
        stayEl('services-link').href='checkout.html?bookingId='+p.bookingId;
        stayEl('ledger-link').href='payments.html?booking='+p.bookingId;
        if(p.voucherCode)lines.appendChild(textNode('p','Mã '+p.voucherCode+' đã giảm '+formatMoney(p.discountAmount)));
        lines.appendChild(textNode('p','Đã thu ròng: '+formatMoney(p.ledger?.netReceived||0)+' · Còn phải thu: '+formatMoney(p.ledger?.balanceDue||0)));
        stayMessage(p.ledger?.balanceDue===0?'Đối chiếu bảng kê rồi xác nhận trả phòng.':'Cần thu hoặc đối soát số còn lại tại Sổ thanh toán, sau đó mở lại bảng kê.');
    } catch(err) {stayMessage(err.message,true);}
    finally {lockStay(false);}
}
// NOTE FRONTEND: Kiểm tra cấu trúc, giá và các tổng của preview để không cho thu tiền bằng dữ liệu thiếu/sai.
function validStayInvoice(p,id) {
    if(!p || p.bookingId!==id || !Array.isArray(p.services)) return false;
    const money=n=>Number.isSafeInteger(n) && n>=0 && n<=999999999999;
    if(![p.roomTotal,p.serviceTotal,p.grandTotal].every(money)) return false;
    let units=p.nights,rate=p.pricePerNight;
    if(p.billingUnit==='Hour') {
        if(!p.checkinAt || !p.checkoutAt) return false;
        units=p.billedHours;rate=p.pricePerHour;
        const elapsed=Date.parse(p.checkoutAt+'+07:00')-Date.parse(p.checkinAt+'+07:00');
        if(elapsed<=0 || Math.ceil(elapsed/3600000)!==units) return false;
    } else if((Date.parse(p.checkoutDate)-Date.parse(p.checkinDate))/86400000!==units) return false;
    return Number.isSafeInteger(units) && units>0 && money(rate) && (p.billingUnit==='Hour'?validHourlyInvoice(p):validNightlyInvoice(p))
        && p.grandTotal===p.roomTotal+p.serviceTotal && p.services.every(s=>money(s.totalPrice))
        && p.services.reduce((sum,s)=>sum+s.totalPrice,0)===p.serviceTotal;
}
// NOTE FRONTEND: Gửi thanh toán/trả phòng cho booking, sau thành công đọc trạng thái phòng và hóa đơn từ server.
async function payRoomStay() {
    if(stayBusy || !stayReady || !stayPreview || stayPreview.ledger?.balanceDue!==0 || Number(stayPreview.pendingServiceRequests)>0) return;
    const p=stayPreview;
    if(!await askConfirmation('Xác nhận trả phòng BK'+p.bookingId+' và lưu bảng kê cuối? Khoản thu đã được ghi nhận riêng trong sổ thanh toán.')) return;
    if(stayBusy || stayPreview!==p) return;
    lockStay(true);
    try {
        const result=await apiPost('/checkout/'+p.bookingId,{expectedGrandTotal:p.grandTotal,expectedStayRevision:p.stayRevision});
        if(result.success!==true) throw new Error(result.message || 'Chưa xác nhận trả phòng.');
        stayEl('invoice').hidden=true;showAlert('Đã trả phòng. Bảng kê HD'+result.paymentId+' đã lưu.','success');
        stayBusy=false;await openRoomStay(stayRoom);await loadRooms();
    } catch(err) {
        stayPreview=null;stayReady=false;stayEl('invoice').hidden=true;
        stayMessage(err.message+' Kiểm tra hóa đơn đã thu tại mục Trả phòng trước khi thử lại.',true);lockStay(false);await loadRooms();
    }
}
// NOTE FRONTEND: Chuyển sang form chỉnh sửa danh mục phòng bằng thông tin phòng đang mở.
function editStayRoom() { if(stayRoom && !stayBusy) {const room=stayRoom;closeRoomStay();openEditModal(room);} }
document.addEventListener('DOMContentLoaded',()=>{
    ['checkin','checkout'].forEach(id=>stayEl(id).addEventListener('input',updateStayEstimate));
});
