function deskLink(label, href) {
    const link = textNode('a', label);
    link.href = href;
    return link;
}

async function showFrontDesk(booking,{openCancellation=false}={}) {
    const receptionist=currentUser?.role==='receptionist';
    const root = document.getElementById('operations-desk');
    const panel = document.createElement('div');
    root.hidden = false;
    root.replaceChildren(panel);
    panel.append(textNode('h2','Chuẩn bị nhận phòng · BK'+booking.bookingId));
    const message = textNode('p','Đang tải thông tin…');
    message.setAttribute('role','status');
    panel.append(message);
    root.scrollIntoView({block:'start'});
    const path = '/bookings/'+booking.bookingId;
    try {
        const data = await apiGet(path+'/arrival');
        if (!panel.isConnected) return;
        message.textContent = 'Người đặt: '+(data.bookerName || 'Đặt tại quầy')+' · '+data.roomCode;
        const verification=data.verification;
        const verifiedLabel=verification?'Đã đối chiếu · '+data.customerName+' · '+verification.guests+' người · '
            +verification.verifierName+' · '+stayTimeLabel(verification.verifiedAt)
            :(data.status==='Confirmed'?'Cần xác nhận':'Chưa có bản ghi xác nhận');
        panel.append(textNode('p','Hồ sơ người ở: '+verifiedLabel),
            textNode('p','Phòng: '+housekeepingLabels[data.housekeeping]+' · Còn phải thu: '+formatMoney(data.balance)
                +(data.prepaid?' (trả trước)':' (đơn tại quầy)')),
            textNode('p','Lịch nhận: '+stayTimeLabel(data.scheduledStart)+' · Lịch trả: '+stayTimeLabel(data.scheduledEnd)));
        if(!receptionist)panel.append(deskLink('Kiểm tra sổ tiền','payments.html?booking='+booking.bookingId));
        if(verification?.birthDate)panel.append(textNode('p','Ngày sinh đã đối chiếu '+formatDate(verification.birthDate)));
        if (data.status!=='Confirmed') return;
        if (data.housekeeping!=='Ready') panel.append(deskLink('Kiểm tra tình trạng dọn phòng','#operations-rooms'));
        const now=Date.parse(data.observedAt),early=now<Date.parse(data.scheduledStart),late=now>=Date.parse(data.scheduledEnd);
        if (early) panel.append(textNode('p','Chưa đến giờ nhận. Nếu khách đến sớm, chọn “Ngoại lệ / lịch sử lưu trú” trên đơn.'));
        if (late) panel.append(textNode('p','Đã qua giờ trả theo lịch. Kiểm tra lại đặt phòng trước khi giao phòng.'));
        const form=document.createElement('form');
        form.className='work-form';
        const label=textNode('label','Hồ sơ người thực sự lưu trú');
        const select=document.createElement('select');
        select.required=true;
        select.append(selectOption('','Chọn hồ sơ sau khi đối chiếu'));
        if(data.customerId)select.append(selectOption(data.customerId,data.customerName+' · #'+data.customerId));
        select.value=data.customerId||'';
        const search=workField(form,'Tìm người ở theo tên hoặc điện thoại','customerSearch','search');
        search.maxLength=100;
        label.append(select);
        form.append(label);
        const more=textNode('button','Xem thêm hồ sơ','btn btn-secondary');
        more.type='button';more.hidden=true;
        const lookupStatus=textNode('p','');lookupStatus.setAttribute('role','status');
        form.append(more,lookupStatus);
        let version=0,offset=0;
        async function lookup(append=false){
            const request=++version;
            const selected=select.selectedOptions[0];
            if(!append){offset=0;select.replaceChildren(selectOption('','Chọn hồ sơ sau khi đối chiếu'));
                if(selected?.value){select.append(selected);select.value=selected.value;}}
            more.disabled=true;
            lookupStatus.textContent='Đang tìm hồ sơ…';
            try{
                const page=await apiGet('/customers/lookup?'+new URLSearchParams({q:search.value.trim(),offset}));
                if(request!==version || !panel.isConnected)return;
                for(const c of page.customers){
                    const existing=Array.from(select.options).find(o=>o.value===String(c.customerId));
                    const caption=c.fullName+' · '+(c.phone||'')+' · #'+c.customerId;
                    if(existing)existing.textContent=caption;
                    else select.append(selectOption(c.customerId,caption));
                }
                offset+=page.customers.length;more.hidden=!page.hasMore;
                lookupStatus.textContent=offset?'':'Không tìm thấy hồ sơ phù hợp.';
            }catch(error){if(request===version){lookupStatus.textContent=error.message;more.hidden=false;}}
            finally{if(request===version)more.disabled=false;}
        }
        let identity;
        if (receptionist) {
            search.parentElement.hidden=true;more.hidden=true;select.disabled=true;
            label.hidden=!data.customerId;
            if(!data.customerId)identity=deskGuestFields(form);
        } else {
            search.addEventListener('input',()=>lookup());
            more.addEventListener('click',()=>lookup(true));
            form.append(deskLink('Tạo hồ sơ khách mới','customers.html?arrival='+booking.bookingId));
        }
        const birth=workField(form,'Ngày sinh người ở','birthDate','date',data.customerBirthDate||'');
        birth.min='1900-01-01';birth.max=vietnamToday();
        let birthRequest=0;
        birth.addEventListener('input',()=>birthRequest++);
        select.addEventListener('change',async()=>{
            const request=++birthRequest;
            const id=Number(select.value);
            birth.value='';
            if(!id)return;
            try {
                const customer=await apiGet('/customers/'+id);
                if(request===birthRequest && panel.isConnected)birth.value=customer.birthDate||'';
            } catch(error) { if(request===birthRequest && panel.isConnected)lookupStatus.textContent=error.message; }
        });
        const guests=workField(form,'Số người ở','guests','number',data.guests||1);
        guests.min=1; guests.max=20; guests.required=true;
        guests.readOnly=!!data.bookerId && data.guests!=null;
        const reason=workField(form,'Lý do sửa số người ở','guestCountReason','textarea');
        reason.maxLength=500;
        function updateReason(){
            const changed=!data.bookerId && data.guests!=null && Number(guests.value)!==data.guests;
            reason.required=changed;reason.parentElement.hidden=!changed;
        }
        guests.addEventListener('input',updateReason);updateReason();
        const verified=workField(form,'Tôi đã đối chiếu hồ sơ với khách','verified','checkbox');
        verified.required=true;
        const save=textNode('button','Lưu xác nhận người ở','btn btn-primary');
        save.type='submit'; form.append(save);
        form.addEventListener('submit',async e=>{
            e.preventDefault(); save.disabled=true;
            try {
                await apiPost(path+'/arrival',{...(identity?identity():{customerId:Number(select.value)}),guests:Number(guests.value),expectedRevision:data.revision,verified:verified.checked,birthDate:birth.value,...(reason.required?{guestCountReason:reason.value}:{})});
                await loadOperations(); await showFrontDesk(booking);
            } catch(error){message.textContent=error.message; save.disabled=false;}
        });
        panel.append(form);
        if(!receptionist)await lookup();
        if(!panel.isConnected)return;
        if (!early && !late && data.verified && data.housekeeping==='Ready' && (!data.prepaid || data.balance===0)) {
            panel.append(actionButton('Nhận phòng ngay','btn btn-primary',async()=>{
                if(!await askConfirmation('Giao phòng '+data.roomCode+' cho '+data.customerName+'?'))return;
                try {await apiPut('/checkin/'+booking.bookingId,{expectedRevision:data.revision});await loadOperations();await showFrontDesk(booking);}
                catch(error){message.textContent=error.message;}
            }));
        }
        if (!receptionist&&!data.bookerId) await deskCancellation(panel,path,data,openCancellation);
    } catch(error){message.textContent=error.message;}
}

async function deskCancellation(panel,path,arrival,open=false) {
    const funds=await apiGet(path+'/ledger');
    const details=document.createElement('details'), form=document.createElement('form');
    details.open=open;
    details.append(textNode('summary','Hủy theo thỏa thuận tại quầy'),form);
    form.className='work-form';
    const fee=workField(form,'Phí hủy đã thỏa thuận (VNĐ)','fee','number',0);
    fee.min=0; fee.max=Math.min(funds.total,funds.netReceived); fee.required=true;
    const reason=workField(form,'Lý do hủy','reason','textarea'); reason.required=true; reason.maxLength=500;
    const preview=textNode('p','');form.append(preview);
    function showRefund(){preview.textContent='Đã thu '+formatMoney(funds.netReceived)+' · Dự kiến hoàn '+formatMoney(Math.max(0,funds.netReceived-Number(fee.value)));}
    fee.addEventListener('input',showRefund);showRefund();
    const agreed=workField(form,'Khách đã đồng ý phí và số tiền dự kiến hoàn','accepted','checkbox');agreed.required=true;
    const submit=textNode('button','Hủy đơn tại quầy','btn btn-secondary');submit.type='submit';
    const status=textNode('p','');status.setAttribute('role','status');form.append(submit,status);
    const key=crypto.randomUUID();
    form.addEventListener('submit',async e=>{
        e.preventDefault();submit.disabled=true;
        try {
            const result=await apiPost(path+'/desk-cancellation',{fee:Number(fee.value),reason:reason.value,accepted:agreed.checked,
                expectedReceived:funds.netReceived,expectedRevision:arrival.revision},key);
            form.replaceChildren(textNode('p','Đã hủy theo thỏa thuận.'));
            if(Number(result.proposal?.refundAmount)>0)form.append(deskLink('Xử lý yêu cầu hoàn trong sổ tiền','payments.html?booking='+funds.bookingId));
            else form.append(textNode('p','Không phát sinh khoản hoàn.'));
            await loadOperations();
        } catch(error){status.textContent=error.message;submit.disabled=false;}
    });
    panel.append(details);
    if(open)fee.focus();
}
