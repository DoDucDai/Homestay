// A successful request creates an unpaid hold, never proof that money was received.
const confirmationState={busy:false,attempt:null,reservation:null,polling:false,epoch:0};
const confirmEl=id=>document.getElementById('guest-confirm-'+id);
function confirmationControls(){
    const quote=guestQuoteState.quote,open=quote?.state==='Open'&&Date.parse(quote.expiresAt)>Date.now();
    confirmEl('submit').disabled=confirmationState.busy||guestQuoteState.busy||(!confirmationState.attempt&&(!open||!quote.bookingEnabled||!quoteEl('ack').checked));
    confirmEl('submit').textContent=confirmationState.attempt?'Kiểm tra và gửi lại yêu cầu đã xác nhận':'Đặt phòng';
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
    if(locked&&!confirmationState.lockedControls)confirmationState.lockedControls=[...document.querySelectorAll('.room-search-panel input,.room-search-panel select,.room-search-panel button,#explore-filters input,#explore-filters select,#guest-service-picker input,#guest-service-picker button')].map(node=>({node,disabled:node.disabled}));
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
    confirmationState.reservation=null;confirmEl('receipt').replaceChildren();confirmEl('receipt').hidden=true;confirmEl('status').textContent='';
}
function confirmationQuoteShown(quote){
    if(confirmationState.attempt&&confirmationState.attempt.body.quoteId!==quote.quoteId)return;
    if(quote.bookingId&&!confirmationState.busy)restoreGuestReservation(quote.bookingId);
    else if(!quote.bookingId&&!confirmationState.busy&&!confirmationState.attempt){confirmationState.epoch++;confirmationState.reservation=null;confirmEl('receipt').hidden=true;confirmEl('receipt').replaceChildren();confirmEl('status').textContent='';}
    confirmationControls();
}
function confirmationBody(){
    const quote=guestQuoteState.quote;if(!quote||!quote.bookingEnabled||quote.state!=='Open'||!quoteEl('ack').checked)throw Error('Hãy đọc và xác nhận báo giá còn hạn trước khi đặt phòng.');
    const name=confirmEl('name').value.trim(),phone=confirmEl('phone').value.trim(),email=confirmEl('email').value.trim(),companions=confirmEl('companions').value.split(/\r?\n/).map(value=>value.trim()).filter(Boolean);
    if(!name||name.length>100)throw Error('Nhập họ tên, tối đa 100 ký tự.');
    if(!/^0\d{9}$/.test(phone))throw Error('Điện thoại cần 10 chữ số, bắt đầu bằng 0.');
    if(email.length>100||(email&&!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)))throw Error('Email chưa hợp lệ.');
    if(companions.length>quote.guests-1||companions.some(value=>value.length>100))throw Error('Số người đi cùng vượt số khách hoặc tên quá dài.');
    return {quoteId:quote.quoteId,expectedVersion:quote.version,acceptedTermsVersion:quote.terms.version,acceptedTerms:true,contact:{fullName:name,phone,email,companions}};
}
function reservationText(booking){
    const labels={PendingPayment:'Chờ thanh toán · Chưa xác nhận',Expired:'Đã hết hạn giữ chỗ',Cancelled:'Đã hủy',Confirmed:'Đã xác nhận',CheckedIn:'Đang lưu trú',CheckedOut:'Đã hoàn tất',NoShow:'Khách không đến'};
    const pending=booking.status==='PendingPayment',receipt=confirmEl('receipt');
    confirmationState.reservation=booking;quoteEl('panel').hidden=false;confirmEl('receipt').hidden=false;confirmEl('receipt').replaceChildren(
        quoteText('h3','Mã đặt phòng: '+booking.reference),quoteText('p',labels[booking.status]||booking.status),
        quoteText('p',stayTimeLabel(booking.scheduledStartAt)+' → '+stayTimeLabel(booking.scheduledEndAt)),
        quoteText('p',(pending?'Tổng cần thanh toán: ':'Giá đã chốt: ')+exploreMoney(booking.amountDue)));
    if(pending)receipt.append(quoteText('p','Hạn giữ phòng: '+stayTimeLabel(booking.holdExpiresAt)));
    const servicesLink=quoteText('a',pending?'Thanh toán và quản lý đặt phòng':'Xem chi tiết đặt phòng');
    servicesLink.href='guest-bookings.html?booking='+encodeURIComponent(booking.bookingId);receipt.append(servicesLink);
    if(pending)receipt.append(quoteText('p','Mở trang quản lý đặt phòng để thanh toán và kiểm tra số tiền được server ghi nhận. Giữ chỗ sẽ tự hết hạn nếu chưa hoàn tất.'));
    if(pending&&booking.canCancelHold===false)receipt.append(quoteText('p','Đơn đã có tiền thu. Liên hệ cơ sở để xử lý hủy và hoàn tiền.'));
    confirmEl('status').textContent=booking.message||'Trạng thái đặt phòng đã được cập nhật từ server.';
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
    if(confirmationState.busy)return;confirmationState.busy=true;confirmationControls();
    try{
        if(!confirmationState.attempt){
            const body=confirmationBody(),owner=await checkLogin();if(!owner)throw Error('Vui lòng đăng nhập lại.');
            const storageKey='homestay-hold:'+owner.userId+':'+body.quoteId;
            let key;try{key=sessionStorage.getItem(storageKey);}catch{}
            if(!key){key=crypto.randomUUID();try{sessionStorage.setItem(storageKey,key);}catch{}}
            confirmationState.attempt={body,key,storageKey};
        }
    }catch(error){confirmEl('status').textContent=error.message;confirmationState.busy=false;confirmationControls();return;}
    confirmationControls();
    const attempt=confirmationState.attempt;confirmEl('status').textContent='Đang kiểm tra giá, lịch phòng và tạo giữ chỗ…';
    try{
        const result=await apiPost('/guest/bookings',attempt.body,attempt.key);
        confirmationState.attempt=null;try{sessionStorage.removeItem(attempt.storageKey);}catch{}reservationText(result);
        if(await continueToDemoPayment(result))return;
        confirmEl('receipt').tabIndex=-1;confirmEl('receipt').focus();
    }catch(error){
        if(error.replacementQuote){confirmationState.attempt=null;showQuoteReplacement(guestQuoteState.quote,error.replacementQuote);confirmEl('status').textContent='Hãy đọc và xác nhận lại báo giá mới.';}
        else if(error.status>=400&&error.status<500&&error.status!==408){
            confirmationState.attempt=null;quoteEl('ack').checked=false;confirmEl('status').textContent=error.message;
            showQuoteRecovery(error);
            if(error.bookingId)await restoreGuestReservation(error.bookingId);
        }else confirmEl('status').textContent=(error.message||'Chưa nhận được kết quả.')+' Yêu cầu có thể đã được ghi nhận. Bấm gửi lại để kiểm tra đúng đơn, không tạo yêu cầu khác.';
    }finally{confirmationState.busy=false;confirmationControls();}
}
async function restoreGuestReservation(id){
    const epoch=confirmationState.epoch;
    if(confirmationState.polling&&confirmationState.polling.epoch===epoch&&confirmationState.polling.id===id)return;
    const request={epoch,id};confirmationState.polling=request;
    try{const booking=await apiGet('/guest/bookings/'+id);if(epoch!==confirmationState.epoch)return;confirmationState.attempt=null;reservationText(booking);}
    catch(error){if(epoch===confirmationState.epoch)confirmEl('status').textContent=error.message||'Chưa kiểm tra được đặt phòng. Hãy thử tải lại.';}
    finally{if(confirmationState.polling===request)confirmationState.polling=false;confirmationControls();}
}
async function cancelGuestHold(){
    const booking=confirmationState.reservation;if(confirmationState.busy||booking?.status!=='PendingPayment'||booking.canCancelHold===false)return;
    confirmationState.epoch++;confirmationState.busy=true;confirmationControls();
    try{reservationText(await apiPost('/guest/bookings/'+booking.bookingId+'/cancel-hold',{}));}
    catch(error){
        if(error.code==='CANCELLATION_REVIEW_REQUIRED')reservationText({...booking,canCancelHold:false,message:error.message});
        else confirmEl('status').textContent=error.message||'Chưa hủy được. Hãy kiểm tra lại trạng thái.';
    }
    finally{confirmationState.busy=false;confirmationControls();}
}
confirmEl('submit').addEventListener('click',confirmGuestBooking);confirmEl('cancel').addEventListener('click',cancelGuestHold);
setInterval(()=>{if(confirmationState.reservation?.status==='PendingPayment'&&!confirmationState.busy)restoreGuestReservation(confirmationState.reservation.bookingId);},5000);
confirmationControls();
