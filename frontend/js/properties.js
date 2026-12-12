document.addEventListener('DOMContentLoaded',async()=>{
    if((await checkLogin())?.role!=='admin')return;
    const el=id=>document.getElementById('property-'+id);
    const endpoint='/admin/properties';
    let selected=null,busy=false;
    const phone=()=>el('phone').value.replace(/[\s.-]/g,'');
    const feedback=formFeedback('property-errors',{
        'property-name':v=>v.trim()?'':'Nhập tên cơ sở.',
        'property-address':v=>v.trim()?'':'Nhập địa chỉ cơ sở.',
        'property-phone':v=>!v.trim()||/^\+?\d{8,15}$/.test(phone())?'':'Nhập từ 8 đến 15 chữ số, có thể bắt đầu bằng dấu +.',
        'property-email':v=>v.trim()?accountEmailError(v):''
    },()=>el('status').textContent='');

    function edit(row){
        selected=row;
        el('title').textContent=row?'Sửa cơ sở':'Thêm cơ sở';
        el('name').value=row?.propertyName||'';
        el('address').value=row?.propertyAddress||'';
        el('phone').value=row?.phone||'';
        el('email').value=row?.email||'';
        el('state').value=row?.acceptingBookings===false?'paused':'open';
        el('status').textContent='';
        feedback.reset();
        openModal('property-modal');
    }

    function card(row){
        const article=textNode('article','','card property-item');
        const top=textNode('div','','property-heading');
        top.append(textNode('span','CS '+row.propertyId+' · '+row.roomCount+' phòng','property-kicker'),
            textNode('span',row.acceptingBookings?'Đang nhận đơn':'Tạm dừng','property-state'+(row.acceptingBookings?'':' paused')));
        const actions=textNode('div','','property-actions');
        const link=textNode('a','Quản lý phòng','btn btn-secondary');
        link.href='rooms.html?property='+row.propertyId;
        actions.append(link,actionButton('Chỉnh sửa','btn btn-primary',()=>edit(row)));
        article.append(top,textNode('h2',row.propertyName),textNode('p',row.propertyAddress),
            textNode('p',[row.phone,row.email].filter(Boolean).join(' · ')||'Chưa có thông tin liên hệ','text-muted'),actions);
        return article;
    }

    async function reload(){
        el('reload').hidden=true;
        try{
            const rows=expectList(await apiGet(endpoint));
            const open=rows.filter(row=>row.acceptingBookings).length;
            el('list').replaceChildren(...rows.map(card));
            el('summary').textContent=rows.length+' cơ sở · '+open+' đang nhận đơn · '+(rows.length-open)+' tạm dừng';
        }catch(error){
            el('summary').textContent=error.message;
            el('list').replaceChildren();
            el('reload').hidden=false;
        }
    }

    el('add').onclick=()=>edit(null);
    el('close').onclick=()=>{if(!busy)closeModal();};
    el('reload').onclick=reload;
    el('form').onsubmit=async event=>{
        event.preventDefault();
        if(busy||!feedback.check())return;
        el('status').textContent='';
        const data={propertyName:el('name').value.trim(),propertyAddress:el('address').value.trim(),
            phone:phone(),email:el('email').value.trim(),acceptingBookings:el('state').value==='open'};
        busy=true;
        for(const field of el('form').elements)field.disabled=true;
        try{
            if(selected?.acceptingBookings&&!data.acceptingBookings&&
                !await askConfirmation('Tất cả phòng tại '+selected.propertyName+' sẽ ngừng nhận đơn mới trên web và tại quầy.','Tạm dừng cơ sở?'))return;
            if(selected)await apiPut(endpoint+'/'+selected.propertyId,{...data,revision:selected.revision});
            else await apiPost(endpoint,data);
            closeModal();
            successToast(selected?'Đã cập nhật cơ sở.':'Đã thêm cơ sở. Chọn Quản lý phòng để thêm phòng.');
            await Promise.all([reload(),loadShellProperties(el('select'),el('current'),document.querySelector('.property-caption'))]);
        }catch(error){el('status').textContent=error.message;}
        finally{
            busy=false;
            for(const field of el('form').elements)field.disabled=false;
        }
    };
    await reload();
});
