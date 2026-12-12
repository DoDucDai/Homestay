const PerformanceReport=(()=>{
    const el=id=>document.getElementById('performance-'+id);
    const field=id=>document.getElementById('expense-'+id);
    const types={Utilities:'Điện nước',Cleaning:'Vệ sinh',Payroll:'Nhân công',Supplies:'Vật tư',Maintenance:'Bảo trì',Rent:'Thuê mặt bằng',Marketing:'Quảng cáo',Other:'Khác'};
    const metrics={received:'Thu',refunded:'Hoàn',net:'Thu ròng',completed:'Lưu trú đã chốt',reductions:'Hoàn giảm giá trị lưu trú',expenses:'Chi phí',result:'Kết quả ước tính'};
    const stages={searches:'Lượt tìm',quotes:'Báo giá',holds:'Lượt giữ phòng',paid:'Đơn thu đủ',demoPaid:'Đơn thử thu đủ',unscoped:'Tìm toàn chuỗi'};
    const ratio=(n,d)=>d?Number(100*n/d).toLocaleString('vi-VN',{maximumFractionDigits:1})+'%':'—';
    const feedback=formFeedback('expense-errors',{
        'expense-propertyId':v=>Number(v)>0?'':'Chọn cơ sở đã phát sinh chi phí.',
        'expense-expenseDate':v=>v&&v<=vietnamToday()&&v>='1900-01-01'?'':'Chọn ngày hợp lệ, không sau hôm nay.',
        'expense-amount':v=>/^\d{1,12}$/.test(v)&&Number(v)>0?'':'Nhập số tiền nguyên dương tối đa 12 chữ số.'
    },()=>field('error').textContent='');
    let version=0,period='',editing=null,key='',pending=false;
    field('category').replaceChildren(...Object.entries(types).map(([code,name])=>selectOption(code,name)));
    function invalidate(){
        version++;
        el('summary').replaceChildren();
        el('list').replaceChildren();
        el('export').disabled=el('add').disabled=true;
        el('status').textContent='Bấm Xem tháng để cập nhật kết quả.';
    }
    function edit(row){
        if(pending)return;
        editing=row;
        key=crypto.randomUUID();
        const today=vietnamToday();
        const data=row||{propertyId:selectedPropertyId()||'',expenseDate:today.startsWith(period)?today:period+'-01',category:'Utilities',amount:'',note:''};
        field('expenseDate').max=today;
        for(const id of ['propertyId','expenseDate','category','amount','note'])field(id).value=data[id];
        field('title').textContent=row?'Sửa chi phí':'Thêm chi phí';
        field('error').textContent='';
        feedback.reset();
        openModal('expense-modal');
    }
    async function save(row,body,voided=false){
        if(pending)return;
        pending=true;
        for(const input of field('form').elements)input.disabled=true;
        try{
            if(row)await apiPut('/admin/expenses/'+row.expenseId,{...body,revision:row.revision,voided});
            else await apiPost('/admin/expenses',body,key);
            if(!voided)closeModal();
            successToast(voided?'Đã hủy khoản chi.':'Đã lưu chi phí ngày '+body.expenseDate.split('-').reverse().join('/'));
            await load();
        }catch(error){(voided?el('status'):field('error')).textContent=error.message;}
        finally{
            pending=false;
            for(const input of field('form').elements)input.disabled=false;
        }
    }
    function entry(row){
        const line=textNode('article','','expense-line');
        const facts=textNode('div','');
        facts.append(textNode('strong','#'+row.expenseId+' · '+types[row.category]+' · '+formatMoney(row.amount)+(row.voided?' · Đã hủy':'')),
            textNode('p',row.expenseDate.split('-').reverse().join('/')+' · '+row.propertyName+' · '+row.createdBy));
        if(row.note)facts.append(textNode('p',row.note,'text-muted'));
        const history=document.createElement('details');
        history.append(textNode('summary','Lịch sử ('+row.revision+')'));
        history.ontoggle=async()=>{
            if(!history.open||history.children.length>1)return;
            const lines=textNode('div','Đang tải…');history.append(lines);
            try{
                const rows=expectList(await apiGet('/admin/expenses/'+row.expenseId+'/history'));
                lines.replaceChildren(...rows.map(({editor,changedAt,expense:e})=>textNode('p',
                    stayTimeLabel(changedAt)+' · '+editor+' · '+(e.voided?'Hủy · ':'')+e.propertyName+' · '+e.expenseDate+' · '+types[e.category]+' · '+formatMoney(e.amount)+' · '+e.note)));
            }catch(error){lines.textContent=error.message;}
        };
        facts.append(history);line.append(facts);
        if(!row.voided)line.append(actionButton('Sửa','btn btn-secondary',()=>edit(row)),actionButton('Hủy khoản chi','btn btn-ghost',async()=>{
            if(await askConfirmation('Hủy khoản '+types[row.category]+' của '+row.propertyName+' trị giá '+formatMoney(row.amount)+'? Lịch sử vẫn được giữ.')){
                const {propertyId,expenseDate,category,amount,note}=row;
                await save(row,{propertyId,expenseDate,category,amount,note},true);
            }
        }));
        return line;
    }
    function render(data){
        const summary=el('summary'),csv=[];
        function block(title,values){
            const box=textNode('section','','performance-block');
            box.append(textNode('h4',title));
            const dl=document.createElement('dl');
            for(const [name,raw,display] of values){
                const pair=textNode('div','');
                pair.append(textNode('dt',name),textNode('dd',display??raw));
                dl.append(pair);
                csv.push([title,name,raw]);
            }
            box.append(dl);summary.append(box);
        }
        for(const [mode,title] of [['real','Giao dịch thực (đ)'],['demo','Giao dịch thử (đ)']]){
            block(title,Object.entries(metrics).filter(([k])=>mode==='real'||!['expenses','result'].includes(k))
                .map(([k,label])=>[label,data[mode][k],formatMoney(BigInt(data[mode][k]))]));
        }
        const events=data.events;
        block('Hoạt động đặt phòng',[
            ...Object.entries(stages).map(([k,label])=>[label,String(events[k])]),
            ['Báo giá / lượt tìm',ratio(events.quotes,events.searches)],
            ['Giữ phòng / báo giá',ratio(events.holds,events.quotes)],
            ['Thu đủ thực / giữ phòng',ratio(events.paid,events.holds)]]);
        const list=el('list');
        if(!data.expenses.length)list.append(textNode('p','Chưa ghi nhận chi phí trong kỳ.'));
        for(const r of data.expenses){
            list.append(entry(r));
            csv.push([r.voided?'Chi tiết đã hủy':'Chi tiết chi phí',types[r.category],r.amount,r.expenseDate,r.propertyName,r.createdBy,r.note]);
        }
        const scope=selectedPropertyId()||'all';
        el('export').onclick=()=>downloadCsv('van-hanh-'+period+'-'+scope+'.csv',
            ['Kỳ','Phạm vi','Nhóm','Chỉ tiêu','Giá trị','Ngày chi','Cơ sở','Người nhập','Ghi chú'].map((label,i)=>({label,value:r=>r[i]})),
            csv.map(row=>[period,scope,...row]));
    }
    async function load(){
        invalidate();
        const seq=version;
        el('status').textContent='Đang đối chiếu sổ thu và chi phí…';
        try{
            const month=Number(document.getElementById('stat-month').value),year=validReportYear(document.getElementById('stat-year').value);
            const [data,sites]=await Promise.all([apiGet('/statistics/performance?month='+month+'&year='+year),apiGet('/admin/properties')]);
            if(seq!==version)return;
            period=year+'-'+String(month).padStart(2,'0');
            field('propertyId').replaceChildren(selectOption('','Chọn cơ sở'),...expectList(sites).map(s=>selectOption(s.propertyId,s.propertyName)));
            render(data);
            el('status').textContent='Kỳ '+month+'/'+year+' · '+(sites.find(s=>s.propertyId===selectedPropertyId())?.propertyName||'Toàn chuỗi');
            el('add').disabled=el('export').disabled=false;
        }catch(error){if(seq===version){invalidate();el('status').textContent=error.message;}}
    }
    el('add').onclick=()=>edit(null);
    field('close').onclick=()=>{if(!pending)closeModal();};
    field('form').onsubmit=event=>{
        event.preventDefault();
        if(!feedback.check())return;
        save(editing,{expenseDate:field('expenseDate').value,propertyId:Number(field('propertyId').value),
            category:field('category').value,amount:Number(field('amount').value),note:field('note').value.trim()});
    };
    return {load,invalidate,ratio};
})();
