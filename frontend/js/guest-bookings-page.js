function appendAcceptedTerms(overview,terms){
    if(!terms)return;
    const details=textNode('details','','work-booking-terms');
    details.append(textNode('summary','Điều khoản đã chấp thuận'),textNode('p','Phiên bản '+terms.version));
    for(const key of ['cancellation','noShow','deposit','scope','services','receiveNow','inventory']){
        if(terms[key])details.append(textNode('p',terms[key]));
    }
    overview.append(details);
}
const guestBookingLabels={PendingPayment:'Chờ thanh toán',Confirmed:'Đã xác nhận',CheckedIn:'Đang lưu trú',CheckedOut:'Đã hoàn tất',Cancelled:'Đã hủy',Expired:'Đã hết hạn giữ chỗ',NoShow:'Khách không đến'};
let guestListEpoch=0,guestDetailEpoch=0,guestBefore=null,guestListBusy=false,currentGuestLedger,currentGuestChanges;
let guestHoldTimer;
const guestPaidHoldNotice='Đơn đã có tiền thu. Liên hệ cơ sở để xử lý hủy và hoàn tiền.';
async function loadMyBookings(more=false){
    if(guestListBusy)return;
    guestListBusy=true;
    const epoch=++guestListEpoch,list=document.getElementById('guest-booking-list');
    const status=document.getElementById('guest-booking-status').value;
    const moreButton=document.getElementById('guest-booking-more');
    moreButton.disabled=true;
    if(!more){guestBefore=null;list.replaceChildren(textNode('p','Đang tải…'));}
    try{
        const rows=await apiGet('/guest/bookings?limit=20&status='+encodeURIComponent(status)+(guestBefore?'&beforeId='+guestBefore:''));
        if(epoch!==guestListEpoch)return;
        if(!more)list.replaceChildren();
        if(!rows.length&&!more)list.append(textNode('p','Chưa có đặt phòng trong nhóm này. Bạn có thể tìm phòng để bắt đầu.'));
        for(const booking of rows){
            const item=textNode('article','','work-item');
            const open=actionButton('Xem đặt phòng','btn btn-primary',()=>openMyBooking(booking.bookingId,{focusDetail:true}));
            open.id='guest-booking-open-'+booking.bookingId;
            item.append(textNode('h2',booking.roomName),textNode('span',guestBookingLabels[booking.status]||booking.status,'work-chip'),
                textNode('p',(booking.reference||'BK'+booking.bookingId)+' · '+booking.propertyName),
                textNode('p',bookingTime(booking,'checkin')+' đến '+bookingTime(booking,'checkout')),open);
            list.append(item);
        }
        guestBefore=rows.at(-1)?.bookingId;
        moreButton.hidden=rows.length<20;
    }catch(error){list.append(textNode('p',error.message));}
    finally{guestListBusy=false;moreButton.disabled=false;}
}
function focusGuestBookingTarget(target){
    target.focus({preventScroll:true});
    target.scrollIntoView({block:'start'});
}
function guestBookingBackButton(id){
    return actionButton('Về danh sách đặt phòng','btn btn-ghost',()=>{
        const target=document.getElementById('guest-booking-open-'+id)||document.getElementById('guest-booking-status');
        focusGuestBookingTarget(target);
    });
}
async function openMyBooking(id,{focusDetail=false,cancellationReview=false,afterExpiry=false}={}){
    if(currentGuestLedger?.busy||currentGuestChanges?.busy)return;
    clearTimeout(guestHoldTimer);
    const epoch=++guestDetailEpoch,root=document.getElementById('guest-booking-detail');
    root.replaceChildren(textNode('p','Đang tải chi tiết…'));
    try{
        const [booking,payments]=await Promise.all([apiGet('/guest/bookings/'+id),apiGet('/guest/bookings/'+id+'/payments')]);
        if(epoch!==guestDetailEpoch)return;
        const url=new URL(location.href);
        url.searchParams.set('booking',id);
        history.replaceState(null,'',url);
        const overview=textNode('section','','work-section');
        const title=textNode('h2',booking.reference||'Đặt phòng BK'+id,'guest-booking-focus');
        title.tabIndex=-1;
        const status=guestBookingLabels[booking.status]||booking.status;
        const holdUntil=booking.status==='PendingPayment'&&booking.holdExpiresAt;
        overview.append(title,textNode('p',holdUntil?status+' · Hạn thanh toán '+stayTimeLabel(holdUntil)+' (giờ Việt Nam)':status),textNode('p',booking.roomCode+' — '+booking.roomName),
            textNode('p',booking.propertyName),textNode('p',booking.propertyAddress),
            textNode('p',bookingTime(booking,'checkin')+' đến '+bookingTime(booking,'checkout')));
        const ledger=textNode('section','','work-section guest-booking-focus');
        ledger.tabIndex=-1;
        ledger.setAttribute('aria-label','Sổ thanh toán');
        const actions=textNode('div','','work-actions');
        const services=textNode('a','Dịch vụ của đặt phòng');
        services.href='guest-services.html?booking='+id;
        if(booking.status==='PendingPayment')actions.append(actionButton('Đi tới thanh toán','btn btn-primary',()=>focusGuestBookingTarget(ledger)));
        actions.append(services,actionButton('Tải lại trạng thái','btn btn-secondary',()=>openMyBooking(id,{focusDetail:true})),guestBookingBackButton(id));
        if(cancellationReview||booking.status==='PendingPayment'&&booking.canCancelHold===false){
            overview.append(textNode('p',guestPaidHoldNotice,'work-notice'));
        }else if(booking.status==='PendingPayment'&&booking.canCancelHold){
            actions.append(actionButton('Hủy giữ chỗ chưa thanh toán','btn btn-secondary',async()=>{
                if(!await askConfirmation('Hủy giữ chỗ này? Phòng sẽ được mở lại cho người khác.'))return;
                try{await apiPost('/guest/bookings/'+id+'/cancel-hold',{});openMyBooking(id,{focusDetail:true});loadMyBookings();}
                catch(error){
                    if(error.code==='CANCELLATION_REVIEW_REQUIRED'){
                        actions.replaceChildren(textNode('p',guestPaidHoldNotice,'work-notice'));
                        openMyBooking(id,{focusDetail:true,cancellationReview:true});
                    }else overview.append(textNode('p',error.message));
                }
            }));
        }
        overview.append(actions);
        appendAcceptedTerms(overview,booking.acceptedTerms);
        for(const payment of payments){
            const link=textNode('a','Xem bảng kê BK-HD'+payment.paymentId);
            link.href='documents.html?statement='+payment.paymentId;
            overview.append(link);
        }
        const changes=textNode('section','','work-section');
        root.replaceChildren(overview,ledger,changes);
        document.querySelector('.guest-bookings-workspace').classList.add('has-selection');
        if(root.parentElement.firstElementChild!==root)root.parentElement.prepend(root);
        if(focusDetail)focusGuestBookingTarget(title);
        currentGuestLedger=new PaymentLedgerView(ledger,id,false);
        currentGuestChanges=new BookingChangeView(changes,booking,false);
        const ledgerView=currentGuestLedger;
        const expiry=Date.parse(holdUntil);
        if(Number.isFinite(expiry)&&(!afterExpiry||expiry>Date.now())){
            const delay=()=>Math.min(2_147_000_000,Math.max(1000,expiry-Date.now()+100));
            const refresh=()=>{
                if(epoch!==guestDetailEpoch)return;
                if(expiry>Date.now()){guestHoldTimer=setTimeout(refresh,delay());return;}
                if(ledgerView.busy||currentGuestChanges?.busy){guestHoldTimer=setTimeout(refresh,1000);return;}
                openMyBooking(id,{afterExpiry:true});loadMyBookings();
            };
            guestHoldTimer=setTimeout(refresh,delay());
        }
        await Promise.all([ledgerView.load(),currentGuestChanges.load()]);
        if(canCompleteDemoPayment(ledgerView.data,await checkLogin())&&epoch===guestDetailEpoch){
            const checkout=textNode('a','Mở trang thanh toán demo','btn btn-secondary');
            checkout.href=guestPaymentPage(id);
            actions.prepend(checkout);
        }
    }catch(error){
        if(epoch!==guestDetailEpoch)return;
        const title=textNode('h2','Chưa mở được đặt phòng','guest-booking-focus');
        title.tabIndex=-1;
        const notice=textNode('section','','work-section');
        const actions=textNode('div','','work-actions');
        actions.append(actionButton('Thử tải lại','btn btn-secondary',()=>openMyBooking(id,{focusDetail:true})),guestBookingBackButton(id));
        notice.append(title,textNode('p',error.message),actions);
        root.replaceChildren(notice);
        if(focusDetail)focusGuestBookingTarget(title);
    }
}
async function loadMyNotices(){const root=document.getElementById('guest-notices');try{const rows=await apiGet('/guest/notices');root.replaceChildren();if(!rows.length)root.append(textNode('p','Thông báo về thu tiền, đổi lịch và hoàn tiền sẽ xuất hiện tại đây.'));for(const n of rows.slice(0,8)){const item=textNode('div','','work-item');item.append(textNode('p',n.message),actionButton('Xem BK'+n.bookingId,'btn btn-secondary',async()=>{openMyBooking(n.bookingId,{focusDetail:true});if(!n.readAt)await apiPost('/guest/notices/'+n.noticeId+'/read',{});}));root.append(item);}}catch(e){root.textContent=e.message;}}
if(!guestPaymentView){
    document.getElementById('guest-booking-filter').addEventListener('submit',event=>{
        event.preventDefault();loadMyBookings();
    });
    document.getElementById('guest-booking-more').addEventListener('click',()=>loadMyBookings(true));
    loadMyBookings();loadMyNotices();
    const requestedBooking=Number(new URLSearchParams(location.search).get('booking'));
    if(Number.isSafeInteger(requestedBooking)&&requestedBooking>0)openMyBooking(requestedBooking);
    document.addEventListener('booking-updated',event=>{openMyBooking(event.detail.booking);loadMyBookings();loadMyNotices();});
}
