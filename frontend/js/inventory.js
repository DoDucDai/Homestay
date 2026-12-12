function inventorySection(){
    const {node,box,input,select,feedback,button,section,required,stat,date}=StayTools;
    const endpoint='/admin/plus/inventory';
    return section('Kho vật tư và tài sản theo phòng',async(root,reload)=>{
        const data=await apiGet(endpoint),error=feedback();
        const sites=data.sites.map(s=>[s.id,s.name]),site=id=>data.sites.find(s=>s.id===id)?.name||'';
        const room=id=>data.rooms.find(r=>r.id===id)?.code||'';
        const actions={In:'Nhập kho',Out:'Xuất kho',Transfer:'Chuyển kho',Count:'Kiểm kê',Threshold:'Đặt ngưỡng cảnh báo',Asset:'Thêm hoặc sửa tài sản'};
        const scope=box('tools-grid');
        const location=select(scope,'Cơ sở',sites,selectedPropertyId()||sites[0]?.[0]);
        const op=select(scope,'Thao tác',Object.entries(actions));
        root.append(scope);
        function render(asset){
            const id=Number(location.value);
            const stock=data.stock.filter(s=>s.site===id),low=stock.filter(s=>s.quantity<=s.minimum);
            const assets=data.assets.filter(a=>data.rooms.some(r=>r.id===a.roomId&&r.site===id));
            const facts=box('tools-grid',stat('Vật tư đạt ngưỡng cảnh báo',low.length,low.length>0),stat('Tài sản tại cơ sở',assets.length));
            const form=box('tools-grid'),isAsset=op.value==='Asset';
            const code=input(form,isAsset?'Mã tài sản':'Tên vật tư và đơn vị','text',asset?.tag||'');
            code.maxLength=isAsset?50:80;code.readOnly=!!asset;
            let label,condition,target,qty,destination;
            if(isAsset){
                label=input(form,'Tên tài sản','text',asset?.label||'');
                condition=input(form,'Tình trạng','text',asset?.conditionLabel||'');
                target=select(form,'Phòng hiện tại hoặc nơi chuyển đến',data.rooms.map(r=>[r.id,site(r.site)+' · '+r.code]),asset?.roomId||data.rooms.find(r=>r.site===id)?.id);
            }else{
                const choices=node('datalist');choices.id='supply-skus';
                stock.forEach(s=>choices.append(selectOption(s.sku,s.sku)));form.append(choices);code.setAttribute('list',choices.id);
                qty=input(form,op.value==='Count'?'Số lượng kiểm đếm':op.value==='Threshold'?'Cảnh báo khi còn tối đa':'Số lượng','number');
                if(!['Count','Threshold'].includes(op.value))qty.min=1;
                if(op.value==='Transfer')destination=select(form,'Chuyển đến',sites.filter(([key])=>key!==id));
            }
            const reason=input(form,'Lý do ghi nhận','text');reason.maxLength=300;
            const token=crypto.randomUUID();
            form.append(button(asset?'Lưu thay đổi':'Ghi nhận',async()=>{
                const item=required(code,'mã hoặc tên'),payload={operation:op.value,item,reason:required(reason,'lý do')};
                if(isAsset)Object.assign(payload,{revision:asset?.revision||0,roomId:Number(required(target,'phòng')),label:required(label,'tên tài sản'),condition:required(condition,'tình trạng')});
                else{
                    Object.assign(payload,{site:id,qty:Number(required(qty,'số lượng')),expected:stock.find(s=>s.sku.toLowerCase()===item.toLowerCase())?.quantity||0});
                    if(destination)payload.destination=Number(required(destination,'kho đích'));
                }
                await apiPost(endpoint,payload,token);await reload();successToast('Đã ghi nhật ký kho.');
            },error,true));
            if(asset)form.append(button('Hủy sửa',()=>render(),error));
            const listing=box('tools-log'),journal=box('tools-log');
            for(const s of stock)listing.append(node('p',(s.quantity<=s.minimum?'Cần bổ sung · ':'')+s.sku+' · Tồn '+s.quantity+' · Ngưỡng '+s.minimum));
            for(const a of assets)listing.append(box('tools-row',node('span',room(a.roomId)+' · '+a.tag+' · '+a.label+' · '+a.conditionLabel),
                button('Sửa hoặc chuyển phòng',()=>{op.value='Asset';render(a);scope.scrollIntoView({block:'nearest'});},error)));
            if(!listing.children.length)listing.append(node('p','Chưa ghi nhận vật tư hoặc tài sản.'));
            for(const entry of data.journal){
                if(![entry.origin,entry.destination].includes(id)&&!data.rooms.some(r=>r.site===id&&[entry.oldRoom,entry.newRoom].includes(r.id)))continue;
                const path=entry.newRoom?[room(entry.oldRoom),room(entry.newRoom)]:[site(entry.origin),site(entry.destination)];
                journal.append(node('p',[date(entry.createdAt),actions[entry.operation],entry.item,path.filter(Boolean).join(' → '),
                    entry.delta?'Biến động tại kho gốc '+entry.delta:'',entry.reason].filter(Boolean).join(' · ')));
            }
            root.replaceChildren(scope,facts,form,error,node('p','Nhập xuất kho chỉ thay đổi số lượng. Chi phí mua vật tư được ghi riêng tại Thống kê.'),
                node('h3','Tồn kho và tài sản'),listing,node('h3','Nhật ký tại cơ sở trong 100 thay đổi gần nhất'),journal);
        }
        location.onchange=op.onchange=()=>{error.textContent='';render();};render();
    });
}
