const operationsLabels={Confirmed:'Chờ nhận phòng',CheckedIn:'Đang ở',CheckedOut:'Đã trả phòng',
    PendingPayment:'Chờ thanh toán',Cancelled:'Đã hủy',Expired:'Hết hạn giữ chỗ',NoShow:'Khách không đến'};
const operationsEl=id=>document.getElementById(id);
const operationsGroups=[...document.querySelectorAll('[data-work-group]')];
const operationsPageSize=15;
let operationsOffset=0,bookingOffset=0,operationsBusy=false,operationsEpoch=0,operationsGroup='',appliedFilters=new URLSearchParams();
let operationsRead=0,operationsTimer;
let bookingBoardFingerprint='',roomBoardFingerprint='';

function applyOperationsFilters(){
    const next=new URLSearchParams();
    const propertyId=currentUser?.role==='receptionist'?null:selectedPropertyId();
    if(propertyId)next.set('propertyId',propertyId);
    for(const [id,name] of [['operations-booking-status','status'],
        ['operations-date','date'],['operations-search','q']]){
        const value=operationsEl(id).value.trim();
        if(value)next.set(name,value);
    }
    if(next.get('propertyId')!==appliedFilters.get('propertyId'))operationsOffset=0;
    appliedFilters=next;
    bookingOffset=0;
}
function operationsLink(label,href,className=''){
    const link=textNode('a',label,className);
    link.href=href;
    return link;
}
function showOperationsChanges(booking){
    const root=operationsEl('operations-changes');
    root.hidden=false;
    new BookingChangeView(root,booking,true).load();
    root.scrollIntoView({block:'start'});
}
function bookingNoShowForm(booking){
    const details=document.createElement('details');
    details.className='work-no-show';
    details.append(textNode('summary','Ghi nhận khách không đến'));
    const form=textNode('form','','work-form');
    const reason=workField(form,'Lý do đóng đơn','noShowReason','textarea');
    reason.required=true;
    reason.maxLength=500;
    const button=textNode('button','Xác nhận khách không đến','btn btn-danger');
    button.type='submit';
    const message=textNode('p','Nếu đã thu tiền, sổ tiền sẽ chốt khoản giữ lại và khoản cần hoàn.');
    message.setAttribute('role','status');
    form.append(message,button);
    form.addEventListener('submit',async event=>{
        event.preventDefault();
        if(operationsBusy)return;
        operationsBusy=true;
        operationsEpoch++;
        button.disabled=true;
        try{
            const ledger=await apiPost('/bookings/'+booking.bookingId+'/no-show',{expectedRevision:booking.stayRevision,reason:reason.value.trim()});
            operationsBusy=false;
            await loadOperations('Đã đóng BK'+booking.bookingId+' · Giữ lại '+formatMoney(ledger.noShow.retainedAmount)+' · Cần hoàn '+formatMoney(ledger.credit),booking.bookingId);
        }catch(error){
            operationsBusy=false;
            button.disabled=false;
            message.textContent=error.message;
        }
    });
    details.append(form);
    return details;
}
function operationsBooking(booking){
    const b=booking,item=textNode('article','','work-item operations-booking');
    const state=b.arrivalOverdue?'Quá hạn nhận':b.overdue?'Đang ở quá giờ':operationsLabels[b.status]||b.status;
    const header=textNode('header','','operations-item-heading');
    const identity=textNode('div','');
    identity.append(textNode('h3','BK'+b.bookingId+' · '+b.roomCode),textNode('p',b.customerName||'Chưa có tên khách'));
    header.append(identity,textNode('span',state,b.arrivalOverdue||b.overdue?'work-chip operations-alert':'work-chip'));
    const dates=textNode('dl','','operations-stay-times');
    for(const [label,date] of [['Nhận phòng',b.scheduledStartAt],['Trả phòng',b.scheduledEndAt]]){
        const entry=textNode('div','');entry.append(textNode('dt',label),textNode('dd',stayTimeLabel(date)));dates.append(entry);
    }
    item.append(header,dates);
    if(b.reference)item.append(textNode('p','Mã khách tra cứu '+b.reference,'operations-item-note'));
    if(b.changeRequests)item.append(textNode('p',b.changeRequests+' yêu cầu đổi/hủy đang mở','operations-item-note'));
    if(b.needsFinance)item.append(textNode('p','Có khoản cần hoàn hoặc đối soát','work-notice'));

    const actions=textNode('div','','work-actions');
    const paymentPath='payments.html?booking='+b.bookingId;
    if(currentUser?.role==='receptionist'){
        if(b.status==='Confirmed'&&!b.arrivalOverdue)actions.append(actionButton('Chuẩn bị nhận phòng','btn btn-primary',()=>showFrontDesk(b)));
        if(b.status==='CheckedIn')actions.append(actionButton('Trả phòng','btn btn-primary',()=>showDeskCheckout(b)));
        if(b.status==='CheckedIn'||b.status==='CheckedOut')actions.append(actionButton('Xem hồ sơ người ở','btn btn-secondary',()=>showFrontDesk(b)));
        item.append(actions);
        return item;
    }
    if(b.status==='CheckedIn')actions.append(operationsLink('Trả phòng','checkout.html?bookingId='+b.bookingId,'btn btn-primary'));
    if(b.status==='Confirmed'&&!b.arrivalOverdue)actions.append(actionButton('Chuẩn bị nhận phòng','btn btn-primary',()=>showFrontDesk(b)));
    if(b.status==='CheckedIn'||b.status==='CheckedOut')actions.append(actionButton('Xem hồ sơ người ở','btn btn-secondary',()=>showFrontDesk(b)));
    actions.append(operationsLink(b.needsFinance?'Xử lý sổ tiền':'Sổ tiền',paymentPath,b.needsFinance?'btn btn-primary':''));
    actions.append(actionButton('Xem yêu cầu đổi/hủy','btn btn-secondary',()=>showOperationsChanges(b)));
    actions.append(actionButton('Ngoại lệ / lịch sử lưu trú','btn btn-secondary',()=>showStayOperations(b)));
    item.append(actions);
    if(b.arrivalOverdue)item.append(bookingNoShowForm(b));
    return item;
}
function operationsRoom(room,status){
    const item=textNode('article','','work-item operations-room');
    const header=textNode('header','','operations-item-heading'),identity=textNode('div','');
    identity.append(textNode('h3',room.roomCode));
    if(room.roomName&&room.roomName!==room.roomCode)identity.append(textNode('p',room.roomName));
    const housekeeping=roomHousekeepingStatus(room);
    const chip=textNode('span',housekeepingLabels[housekeeping],'work-chip');
    chip.dataset.housekeeping=housekeeping;header.append(identity,chip);item.append(header);
    if(room.cleaningUntil)item.append(textNode('p','Mốc dọn đến '+stayTimeLabel(room.cleaningUntil),'operations-item-note'));
    if(room.acceptingBookings===false)item.append(textNode('span','Cơ sở tạm dừng nhận đơn mới','text-muted'));
    else if(currentUser?.role==='receptionist'&&room.inventoryStatus!=='Bảo trì')item.append(actionButton('Đặt phòng tại quầy','btn btn-secondary',()=>showDeskBooking(room)));
    if(room.occupiedBooking){
        item.append(textNode('p','Có khách đang ở · BK'+room.occupiedBooking,'operations-item-note'));
        return item;
    }
    const form=textNode('form','','work-form');
    const label=textNode('label','Thao tác kiểm tra'),select=document.createElement('select');
    const choices=({Unknown:['Ready','Dirty'],Ready:['Dirty'],Dirty:['Cleaning'],Cleaning:['Ready','Dirty']})[room.housekeepingStatus];
    const labels={Ready:'Đã kiểm tra, sẵn sàng giao phòng',Dirty:'Đánh dấu cần dọn',Cleaning:'Bắt đầu dọn'};
    for(const value of choices)select.append(selectOption(value,labels[value]));
    label.append(select);
    form.append(label);
    const reason=workField(form,'Nội dung kiểm tra / dọn phòng','reason');
    reason.required=true;
    reason.maxLength=500;
    const button=textNode('button','Lưu trạng thái phòng','btn btn-primary');
    button.type='submit';
    form.append(button);
    form.addEventListener('submit',async event=>{
        event.preventDefault();
        if(operationsBusy)return;
        operationsBusy=true;
        operationsEpoch++;
        button.disabled=true;
        try{
            await apiPost('/rooms/'+room.roomId+'/housekeeping',{status:select.value,expectedRevision:room.revision,reason:reason.value});
            operationsBusy=false;
            await loadOperations('Đã cập nhật '+room.roomCode+' · '+housekeepingLabels[select.value]+'.');
        }catch(error){
            status.textContent=error.message;
            operationsBusy=false;
            button.disabled=false;
        }
    });
    const details=document.createElement('details');
    details.append(textNode('summary','Cập nhật dọn / kiểm tra phòng'),form);
    item.append(details);
    return item;
}
function updateOperationsBoard(root, rows, previous, render, empty, countId, countLabel, background){
    const fingerprint=JSON.stringify(rows);
    if(background && (previous===fingerprint || root.contains(document.activeElement) || root.querySelector('details[open]')))return previous;
    root.replaceChildren(...rows.map(render));
    if(!rows.length)root.append(textNode('p',empty,'operations-empty'));
    operationsEl(countId).textContent=rows.length+countLabel;
    return fingerprint;
}
async function loadOperations(message='',closedBooking,background=false){
    if(operationsBusy || (background && (operationsRead || document.hidden)))return;
    const epoch=++operationsEpoch;
    operationsRead=epoch;
    const status=operationsEl('operations-status'),params=new URLSearchParams(appliedFilters);
    params.set('offset',operationsOffset);
    params.set('bookingOffset',bookingOffset);
    params.set('view',operationsGroup==='history'?'history':'work');
    if(operationsGroup&&operationsGroup!=='history')params.set('group',operationsGroup);
    if(!background)status.textContent='Đang tải…';
    try{
        const data=await apiGet('/operations?'+params),bookings=operationsEl('operations-bookings'),rooms=operationsEl('operations-rooms');
        if(epoch!==operationsEpoch)return;
        bookingBoardFingerprint=updateOperationsBoard(bookings,data.bookings,bookingBoardFingerprint,operationsBooking,'Không có đơn phù hợp với bộ lọc.','operations-booking-count',' đơn trên trang',background);
        roomBoardFingerprint=updateOperationsBoard(rooms,data.rooms,roomBoardFingerprint,room=>operationsRoom(room,status),'Không có phòng trong trang này.','operations-room-count',' phòng trên trang',background);
        operationsEl('operations-prev').disabled=operationsOffset===0;
        operationsEl('operations-next').disabled=!data.hasMore;
        operationsEl('bookings-prev').disabled=bookingOffset===0;
        operationsEl('bookings-next').disabled=!data.bookingHasMore;
        operationsEl('bookings-page').textContent='Trang đơn '+(Math.floor(bookingOffset/operationsPageSize)+1);
        operationsEl('operations-room-page').textContent='Trang phòng '+(Math.floor(operationsOffset/operationsPageSize)+1);
        if(!background){
            status.textContent=message||'Đã tải công việc.';
            if(closedBooking)status.append(document.createTextNode(' '),operationsLink('Mở sổ tiền','payments.html?booking='+closedBooking));
        }
    }catch(error){
        if(epoch===operationsEpoch && !background)status.textContent=error.message;
    }finally{
        if(epoch===operationsRead)operationsRead=0;
    }
}
operationsEl('operations-filter').addEventListener('submit',event=>{
    event.preventDefault();
    if(operationsBusy)return;
    applyOperationsFilters();
    loadOperations();
});
for(const button of operationsGroups)button.addEventListener('click',()=>{
    if(operationsBusy)return;
    operationsGroup=button.dataset.workGroup;
    for(const option of operationsGroups)option.setAttribute('aria-pressed',String(option===button));
    operationsEl('operations-booking-title').textContent=button.textContent;
    applyOperationsFilters();
    loadOperations();
});
for(const [id,delta,rooms] of [['operations-prev',-1,true],['operations-next',1,true],['bookings-prev',-1,false],['bookings-next',1,false]]){
    operationsEl(id).addEventListener('click',()=>{
        if(operationsBusy)return;
        if(rooms)operationsOffset=Math.max(0,operationsOffset+delta*operationsPageSize);
        else bookingOffset=Math.max(0,bookingOffset+delta*operationsPageSize);
        loadOperations();
    });
}
(async()=>{
    const user=await checkLogin();
    if(!['admin','receptionist'].includes(user?.role))return;
    if(typeof initArrivalReader==='function')initArrivalReader(user);
    if(typeof initDeskWorkspace==='function')void initDeskWorkspace(user);
    const query=new URLSearchParams(location.search);
    const requestedSearch=query.get('q');
    if(requestedSearch)operationsEl('operations-search').value=requestedSearch.slice(0,100);
    if(query.get('group')==='overdue'){
        operationsGroup='overdue';
        for(const button of operationsGroups){
            const selected=button.dataset.workGroup===operationsGroup;
            button.setAttribute('aria-pressed',String(selected));
            if(selected)operationsEl('operations-booking-title').textContent=button.textContent;
        }
    }
    applyOperationsFilters();
    await loadOperations();
    const refresh=()=>loadOperations('',undefined,true);
    const startPolling=()=>{clearInterval(operationsTimer);operationsTimer=setInterval(refresh,5000);};
    startPolling();
    document.addEventListener('visibilitychange',refresh);
    window.addEventListener('pagehide',()=>clearInterval(operationsTimer));
    window.addEventListener('pageshow',event=>{if(event.persisted){startPolling();refresh();}});
    const target=Number(query.get('arrival'));
    if(Number.isSafeInteger(target)&&target>0)await showFrontDesk({bookingId:target},{openCancellation:query.get('action')==='cancel'});
    const changeTarget=Number(query.get('changes'));
    if(user.role==='admin'&&Number.isSafeInteger(changeTarget)&&changeTarget>0)showOperationsChanges({bookingId:changeTarget});
})();
document.addEventListener('booking-updated',()=>loadOperations());
