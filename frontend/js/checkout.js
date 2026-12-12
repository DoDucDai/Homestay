// NOTE FRONTEND: Dịch vụ trong lưu trú, hóa đơn tạm tính, thanh toán và in lại hóa đơn chính thức; không dùng DOM để chốt số tiền.
// Luồng chung: sự kiện người dùng → kiểm tra dữ liệu/trạng thái → gọi API hoặc dựng giao diện → cập nhật kết quả.
checkLogin();
let currentCheckoutBookingId = null, checkoutPreviewReady = false, checkoutSubmitting = false;
let checkoutPreviewVersion = 0, checkoutListVersion = 0, paymentListVersion = 0, serviceCatalogVersion = 0;
let officialInvoice = null, availableServices = [], servicesReady = false, serviceBusy = false, currentCheckoutQuote = null;
const invoiceFields = ['id','customer','room','checkin','checkout','nights','price-per-night','room-total','service-total','grand-total','paid-at','method','warning','scheduled-start','scheduled-end','actual-checkin','actual-checkout','booked-total','extension-total','overstay-total','stay-policy'];
let currentExtensionQuote=null;
function checkoutBalanceDue(p){
    return Math.max(0,p.grandTotal-(p.ledger?.netReceived??0));
}
function checkoutServiceLink(booking,request){
    return 'services.html?'+new URLSearchParams({booking,...(request?{request}:{})});
}
// NOTE FRONTEND: Đồng bộ nút thêm dịch vụ, thu tiền, in và đóng theo preview đã sẵn sàng, đang ghi hay đã có hóa đơn.
function serviceOrderStorageKey() {
    return 'desk-service:'+currentUser?.userId+':'+currentCheckoutBookingId;
}
function pendingServiceOrder(){
    if(!currentCheckoutBookingId || !currentUser)return null;
    try{return JSON.parse(sessionStorage.getItem(serviceOrderStorageKey()));}catch{return null;}
}
function updateCheckoutControls() {
    const pending=pendingServiceOrder();
    const locked = checkoutSubmitting || serviceBusy;
    document.getElementById('extension-controls').hidden=!!officialInvoice || !checkoutPreviewReady || !currentCheckoutQuote?.stayPolicy;
    document.getElementById('extension-preview-btn').disabled=locked;
    document.getElementById('extension-confirm-btn').disabled=locked || !currentExtensionQuote;
    document.getElementById('extension-end').disabled=locked;
    document.getElementById('extension-accepted').disabled=locked;
    document.getElementById('invoice-state').textContent = officialInvoice ? 'Đã thanh toán · Hóa đơn đã lưu'
        : checkoutSubmitting ? 'Đang lưu trả phòng' : serviceBusy ? 'Đang cập nhật dịch vụ'
        : checkoutPreviewReady ? 'Chưa thanh toán · Bản tạm tính' : 'Chưa có dữ liệu hóa đơn đã xác nhận';
    document.getElementById('invoice-actions-header').hidden = !!officialInvoice;
    document.getElementById('checkout-confirm-btn').setAttribute('aria-busy',String(checkoutSubmitting));
    document.getElementById('service-save-btn').setAttribute('aria-busy',String(serviceBusy));
    document.getElementById('checkout-confirm-btn').disabled = !checkoutPreviewReady || locked || !!pending || !!officialInvoice || Number(currentCheckoutQuote?.pendingServiceRequests)>0 || !currentCheckoutQuote?.ledger || checkoutBalanceDue(currentCheckoutQuote)!==0;
    document.getElementById('checkout-confirm-btn').hidden = !!officialInvoice;
    document.getElementById('checkout-confirm-btn').textContent = checkoutSubmitting ? 'Đang ghi nhận...' : 'Xác nhận trả phòng';
    document.getElementById('checkout-cancel-btn').disabled = locked;
    document.getElementById('payment-controls').hidden = !!officialInvoice;
    document.getElementById('add-service-btn').disabled = locked || !checkoutPreviewReady || !!officialInvoice;
    document.getElementById('add-service-btn').textContent=pending?'Kiểm tra lần thêm dịch vụ trước':'Thêm dịch vụ';
    document.getElementById('add-service-btn').hidden = !!officialInvoice;
    document.getElementById('invoice-print-btn').disabled = !officialInvoice || locked;
    document.getElementById('invoice-preview-btn').disabled = !officialInvoice || locked;
    document.getElementById('service-save-btn').disabled = !servicesReady || locked;
    document.getElementById('service-cancel-btn').disabled = locked;
    document.getElementById('service-select').disabled = locked || !servicesReady || !!pending;
    document.getElementById('service-quantity').disabled = locked || !!pending;
    document.getElementById('service-save-btn').textContent=pending?'Xác nhận lại lần thêm này':'Thêm dịch vụ';
    document.querySelectorAll('#invoice-services button').forEach(button => { button.disabled = locked || !checkoutPreviewReady; });
}
// NOTE FRONTEND: Xóa số liệu và hóa đơn cũ, đặt các nút về trạng thái chưa có preview hợp lệ.
function resetCheckoutPreview() {
    checkoutPreviewReady = false; officialInvoice = null; currentCheckoutQuote = null;currentExtensionQuote=null;
    document.getElementById('checkout-balance').textContent='Đang tải số tiền…';
    document.getElementById('checkout-pending-services').hidden=true;
    document.getElementById('extension-accepted').checked=false;document.getElementById('extension-status').textContent='';
    invoiceFields.forEach(key => { document.getElementById('inv-' + key).textContent = '--'; });
    tableState('invoice-services', 5, 'Chưa tải bảng kê dịch vụ.'); updateCheckoutControls();
}
// NOTE FRONTEND: Chỉ đóng khi không đang thanh toán/sửa dịch vụ, vô hiệu phản hồi preview còn chờ và dọn hộp dịch vụ.
function closeCheckoutModal() {
    if (checkoutSubmitting || serviceBusy) return;
    closePrintPreview();
    checkoutPreviewVersion++; serviceCatalogVersion++; currentCheckoutBookingId = null;
    resetCheckoutPreview(); document.getElementById('checkout-status').textContent = '';
    document.getElementById('checkout-modal').classList.remove('show'); closeServiceModal();
}
// NOTE FRONTEND: Đối chiếu bookingId, thời gian, giá giờ/đêm, các dòng dịch vụ và phép cộng tổng tiền trước khi cho thu tiền.
function isValidCheckoutPreview(p, bookingId) {
    if (!p || p.bookingId !== bookingId) return false;
    if(p.stayPolicy && (!Number.isInteger(p.stayRevision) || p.stayRevision<0))return false;
    if (!['pricePerNight','roomTotal','serviceTotal','grandTotal'].every(key => Number.isSafeInteger(p[key]) && p[key] >= 0 && p[key] <= 999999999999)) return false;
    if (p.billingUnit === 'Hour') {
        const elapsed=Date.parse(p.checkoutAt+'+07:00')-Date.parse(p.checkinAt+'+07:00');
        if(!Number.isFinite(elapsed) || elapsed<=0 || Math.ceil(elapsed/3600000)!==p.billedHours
            || !validHourlyInvoice(p)) return false;
    } else {
    if (!Number.isInteger(p.nights) || p.nights <= 0) return false;
    if (![p.checkinDate,p.checkoutDate].every(value => typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value) && Number.isFinite(Date.parse(value)))) return false;
    if ((Date.parse(p.checkoutDate)-Date.parse(p.checkinDate))/86400000 !== p.nights) return false;
    if(!validNightlyInvoice(p)) return false;
    }
    return Array.isArray(p.services) && p.grandTotal === p.roomTotal+p.serviceTotal
        && p.services.every(s => Number.isInteger(s.bookingServiceId) && s.bookingServiceId > 0 && Number.isInteger(s.quantity) && s.quantity > 0
            && Number.isFinite(s.unitPrice) && s.unitPrice >= 0 && Number.isSafeInteger(s.totalPrice) && s.totalPrice >= 0)
        && p.services.reduce((sum,s) => sum+s.totalPrice,0) === p.serviceTotal;
}
// NOTE FRONTEND: Dựng nội dung hóa đơn tạm hoặc chính thức từ dữ liệu server, kèm bảng kê dịch vụ và cảnh báo.
function renderInvoice(p, official = false) {
    for(const [id,value] of Object.entries({
        'scheduled-start':stayTimeLabel(p.scheduledStartAt), 'scheduled-end':stayTimeLabel(p.scheduledEndAt),
        'actual-checkin':stayTimeLabel(p.actualCheckinAt), 'actual-checkout':p.actualCheckoutAt?stayTimeLabel(p.actualCheckoutAt):'Chưa trả · Báo giá lúc '+stayTimeLabel(p.previewedAt),
        'booked-total':formatMoney(p.bookedRoomTotal??p.roomTotal)+(p.voucherCode?' − '+formatMoney(p.discountAmount)+' (mã '+p.voucherCode+')':''),'extension-total':formatMoney(p.extensionTotal??0),
        'overstay-total':formatMoney(p.overstayTotal??0),
        'stay-policy':p.stayPolicy?'Miễn '+p.stayPolicy.graceMinutes+' phút quá giờ · Dọn '+p.stayPolicy.cleaningMinutes+' phút · Trả sớm không giảm tiền':'Điều kiện cũ; không tự áp phụ thu mới'
    }))document.getElementById('inv-'+id).textContent=value;
    document.getElementById('invoice-title').textContent = official ? 'Hóa đơn HD' + p.paymentId : 'Tạm tính BK' + p.bookingId;
    const values = {id: official ? 'HD'+p.paymentId : 'BK'+p.bookingId, customer:p.customerName || '', room:(p.roomCode || '')+' — '+(p.roomName || ''),
        checkin:bookingTime(p,'checkin'), checkout:bookingTime(p,'checkout'), nights:p.billingUnit==='Hour'?p.billedHours+' giờ':p.nights+' đêm',
        'price-per-night':p.billingUnit==='Hour'?(p.hourlyPackages?hourlyChargeLabel(quoteHourly(p.pricePerHour,p.hourlyPackages,p.billedHours),p.billedHours):formatMoney(p.pricePerHour)+' / giờ'):p.nightlyPricing?nightlyChargeLabel(quoteNightly(p.pricePerNight,p.nightlyPricing,p.checkinDate,p.checkoutDate),p.nightlyPricing):formatMoney(p.pricePerNight)+' / đêm', 'room-total':formatMoney(p.roomTotal), 'service-total':formatMoney(p.serviceTotal),
        'grand-total':formatMoney(p.grandTotal), 'paid-at':official ? (p.paidAt || '--').replace('T',' ') : 'Chưa thanh toán',
        method:official ? p.paymentMethod : 'Chưa ghi nhận', warning:[p.snapshotEstimated ? 'Giá dữ liệu cũ được dựng lại, cần đối soát.' : '', p.reconciliationWarning || ''].filter(Boolean).join(' ')};
    Object.entries(values).forEach(([key,value]) => { document.getElementById('inv-'+key).textContent = value; });
    const body = document.getElementById('invoice-services'); body.replaceChildren();
    if (!p.services.length) tableState('invoice-services',official ? 4 : 5,'Chưa sử dụng dịch vụ.');
    p.services.forEach(s => {
        const actions=[];
        if(!official){
            if(s.guestServiceRequestId){
                const link=textNode('a','Điều chỉnh yêu cầu','btn btn-secondary');
                link.href=checkoutServiceLink(p.bookingId,s.guestServiceRequestId);
                actions.push(link);
            }else actions.push(actionButton('Hủy dòng','btn btn-danger',()=>removeBookingService(s.bookingServiceId)));
        }
        appendTableRow(body,[s.serviceName,s.quantity,formatMoney(s.unitPrice),formatMoney(s.totalPrice)],actions);
    });
}
document.addEventListener('DOMContentLoaded', async () => {
    if (!await checkLogin()) return;
    loadCheckedInBookings(); loadPayments();
    const query = new URLSearchParams(window.location.search);
    const bookingId = query.get('bookingId');
    if(bookingId && /^[1-9]\d*$/.test(bookingId) && Number.isSafeInteger(Number(bookingId))) openCheckoutModal(Number(bookingId));
    const id = query.get('paymentId');
    if (id && /^[1-9]\d*$/.test(id) && Number.isSafeInteger(Number(id))) openPayment(Number(id));
    else if (id !== null) showAlert('Mã hóa đơn trong liên kết không hợp lệ. Hãy chọn hóa đơn từ danh sách.','error');
});
// NOTE FRONTEND: Lấy các lượt đang lưu trú để chọn trả phòng; phản hồi cũ không được ghi đè danh sách mới.
async function loadCheckedInBookings() {
    const version = ++checkoutListVersion; tableState('checkout-tbody',6,'Đang tải khách đang ở...');
    document.getElementById('stays-result').textContent = 'Đang tải khách đang ở…';
    try {
        const bookings = await apiGetBookingPages({status: 'CheckedIn'});
        if (version === checkoutListVersion) renderTable(bookings);
    } catch (err) {
        if (version !== checkoutListVersion) return;
        document.getElementById('stays-result').textContent = 'Chưa tải được khách đang ở. Hãy thử tải lại.';
        tableState('checkout-tbody',6,err.message || 'Không tải được danh sách lưu trú.'); showRequestError(err,'Lỗi tải khách đang ở.');
    }
}
// NOTE FRONTEND: Dựng danh sách lượt đang ở và nút mở hóa đơn tạm tính theo bookingId.
function renderTable(bookings) {
    const body = document.getElementById('checkout-tbody'); body.replaceChildren();
    document.getElementById('stays-result').textContent = bookings.length+' booking đang ở';
    if (!bookings.length) { tableState('checkout-tbody',6,'Không có khách nào đang lưu trú'); return; }
    pageRows('stays', bookings, renderTable).forEach(b => appendTableRow(body,[textNode('strong','BK'+b.bookingId),b.customerName || '',b.roomCode || '',bookingTime(b,'checkin'),bookingTime(b,'checkout')],
        [actionButton('Dịch vụ & Check-out','btn btn-primary',() => openCheckoutModal(b.bookingId))]));
}
// NOTE FRONTEND: Đọc danh sách hóa đơn đã thanh toán cho khu vực tra cứu/in lại.
async function loadPayments() {
    const version = ++paymentListVersion; tableState('payments-tbody',6,'Đang tải hóa đơn đã thu...');
    document.getElementById('payments-result').textContent = 'Đang tải hóa đơn…';
    try {
        const list = expectList(await apiGet('/payments'));
        if (version !== paymentListVersion) return;
        renderPayments(list);
    } catch (err) { if (version === paymentListVersion) {
        document.getElementById('payments-result').textContent = 'Chưa tải được hóa đơn. Hãy thử tải lại.';
        tableState('payments-tbody',6,err.message || 'Không tải được hóa đơn đã thu.');
    } }
}
// NOTE FRONTEND: Dựng các hóa đơn đã lưu và nút mở chi tiết theo paymentId, không gửi lại lệnh checkout.
function renderPayments(list) {
        const body = document.getElementById('payments-tbody'); body.replaceChildren();
        document.getElementById('payments-result').textContent = list.length+' hóa đơn đã thu';
        if (!list.length) { tableState('payments-tbody',6,'Chưa có hóa đơn đã thu.'); return; }
        pageRows('payments',list,renderPayments).forEach(p => appendTableRow(body,['HD'+p.paymentId,'BK'+p.bookingId,(p.paidAt || '').replace('T',' '),p.paymentMethod,formatMoney(p.grandTotal)],
            [actionButton('Xem / In lại','btn btn-primary',() => openPayment(p.paymentId))]));
}

// NOTE FRONTEND: Mở theo bookingId, tải preview và chỉ bật thu tiền khi nội dung trả về đã qua kiểm tra.
async function openCheckoutModal(bookingId) {
    if (checkoutSubmitting || serviceBusy) return;
    const version = ++checkoutPreviewVersion; currentCheckoutBookingId = bookingId; resetCheckoutPreview();
    document.getElementById('invoice-title').textContent = 'Tạm tính BK'+bookingId;
    document.getElementById('checkout-status').textContent = 'Đang tải hóa đơn tạm tính...'; openModal('checkout-modal');
    try {
        const p = await apiGet('/checkout/preview/'+bookingId);
        if (version !== checkoutPreviewVersion) return;
        if (p.success !== true || !isValidCheckoutPreview(p,bookingId)) throw new Error('Dữ liệu hóa đơn tạm tính không hợp lệ.');
        renderInvoice(p);
        document.getElementById('checkout-ledger-link').href='payments.html?booking='+bookingId;
        document.getElementById('checkout-balance').textContent='Đã thu ròng '+formatMoney(p.ledger?.netReceived??0)+' · Còn phải thu theo bảng kê '+formatMoney(checkoutBalanceDue(p));
        document.getElementById('checkout-pending-services').hidden=!(p.pendingServiceRequests>0);
        document.getElementById('checkout-pending-service-total').textContent=p.pendingServiceRequests+' yêu cầu chưa xử lý · Giá trị dịch vụ đang chờ '+formatMoney(p.ledger?.pendingServiceTotal??0);
        document.getElementById('checkout-service-requests-link').href=checkoutServiceLink(bookingId);
        currentCheckoutQuote=p; checkoutPreviewReady = true; document.getElementById('checkout-status').textContent = '';
    } catch (err) {
        if (version !== checkoutPreviewVersion) return;
        resetCheckoutPreview(); document.getElementById('checkout-status').textContent = err.message;
    } finally { if (version === checkoutPreviewVersion) updateCheckoutControls(); }
}
// NOTE FRONTEND: Lấy hóa đơn cố định bằng /payments/{id}; chuyển giao diện sang xem/in và ẩn các thao tác sửa/thu tiền.
async function openPayment(paymentId) {
    if (checkoutSubmitting || serviceBusy) return;
    const version = ++checkoutPreviewVersion; currentCheckoutBookingId = null; resetCheckoutPreview();
    document.getElementById('invoice-title').textContent = 'Đang tải hóa đơn HD'+paymentId;
    document.getElementById('checkout-status').textContent = 'Đang lấy bản hóa đơn đã lưu...'; openModal('checkout-modal');
    try {
        const response = await apiGet('/payments/'+paymentId), p = response.invoice;
        if (version !== checkoutPreviewVersion) return;
        if (response.success !== true || !p || p.paymentId !== paymentId || p.paymentStatus !== 'Đã thanh toán' || !isValidCheckoutPreview(p,p.bookingId)) throw new Error('Bản hóa đơn đã lưu không hợp lệ.');
        officialInvoice = p; renderInvoice(p,true); document.getElementById('checkout-status').textContent = '';
    } catch (err) { if (version === checkoutPreviewVersion) document.getElementById('checkout-status').textContent = err.message; }
    finally { if (version === checkoutPreviewVersion) updateCheckoutControls(); }
}
// NOTE FRONTEND: Chỉ mở lệnh in khi đã có hóa đơn chính thức và không còn thao tác ghi đang chạy.
function printInvoice() { if (officialInvoice && !checkoutSubmitting && !serviceBusy) window.print(); }
// NOTE FRONTEND: Chuyển sang bố cục xem trước bản in của hóa đơn chính thức, không tạo thêm thanh toán.
function previewInvoicePrint() {
    if (!officialInvoice || checkoutSubmitting || serviceBusy) return;
    document.getElementById('invoice-print-css').media = 'all';
    document.getElementById('print-preview-controls').hidden = false;
    window.scrollTo(0,0);
}
// NOTE FRONTEND: Thoát bố cục xem trước in và trả giao diện hóa đơn về trạng thái trước đó.
function closePrintPreview() {
    document.getElementById('invoice-print-css').media = 'print';
    document.getElementById('print-preview-controls').hidden = true;
}
// NOTE FRONTEND: Tải danh mục dịch vụ còn dùng được và chuẩn bị form số lượng cho booking đang ở.
async function openServiceModal() {
    if (!checkoutPreviewReady || checkoutSubmitting || serviceBusy || officialInvoice) return;
    const version = ++serviceCatalogVersion; servicesReady = false; availableServices = [];
    document.getElementById('service-select').replaceChildren(selectOption('','Đang tải...'));
    document.getElementById('service-quantity').value = '1'; document.getElementById('service-status').textContent = 'Đang tải danh mục dịch vụ...';
    document.getElementById('service-price').textContent = '--'; openModal('service-modal'); updateCheckoutControls();
    const pending=pendingServiceOrder();
    if(pending){
        document.getElementById('service-select').replaceChildren(selectOption(pending.serviceId,pending.name));
        document.getElementById('service-quantity').value=pending.quantity;
        document.getElementById('service-status').textContent='Lần thêm trước chưa có phản hồi. Xác nhận lại để đối chiếu cùng một dòng dịch vụ.';
        servicesReady=true;updateCheckoutControls();return;
    }
    try {
        const list = expectList(await apiGet('/services'));
        if (version !== serviceCatalogVersion) return;
        availableServices = list.filter(s => s.status === 'Hoạt động');
        document.getElementById('service-select').replaceChildren(selectOption('','-- Chọn dịch vụ --'),...availableServices.map(s => selectOption(s.serviceId,s.serviceName+' — '+formatMoney(s.unitPrice))));
        servicesReady = availableServices.length > 0;
        document.getElementById('service-status').textContent = servicesReady ? 'Giá được chốt tại server khi thêm.' : 'Không có dịch vụ hoạt động.';
    } catch (err) { if (version === serviceCatalogVersion) document.getElementById('service-status').textContent = err.message; }
    finally { if (version === serviceCatalogVersion) updateCheckoutControls(); }
}
// NOTE FRONTEND: Đóng form dịch vụ khi không có yêu cầu ghi còn chờ.
function closeServiceModal() {
    if (serviceBusy) return;
    serviceCatalogVersion++; servicesReady = false; document.getElementById('service-modal').classList.remove('show');
}
// NOTE FRONTEND: Tạm tính dòng dịch vụ từ dịch vụ đang chọn và số lượng để người dùng kiểm tra trước khi gửi.
function updateServicePrice() {
    const service = availableServices.find(s => s.serviceId === Number(document.getElementById('service-select').value));
    const quantity = Number(document.getElementById('service-quantity').value);
    document.getElementById('service-price').textContent = service && Number.isInteger(quantity) && quantity > 0 && quantity <= 10000
        ? formatMoney(service.unitPrice)+' × '+quantity+' = '+formatMoney(service.unitPrice*quantity) : '--';
}
// NOTE FRONTEND: Kiểm tra ID dịch vụ/số lượng rồi gửi POST thêm một dòng sử dụng; server lấy đơn giá thật từ danh mục.
async function addBookingService() {
    if (!servicesReady || !checkoutPreviewReady || serviceBusy || checkoutSubmitting || officialInvoice) return;
    const serviceId = Number(document.getElementById('service-select').value), quantity = Number(document.getElementById('service-quantity').value);
    const service=availableServices.find(s=>s.serviceId===serviceId);
    const pending=pendingServiceOrder();
    if (!pending && (!service || !Number.isInteger(quantity) || quantity < 1 || quantity > 10000)) {
        document.getElementById('service-status').textContent = 'Chọn dịch vụ và số lượng nguyên từ 1–10000.'; return;
    }
    const order=pending || {key:crypto.randomUUID(),serviceId,quantity,name:service.serviceName};
    const storage=serviceOrderStorageKey();
    try{sessionStorage.setItem(storage,JSON.stringify(order));}
    catch{document.getElementById('service-status').textContent='Cần cho phép lưu phiên để đối chiếu lần thêm dịch vụ.';return;}
    await mutateService(async()=>{
        try{
            const result=await apiPost('/bookings/'+currentCheckoutBookingId+'/services',
                {serviceId:order.serviceId,quantity:order.quantity},order.key);
            if(result.success===true)sessionStorage.removeItem(storage);
            return result;
        }catch(error){
            if([400,404,409].includes(error.status))sessionStorage.removeItem(storage);
            throw error;
        }
    });
}
// NOTE FRONTEND: Xác nhận và gửi DELETE theo ID dòng dịch vụ gọi nhầm, không phải xóa dịch vụ trong danh mục.
async function removeBookingService(id) {
    if (!checkoutPreviewReady || serviceBusy || checkoutSubmitting || officialInvoice || !await askConfirmation('Hủy dòng dịch vụ này?')) return;
    if (!checkoutPreviewReady || serviceBusy || checkoutSubmitting || officialInvoice) return;
    await mutateService(() => apiDelete('/bookings/services/'+id));
}
// NOTE FRONTEND: Bộ bao thao tác thêm/xóa: khóa điều khiển, ghi thay đổi rồi tải lại preview để tổng tiền đồng bộ.
async function mutateService(write) {
    const bookingId = currentCheckoutBookingId; serviceBusy = true; checkoutPreviewReady = false; updateCheckoutControls();
    let message = '';
    try { const res = await write(); if (res.success !== true) throw new Error(res.message || 'Chưa xác nhận được kết quả.'); }
    catch (err) { message = err.message+' Đã tải lại bảng kê; hãy kiểm tra trước khi thao tác tiếp.'; }
    finally { serviceBusy = false; closeServiceModal(); }
    await openCheckoutModal(bookingId);
    if (message) document.getElementById('checkout-status').textContent = message;
}
// NOTE FRONTEND: Gửi phương thức thanh toán cho booking; chỉ chuyển sang hóa đơn chính thức khi server trả kết quả thành công.
async function confirmCheckout() {
    if (!currentCheckoutBookingId || !checkoutPreviewReady || checkoutSubmitting || serviceBusy || officialInvoice) return;
    if(!currentCheckoutQuote?.ledger||checkoutBalanceDue(currentCheckoutQuote)!==0||currentCheckoutQuote.pendingServiceRequests>0)return;
    if (!await askConfirmation('Xác nhận trả phòng và lưu bảng kê cuối? Tiền đã ghi nhận trong sổ thanh toán.')) return;
    if (!currentCheckoutBookingId || !checkoutPreviewReady || checkoutSubmitting || serviceBusy || officialInvoice) return;
    const bookingId = currentCheckoutBookingId; checkoutSubmitting = true; updateCheckoutControls();
    document.getElementById('checkout-status').textContent = 'Đang lưu trả phòng...';
    let paymentId = null, message = '', servicesOpen=false;
    try {
        const res = await apiPost('/checkout/'+bookingId,{expectedGrandTotal:currentCheckoutQuote.grandTotal,expectedStayRevision:currentCheckoutQuote.stayRevision});
        if (res.success !== true || !Number.isInteger(res.paymentId) || res.paymentId < 1) throw new Error('Chưa xác nhận được mã hóa đơn.');
        paymentId = res.paymentId;
    } catch (err) {
        message = err.message;
        servicesOpen=err.code==='SERVICE_REQUESTS_OPEN';
        // A lost POST response may follow a successful commit. Reconcile using reads only.
        if(!servicesOpen){
            try { const list = expectList(await apiGet('/payments?bookingId='+bookingId)); paymentId = list.find(p => p.bookingId === bookingId)?.paymentId || null; }
            catch { message += ' Chưa đối soát được; tải lại danh sách hóa đơn trước khi thử tiếp.'; }
        }
    } finally { checkoutSubmitting = false; checkoutPreviewReady = false; updateCheckoutControls(); }
    loadCheckedInBookings(); loadPayments();
    if (paymentId) await openPayment(paymentId);
    else if(servicesOpen){
        await openCheckoutModal(bookingId);
        document.getElementById('checkout-status').textContent=message;
    }
    else document.getElementById('checkout-status').textContent = message+' Hãy đóng và kiểm tra lại booking/hóa đơn; không tự gửi lại thanh toán.';
}
function resetExtensionQuote() {
    currentExtensionQuote=null;document.getElementById('extension-accepted').checked=false;
    document.getElementById('extension-status').textContent='Kiểm tra lịch và báo giá trước khi gia hạn.';updateCheckoutControls();
}
async function previewStayExtension() {
    if(!checkoutPreviewReady || checkoutSubmitting || serviceBusy || officialInvoice)return;
    const id=currentCheckoutBookingId,end=document.getElementById('extension-end').value;
    resetExtensionQuote();serviceBusy=true;updateCheckoutControls();
    try {
        const quote=await apiGet('/bookings/'+id+'/extension-preview?checkoutAt='+encodeURIComponent(end+'+07:00'));
        if(quote.success!==true || !Number.isSafeInteger(quote.extraAmount) || quote.extraAmount<0 || !Number.isInteger(quote.stayRevision))throw new Error('Báo giá gia hạn chưa hợp lệ.');
        currentExtensionQuote=quote;
        document.getElementById('extension-status').textContent='Trả mới '+stayTimeLabel(quote.scheduledEndAt)+' · Thêm '+(quote.extraNights?quote.extraNights+' đêm':quote.extraHours+' giờ')+' · Phụ thu '+formatMoney(quote.extraAmount)+'.';
    } catch(error) {document.getElementById('extension-status').textContent=error.message;}
    finally {serviceBusy=false;updateCheckoutControls();}
}
async function confirmStayExtension() {
    if(!currentExtensionQuote || serviceBusy || checkoutSubmitting || officialInvoice)return;
    if(!document.getElementById('extension-accepted').checked){document.getElementById('extension-status').textContent='Cần xác nhận khách đồng ý báo giá.';return;}
    const reason=document.getElementById('extension-reason').value.trim();if(!reason){document.getElementById('extension-status').textContent='Nhập lý do gia hạn đã trao đổi với khách.';return;}
    const id=currentCheckoutBookingId,quote=currentExtensionQuote;
    serviceBusy=true;updateCheckoutControls();let message='';
    try {
        const result=await apiPost('/bookings/'+id+'/extend',{checkoutAt:quote.scheduledEndAt,expectedStayRevision:quote.stayRevision,expectedAmount:quote.extraAmount,accepted:true,reason});
        if(result.success!==true)throw new Error(result.message||'Chưa xác nhận gia hạn.');
        message='Đã gia hạn theo báo giá đã đồng ý.';
    } catch(error) {message=error.message+' Hãy kiểm tra lại lịch trước khi thử tiếp.';}
    finally {serviceBusy=false;currentExtensionQuote=null;}
    await openCheckoutModal(id);document.getElementById('checkout-status').textContent=message;loadCheckedInBookings();
}
