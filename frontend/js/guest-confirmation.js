// A successful request creates an unpaid hold, never proof that money was received.
const confirmationState={busy:false,attempt:null,reservation:null,polling:false,epoch:0};
const confirmEl=id=>document.getElementById('guest-confirm-'+id);
const contactEdits = new Set();
const contactKeys = ['name','phone','email','companions'];
let contactOwner = null;

function companionNames() {
    return confirmEl('companions').value.split(/\r?\n/).map(value=>value.trim()).filter(Boolean);
}
const contactFeedback = formFeedback('guest-confirm-errors', {
    'guest-confirm-name': contactNameError,
    'guest-confirm-phone': contactPhoneError,
    'guest-confirm-email': value => {
        const email = value.trim();
        if (email.length > 100) return 'Email liên hệ tối đa 100 ký tự.';
        return !email || /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) ? '' : 'Nhập email hợp lệ hoặc để trống.';
    },
    'guest-confirm-companions': () => {
        const names = companionNames(), guests = guestQuoteState.quote?.guests;
        if (names.length > guests-1) return guests === 1
            ? 'Bạn chọn 1 khách. Hãy để trống ô này hoặc tăng số khách.'
            : 'Bạn chọn '+guests+' khách. Chỉ nhập thêm tối đa '+(guests-1)+' người đi cùng hoặc tăng số khách.';
        return names.some(name=>name.length > 100) ? 'Tên mỗi người đi cùng tối đa 100 ký tự.' : '';
    }
}, input => {
    contactEdits.add(input);
    if (input === confirmEl('email') || confirmEl('profile').dataset.skippedEmail !== 'true') confirmEl('profile').hidden = true;
});

function clearBookingContact() {
    contactOwner = null;
    contactEdits.clear();
    for (const key of contactKeys) confirmEl(key).value = '';
    contactFeedback.reset();
    confirmEl('profile').hidden = true;
    quoteEl('ack').checked = false;
}

async function fillBookingContact(quote, epoch) {
    const user = await checkLogin();
    if (epoch !== confirmationState.epoch || guestQuoteState.quote !== quote ||
        confirmationState.busy || confirmationState.attempt || confirmationState.reservation) return;
    if (!user || (contactOwner !== null && user.userId !== contactOwner)) {
        clearBookingContact();
        guestQuoteState.quote=null;
        formStatus(confirmEl('status'),'Phiên đăng nhập đã thay đổi. Hãy lấy báo giá mới.',true);
        confirmationControls();
        return;
    }
    contactOwner = user.userId;
    if (user.role !== 'customer') return;
    const values = {name:user.fullName,phone:user.phone,email:user.email};
    let filled = false, skippedEmail = false;
    for (const [key,value] of Object.entries(values)) {
        const input = confirmEl(key);
        if (!value || contactEdits.has(input) || input.value) continue;
        if (key === 'email' && value.length > 100) { skippedEmail = true; continue; }
        input.value = value;
        filled = true;
    }
    const note = confirmEl('profile');
    if (filled || skippedEmail) {
        note.dataset.skippedEmail=String(skippedEmail);
        note.textContent = skippedEmail ? 'Email hồ sơ vượt 100 ký tự. Bạn có thể nhập email khác hoặc để trống.'
            : 'Đã điền từ hồ sơ của bạn. Bạn có thể đổi người liên hệ cho đơn này.';
        note.hidden = false;
        contactFeedback.refresh();
    }
}
window.addEventListener('pagehide', () => {
    confirmationState.epoch++;
    clearBookingContact();
});

function confirmationControls(){
    const quote=guestQuoteState.quote,open=quote?.state==='Open'&&Date.parse(quote.expiresAt)>Date.now();
    confirmEl('submit').disabled=confirmationState.busy||guestQuoteState.busy||(!confirmationState.attempt&&(!open||!quote.bookingEnabled||!quoteEl('ack').checked));
    confirmEl('submit').textContent=confirmationState.attempt?'Kiểm tra và gửi lại yêu cầu đã xác nhận':'Đặt phòng';
    confirmEl('hint').hidden=Boolean(quoteEl('ack').checked || confirmationState.attempt || !quote?.bookingEnabled);
    confirmEl('submit').setAttribute('aria-busy',String(confirmationState.busy));
    confirmEl('contact').disabled=confirmationState.busy||Boolean(confirmationState.attempt)||Boolean(confirmationState.reservation);
    confirmEl('form').hidden=!open&&!confirmationState.attempt;
    confirmEl('contact').hidden=!quote?.bookingEnabled;
    confirmEl('submit').hidden=!quote?.bookingEnabled&&!confirmationState.attempt;
    confirmEl('cancel').hidden=confirmationState.reservation?.status!=='PendingPayment'||confirmationState.reservation.canCancelHold===false;confirmEl('cancel').disabled=confirmationState.busy;
    if(quote&&!quote.bookingEnabled&&quote.state==='Open')confirmEl('notice').textContent='Đặt phòng trực tuyến đang được hoàn thiện. Liên hệ cơ sở để xác nhận và thanh toán.';
    else confirmEl('notice').textContent='Bạn có tối đa 15 phút để thanh toán sau khi giữ phòng. Đơn được xác nhận khi đã ghi nhận đủ tiền.';
    // Keep the reviewed choice visible until an uncertain write is reconciled.
    const locked=confirmationState.busy||Boolean(confirmationState.attempt);
    if(locked&&!confirmationState.lockedControls)confirmationState.lockedControls=[...document.querySelectorAll('.room-search-panel input,.room-search-panel select,.room-search-panel button,#explore-filters input,#explore-filters select,#guest-service-picker input,#guest-service-picker button,#guest-quote-voucher')].map(node=>({node,disabled:node.disabled}));
    const search=typeof roomSearchState==='undefined'?null:roomSearchState;
    const unavailable=search?.detail?.acceptingGuests===false||(!search?.dirty&&search?.detail?.availability?.available===false);
    quoteEl('create').disabled=guestQuoteState.busy||locked||Boolean(search?.preparing||search?.busy||unavailable);
    quoteEl('review').disabled=guestQuoteState.busy||locked||!open||!quoteEl('ack').checked;
    if(locked){for(const item of confirmationState.lockedControls)item.node.disabled=true;}
    else if(confirmationState.lockedControls){for(const item of confirmationState.lockedControls)item.node.disabled=item.disabled;confirmationState.lockedControls=null;if(typeof searchMode==='function')searchMode();if(typeof searchControls==='function')searchControls();}
}
function confirmationChanged(){
    if(confirmationState.busy||confirmationState.attempt)return;
    confirmationState.epoch++;
    contactFeedback.reset();
    confirmationState.reservation=null;confirmEl('receipt').replaceChildren();confirmEl('receipt').hidden=true;confirmEl('status').textContent='';
}
function confirmationQuoteShown(quote){
    if(confirmationState.attempt&&confirmationState.attempt.body.quoteId!==quote.quoteId)return;
    if(quote.bookingId&&!confirmationState.busy)restoreGuestReservation(quote.bookingId);
    else if(!quote.bookingId&&!confirmationState.busy&&!confirmationState.attempt){confirmationState.epoch++;confirmationState.reservation=null;confirmEl('receipt').hidden=true;confirmEl('receipt').replaceChildren();confirmEl('status').textContent='';}
    if (quote.bookingEnabled && quote.state==='Open' && !confirmationState.attempt && !confirmationState.reservation) {
        contactFeedback.refresh();
        fillBookingContact(quote,confirmationState.epoch);
    }
    confirmationControls();
}
function confirmationBody(){
    const quote=guestQuoteState.quote;if(!quote||!quote.bookingEnabled||quote.state!=='Open'||!quoteEl('ack').checked)throw Error('Hãy đọc và xác nhận báo giá còn hạn trước khi đặt phòng.');
    if (!contactFeedback.check()) throw Error(confirmEl('errors').textContent);
    const name=confirmEl('name').value.trim(),phone=confirmEl('phone').value.trim();
    const email=confirmEl('email').value.trim(),companions=companionNames();
    return {quoteId:quote.quoteId,expectedVersion:quote.version,acceptedTermsVersion:quote.terms.version,acceptedTerms:true,contact:{fullName:name,phone,email,companions}};
}
function reservationText(booking){
    const labels={PendingPayment:'Chờ thanh toán · Chưa xác nhận',Expired:'Đã hết hạn giữ chỗ',Cancelled:'Đã hủy',Confirmed:'Đã xác nhận',CheckedIn:'Đang lưu trú',CheckedOut:'Đã hoàn tất',NoShow:'Khách không đến'};
    const pending=booking.status==='PendingPayment',receipt=confirmEl('receipt');
    confirmationState.reservation=booking;quoteEl('panel').hidden=false;confirmEl('receipt').hidden=false;confirmEl('receipt').replaceChildren(
        quoteText('h3','Mã đặt phòng: '+booking.reference),quoteText('p',labels[booking.status]||booking.status),
        quoteText('p',stayTimeLabel(booking.scheduledStartAt)+' → '+stayTimeLabel(booking.scheduledEndAt)),
        quoteText('p',(pending?'Tổng cần thanh toán: ':'Giá lúc giữ chỗ: ')+exploreMoney(booking.amountDue)));
    if(booking.voucherCode&&pending)receipt.append(quoteText('p','Đã giảm '+exploreMoney(booking.discountAmount)+' với mã '+booking.voucherCode));
    if(pending)receipt.append(quoteText('p','Hạn giữ phòng: '+stayTimeLabel(booking.holdExpiresAt)));
    const servicesLink=quoteText('a',pending?'Thanh toán và quản lý đặt phòng':'Xem chi tiết đặt phòng');
    servicesLink.href='guest-bookings.html?booking='+encodeURIComponent(booking.bookingId);receipt.append(servicesLink);
    if(pending)receipt.append(quoteText('p','Mở trang quản lý đặt phòng để thanh toán và kiểm tra số tiền được server ghi nhận. Giữ chỗ sẽ tự hết hạn nếu chưa hoàn tất.'));
    if(pending&&booking.canCancelHold===false)receipt.append(quoteText('p','Đơn đã có tiền thu. Liên hệ cơ sở để xử lý hủy và hoàn tiền.'));
    formStatus(confirmEl('status'),booking.message||'Đã cập nhật trạng thái đặt phòng.',booking.status==='Expired');
    if(guestQuoteState.quote){guestQuoteState.quote.state='Reserved';guestQuoteState.quote.bookingId=booking.bookingId;guestQuoteState.quote.bookingEnabled=false;}
    quoteEl('ack').checked=false;confirmationControls();quoteControls();
}
async function continueToDemoPayment(booking){
    if(booking.status!=='PendingPayment')return false;
    try{
        const user=await checkLogin();
        if(user?.role!=='customer')return false;
        const ledger=await apiGet('/guest/bookings/'+booking.bookingId+'/ledger');
        if(ledger.vnpayEnabled&&!ledger.intents.some(intent=>intent.method!=='VnpaySandbox')){
            window.location.assign(guestPaymentPage(booking.bookingId));
            return true;
        }
        if(!ledger.simulatorEnabled||ledger.intents.some(intent=>intent.method!=='Simulator'))return false;
        try{sessionStorage.setItem(guestDemoPaymentKey(user.userId,booking.bookingId),'1');}catch{}
        window.location.assign(guestPaymentPage(booking.bookingId));
        return true;
    }catch{return false;}
}
async function confirmGuestBooking(){
    if(confirmationState.busy)return;
    // Check while the fieldset is enabled so focus can move to the first invalid input.
    let body;
    if (!confirmationState.attempt) {
        confirmEl('status').textContent='';
        try { body=confirmationBody(); }
        catch(error) {
            if (confirmEl('errors').hidden) formStatus(confirmEl('status'),error.message,true);
            return;
        }
    }
    confirmationState.busy=true;confirmationControls();
    try{
        if(!confirmationState.attempt){
            const owner=await checkLogin();
            if(!owner || (contactOwner !== null && owner.userId !== contactOwner)) {
                clearBookingContact();
                guestQuoteState.quote=null;
                throw Error('Phiên đăng nhập đã thay đổi. Hãy lấy báo giá mới.');
            }
            contactOwner=owner.userId;
            const storageKey='homestay-hold:'+owner.userId+':'+body.quoteId;
            let key;try{key=sessionStorage.getItem(storageKey);}catch{}
            if(!key){key=crypto.randomUUID();try{sessionStorage.setItem(storageKey,key);}catch{}}
            confirmationState.attempt={body,key,storageKey};
        }
    }catch(error){formStatus(confirmEl('status'),error.message,true);confirmationState.busy=false;confirmationControls();return;}
    confirmationControls();
    const attempt=confirmationState.attempt;formStatus(confirmEl('status'),'Đang kiểm tra giá, lịch phòng và tạo giữ chỗ…');
    try{
        const result=await apiPost('/guest/bookings',attempt.body,attempt.key);
        confirmationState.attempt=null;try{sessionStorage.removeItem(attempt.storageKey);}catch{}reservationText(result);
        if(await continueToDemoPayment(result))return;
        confirmEl('receipt').tabIndex=-1;confirmEl('receipt').focus();
    }catch(error){
        if(error.replacementQuote){confirmationState.attempt=null;showQuoteReplacement(guestQuoteState.quote,error.replacementQuote);confirmEl('status').textContent='Hãy đọc và xác nhận lại báo giá mới.';}
        else if(error.status>=400&&error.status<500&&error.status!==408){
            confirmationState.attempt=null;quoteEl('ack').checked=false;formStatus(confirmEl('status'),error.message,true);
            showQuoteRecovery(error);
            if(error.bookingId)await restoreGuestReservation(error.bookingId);
        }else formStatus(confirmEl('status'),'Yêu cầu có thể đã được ghi nhận. Bấm gửi lại để kiểm tra đúng đơn, không tạo yêu cầu khác.',true);
    }finally{confirmationState.busy=false;confirmationControls();}
}
async function restoreGuestReservation(id){
    const epoch=confirmationState.epoch;
    if(confirmationState.polling&&confirmationState.polling.epoch===epoch&&confirmationState.polling.id===id)return;
    const request={epoch,id};confirmationState.polling=request;
    try{const booking=await apiGet('/guest/bookings/'+id);if(epoch!==confirmationState.epoch)return;confirmationState.attempt=null;reservationText(booking);}
    catch(error){if(epoch===confirmationState.epoch)formStatus(confirmEl('status'),error.message||'Chưa kiểm tra được đặt phòng. Hãy thử tải lại.',true);}
    finally{if(confirmationState.polling===request)confirmationState.polling=false;confirmationControls();}
}
async function cancelGuestHold(){
    const booking=confirmationState.reservation;if(confirmationState.busy||booking?.status!=='PendingPayment'||booking.canCancelHold===false)return;
    confirmationState.epoch++;confirmationState.busy=true;confirmationControls();
    try{
        reservationText(await apiPost('/guest/bookings/'+booking.bookingId+'/cancel-hold',{}));
        if (confirmationState.reservation.status==='Cancelled') successToast('Đã hủy giữ chỗ.');
    }
    catch(error){
        if(error.code==='CANCELLATION_REVIEW_REQUIRED')reservationText({...booking,canCancelHold:false,message:error.message});
        else formStatus(confirmEl('status'),error.message||'Chưa hủy được. Hãy kiểm tra lại trạng thái.',true);
    }
    finally{confirmationState.busy=false;confirmationControls();}
}
confirmEl('submit').addEventListener('click',confirmGuestBooking);
confirmEl('cancel').addEventListener('click',async()=>{
    const booking=confirmationState.reservation;
    if (!booking || !await confirmUnpaidHoldCancellation(booking)) return;
    if (confirmationState.reservation?.bookingId === booking.bookingId) await cancelGuestHold();
});
setInterval(()=>{if(confirmationState.reservation?.status==='PendingPayment'&&!confirmationState.busy)restoreGuestReservation(confirmationState.reservation.bookingId);},5000);
confirmationControls();
