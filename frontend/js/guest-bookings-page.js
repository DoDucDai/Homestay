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
let guestHoldTimer,selectedGuestBooking;
const guestPaidHoldNotice='Đơn đã có tiền thu. Liên hệ cơ sở để xử lý hủy và hoàn tiền.';
function guestBookingStatus(booking){
    const badge=textNode('span',guestBookingLabels[booking.status]||booking.status,'guest-booking-status');
    badge.dataset.status=booking.status;
    return badge;
}
async function loadMyBookings(more=false){
    if(guestListBusy)return;
    guestListBusy=true;
    const epoch=++guestListEpoch,list=document.getElementById('guest-booking-list');
    const status=document.getElementById('guest-booking-status').value;
    const moreButton=document.getElementById('guest-booking-more');
    list.querySelector('.guest-list-error')?.remove();
    moreButton.disabled=true;
    if(!more){
        guestBefore=null;
        moreButton.hidden=true;
        list.replaceChildren(textNode('p','Đang tải đặt phòng…','guest-list-message'));
    }
    try{
        const rows=await apiGet('/guest/bookings?limit=20&status='+encodeURIComponent(status)+(guestBefore?'&beforeId='+guestBefore:''));
        if(epoch!==guestListEpoch)return;
        if(!more)list.replaceChildren();
        if(!rows.length&&!more)list.append(textNode('p',status==='all'?'Bạn chưa có đặt phòng.':'Không có đặt phòng ở trạng thái này.','guest-list-message'));
        for(const booking of rows){
            const item=textNode('article','','guest-booking-card');
            const heading=textNode('div','','guest-booking-card-top');
            const reference=booking.reference||'BK'+booking.bookingId;
            heading.append(textNode('span',reference,'guest-booking-reference'),guestBookingStatus(booking));
            const open=actionButton('Xem chi tiết','btn btn-secondary',()=>openMyBooking(booking.bookingId,{focusDetail:true}));
            open.id='guest-booking-open-'+booking.bookingId;
            open.setAttribute('aria-label','Xem chi tiết '+reference);
            open.setAttribute('aria-controls','guest-booking-detail');
            if(selectedGuestBooking===booking.bookingId)open.setAttribute('aria-current','true');
            item.append(heading,textNode('h3',booking.roomName),textNode('p',booking.propertyName),
                textNode('p',bookingTime(booking,'checkin')+' → '+bookingTime(booking,'checkout'),'guest-booking-dates'),open);
            list.append(item);
        }
        guestBefore=rows.at(-1)?.bookingId;
        moreButton.hidden=rows.length<20;
    }catch(error){
        const notice=textNode('div','','guest-list-error');
        notice.append(textNode('p',error.message),actionButton('Tải lại danh sách','btn btn-secondary',()=>loadMyBookings(more)));
        if(more)list.append(notice);
        else list.replaceChildren(notice);
    }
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
function guestBookingFacts(booking){
    const facts=textNode('dl','','guest-booking-facts');
    for(const [label,value] of [
        ['Cơ sở',[booking.propertyName,booking.propertyAddress].filter(Boolean).join(' · ')],
        ['Nhận phòng',bookingTime(booking,'checkin')],
        ['Trả phòng',bookingTime(booking,'checkout')]
    ]){
        const fact=textNode('div');
        fact.append(textNode('dt',label),textNode('dd',value||'—'));
        facts.append(fact);
    }
    return facts;
}
function guestStayJourney(booking,payments,ledger,changes){
    const section=textNode('section','','guest-stay-journey');
    const title=textNode('h3','Kỳ lưu trú');
    title.id='guest-stay-journey-title';
    section.setAttribute('aria-labelledby',title.id);
    section.append(title);
    const actions=textNode('div','','work-actions');
    const addLink=(label,href,style='btn btn-secondary')=>{
        const link=textNode('a',label,style);
        link.href=href;
        actions.append(link);
    };
    const status=booking.status;
    const stage={PendingPayment:0,Confirmed:0,CheckedIn:1,CheckedOut:2}[status];
    if(stage!==undefined){
        const steps=textNode('ol','','guest-stay-steps');
        for(const [index,label] of ['Trước khi đến','Đang lưu trú','Sau khi trả phòng'].entries()){
            const step=textNode('li',label);
            if(stage===index)step.setAttribute('aria-current','step');
            else if(stage>index)step.className='is-complete';
            steps.append(step);
        }
        section.append(steps);
    }
    let guidance;
    if(status==='PendingPayment'){
        guidance='Kiểm tra hạn giữ chỗ và trạng thái thanh toán trong sổ tiền.';
        actions.append(actionButton('Đi tới thanh toán','btn btn-primary',()=>focusGuestBookingTarget(ledger)));
    }else if(status==='Confirmed'){
        const destination=[booking.propertyName,booking.propertyAddress].filter(Boolean).join(' · ');
        guidance=(destination?'Đến '+destination:'Đến cơ sở đã đặt')+' vào '+bookingTime(booking,'checkin')+'. Chuẩn bị mã đặt phòng và giấy tờ lưu trú để cơ sở xác minh.';
        addLink('Liên hệ về lượt nhận phòng','support.html#contact-request');
    }else if(status==='CheckedIn'){
        guidance='Giờ trả dự kiến '+bookingTime(booking,'checkout')+'. Bạn có thể gửi yêu cầu dịch vụ hoặc kiểm tra giá gia hạn.';
        addLink('Dịch vụ trong kỳ lưu trú','guest-services.html?booking='+booking.bookingId,'btn btn-primary');
        actions.append(actionButton('Gia hạn lưu trú','btn btn-secondary',()=>{
            const extension=changes.querySelector('.guest-stay-extension');
            if(extension){extension.open=true;focusGuestBookingTarget(extension.querySelector('summary'));}
            else focusGuestBookingTarget(changes);
        }));
    }else if(status==='CheckedOut'){
        guidance=payments.length?'Mở bảng kê để xem các khoản tiền phòng và dịch vụ đã chốt.':'Bảng kê chưa hiển thị. Bạn có thể kiểm tra sổ thanh toán hoặc liên hệ cơ sở.';
        if(payments.length)addLink('Xem bảng kê lưu trú','documents.html?statement='+payments[0].paymentId,'btn btn-primary');
        actions.append(actionButton('Xem sổ thanh toán','btn btn-secondary',()=>focusGuestBookingTarget(ledger)));
    }else{
        guidance=guestBookingLabels[status]||'Xem trạng thái và các giao dịch của lượt đặt này.';
        addLink('Tìm phòng khác','reserve.html');
        actions.append(actionButton('Xem sổ thanh toán','btn btn-ghost',()=>focusGuestBookingTarget(ledger)));
    }
    section.append(textNode('p',guidance),actions);
    return section;
}
async function openMyBooking(id,{focusDetail=false,cancellationReview=false,afterExpiry=false}={}){
    if(currentGuestLedger?.busy||currentGuestChanges?.busy)return;
    clearTimeout(guestHoldTimer);
    const epoch=++guestDetailEpoch,root=document.getElementById('guest-booking-detail');
    document.getElementById('guest-booking-open-'+selectedGuestBooking)?.removeAttribute('aria-current');
    selectedGuestBooking=id;
    document.getElementById('guest-booking-open-'+id)?.setAttribute('aria-current','true');
    document.querySelector('.guest-booking-columns').classList.add('has-selection');
    if(root.parentElement.firstElementChild!==root)root.parentElement.prepend(root);
    root.replaceChildren(textNode('p','Đang tải chi tiết…','guest-list-message'));
    try{
        const [booking,payments]=await Promise.all([apiGet('/guest/bookings/'+id),apiGet('/guest/bookings/'+id+'/payments')]);
        if(epoch!==guestDetailEpoch)return;
        const url=new URL(location.href);
        url.searchParams.set('booking',id);
        history.replaceState(null,'',url);
        const overview=textNode('section','','work-section guest-booking-overview');
        const heading=textNode('div','','guest-booking-card-top');
        const title=textNode('h2',booking.roomName,'guest-booking-focus');
        title.tabIndex=-1;
        const holdUntil=booking.status==='PendingPayment'&&booking.holdExpiresAt;
        heading.append(textNode('span',booking.reference||'BK'+id,'guest-booking-reference'),guestBookingStatus(booking));
        overview.append(heading,title,textNode('p','Mã phòng '+booking.roomCode,'guest-booking-room-code'),guestBookingFacts(booking));
        if(holdUntil)overview.append(textNode('p','Hạn thanh toán '+stayTimeLabel(holdUntil)+' (giờ Việt Nam)','work-notice'));
        const ledger=textNode('section','','work-section guest-booking-focus');
        ledger.tabIndex=-1;
        ledger.setAttribute('aria-label','Sổ thanh toán');
        const changes=textNode('section','','work-section guest-booking-focus');
        changes.tabIndex=-1;
        changes.setAttribute('aria-label','Thay đổi kỳ lưu trú');
        overview.append(guestStayJourney(booking,payments,ledger,changes));
        if(booking.status==='Confirmed'&&typeof arrivalPass==='function')overview.append(arrivalPass(id));
        if(booking.status==='CheckedIn')overview.append(textNode('p','Nếu muốn trả phòng sớm, liên hệ lễ tân để kiểm tra bảng kê và hoàn tất trả phòng.','work-notice'));
        const actions=textNode('div','','work-actions');
        const directions=RoomReviews.directions(booking.propertyAddress);
        if(directions)actions.append(directions);
        const services=textNode('a','Dịch vụ của đặt phòng','btn btn-secondary');
        services.href='guest-services.html?booking='+id;
        if(booking.status!=='CheckedIn')actions.append(services);
        actions.append(actionButton('Tải lại trạng thái','btn btn-secondary',()=>openMyBooking(id,{focusDetail:true})),guestBookingBackButton(id));
        if(cancellationReview||booking.status==='PendingPayment'&&booking.canCancelHold===false){
            overview.append(textNode('p',guestPaidHoldNotice,'work-notice'));
        }else if(booking.status==='PendingPayment'&&booking.canCancelHold){
            actions.append(actionButton('Hủy giữ chỗ chưa thanh toán','btn btn-secondary',async()=>{
                if(!await confirmUnpaidHoldCancellation(booking))return;
                try{await apiPost('/guest/bookings/'+id+'/cancel-hold',{});successToast('Đã hủy giữ chỗ.');openMyBooking(id,{focusDetail:true});loadMyBookings();}
                catch(error){
                    if(error.code==='CANCELLATION_REVIEW_REQUIRED'){
                        actions.replaceChildren(textNode('p',guestPaidHoldNotice,'work-notice'));
                        openMyBooking(id,{focusDetail:true,cancellationReview:true});
                    }else overview.append(textNode('p',error.message));
                }
            }));
        }
        overview.append(actions);
        if(currentUser?.role==='customer'&&!currentUser.upgradeDisabled&&typeof StayInbox!=='undefined')StayInbox.guest(overview,booking);
        if(booking.status==='CheckedOut'&&currentUser?.role==='customer')overview.append(RoomReviews.guest(id));
        appendAcceptedTerms(overview,booking.acceptedTerms);
        for(const payment of booking.status==='CheckedOut'?payments.slice(1):payments){
            const link=textNode('a','Xem bảng kê BK-HD'+payment.paymentId);
            link.href='documents.html?statement='+payment.paymentId;
            overview.append(link);
        }
        root.replaceChildren(overview,ledger,changes);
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
        const customer=await checkLogin();
        const sandbox=canPayVnpay(ledgerView.data,customer);
        if((sandbox||canCompleteDemoPayment(ledgerView.data,customer))&&epoch===guestDetailEpoch){
            const checkout=textNode('a',sandbox?'Thanh toán thử qua VNPay':'Mở trang thanh toán demo','btn btn-secondary');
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
async function loadMyNotices(){
    const root=document.getElementById('guest-notices');
    const count=document.getElementById('guest-notices-count');
    try{
        const rows=await apiGet('/guest/notices');
        const unread=rows.filter(notice=>!notice.readAt).length;
        count.textContent=unread+' chưa đọc';
        count.hidden=unread===0;
        root.replaceChildren();
        if(!rows.length)root.append(textNode('p','Bạn chưa có thông báo đặt phòng.'));
        for(const notice of rows){
            const item=textNode('div','','work-item');
            const open=actionButton('Xem BK'+notice.bookingId,'btn btn-secondary',async()=>{
                openMyBooking(notice.bookingId,{focusDetail:true});
                if(notice.readAt||open.disabled)return;
                open.disabled=true;
                try{
                    await apiPost('/guest/notices/'+notice.noticeId+'/read',{});
                    await loadMyNotices();
                }catch(error){
                    open.disabled=false;
                    item.append(textNode('p',error.message));
                }
            });
            item.append(textNode('p',notice.message),open);
            root.append(item);
        }
    }catch(error){
        count.hidden=true;
        root.replaceChildren(textNode('p',error.message),actionButton('Tải lại thông báo','btn btn-secondary',loadMyNotices));
    }
}
let roomWatchLoad=0;
async function loadRoomWatches() {
    const root=document.getElementById('room-watches-list');
    if(!root)return;
    const version=++roomWatchLoad;
    const count=document.getElementById('room-watches-count');
    const status=document.getElementById('room-watches-status');
    const labels={Watching:'Đang theo dõi',Notified:'Đã có phòng phù hợp',Cancelled:'Đã hủy theo dõi',Expired:'Đã hết hạn'};
    try {
        const rows=expectList(await apiGet('/guest/room-watches'));
        if(version!==roomWatchLoad)return;
        const unread=rows.filter(watch=>watch.notifiedAt&&!watch.readAt).length;
        count.hidden=!unread;
        count.textContent=unread+' chưa đọc';
        const items=rows.map(watch=>{
            const item=textNode('div','','work-item');
            const f=watch.filters;
            const byHour=f.billingUnit==='Hour';
            const dates=byHour?[f.checkinAt,f.checkoutAt].map(stayTimeLabel):
                [f.checkinDate,f.checkoutDate].map(date=>date.split('-').reverse().join('/'));
            item.append(textNode('strong',labels[watch.state]),textNode('p',
                [byHour?'Theo giờ':'Qua đêm',dates.join(' → '),f.guests?f.guests+' khách':null,f.q||f.roomCode].filter(Boolean).join(' · ')));
            if(watch.state==='Watching'){
                const cancel=actionButton('Hủy theo dõi','btn btn-secondary',async()=>{
                    cancel.disabled=true;
                    try {
                        await apiPost('/guest/room-watches/'+watch.watchId+'/cancel',{});
                        status.textContent='Đã hủy theo dõi.';
                        await loadRoomWatches();
                    } catch(error) { status.textContent=error.message;cancel.disabled=false; }
                });
                item.append(cancel);
            } else if(watch.state==='Notified'){
                const link=textNode('a','Xem phòng trống','btn btn-secondary');
                link.href='reserve.html?'+new URLSearchParams({...f,search:'1'});
                if(!watch.readAt)link.addEventListener('click',async event=>{
                    if(event.ctrlKey||event.metaKey||event.shiftKey||event.altKey)return;
                    event.preventDefault();
                    try { await apiPost('/guest/room-watches/'+watch.watchId+'/read',{}); }
                    catch { /* The search link is usable even if marking the notice fails. */ }
                    window.location.href=link.href;
                });
                item.append(link);
            }
            return item;
        });
        // A background refresh should preserve focus on the currently displayed actions.
        const next=JSON.stringify(rows);
        if(root.dataset.results!==next){
            root.dataset.results=next;
            root.replaceChildren(...(items.length?items:[textNode('p','Bạn chưa theo dõi lịch nào.')]));
        }
    } catch(error) {
        if(version!==roomWatchLoad)return;
        count.hidden=true;
        status.textContent=error.message;
        delete root.dataset.results;
        root.replaceChildren(actionButton('Thử tải lại','btn btn-secondary',()=>{
            status.textContent='';return loadRoomWatches();
        }));
    }
}
if(!guestPaymentView){
    document.getElementById('guest-booking-filter').addEventListener('submit',event=>{
        event.preventDefault();loadMyBookings();
    });
    document.getElementById('guest-booking-more').addEventListener('click',()=>loadMyBookings(true));
    loadMyBookings();loadMyNotices();loadRoomWatches();
    const watchPanel=document.getElementById('room-watches');
    if(watchPanel&&location.hash==='#room-watches')watchPanel.open=true;
    setInterval(()=>{if(document.visibilityState!=='hidden')loadRoomWatches();},30_000);
    const requestedBooking=Number(new URLSearchParams(location.search).get('booking'));
    if(Number.isSafeInteger(requestedBooking)&&requestedBooking>0)openMyBooking(requestedBooking);
    document.addEventListener('booking-updated',event=>{openMyBooking(event.detail.booking);loadMyBookings();loadMyNotices();});
}
