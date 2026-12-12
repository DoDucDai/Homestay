document.addEventListener('DOMContentLoaded',async()=>{
    if((await checkLogin())?.role!=='admin')return;
    const el=id=>document.getElementById('voucher-'+id);
    const endpoint='/admin/vouchers';
    const percent=()=>el('discountType').value==='Percent';
    const integer=(min=1,max=999999999999)=>v=>/^\d+$/.test(v)&&Number(v)>=min&&Number(v)<=max?'':'Nhập số nguyên từ '+min+' đến '+max.toLocaleString('vi-VN')+'.';
    const feedback=formFeedback('voucher-errors',{
        'voucher-code':v=>/^[A-Za-z0-9][A-Za-z0-9_-]{0,31}$/.test(v.trim())?'':'Bắt đầu bằng chữ hoặc số. Chỉ dùng chữ không dấu, số, - và _.',
        'voucher-discountValue':v=>integer(1,percent()?100:999999999999)(v),
        'voucher-maxDiscount':v=>percent()?integer()(v):'',
        'voucher-minRoomTotal':integer(0),
        'voucher-startsAt':v=>v?'':'Chọn thời điểm bắt đầu.',
        'voucher-endsAt':v=>v&&v>el('startsAt').value?'':'Chọn thời điểm kết thúc sau khi bắt đầu.',
        'voucher-totalLimit':integer(1,2147483647),
        'voucher-accountLimit':v=>integer(1,2147483647)(v)||(Number(v)>Number(el('totalLimit').value)?'Không được vượt tổng số lượt.':'')
    },()=>el('status').textContent='');
    let current=null,busy=false;
    function syncType(){
        el('maxDiscount').parentElement.hidden=!percent();
        el('maxDiscount').disabled=!percent();
        el('value-label').textContent=percent()?'Mức giảm (%)':'Mức giảm (đ)';
        feedback.refresh();
    }
    function edit(row){
        if(busy)return;
        current=row;
        el('title').textContent=row?'Chỉnh sửa mã':'Thêm mã giảm giá';
        const fields=row||{code:'',propertyId:selectedPropertyId(),discountType:'Percent',discountValue:10,
            minRoomTotal:0,startsAt:vietnamNow().slice(0,16),totalLimit:100,accountLimit:1,enabled:true};
        for(const key of ['code','propertyId','discountType','discountValue','maxDiscount','minRoomTotal','startsAt','endsAt','totalLimit','accountLimit'])
            el(key).value=fields[key]??'';
        el('code').readOnly=Boolean(row);
        el('enabled').value=fields.enabled?'on':'off';
        el('status').textContent='';
        feedback.reset();
        syncType();
        openModal('voucher-modal');
    }
    function card(row){
        const article=textNode('article','','voucher-card'),head=textNode('div','','voucher-heading');
        const now=vietnamNow().slice(0,16);
        const state=!row.enabled?'Tạm dừng':now<row.startsAt?'Sắp diễn ra':now>=row.endsAt?'Hết hạn':
            row.held+row.usedCount>=row.totalLimit?'Hết lượt':'Đang áp dụng';
        head.append(textNode('h2',row.code),textNode('span',state,'voucher-state'+(state==='Đang áp dụng'?' active':'')));
        const label=row.discountType==='Fixed'?formatMoney(row.discountValue):row.discountValue+'% · Tối đa '+formatMoney(row.maxDiscount);
        const date=s=>s.slice(8,10)+'/'+s.slice(5,7)+'/'+s.slice(0,4)+' '+s.slice(11,16);
        const bar=document.createElement('progress');
        bar.max=row.totalLimit;
        bar.value=row.usedCount+row.held;
        bar.setAttribute('aria-label','Lượt đã dùng và đang giữ');
        article.append(head,textNode('p','Giảm '+label,'voucher-offer'),
            textNode('p',(row.propertyName||'Tất cả cơ sở')+' · Tiền phòng từ '+formatMoney(row.minRoomTotal)),
            textNode('p',date(row.startsAt)+' – '+date(row.endsAt)+' (VN)','text-muted'),
            textNode('p','Còn '+(row.totalLimit-bar.value)+' / '+row.totalLimit+' lượt · '+row.accountLimit+' lượt mỗi tài khoản'),
            bar,textNode('p','Đã dùng '+row.usedCount+' · Đang giữ '+row.held+' · Đã trả '+row.released,'text-muted'),
            row.code.startsWith('HSR-')?textNode('span','Mã đổi điểm cá nhân','text-muted'):actionButton('Chỉnh sửa','btn btn-secondary',()=>edit(row)));
        return article;
    }
    async function reload(){
        el('new').disabled=el('reload').disabled=true;
        el('message').textContent='Đang tải mã giảm giá…';
        el('list').replaceChildren();
        try{
            const [properties,rows]=await Promise.all([apiGet('/admin/properties'),apiGet(endpoint)]);
            el('propertyId').replaceChildren(selectOption('','Tất cả cơ sở'),...expectList(properties).map(p=>selectOption(String(p.propertyId),p.propertyName)));
            const shown=expectList(rows).filter(r=>!selectedPropertyId()||!r.propertyId||selectedPropertyId()===r.propertyId);
            el('list').replaceChildren(...shown.map(card));
            el('message').textContent=shown.length?shown.length+' mã · Hạn mức của mã toàn hệ thống được dùng chung giữa các cơ sở.':'Chưa có mã giảm giá cho lựa chọn này.';
            el('new').disabled=false;
        }catch(error){el('message').textContent=error.message;}
        finally{el('reload').disabled=false;}
    }
    el('form').addEventListener('submit',async event=>{
        event.preventDefault();
        if(busy||!feedback.check())return;
        const body={code:el('code').value.trim().toUpperCase(),propertyId:Number(el('propertyId').value)||null,
            discountType:el('discountType').value,discountValue:Number(el('discountValue').value),
            maxDiscount:percent()?Number(el('maxDiscount').value):null,minRoomTotal:Number(el('minRoomTotal').value),
            startsAt:el('startsAt').value,endsAt:el('endsAt').value,totalLimit:Number(el('totalLimit').value),
            accountLimit:Number(el('accountLimit').value),enabled:el('enabled').value==='on'};
        busy=true;
        for(const field of el('form').elements)field.disabled=true;
        try{
            if(current)await apiPut(endpoint+'/'+current.voucherId,{...body,revision:current.revision});
            else await apiPost(endpoint,body);
            closeModal();
            successToast('Đã lưu mã '+body.code);
            await reload();
        }catch(error){el('status').textContent=error.message;}
        finally{
            busy=false;
            for(const field of el('form').elements)field.disabled=false;
            syncType();
        }
    });
    el('discountType').addEventListener('change',syncType);
    el('close').addEventListener('click',()=>{if(!busy)closeModal();});
    el('new').addEventListener('click',()=>edit(null));
    el('reload').addEventListener('click',reload);
    await reload();
});
