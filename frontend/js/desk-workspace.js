function deskSelect(form,label,options) {
    const wrap=textNode('label',label),select=document.createElement('select');
    for(const [value,caption] of options)select.append(selectOption(value,caption));
    wrap.append(select);form.append(wrap);
    return select;
}

function deskGuestFields(form) {
    const fullName=workField(form,'Họ và tên người ở','fullName');
    const documentType=deskSelect(form,'Loại giấy tờ',[['CCCD','CCCD'],['PASSPORT','Hộ chiếu']]);
    const documentNumber=workField(form,'Số giấy tờ đã đối chiếu','documentNumber');
    const phone=workField(form,'Điện thoại','phone','tel');
    fullName.required=documentNumber.required=phone.required=true;
    fullName.maxLength=100;documentNumber.maxLength=20;phone.maxLength=15;
    return ()=>({fullName:fullName.value,documentType:documentType.value,documentNumber:documentNumber.value,phone:phone.value});
}

function deskPanel(title) {
    const root=document.getElementById('operations-desk');
    const panel=textNode('div',''),status=textNode('p','');
    status.setAttribute('role','status');
    panel.append(textNode('h2',title),status);
    root.replaceChildren(panel);root.hidden=false;root.scrollIntoView({block:'start'});
    return {panel,status};
}

function showDeskBooking(room) {
    const {panel,status}=deskPanel('Đặt tại quầy · '+room.roomCode);
    const form=textNode('form','','work-form');
    const unit=deskSelect(form,'Hình thức',[['Night','Qua đêm'],['Hour','Theo giờ']]);
    const checkin=workField(form,'Ngày nhận','checkinDate','date',vietnamToday());
    const checkout=workField(form,'Ngày trả','checkoutDate','date',vietnamToday(1));
    const start=workField(form,'Giờ nhận','checkinAt','datetime-local');
    const end=workField(form,'Giờ trả','checkoutAt','datetime-local');
    function showDates(){
        const hourly=unit.value==='Hour';
        for(const input of [checkin,checkout,start,end]){
            input.required=input.type===(hourly?'datetime-local':'date');
            input.parentElement.hidden=!input.required;
        }
    }
    unit.addEventListener('change',showDates);showDates();
    const guest=deskGuestFields(form);
    const note=workField(form,'Ghi chú đặt phòng','note','textarea');note.maxLength=500;
    const submit=textNode('button','Kiểm tra giá và đặt phòng','btn btn-primary');submit.type='submit';
    form.append(submit);panel.append(form);
    form.addEventListener('submit',async event=>{
        event.preventDefault();submit.disabled=true;
        const dates=unit.value==='Hour'?{checkinAt:start.value,checkoutAt:end.value}:{checkinDate:checkin.value,checkoutDate:checkout.value};
        const draft={billingUnit:unit.value,roomId:room.roomId,...dates,...guest(),note:note.value};
        try {
            const search=new URLSearchParams({billingUnit:draft.billingUnit,...dates});
            const data=await apiGet('/public/rooms/'+room.roomId+'/availability?'+search);
            if(!data.room?.availability?.available)throw Error(data.room?.availability?.message||'Phòng chưa sẵn sàng theo lịch này.');
            const total=data.room.estimatedRoomTotal;
            if(!await askConfirmation('Xác nhận đặt '+room.roomCode+' với tiền phòng '+formatMoney(total)+'?'))return;
            const result=await apiPost('/desk/bookings',{...draft,expectedRoomTotal:total});
            status.textContent='Đã tạo đơn BK'+result.bookingId+'.';
            form.remove();await loadOperations();
        } catch(error) { status.textContent=error.message; }
        finally { submit.disabled=false; }
    });
}

async function showDeskCheckout(booking) {
    const {panel,status}=deskPanel('Trả phòng · BK'+booking.bookingId);
    try {
        const preview=await apiGet('/checkout/preview/'+booking.bookingId);
        if(!panel.isConnected)return;
        if(preview.voucherCode)panel.append(textNode('p','Mã '+preview.voucherCode+' đã giảm '+formatMoney(preview.discountAmount)));
        panel.append(textNode('p','Tổng bảng kê '+formatMoney(preview.grandTotal)),
            textNode('p','Còn phải thu '+formatMoney(preview.ledger.balanceDue)));
        if(Number(preview.ledger.balanceDue)>0||Number(preview.pendingServiceRequests)>0){
            status.textContent='Cần quản lý xử lý khoản phải thu hoặc dịch vụ đang chờ trước khi trả phòng.';
            return;
        }
        const submit=actionButton('Xác nhận trả phòng','btn btn-primary',async()=>{
            if(!await askConfirmation('Xác nhận khách đã trả phòng '+booking.roomCode+'?'))return;
            submit.disabled=true;
            try {
                await apiPost('/checkout/'+booking.bookingId,{expectedGrandTotal:preview.grandTotal,expectedStayRevision:preview.stayRevision});
                status.textContent='Đã trả phòng và lưu bảng kê.';submit.remove();await loadOperations();
            } catch(error) { status.textContent=error.message;submit.disabled=false; }
        });
        panel.append(submit);
    } catch(error) { status.textContent=error.message; }
}

async function initDeskWorkspace(user) {
    try {
        const properties=await apiGet('/desk/property');
        if(!properties.length)return;
        if(user.role==='receptionist'){
            const name=document.getElementById('desk-property-name');
            name.textContent=properties[0].propertyName;name.hidden=false;
        } else bootDeskAssignments(properties);
        bootDeskHandovers(user,properties);
    } catch(error) {
        showRequestError(error,'Không tải được cơ sở và thông tin bàn giao ca.');
    }
}

function bootDeskAssignments(properties) {
    const panel=document.getElementById('desk-assignments'),root=document.getElementById('desk-assignment-content');
    const form=textNode('form','','work-form');
    const username=workField(form,'Tên đăng nhập của lễ tân','username');
    username.required=true;username.maxLength=50;
    const property=deskSelect(form,'Cơ sở được phân công',[['','Chọn cơ sở'],...properties.map(p=>[p.propertyId,p.propertyName]),['none','Thu hồi quyền lễ tân']]);
    property.required=true;
    const submit=textNode('button','Lưu phân công','btn btn-primary');submit.type='submit';
    const status=textNode('p','');status.setAttribute('role','status');
    const list=textNode('ul','');root.append(form,status,list);form.append(submit);panel.hidden=false;
    async function load(){
        const entries=await apiGet('/desk/assignments');
        list.replaceChildren(...entries.map(a=>textNode('li',a.username+' · '+a.fullName+' · '+a.propertyName)));
    }
    panel.addEventListener('toggle',()=>{if(panel.open)load().catch(error=>{status.textContent=error.message;});});
    form.addEventListener('submit',async event=>{
        event.preventDefault();submit.disabled=true;
        try {
            await apiPut('/desk/assignments',{username:username.value,propertyId:property.value==='none'?null:Number(property.value)});
            status.textContent='Đã cập nhật phân công.';form.reset();await load();
        } catch(error) { status.textContent=error.message; }
        finally { submit.disabled=false; }
    });
}

function bootDeskHandovers(user,properties) {
    const panel=document.getElementById('desk-handover'),root=document.getElementById('desk-handover-content');
    const form=textNode('form','','work-form');
    const property=deskSelect(form,'Cơ sở',properties.map(p=>[p.propertyId,p.propertyName]));
    if(properties.some(p=>p.propertyId===selectedPropertyId()))property.value=String(selectedPropertyId());
    if(user.role==='receptionist')property.parentElement.hidden=true;
    const note=workField(form,'Ghi chú cho ca sau','note','textarea');note.maxLength=1000;
    const submit=textNode('button','Chốt bàn giao ca','btn btn-primary');submit.type='submit';
    const status=textNode('p','');status.setAttribute('role','status');
    const list=textNode('div','');root.append(form,status,list);form.append(submit);panel.hidden=false;
    let requestKey,version=0;
    const resetKey=()=>{requestKey=null;};
    note.addEventListener('input',resetKey);
    async function load(){
        const epoch=++version;
        const entries=await apiGet('/desk/handover?propertyId='+encodeURIComponent(property.value));
        if(epoch!==version)return;
        list.replaceChildren(...entries.map(entry=>renderDeskHandover(user,entry,status,load)));
        if(!entries.length)list.append(textNode('p','Chưa có biên bản bàn giao.'));
    }
    function refresh(){load().catch(error=>{status.textContent=error.message;});}
    panel.addEventListener('toggle',()=>{if(panel.open)refresh();});
    property.addEventListener('change',()=>{resetKey();list.replaceChildren();refresh();});
    form.addEventListener('submit',async event=>{
        event.preventDefault();submit.disabled=true;property.disabled=true;note.disabled=true;
        try {
            requestKey??=crypto.randomUUID();
            await apiPost('/desk/handover',{propertyId:Number(property.value),note:note.value},requestKey);
            status.textContent='Đã lưu biên bản bàn giao.';note.value='';resetKey();await load();
        } catch(error) { status.textContent=error.message; }
        finally { submit.disabled=false;property.disabled=false;note.disabled=false; }
    });
}

function renderDeskHandover(user,entry,status,reload) {
    const item=textNode('details','','work-item');
    item.append(textNode('summary',stayTimeLabel(entry.createdAt)+' · '+entry.authorName));
    if(entry.note)item.append(textNode('p',entry.note));
    const work=entry.snapshot;
    const bookingLink=row=>deskLink('BK'+row.bookingId+' · '+row.roomCode,'operations.html?q=BK'+row.bookingId);
    for(const [label,rows,describe] of [
        ['Khách đến trong 24 giờ tới',work.arrivals,row=>[bookingLink(row),textNode('span',' · '+stayTimeLabel(row.arrivalAt))]],
        ['Phòng chờ dọn hoặc đang dọn',work.rooms,row=>[textNode('span',row.roomCode+' · '+housekeepingLabels[row.status])]],
        ['Đơn đang ở còn phải thu',work.balances,row=>[bookingLink(row),textNode('span',' · '+formatMoney(row.balanceDue))]],
        ['Yêu cầu dịch vụ hoặc đổi/hủy đang chờ',work.requests,row=>[bookingLink(row),textNode('span',' · '+row.pendingRequests+' yêu cầu')]]
    ]){
        if(!rows.length)continue;
        const list=textNode('ul','');
        for(const row of rows){const li=textNode('li','');li.append(...describe(row));list.append(li);}
        item.append(textNode('h3',label),list);
    }
    if(entry.acknowledgedAt)item.append(textNode('p','Đã nhận ca · '+entry.acknowledgedBy+' · '+stayTimeLabel(entry.acknowledgedAt)));
    else if(entry.authorId!==user.userId){
        const acknowledge=actionButton('Xác nhận đã nhận ca','btn btn-secondary',async()=>{
            acknowledge.disabled=true;
            try {
                await apiPost('/desk/handover/'+entry.handoverId+'/acknowledge',{});
                status.textContent='Đã xác nhận nhận ca.';await reload();
            } catch(error) { status.textContent=error.message;acknowledge.disabled=false; }
        });
        item.append(acknowledge);
    } else item.append(textNode('p','Đang chờ ca sau xác nhận.'));
    return item;
}
